package yos.music.player.ui.pages.netease

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import yos.music.player.code.MediaController
import yos.music.player.data.repositories.NeteaseQuality
import yos.music.player.data.repositories.NeteaseRepository
import yos.music.player.data.repositories.NeteaseSong
import yos.music.player.ui.pages.settings.SettingBackground
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.TitleBarIcon

/** 底栏搜索 / 首页推入搜索：全部走网易云搜索接口。 */
@Composable
fun NeteaseSearchPage(
    navController: NavController,
    onOpenSettings: () -> Unit = {},
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var keyword by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<NeteaseSong>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var searched by remember { mutableStateOf(false) }
    var quality by remember { mutableStateOf(NeteaseRepository.currentQuality()) }

    fun search() {
        val query = keyword.trim()
        if (query.isEmpty() || loading) return
        loading = true
        error = null
        searched = true
        scope.launch {
            NeteaseRepository.searchSongs(query).fold(
                onSuccess = { songs ->
                    results = songs
                    error = if (songs.isEmpty()) "没有找到歌曲" else null
                },
                onFailure = { failure ->
                    results = emptyList()
                    error = failure.message ?: "搜索失败"
                }
            )
            loading = false
        }
    }

    fun play(index: Int) {
        if (index !in results.indices) return
        val queue = results.map { NeteaseRepository.toQueueMediaItem(it) }
        scope.launch(Dispatchers.IO) {
            MediaController.prepare(queue[index], queue, queueTitle = "网易云搜索")
        }
    }

    SettingBackground {
        Title(
            title = "搜索",
            onBack = onBack,
            rightBarIcon = {
                TitleBarIcon(
                    icon = Icons.Filled.MoreVert,
                    onBack = onOpenSettings,
                    actionKey = "settings",
                    visualKey = Icons.Filled.MoreVert.name
                )
            }
        ) {
            item("netease_search_bar") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = keyword,
                        onValueChange = { keyword = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text("搜索歌曲、歌手") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { search() })
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { search() }, enabled = keyword.isNotBlank() && !loading) {
                        Text("搜索")
                    }
                }
            }
            item("netease_search_quality") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp),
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
                                text = (if (quality == level) "✓ " else "") + NeteaseQuality.label(level),
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }
            if (loading) {
                item("netease_search_loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 40.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
                    }
                }
            }
            if (error != null) {
                item("netease_search_error") {
                    Text(
                        text = error.orEmpty(),
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 24.dp),
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
                    )
                }
            }
            if (!searched && !loading) {
                item("netease_search_hint") {
                    Text(
                        text = "搜索网易云音乐歌曲、歌手",
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 24.dp),
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f),
                        fontSize = 14.sp
                    )
                }
            }
            if (results.isNotEmpty()) {
                item("netease_search_result_header") {
                    Text(
                        text = "搜索结果 · ${results.size} 首",
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                item("netease_search_play_all") {
                    PlayAllCard(count = results.size) { play(0) }
                }
                itemsIndexed(
                    results,
                    key = { index, song -> "search:${song.id}:$index" },
                    contentType = { _, _ -> "netease_search_song" }
                ) { index, song ->
                    NeteaseSongRow(song) { play(index) }
                }
            }
        }
    }
}
