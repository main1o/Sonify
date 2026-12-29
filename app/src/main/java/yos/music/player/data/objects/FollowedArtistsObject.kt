package yos.music.player.data.objects

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import com.google.gson.Gson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import yos.music.player.data.NormalSaver
import yos.music.player.data.repositories.NeteaseRepository

/** 网易云「我关注的歌手」条目；artistId 带 netease: 前缀。 */
data class KugouFollowedArtist(
    val artistId: String,
    val name: String,
    val avatarUrl: String?
)

private data class FollowedArtistsSnapshot(
    val userid: String = "",
    val loadedAt: Long = 0L,
    val artists: List<KugouFollowedArtist> = emptyList()
)

/**
 * 已关注歌手列表的唯一数据源（网易云账号同步 + MMKV 持久缓存）。
 * 列表来自网易云 /api/artist/sublist，关注/取关后由 ArtistDetail 乐观回写。
 */
object FollowedArtistsObject {
    private const val KEY = "netease_followed_artists_v1"
    private const val TTL = 5 * 60 * 1000L
    private val gson = Gson()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _artists = mutableStateOf<List<KugouFollowedArtist>>(emptyList())
    val artists: State<List<KugouFollowedArtist>> = _artists

    private val _loading = mutableStateOf(false)
    val loading: State<Boolean> = _loading

    private var loadedAt = 0L
    private var loadedUserid: String? = null
    private var loadJob: CompletableDeferred<Unit>? = null
    private var preloadDone = false

    private fun preload() {
        if (preloadDone) return
        preloadDone = true
        runCatching {
            val json = NormalSaver.readData(KEY, "")
            if (json.isNullOrBlank()) return
            val snapshot = gson.fromJson(json, FollowedArtistsSnapshot::class.java) ?: return
            val uid = NeteaseAccountState.userId ?: return
            if (snapshot.userid != uid) return
            if (snapshot.artists.firstOrNull()?.artistId?.isNotBlank() == true) {
                _artists.value = snapshot.artists
                loadedAt = snapshot.loadedAt
                loadedUserid = snapshot.userid
            }
        }
    }

    fun ensureLoaded(force: Boolean = false) {
        preload()
        if (!NeteaseAccountState.isLoggedIn) {
            loadedAt = 0L
            loadedUserid = null
            _artists.value = emptyList()
            return
        }
        val uid = NeteaseAccountState.userId ?: return
        if (loadedUserid != null && loadedUserid != uid) {
            loadedAt = 0
            loadedUserid = null
            _artists.value = emptyList()
        }
        if (!force && loadedUserid == uid && System.currentTimeMillis() - loadedAt < TTL) return
        synchronized(this) {
            loadJob ?: CompletableDeferred<Unit>().also { deferred ->
                loadJob = deferred
                scope.launch {
                    try {
                        loadInternal(uid)
                    } finally {
                        synchronized(this@FollowedArtistsObject) { loadJob = null }
                        deferred.complete(Unit)
                    }
                }
            }
        }
    }

    private suspend fun loadInternal(uid: String) {
        _loading.value = true
        try {
            val parsed = NeteaseRepository.fetchFollowedArtists(limit = 1000, offset = 0)
                .getOrNull()
                ?.map { artist ->
                    KugouFollowedArtist(
                        artistId = "netease:${artist.id}",
                        name = artist.name,
                        avatarUrl = artist.avatarUrl
                    )
                }
            if (parsed != null) {
                _artists.value = parsed
                loadedAt = System.currentTimeMillis()
                loadedUserid = uid
                persist(uid, parsed)
                parsed.forEach { ArtistPresentationCache.setFollowed(it.artistId, uid, true) }
            } else if (_artists.value.isEmpty()) {
                runCatching {
                    val snapshot = gson.fromJson(
                        NormalSaver.readData(KEY, ""),
                        FollowedArtistsSnapshot::class.java
                    )
                    if (snapshot?.userid == uid && snapshot.artists.isNotEmpty()) {
                        _artists.value = snapshot.artists
                        loadedAt = snapshot.loadedAt
                        loadedUserid = uid
                    }
                }
            }
        } finally {
            _loading.value = false
        }
    }

    fun applyFollowChange(artist: KugouFollowedArtist, followed: Boolean) {
        if (!NeteaseAccountState.isLoggedIn) return
        val uid = NeteaseAccountState.userId ?: return
        val updated = _artists.value.toMutableList()
        if (followed) {
            updated.removeAll { it.artistId == artist.artistId }
            updated.add(0, artist)
        } else {
            updated.removeAll { it.artistId == artist.artistId }
        }
        _artists.value = updated
        loadedAt = 0
        loadedUserid = uid
        persist(uid, updated)
        ArtistPresentationCache.setFollowed(artist.artistId, uid, followed)
    }

    private fun persist(userid: String, artists: List<KugouFollowedArtist>) {
        runCatching {
            NormalSaver.saveData(KEY, gson.toJson(FollowedArtistsSnapshot(userid, loadedAt, artists)))
        }
    }
}
