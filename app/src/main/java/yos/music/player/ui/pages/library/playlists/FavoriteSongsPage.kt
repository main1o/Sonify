package yos.music.player.ui.pages.library.playlists

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import yos.music.player.code.MediaController
import yos.music.player.data.objects.NeteaseAccountState
import yos.music.player.data.repositories.NeteasePlaylist
import yos.music.player.data.repositories.NeteaseRepository
import yos.music.player.data.repositories.NeteaseSong
import yos.music.player.ui.navigation.PageScrimTransition
import yos.music.player.ui.pages.netease.NeteaseSongRow
import yos.music.player.ui.pages.netease.PlayAllCard
import yos.music.player.ui.pages.netease.PlaylistDetailHeader
import yos.music.player.ui.widgets.basic.Title

/**
 * 底栏「喜欢」Tab 根页：网易云账号的「我喜欢的音乐」歌单。
 *
 * 之前这里读取酷狗系统歌单，酷狗登录移除后会显示停用提示；现在改为
 * 网易云 user/playlist → specialType=5 → 歌单曲目，并同步 red-heart id 缓存。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun FavoriteSongsPage(
    navController: NavController,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    entryId: String = "",
    scrimTransition: PageScrimTransition? = null
) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var playlist by remember { mutableStateOf<NeteasePlaylist?>(null) }
    var songs by remember { mutableStateOf<List<NeteaseSong>>(emptyList()) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(
        NeteaseAccountState.isLoggedIn,
        NeteaseAccountState.userId,
        reload,
        NeteaseRepository.favoritesRevision.value
    ) {
        if (!NeteaseAccountState.isLoggedIn) {
            loading = false
            playlist = null
            songs = emptyList()
            error = "请先登录网易云账号"
            return@LaunchedEffect
        }
        // 红心切换触发的刷新保留当前列表，静默替换数据，避免整页 spinner 闪烁。
        val silent = songs.isNotEmpty()
        if (!silent) loading = true
        error = null
        val cachedLiked = NeteaseRepository.likedPlaylist
        val playlistResult = if (cachedLiked == null) {
            NeteaseRepository.fetchUserPlaylists()
        } else {
            null
        }
        val liked = cachedLiked ?: playlistResult?.getOrNull()?.firstOrNull { it.liked }
        if (liked == null) {
            loading = false
            playlist = null
            songs = emptyList()
            error = playlistResult?.exceptionOrNull()?.message ?: "未找到「我喜欢的音乐」歌单"
            return@LaunchedEffect
        }
        playlist = liked
        val songsResult = NeteaseRepository.fetchPlaylistSongs(liked.id)
        songsResult.onSuccess { list ->
            songs = list
            NeteaseRepository.favoriteIds.value = list.map { it.id }.toSet()
            error = if (list.isEmpty()) "「我喜欢的音乐」暂时没有歌曲" else null
        }.onFailure { failure ->
            if (!silent) songs = emptyList()
            error = failure.message ?: "歌单加载失败"
        }
        loading = false
    }

    fun playAt(index: Int) {
        if (index !in songs.indices) return
        val queue = songs.map { NeteaseRepository.toQueueMediaItem(it) }
        val target = queue[index]
        scope.launch(Dispatchers.IO) {
            MediaController.prepare(target, queue, queueTitle = "我喜欢的音乐")
        }
    }

    Title(
        title = "我喜欢的音乐",
        onBack = null
    ) {
        when {
            loading -> item("favorite_loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }

            error != null && songs.isEmpty() -> item("favorite_error") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    TextButton(onClick = { reload++ }) {
                        Text(
                            text = error.orEmpty(),
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f)
                        )
                    }
                }
            }

            else -> {
                val current = playlist
                if (current != null) {
                    item("favorite_header") {
                        PlaylistDetailHeader(
                            playlist = current,
                            songCount = songs.size.takeIf { it > 0 } ?: current.trackCount
                        )
                    }
                }
                if (songs.isNotEmpty()) {
                    item("favorite_play_all") {
                        PlayAllCard(count = songs.size) { playAt(0) }
                    }
                    itemsIndexed(
                        items = songs,
                        key = { index, song -> "favorite:${song.id}:$index" },
                        contentType = { _, _ -> "netease_favorite_song" }
                    ) { index, song ->
                        NeteaseSongRow(song = song, onClick = { playAt(index) })
                    }
                }
            }
        }
    }
}
