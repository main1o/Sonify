package yos.music.player.ui.pages.netease

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import yos.music.player.code.MediaController
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.objects.NeteaseAccountState
import yos.music.player.data.repositories.NeteasePlaylist
import yos.music.player.data.repositories.NeteaseQuality
import yos.music.player.data.repositories.NeteaseRepository
import yos.music.player.data.repositories.NeteaseSong
import yos.music.player.ui.UI
import yos.music.player.ui.navigation.popBackStackSafely
import yos.music.player.ui.pages.settings.SettingBackground
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.RoundColumn
import yos.music.player.ui.widgets.basic.Title

/**
 * 网易云音乐页：账号、我喜欢的音乐、用户歌单、本地音乐、搜索与队列播放。
 */
@Composable
fun NeteaseHome(navController: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val localSongs = MusicLibrary.songs

    var keyword by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<NeteaseSong>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var quality by remember { mutableStateOf(NeteaseRepository.currentQuality()) }

    var playlists by remember { mutableStateOf<List<NeteasePlaylist>>(emptyList()) }
    var playlistsLoading by remember { mutableStateOf(false) }
    var playlistsError by remember { mutableStateOf<String?>(null) }
    var playlistsReload by remember { mutableIntStateOf(0) }
    var selectedPlaylist by remember { mutableStateOf<NeteasePlaylist?>(null) }
    var playlistSongs by remember { mutableStateOf<List<NeteaseSong>>(emptyList()) }
    var playlistLoading by remember { mutableStateOf(false) }
    var playlistError by remember { mutableStateOf<String?>(null) }
    var localScanning by remember { mutableStateOf(false) }

    val audioPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    fun runSearch() {
        val query = keyword.trim()
        if (query.isEmpty() || loading) return
        loading = true
        error = null
        scope.launch {
            val result = NeteaseRepository.searchSongs(query)
            result.onSuccess { songs ->
                results = songs
                error = if (songs.isEmpty()) "没有找到歌曲" else null
            }.onFailure { failure ->
                results = emptyList()
                error = failure.message ?: "搜索失败"
            }
            loading = false
        }
    }

    fun playNetease(songs: List<NeteaseSong>, index: Int, queueTitle: String) {
        if (index !in songs.indices) return
        val queue = songs.map { NeteaseRepository.toQueueMediaItem(it) }
        val target = queue[index]
        scope.launch(Dispatchers.IO) {
            MediaController.prepare(target, queue, queueTitle = queueTitle)
        }
    }

    fun playLocal(index: Int) {
        if (index !in localSongs.indices) return
        val target = localSongs[index]
        scope.launch(Dispatchers.IO) {
            MediaController.prepare(target, localSongs, queueTitle = "本地音乐")
        }
    }

    fun openPlaylist(playlist: NeteasePlaylist) {
        selectedPlaylist = playlist
        playlistSongs = emptyList()
        playlistError = null
        playlistLoading = true
        scope.launch {
            val result = NeteaseRepository.fetchPlaylistSongs(playlist.id)
            result.onSuccess { songs ->
                playlistSongs = songs
                playlistError = if (songs.isEmpty()) "这个歌单暂时没有歌曲" else null
            }.onFailure { failure ->
                playlistSongs = emptyList()
                playlistError = failure.message ?: "歌单加载失败"
            }
            playlistLoading = false
        }
    }

    fun scanLocal() {
        if (localScanning) return
        localScanning = true
        scope.launch {
            runCatching { MusicLibrary.scanMedia(context) }
            localScanning = false
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) scanLocal()
    }

    fun requestLocalScan() {
        val granted = ContextCompat.checkSelfPermission(context, audioPermission) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) scanLocal() else permissionLauncher.launch(audioPermission)
    }

    LaunchedEffect(
        NeteaseAccountState.isLoggedIn,
        NeteaseAccountState.userId,
        playlistsReload
    ) {
        if (!NeteaseAccountState.isLoggedIn) {
            playlists = emptyList()
            playlistsError = null
            playlistsLoading = false
            selectedPlaylist = null
            NeteaseRepository.favoriteIds.value = emptySet()
            return@LaunchedEffect
        }
        playlistsLoading = true
        playlistsError = null
        val result = NeteaseRepository.fetchUserPlaylists()
        result.onSuccess { list ->
            playlists = list
            playlistsError = if (list.isEmpty()) "没有获取到歌单" else null
        }.onFailure { failure ->
            playlists = emptyList()
            playlistsError = failure.message ?: "歌单加载失败"
        }
        playlistsLoading = false
        playlists.firstOrNull { it.liked }?.id?.let { likedId ->
            NeteaseRepository.refreshFavoriteIds(likedId)
        }
        NeteaseRepository.consumeRequestedPlaylist()?.let { requested ->
            val target = playlists.firstOrNull { it.id == requested.id } ?: requested
            openPlaylist(target)
        }
    }

    BackHandler(enabled = selectedPlaylist != null) {
        selectedPlaylist = null
    }

    SettingBackground {
        Title(
            title = "网易云音乐",
            onBack = {
                if (selectedPlaylist != null) selectedPlaylist = null
                else navController.popBackStackSafely()
            },
            titleHorizontalPadding = 34.5.dp
        ) {
            val selected = selectedPlaylist
            if (selected != null) {
                item("netease_playlist_header") {
                    PlaylistDetailHeader(
                        playlist = selected,
                        songCount = playlistSongs.size.takeIf { it > 0 } ?: selected.trackCount
                    )
                }
                when {
                    playlistLoading -> item("netease_playlist_loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
                        }
                    }

                    playlistError != null -> item("netease_playlist_error") {
                        Text(
                            text = playlistError.orEmpty(),
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 24.dp),
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
                        )
                    }

                    playlistSongs.isNotEmpty() -> {
                        item("netease_playlist_play_all") {
                            PlayAllCard(count = playlistSongs.size) {
                                playNetease(playlistSongs, 0, selected.name)
                            }
                        }
                        itemsIndexed(
                            items = playlistSongs,
                            key = { index, song -> "${selected.id}:${song.id}:$index" },
                            contentType = { _, _ -> "netease_playlist_song" }
                        ) { index, song ->
                            NeteaseSongRow(
                                song = song,
                                onClick = { playNetease(playlistSongs, index, selected.name) }
                            )
                        }
                    }
                }
            } else {
                item("netease_account_header") {
                    NeteaseAccountHeader(
                        keyword = keyword,
                        onKeywordChange = { keyword = it },
                        loading = loading,
                        quality = quality,
                        onQualityChange = {
                            quality = it
                            NeteaseRepository.setQuality(it)
                        },
                        onAccount = { navController.toUI(UI.Settings.NeteaseLogin) },
                        onSearch = { runSearch() }
                    )
                }

                if (loading) {
                    item("netease_search_loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(30.dp), strokeWidth = 3.dp)
                        }
                    }
                }

                if (error != null) {
                    item("netease_search_error") {
                        Text(
                            text = error.orEmpty(),
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 18.dp),
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
                        )
                    }
                }

                if (results.isNotEmpty()) {
                    item("netease_search_title") {
                        Text(
                            text = "搜索结果",
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    item("netease_search_play_all") {
                        PlayAllCard(count = results.size) {
                            playNetease(results, 0, "网易云音乐")
                        }
                    }
                    itemsIndexed(
                        items = results,
                        key = { index, song -> "search:${song.id}:$index" },
                        contentType = { _, _ -> "netease_search_song" }
                    ) { index, song ->
                        NeteaseSongRow(
                            song = song,
                            onClick = { playNetease(results, index, "网易云音乐") }
                        )
                    }
                }
                item("netease_my_music_header") {
                    SectionHeader(
                        title = "我的音乐",
                        actionText = if (NeteaseAccountState.isLoggedIn) "刷新" else null,
                        onAction = { playlistsReload++ }
                    )
                }

                when {
                    !NeteaseAccountState.isLoggedIn -> item("netease_login_tip") {
                        LoginTip { navController.toUI(UI.Settings.NeteaseLogin) }
                    }

                    playlistsLoading -> item("netease_playlists_loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(30.dp), strokeWidth = 3.dp)
                        }
                    }

                    playlistsError != null -> item("netease_playlists_error") {
                        MessageWithRetry(
                            message = playlistsError.orEmpty(),
                            onRetry = { playlistsReload++ }
                        )
                    }

                    else -> {
                        val liked = playlists.firstOrNull { it.liked }
                        if (liked != null) {
                            item("netease_liked_playlist") {
                                NeteasePlaylistRow(
                                    playlist = liked,
                                    onClick = { openPlaylist(liked) }
                                )
                            }
                        } else {
                            item("netease_liked_missing") {
                                Text(
                                    text = "未找到「我喜欢的音乐」歌单",
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
                                )
                            }
                        }
                        val others = playlists.filterNot { it.liked }
                        if (others.isNotEmpty()) {
                            item("netease_playlists_title") {
                                Text(
                                    text = "我的歌单",
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            itemsIndexed(
                                items = others,
                                key = { _, playlist -> playlist.id },
                                contentType = { _, _ -> "netease_playlist" }
                            ) { _, playlist ->
                                NeteasePlaylistRow(
                                    playlist = playlist,
                                    onClick = { openPlaylist(playlist) }
                                )
                            }
                        } else {
                            item("netease_no_other_playlists") {
                                Text(
                                    text = "暂无其他用户歌单",
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
                                )
                            }
                        }
                    }
                }

                item("netease_local_header") {
                    SectionHeader(
                        title = "本地音乐（${localSongs.size}）",
                        actionText = if (localScanning) "扫描中…" else "扫描",
                        onAction = { if (!localScanning) requestLocalScan() }
                    )
                }

                if (localScanning) {
                    item("netease_local_loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                        }
                    }
                } else if (localSongs.isEmpty()) {
                    item("netease_local_empty") {
                        Text(
                            text = "没有扫描到本地音乐，点击上方「扫描」",
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
                        )
                    }
                } else {
                    itemsIndexed(
                        items = localSongs,
                        key = { index, song ->
                            "local:$index:" + (song.mediaId ?: song.uri?.toString() ?: "")
                        },
                        contentType = { _, _ -> "local_song" }
                    ) { index, song ->
                        LocalSongRow(song = song, onClick = { playLocal(index) })
                    }
                }


            }
        }
    }
}

