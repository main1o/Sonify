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
import yos.music.player.data.NormalSaver
import yos.music.player.data.repositories.KugouNewAlbum
import yos.music.player.data.repositories.NeteaseRepository
import yos.music.player.data.repositories.neteaseEntityId

data class KugouCollectedAlbum(
    @SerializedName("albumId") val albumId: String,
    @SerializedName("listid") val listid: String,
    @SerializedName("name") val name: String,
    @SerializedName("coverUrl") val coverUrl: String,
    @SerializedName("songCount") val songCount: Int,
    @SerializedName("artistId") val artistId: String = "",
    @SerializedName("pendingUntil") val pendingUntil: Long = 0L
)

private data class CollectedAlbumsSnapshot(
    @SerializedName("userid") val userid: String = "",
    @SerializedName("loadedAt") val loadedAt: Long = 0L,
    @SerializedName("albums") val albums: List<KugouCollectedAlbum> = emptyList()
)

/** 收藏专辑：网易云账号 /api/album/sub，列表来自 /api/album/sublist。 */
object CollectedAlbumsObject {
    private const val KEY = "netease_collected_albums_v1"
    private const val TTL = 5 * 60 * 1000L
    private const val PENDING_MS = 120_000L
    private val gson = Gson()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _albums = mutableStateOf<List<KugouCollectedAlbum>>(emptyList())
    val albums: State<List<KugouCollectedAlbum>> = _albums

    private val _loading = mutableStateOf(false)
    val loading: State<Boolean> = _loading

    private val _loaded = mutableStateOf(false)
    val loaded: State<Boolean> = _loaded

    private val _error = mutableStateOf<String?>(null)
    val error: State<String?> = _error

    private var loadedAt = 0L
    private var loadedUserid: String? = null
    private var loadJob: Job? = null

    fun contains(albumId: String?, name: String?): Boolean = _albums.value.any { entry ->
        (!albumId.isNullOrBlank() && entry.albumId == albumId) ||
            (!name.isNullOrBlank() && entry.name == name)
    }

    fun ensureLoaded(force: Boolean = false) {
        if (!NeteaseAccountState.isLoggedIn) {
            clearState()
            return
        }
        val uid = NeteaseAccountState.userId ?: return
        if (loadedUserid != null && loadedUserid != uid) clearState()
        if (!force && loadedUserid == uid && System.currentTimeMillis() - loadedAt < TTL) return
        synchronized(this) {
            if (loadJob?.isActive == true) return
            loadJob = scope.launch { loadInternal(silent = !force) }
        }
    }

    suspend fun toggle(album: KugouNewAlbum, artistId: String): Result<Boolean> {
        if (!NeteaseAccountState.isLoggedIn) {
            return Result.failure(IllegalStateException("请先登录网易云账号"))
        }
        return if (contains(album.albumId, album.name)) {
            uncollect(album).map { false }
        } else {
            collect(album, artistId).map { true }
        }
    }

    private suspend fun collect(album: KugouNewAlbum, artistId: String): Result<Unit> {
        val id = neteaseEntityId(album.albumId)
            ?: return Result.failure(IllegalArgumentException("缺少网易云专辑 id"))
        val uid = NeteaseAccountState.userId.orEmpty()
        val entry = KugouCollectedAlbum(
            albumId = "netease:$id",
            listid = id.toString(),
            name = album.name,
            coverUrl = album.coverUrl,
            songCount = album.songCount,
            artistId = artistId,
            pendingUntil = System.currentTimeMillis() + PENDING_MS
        )
        applyLocal(entry, add = true, uid = uid)
        val result = NeteaseRepository.setAlbumCollect(id, true)
        if (result.isFailure) {
            applyLocal(entry, add = false, uid = uid)
        }
        return result
    }

    private suspend fun uncollect(album: KugouNewAlbum): Result<Unit> {
        val id = neteaseEntityId(album.albumId)
            ?: return Result.failure(IllegalArgumentException("缺少网易云专辑 id"))
        val current = _albums.value.firstOrNull {
            it.albumId == "netease:$id" || it.name == album.name
        }
        val uid = NeteaseAccountState.userId.orEmpty()
        current?.let { applyLocal(it, add = false, uid = uid) }
        val result = NeteaseRepository.setAlbumCollect(id, false)
        if (result.isFailure && current != null) {
            applyLocal(current, add = true, uid = uid)
        }
        return result
    }

    suspend fun resolveAlbumId(album: KugouCollectedAlbum): String? {
        album.albumId.takeIf { neteaseEntityId(it) != null }?.let { return it }
        return NeteaseRepository.searchAlbums(album.name, limit = 1, offset = 0)
            .getOrNull()
            ?.firstOrNull()
            ?.let { "netease:${it.id}" }
    }

    private fun clearState() {
        _albums.value = emptyList()
        loadedAt = 0L
        loadedUserid = null
        _loaded.value = false
    }

    private suspend fun loadInternal(silent: Boolean) {
        if (!silent) _loading.value = true
        _error.value = null
        try {
            val uid = NeteaseAccountState.userId ?: return
            val list = NeteaseRepository.fetchCollectedAlbums(limit = 1000, offset = 0)
                .getOrThrow()
            val now = System.currentTimeMillis()
            val previous = _albums.value
            val mapped = list.map { album ->
                KugouCollectedAlbum(
                    albumId = "netease:${album.id}",
                    listid = album.id.toString(),
                    name = album.name,
                    coverUrl = album.coverUrl.orEmpty(),
                    songCount = album.songCount,
                    artistId = album.artistId?.let { "netease:$it" }.orEmpty()
                )
            }.toMutableList()
            previous.filter { it.pendingUntil > now && mapped.none { m -> m.albumId == it.albumId } }
                .forEach { mapped.add(0, it) }
            _albums.value = mapped.distinctBy { it.albumId }
            _error.value = null
            loadedAt = now
            loadedUserid = uid
            _loaded.value = true
            persist(uid, _albums.value)
        } catch (e: Exception) {
            _error.value = e.message ?: e.javaClass.simpleName
        } finally {
            if (!silent) _loading.value = false
            loadJob = null
        }
    }

    private fun applyLocal(entry: KugouCollectedAlbum, add: Boolean, uid: String) {
        val updated = _albums.value.toMutableList()
        updated.removeAll { it.albumId == entry.albumId || it.name == entry.name }
        if (add) updated.add(0, entry)
        _albums.value = updated
        loadedAt = System.currentTimeMillis()
        loadedUserid = uid
        _loaded.value = true
        persist(uid, updated)
    }

    private fun persist(userid: String, albums: List<KugouCollectedAlbum>) {
        runCatching {
            NormalSaver.saveData(KEY, gson.toJson(CollectedAlbumsSnapshot(userid, loadedAt, albums)))
        }
    }
}
