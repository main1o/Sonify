package yos.music.player.ui.pages.netease

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import kotlinx.coroutines.launch
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.objects.NeteaseAccountState
import yos.music.player.data.repositories.NeteasePlaylist
import yos.music.player.data.repositories.NeteaseRepository
import yos.music.player.ui.UI
import yos.music.player.ui.pages.settings.SettingBackground
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.TitleBarIcon

/** 网易云资料库：本地音乐入口 + 网易云喜欢/歌单，彻底替换酷狗在线资料库。 */
@Composable
fun NeteaseLibraryPage(
    navController: NavController,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val localSongs = MusicLibrary.songs
    var playlists by remember { mutableStateOf<List<NeteasePlaylist>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }

    val audioPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    LaunchedEffect(
        NeteaseAccountState.isLoggedIn,
        NeteaseAccountState.userId,
        NeteaseRepository.favoritesRevision.value,
        reload
    ) {
        if (!NeteaseAccountState.isLoggedIn) {
            playlists = emptyList()
            loading = false
            error = "请先登录网易云账号"
            return@LaunchedEffect
        }
        loading = true
        error = null
        NeteaseRepository.fetchUserPlaylists().fold(
            onSuccess = { list ->
                playlists = list
                error = if (list.isEmpty()) "没有获取到网易云歌单" else null
            },
            onFailure = { failure ->
                playlists = emptyList()
                error = failure.message ?: "网易云歌单加载失败"
            }
        )
        loading = false
    }

    fun scanLocal() {
        if (scanning) return
        scanning = true
        scope.launch {
            runCatching { MusicLibrary.scanMedia(context) }
            scanning = false
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) scanLocal()
    }

    fun requestScan() {
        val granted = ContextCompat.checkSelfPermission(context, audioPermission) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) scanLocal() else permissionLauncher.launch(audioPermission)
    }

    fun openPlaylist(playlist: NeteasePlaylist) {
        NeteaseRepository.requestPlaylist(playlist)
        navController.toUI(UI.Settings.NeteaseHome)
    }

    SettingBackground {
        Title(
            title = "资料库",
            onBack = null,
            rightBarIcon = {
                TitleBarIcon(
                    icon = Icons.Filled.MoreVert,
                    onBack = onOpenSettings,
                    actionKey = "settings",
                    visualKey = Icons.Filled.MoreVert.name
                )
            }
        ) {
            item("netease_library_account") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (NeteaseAccountState.isLoggedIn) {
                            "网易云：${NeteaseAccountState.nickname ?: "网易云用户"}"
                        } else {
                            "网易云未登录"
                        },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { navController.toUI(UI.Settings.NeteaseLogin) }) {
                        Text(if (NeteaseAccountState.isLoggedIn) "账号" else "登录")
                    }
                }
            }

            item("netease_library_liked_header") {
                SectionHeader(
                    title = "我喜欢的音乐",
                    actionText = null,
                    onAction = null
                )
            }

            when {
                loading -> item("netease_library_loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(30.dp), strokeWidth = 3.dp)
                    }
                }

                error != null -> item("netease_library_error") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = error.orEmpty(),
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { reload++ }) { Text("重试") }
                    }
                }

                else -> {
                    val liked = playlists.firstOrNull { it.liked }
                    if (liked != null) {
                        item("netease_library_liked") {
                            NeteasePlaylistRow(playlist = liked, onClick = { openPlaylist(liked) })
                        }
                    }
                    item("netease_library_playlists_header") {
                        SectionHeader(
                            title = "我的歌单",
                            actionText = "刷新",
                            onAction = { reload++ }
                        )
                    }
                    val others = playlists.filterNot { it.liked }
                    if (others.isEmpty()) {
                        item("netease_library_playlists_empty") {
                            Text(
                                text = "暂无其他网易云歌单",
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
                            )
                        }
                    } else {
                        itemsIndexed(others, key = { _, playlist -> playlist.id }) { _, playlist ->
                            NeteasePlaylistRow(playlist = playlist, onClick = { openPlaylist(playlist) })
                        }
                    }
                }
            }

            item("netease_library_local_header") {
                SectionHeader(
                    title = "本地音乐（${localSongs.size}）",
                    actionText = if (scanning) "扫描中…" else "扫描",
                    onAction = { if (!scanning) requestScan() }
                )
            }
            item("netease_library_local_links") {
                Column {
                    LocalMusicLink("全部歌曲", "${localSongs.size} 首") {
                        navController.toUI(UI.NormalMusic)
                    }
                    LocalMusicLink("专辑", "本地专辑") { navController.toUI(UI.LocalAlbums) }
                    LocalMusicLink("艺人", "本地艺人") { navController.toUI(UI.LocalArtists) }
                    LocalMusicLink("歌单", "本地歌单") { navController.toUI(UI.PlayLists) }
                }
            }
        }
    }
}

@Composable
private fun LocalMusicLink(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
            )
        }
        Text(
            text = "›",
            fontSize = 22.sp,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.45f)
        )
    }
}