@Composable
private fun NeteaseAccountHeader(
    keyword: String,
    onKeywordChange: (String) -> Unit,
    loading: Boolean,
    quality: String,
    onQualityChange: (String) -> Unit,
    onAccount: () -> Unit,
    onSearch: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (NeteaseAccountState.isLoggedIn) {
                        "已登录：${NeteaseAccountState.nickname ?: "网易云用户"}"
                    } else {
                        "未登录 · 非会员歌曲仍可播放"
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "音质：${NeteaseQuality.label(quality)}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
                )
            }
            TextButton(onClick = onAccount) {
                Text(if (NeteaseAccountState.isLoggedIn) "账号" else "扫码登录")
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = keyword,
                onValueChange = onKeywordChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("搜索歌曲、歌手") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() })
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = onSearch, enabled = keyword.isNotBlank() && !loading) {
                Text("搜索")
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            NeteaseQuality.ALL.forEach { level ->
                TextButton(onClick = { onQualityChange(level) }) {
                    Text(
                        text = (if (quality == level) "✓ " else "") + NeteaseQuality.label(level),
                        fontSize = 13.sp
                    )
                }
            }
        }
    }
}

@Composable
internal fun SectionHeader(
    title: String,
    actionText: String?,
    onAction: (() -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        if (actionText != null && onAction != null) {
            TextButton(onClick = onAction) { Text(actionText, fontSize = 13.sp) }
        }
    }
}

