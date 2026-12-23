package yos.music.player.ui.pages.netease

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import yos.music.player.code.MediaController
import yos.music.player.data.objects.NeteaseAccountState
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
 * 网易云音乐页：登录态/扫码入口 + 搜索 + 队列播放。
 *
 * 播放沿用 Sonify 现有 Media3 管线：搜索结果是 YosMediaItem（netease://song/<id>），
 * 入队不请求播放地址，真正起播时再由数据源惰性解析并走中继/直连 + 字节缓存。
 */
@Composable
fun NeteaseHome(navController: NavController) {
    val scope = rememberCoroutineScope()
    var keyword by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<NeteaseSong>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var quality by remember { mutableStateOf(NeteaseRepository.currentQuality()) }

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

    fun playAt(index: Int) {
        if (index !in results.indices) return
        val queue = results.map { NeteaseRepository.toQueueMediaItem(it) }
        val target = queue[index]
        scope.launch(Dispatchers.IO) {
            MediaController.prepare(target, queue, queueTitle = "网易云音乐")
        }
    }

    SettingBackground {
        Title(
            title = "网易云音乐",
            onBack = { navController.popBackStackSafely() },
            titleHorizontalPadding = 34.5.dp
        ) {
            item("netease_account_header") {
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
                        TextButton(onClick = { navController.toUI(UI.Settings.NeteaseLogin) }) {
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
                            onValueChange = { keyword = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = { Text("搜索歌曲、歌手") },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { runSearch() })
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = { runSearch() },
                            enabled = keyword.isNotBlank() && !loading
                        ) {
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
                            TextButton(
                                onClick = {
                                    quality = level
                                    NeteaseRepository.setQuality(level)
                                }
                            ) {
                                Text(
                                    text = (if (quality == level) "✓ " else "") +
                                        NeteaseQuality.label(level),
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
            }

            when {
                loading -> item("netease_loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 36.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
                    }
                }

                error != null -> item("netease_error") {
                    Text(
                        text = error.orEmpty(),
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 24.dp),
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
                    )
                }

                results.isNotEmpty() -> {
                    item("netease_play_all") {
                        RoundColumn(modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { playAt(0) }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "播放全部",
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "${results.size} 首",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
                                )
                            }
                        }
                    }
                    itemsIndexed(
                        items = results,
                        key = { _, song -> song.id }
                    ) { index, song ->
                        NeteaseSongRow(song = song, onClick = { playAt(index) })
                    }
                }
            }
        }
    }
}

@Composable
private fun NeteaseSongRow(song: NeteaseSong, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = song.artworkUrl,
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
                text = song.name,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "${song.artists} · ${song.album}",
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = formatDuration(song.durationMs),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
        )
    }
}

private fun formatDuration(ms: Long): String {
    if (ms <= 0L) return "--:--"
    val totalSeconds = ms / 1000L
    return "%d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}
