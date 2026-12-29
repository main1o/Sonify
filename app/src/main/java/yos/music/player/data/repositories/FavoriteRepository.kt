package yos.music.player.data.repositories

import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.YosMediaItem

/** 歌曲来源：本地收藏 或 网易云账号收藏。 */
enum class MusicSource { LOCAL, NETEASE }

/**
 * 统一收藏门面：UI 只有一个「收藏」概念，底层按歌曲来源分流。
 *
 *   LOCAL   → FavPlayListLibrary（本地持久化）
 *   NETEASE → 网易云账号红心 /api/radio/like，状态来自 [NeteaseRepository.favoriteIds]
 */
object FavoriteRepository {

    /** 来源判定：netease-online-<id> / netease:// 为网易云歌曲，其余为本地。 */
    fun sourceOf(song: YosMediaItem): MusicSource =
        if (neteaseId(song) != null) MusicSource.NETEASE else MusicSource.LOCAL

    internal fun neteaseId(song: YosMediaItem): Long? {
        val fromMediaId = song.mediaId
            ?.takeIf { it.startsWith("netease-online-") }
            ?.removePrefix("netease-online-")
            ?.toLongOrNull()
        return fromMediaId?.takeIf { it > 0L } ?: song.uri
            ?.takeIf { it.scheme == NeteaseRepository.PLACEHOLDER_SCHEME }
            ?.lastPathSegment
            ?.toLongOrNull()
            ?.takeIf { it > 0L }
    }

    /** 稳定的收藏键（用于单行 Compose 状态订阅与复用 key）：网易云返回歌曲 id，本地返回 Uri。 */
    fun favoriteKey(song: YosMediaItem): Any? = when (sourceOf(song)) {
        MusicSource.NETEASE -> neteaseId(song)
        MusicSource.LOCAL -> song.uri
    }

    /** 收藏状态（同步读）：本地查 FavPlayListLibrary，网易云查已同步的红心集合。 */
    fun isFavorite(song: YosMediaItem): Boolean = when (sourceOf(song)) {
        MusicSource.LOCAL -> FavPlayListLibrary.isFavorite(song)
        MusicSource.NETEASE -> {
            val id = neteaseId(song) ?: return false
            NeteaseRepository.favoriteIds.value.contains(id)
        }
    }

    suspend fun addFavorite(song: YosMediaItem): Result<Unit> {
        return when (sourceOf(song)) {
            MusicSource.LOCAL -> {
                FavPlayListLibrary.addMusic(song)
                Result.success(Unit)
            }

            MusicSource.NETEASE -> {
                val id = neteaseId(song)
                    ?: return Result.failure(IllegalStateException("网易云歌曲缺少 id"))
                if (!yos.music.player.data.objects.NeteaseAccountState.isLoggedIn) {
                    return Result.failure(IllegalStateException("请先登录网易云账号"))
                }
                NeteaseRepository.setSongLike(id, true)
            }
        }
    }

    suspend fun removeFavorite(song: YosMediaItem): Result<Unit> {
        return when (sourceOf(song)) {
            MusicSource.LOCAL -> {
                FavPlayListLibrary.removeMusic(song)
                Result.success(Unit)
            }

            MusicSource.NETEASE -> {
                val id = neteaseId(song)
                    ?: return Result.failure(IllegalStateException("网易云歌曲缺少 id"))
                if (!yos.music.player.data.objects.NeteaseAccountState.isLoggedIn) {
                    return Result.failure(IllegalStateException("请先登录网易云账号"))
                }
                NeteaseRepository.setSongLike(id, false)
            }
        }
    }
}