@Composable
internal fun PlaylistDetailHeader(playlist: NeteasePlaylist, songCount: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = playlist.coverUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(76.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = if (playlist.liked) "♥ ${playlist.name}" else playlist.name,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = buildString {
                    append(songCount)
                    append(" 首")
                    playlist.creatorName?.takeIf { it.isNotBlank() }?.let {
                        append(" · ")
                        append(it)
                    }
                },
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
            )
        }
    }
}

@Composable
internal fun NeteasePlaylistRow(playlist: NeteasePlaylist, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = playlist.coverUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = if (playlist.liked) "♥ ${playlist.name}" else playlist.name,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "${playlist.trackCount} 首" +
                    (playlist.creatorName?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
            )
        }
    }
}

@Composable
internal fun PlayAllCard(count: Int, onClick: () -> Unit) {
    RoundColumn(modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "播放全部",
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "$count 首",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
            )
        }
    }
}

@Composable
internal fun NeteaseSongRow(song: NeteaseSong, onClick: () -> Unit) {
    MediaRow(
        artworkUrl = song.artworkUrl,
        title = song.name,
        subtitle = "${song.artists} · ${song.album}",
        durationMs = song.durationMs,
        onClick = onClick
    )
}

@Composable
private fun LocalSongRow(song: YosMediaItem, onClick: () -> Unit) {
    MediaRow(
        artworkUrl = song.thumb?.toString(),
        title = song.title ?: "未知歌曲",
        subtitle = listOfNotNull(
            song.artists?.takeIf { it.isNotBlank() },
            song.album?.takeIf { it.isNotBlank() }
        ).joinToString(" · ").ifBlank { "本地音乐" },
        durationMs = song.duration,
        onClick = onClick
    )
}

@Composable
private fun MediaRow(
    artworkUrl: String?,
    title: String,
    subtitle: String,
    durationMs: Long,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = artworkUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = formatDuration(durationMs),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
        )
    }
}

@Composable
private fun LoginTip(onLogin: () -> Unit) {
    Column(Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
        Text(
            text = "登录网易云后可查看「我喜欢的音乐」和全部歌单",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
        )
        Spacer(Modifier.height(8.dp))
        Button(onClick = onLogin) { Text("去登录") }
    }
}

@Composable
private fun MessageWithRetry(message: String, onRetry: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = message,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onRetry) { Text("重试") }
    }
}

private fun formatDuration(ms: Long): String {
    if (ms <= 0L) return "--:--"
    val totalSeconds = ms / 1000L
    return "%d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}
