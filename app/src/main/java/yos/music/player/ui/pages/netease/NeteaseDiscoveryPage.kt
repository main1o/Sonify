package yos.music.player.ui.pages.netease

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import yos.music.player.code.MediaController
import yos.music.player.data.objects.NeteaseAccountState
import yos.music.player.data.repositories.NeteaseChart
import yos.music.player.data.repositories.NeteasePlaylist
import yos.music.player.data.repositories.NeteaseRepository
import yos.music.player.data.repositories.NeteaseSong
import yos.music.player.ui.UI
import yos.music.player.ui.pages.settings.SettingBackground
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.TitleBarIcon

/** 网易云首页：推荐歌单、榜单、新歌推荐、爱听 FM，全部来自网易云接口。 */
@Composable
fun NeteaseDiscoveryPage(
    navController: NavController,
    onOpenSettings: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var playlists by remember { mutableStateOf<List<NeteasePlaylist>>(emptyList()) }
    var charts by remember { mutableStateOf<List<NeteaseChart>>(emptyList()) }
    var newSongs by remember { mutableStateOf<List<NeteaseSong>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(reload) {
        loading = true
        error = null
        val playlistResult = NeteaseRepository.fetchPersonalizedPlaylists(10)
        val chartResult = NeteaseRepository.fetchToplists()
        val newSongResult = NeteaseRepository.fetchNewSongs(20)
        playlists = playlistResult.getOrDefault(emptyList())
        charts = chartResult.getOrDefault(emptyList())
        newSongs = newSongResult.getOrDefault(emptyList())
        error = listOf(playlistResult, chartResult, newSongResult)
            .firstNotNullOfOrNull { it.exceptionOrNull()?.message }
        loading = false
    }

    fun openPlaylist(playlist: NeteasePlaylist) {
        NeteaseRepository.requestPlaylist(playlist)
        navController.toUI(UI.Settings.NeteaseHome)
    }

    fun openChart(chart: NeteaseChart) {
        openPlaylist(
            NeteasePlaylist(
                id = chart.id,
                name = chart.name,
                coverUrl = chart.coverUrl,
                trackCount = chart.trackCount,
                liked = false,
                creatorName = chart.updateFrequency
            )
        )
    }

    fun playNewSong(index: Int) {
        if (index !in newSongs.indices) return
        val queue = newSongs.map { NeteaseRepository.toQueueMediaItem(it) }
        scope.launch(Dispatchers.IO) {
            MediaController.prepare(queue[index], queue, queueTitle = "网易云新歌")
        }
    }

    SettingBackground {
        Title(
            title = "网易云音乐",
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
            item("netease_discovery_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (NeteaseAccountState.isLoggedIn) {
                                "已登录：${NeteaseAccountState.nickname ?: "网易云用户"}"
                            } else {
                                "登录网易云后同步歌单与喜欢"
                            },
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                        if (!NeteaseAccountState.isLoggedIn) {
                            Text(
                                text = "点击右侧登录",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
                            )
                        }
                    }
                    TextButton(
                        onClick = {
                            if (NeteaseAccountState.isLoggedIn) {
                                navController.toUI(UI.Settings.NeteaseLogin)
                            } else {
                                navController.toUI(UI.Settings.NeteaseLogin)
                            }
                        }
                    ) {
                        Text(if (NeteaseAccountState.isLoggedIn) "账号" else "登录")
                    }
                    TextButton(onClick = { reload++ }) { Text("刷新") }
                }
            }

            if (loading && playlists.isEmpty() && charts.isEmpty() && newSongs.isEmpty()) {
                item("netease_discovery_loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }

            if (error != null) {
                item("netease_discovery_error") {
                    Text(
                        text = error.orEmpty(),
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
                        fontSize = 13.sp
                    )
                }
            }

            if (playlists.isNotEmpty()) {
                item("netease_recommend_header") {
                    Text(
                        text = "推荐歌单",
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                item("netease_recommend_row") {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(playlists, key = { it.id }) { playlist ->
                            PlaylistCoverCard(playlist) { openPlaylist(playlist) }
                        }
                    }
                }
            }

            if (charts.isNotEmpty()) {
                item("netease_charts_header") {
                    Text(
                        text = "网易云榜单",
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                itemsIndexed(charts, key = { _, chart -> "chart:${chart.id}" }) { _, chart ->
                    ChartRow(chart) { openChart(chart) }
                }
            }

            if (newSongs.isNotEmpty()) {
                item("netease_newsongs_header") {
                    Text(
                        text = "新歌推荐",
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                item("netease_newsongs_play_all") {
                    PlayAllCard(count = newSongs.size) { playNewSong(0) }
                }
                itemsIndexed(
                    newSongs,
                    key = { index, song -> "newsong:${song.id}:$index" },
                    contentType = { _, _ -> "netease_discovery_song" }
                ) { index, song ->
                    NeteaseSongRow(song) { playNewSong(index) }
                }
            }
        }
    }
}

@Composable
private fun PlaylistCoverCard(playlist: NeteasePlaylist, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(140.dp)
            .clickable(onClick = onClick)
    ) {
        AsyncImage(
            model = playlist.coverUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(140.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = playlist.name,
            fontSize = 13.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = "${playlist.trackCount} 首",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
        )
    }
}

@Composable
private fun ChartRow(chart: NeteaseChart, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = chart.coverUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(58.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = chart.name,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = listOfNotNull(
                    chart.updateFrequency,
                    "${chart.trackCount} 首"
                ).joinToString(" · "),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
            )
            if (chart.topSongs.isNotEmpty()) {
                Text(
                    text = chart.topSongs.take(2).joinToString(" / "),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.45f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
