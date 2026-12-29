package yos.music.player.data.repositories

import android.net.Uri
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import yos.music.player.data.libraries.YosMediaItem

/** 旧布局里的 Kugou* 模型仅作为通用展示壳，hash 用 `netease:<id>` 标记真实音源。 */
internal const val NETEASE_SONG_HASH_PREFIX = "netease:"

internal fun neteaseSongIdFromHash(hash: String?): Long? {
    if (hash.isNullOrEmpty() || !hash.startsWith(NETEASE_SONG_HASH_PREFIX)) return null
    return hash.removePrefix(NETEASE_SONG_HASH_PREFIX).toLongOrNull()?.takeIf { it > 0L }
}

internal fun neteaseEntityId(value: String?): Long? =
    value?.takeIf { it.startsWith("netease:") }
        ?.removePrefix("netease:")
        ?.toLongOrNull()
        ?.takeIf { it > 0L }

internal fun NeteaseArtist.toKugouArtistBrief(): KugouArtistBrief = KugouArtistBrief(
    singerId = "netease:$id",
    name = name,
    avatarUrl = avatarUrl
)

internal fun NeteaseAlbum.toKugouNewAlbum(): KugouNewAlbum = KugouNewAlbum(
    albumId = "netease:$id",
    name = name,
    singerName = artistName,
    coverUrl = coverUrl.orEmpty(),
    songCount = songCount,
    publishTime = publishTime?.let {
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(it))
    }
)

internal fun NeteasePlaylist.toKugouPlaylistBrief(): KugouPlaylistBrief = KugouPlaylistBrief(
    specialId = id,
    globalCollectionId = "netease:$id",
    name = name,
    cover = coverUrl,
    songCount = trackCount
)

internal fun NeteaseArtist.toKugouArtistDetailData(): KugouArtistDetailData = KugouArtistDetailData(
    artistId = "netease:$id",
    name = name,
    avatarUrl = avatarUrl,
    intro = intro,
    songCount = songCount,
    albumCount = albumCount,
    isFollowed = followed
)

internal fun NeteaseAlbum.toKugouAlbumDetail(): KugouAlbumDetail = KugouAlbumDetail(
    albumId = "netease:$id",
    name = name,
    artistName = artistName,
    coverUrl = coverUrl.orEmpty(),
    intro = intro,
    publishDate = publishTime?.let {
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(it))
    },
    songCount = songCount,
    artistId = artistId?.let { "netease:$it" },
    artists = artistId?.let { listOf(AlbumArtist("netease:$it", artistName)) }.orEmpty()
)

internal fun NeteaseSong.toKugouNewSong(): KugouNewSong = KugouNewSong(
    hash = "$NETEASE_SONG_HASH_PREFIX$id",
    name = name,
    author = artists,
    albumName = album,
    durationMs = durationMs,
    artworkUrl = artworkUrl
)

internal fun NeteaseSong.toKugouSearchSong(): KugouSearchSong = KugouSearchSong(
    hash = "$NETEASE_SONG_HASH_PREFIX$id",
    mid = id.toString(),
    name = name,
    author = artists,
    duration = durationMs,
    artworkUrl = artworkUrl,
    albumId = albumId ?: 0L
)

internal fun NeteaseSong.toKugouRankSong(): KugouRankSong = KugouRankSong(
    hash = "$NETEASE_SONG_HASH_PREFIX$id",
    name = name,
    author = artists,
    albumName = album,
    durationSec = durationMs / 1000L,
    artworkUrl = artworkUrl
)

internal fun NeteaseSong.toKugouPlaylistTrack(): KugouPlaylistTrack = KugouPlaylistTrack(
    hash = "$NETEASE_SONG_HASH_PREFIX$id",
    name = name,
    artist = artists,
    album = album,
    durationMs = durationMs,
    coverUrl = artworkUrl,
    albumId = albumId ?: 0L
)

internal fun NeteaseChart.toKugouRank(): KugouRank = KugouRank(
    rankId = "netease:$id",
    name = name,
    coverUrl = normalizeCoverForLegacy(coverUrl),
    songCount = trackCount
)

internal fun NeteasePlaylist.toKugouRecommendPlaylist(): KugouRecommendPlaylist =
    KugouRecommendPlaylist(
        specialId = id.toString(),
        globalCollectionId = "netease:$id",
        name = name,
        artworkUrl = normalizeCoverForLegacy(coverUrl),
        songCount = trackCount,
        intro = creatorName
    )

private fun normalizeCoverForLegacy(url: String?): String {
    val raw = url?.trim().orEmpty()
    return when {
        raw.startsWith("http://") -> "https://" + raw.removePrefix("http://")
        raw == "null" -> ""
        else -> raw
    }
}

internal fun neteaseDisplayMediaItem(
    hash: String,
    title: String,
    artist: String,
    album: String?,
    durationMs: Long,
    artworkUrl: String?
): YosMediaItem? {
    val id = neteaseSongIdFromHash(hash) ?: return null
    return YosMediaItem(
        uri = null,
        mediaId = NeteaseRepository.onlineMediaId(id.toString()),
        mimeType = "audio/mpeg",
        title = title,
        writer = null,
        compilation = null,
        composer = null,
        artists = artist,
        album = album,
        albumArtists = null,
        thumb = artworkUrl?.let { Uri.parse(it) },
        trackNumber = null,
        discNumber = null,
        genre = null,
        recordingDay = null,
        recordingMonth = null,
        recordingYear = null,
        releaseYear = null,
        artistId = null,
        albumId = null,
        genreId = null,
        author = artist,
        addDate = null,
        duration = durationMs,
        modifiedDate = null,
        cdTrackNumber = null
    )
}
