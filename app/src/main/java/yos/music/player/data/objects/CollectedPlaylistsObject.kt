package yos.music.player.data.objects

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import yos.music.player.data.repositories.KugouPlaylist
import yos.music.player.data.repositories.NeteasePlaylist
import yos.music.player.data.repositories.NeteaseRepository
import yos.music.player.data.repositories.neteaseEntityId

internal data class CollectedPlaylistSnapshot(
    @SerializedName("userid") val userid: String? = null,
    @SerializedName("entries") val entries: List<KugouPlaylist?>? = null
) {
    fun validated(expectedUserid: String): List<KugouPlaylist>? {
        if (userid != expectedUserid) return null
        val values = entries ?: return null
        if (values.any { it == null || !validCachedPlaylist(it) }) return null
        return values.filterNotNull()
    }
}

@Suppress("SENSELESS_COMPARISON")
internal fun validCachedPlaylist(entry: KugouPlaylist): Boolean =
    entry.listid != null && entry.gid != null && entry.name != null && entry.coverUrl != null &&
        entry.listCreateGid != null && entry.listCreateUserid != null && entry.listCreateListid != null &&
        entry.specialId != null && entry.isCollectedPlaylist && entry.sourceGid.isNotBlank()

/** 网易云账号收藏歌单：列表来自 /api/user/playlist，写入 /api/playlist/subscribe。 */
object CollectedPlaylistsObject {
    private const val TTL = 300_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loadedAt = 0L
    private var loadedUserid: String? = null
    private var loadJob: Job? = null
    private val _entries = mutableStateOf<List<KugouPlaylist>>(emptyList())
    val entries: State<List<KugouPlaylist>> = _entries
    private val _loaded = mutableStateOf(false)
    val loaded: State<Boolean> = _loaded
    private val _loading = mutableStateOf(false)
    val loading: State<Boolean> = _loading
    private val _error = mutableStateOf<String?>(null)
    val error: State<String?> = _error
    private val _busy = mutableStateOf<Set<String>>(emptySet())
    val busy: State<Set<String>> = _busy

    fun reset() {
        loadJob?.cancel()
        loadJob = null
        _entries.value = emptyList()
        _loaded.value = false
        _loading.value = false
        _error.value = null
        _busy.value = emptySet()
        loadedAt = 0L
        loadedUserid = null
    }

    fun contains(sourceGid: String): Boolean =
        sourceGid.isNotBlank() && _entries.value.any { it.sourceGid == sourceGid }

    fun ensureLoaded(force: Boolean = false) {
        if (!NeteaseAccountState.isLoggedIn) {
            reset()
            return
        }
        val uid = NeteaseAccountState.userId ?: return
        if (loadedUserid != null && loadedUserid != uid) reset()
        if (!force && _loaded.value && System.currentTimeMillis() - loadedAt < TTL) return
        if (loadJob?.isActive == true) return
        _loading.value = true
        _error.value = null
        loadJob = scope.launch { loadInternal(uid) }
    }

    private suspend fun loadInternal(uid: String) {
        try {
            val list = NeteaseRepository.fetchUserPlaylists().getOrThrow()
                .filter { it.subscribed }
            _entries.value = list.map { it.toKugouCollectedPlaylist() }
            _loaded.value = true
            loadedAt = System.currentTimeMillis()
            loadedUserid = uid
            _error.value = null
        } catch (e: Exception) {
            _error.value = e.message ?: "收藏歌单加载失败"
        } finally {
            _loading.value = false
            loadJob = null
        }
    }

    suspend fun toggle(sourceGid: String, name: String, cover: String, songCount: Int): Result<Boolean> {
        if (!NeteaseAccountState.isLoggedIn) {
            return Result.failure(IllegalStateException("请先登录网易云账号"))
        }
        val id = neteaseEntityId(sourceGid)
            ?: return Result.failure(IllegalArgumentException("缺少网易云歌单 id"))
        val collected = contains(sourceGid)
        val target = !collected
        val template = KugouPlaylist(
            listid = id.toString(),
            gid = id.toString(),
            name = name,
            coverUrl = cover,
            songCount = songCount,
            type = 1,
            source = 1,
            listCreateGid = "netease:$id",
            specialId = id.toString()
        )
        val before = _entries.value
        _entries.value = if (target) {
            listOf(template) + before.filterNot { it.sourceGid == sourceGid }
        } else {
            before.filterNot { it.sourceGid == sourceGid }
        }
        _busy.value = _busy.value + sourceGid
        val result = NeteaseRepository.setPlaylistSubscribe(id, target)
        _busy.value = _busy.value - sourceGid
        if (result.isFailure) _entries.value = before
        return result.map { target }
    }

    suspend fun uncollect(entry: KugouPlaylist): Result<Unit> {
        if (!entry.isCollectedPlaylist || entry.sourceGid.isBlank()) {
            return Result.failure(IllegalArgumentException("缺少来源 gid"))
        }
        val id = neteaseEntityId(entry.sourceGid)
            ?: return Result.failure(IllegalArgumentException("缺少网易云歌单 id"))
        val before = _entries.value
        _entries.value = before.filterNot { it.sourceGid == entry.sourceGid }
        _busy.value = _busy.value + entry.sourceGid
        val result = NeteaseRepository.setPlaylistSubscribe(id, false)
        _busy.value = _busy.value - entry.sourceGid
        if (result.isFailure) _entries.value = before
        return result
    }

    /** 保留旧页面的“自有歌单 + 收藏歌单”合并语义，按 sourceGid/listid 去重。 */
    fun mergeEntries(raw: List<KugouPlaylist>): List<KugouPlaylist> {
        val byKey = LinkedHashMap<String, KugouPlaylist>()
        for (entry in raw + _entries.value) {
            val key = entry.sourceGid.ifBlank { entry.listid.ifBlank { entry.gid } }
            if (key.isNotBlank()) byKey[key] = entry
        }
        return byKey.values.toList()
    }

    private fun NeteasePlaylist.toKugouCollectedPlaylist(): KugouPlaylist = KugouPlaylist(
        listid = id.toString(),
        gid = id.toString(),
        name = name,
        coverUrl = coverUrl.orEmpty(),
        songCount = trackCount,
        type = 1,
        source = 1,
        listCreateGid = "netease:$id",
        specialId = id.toString()
    )
}
