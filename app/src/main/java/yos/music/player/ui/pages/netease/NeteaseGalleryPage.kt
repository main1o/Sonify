package yos.music.player.ui.pages.netease

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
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
import yos.music.player.data.repositories.NeteaseRepository
import yos.music.player.data.repositories.NeteaseSong
import yos.music.player.ui.pages.settings.SettingBackground
import yos.music.player.ui.widgets.basic.Title

/** 网易云画廊：展示网易云私人 FM，支持切换与整队列播放。 */
@Composable
fun NeteaseGalleryPage(navController: NavController) {
    val scope = rememberCoroutineScope()
    var songs by remember { mutableStateOf<List<NeteaseSong>>(emptyList()) }
    var index by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(reload) {
        loading = true
        error = null
        NeteaseRepository.fetchPersonalFm().fold(
            onSuccess = { list ->
                songs = list
                index = 0
                if (list.isEmpty()) error = "暂时没有网易云 FM 歌曲"
            },
            onFailure = { failure ->
                songs = emptyList()
                error = failure.message ?: "网易云 FM 加载失败"
            }
        )
        loading = false
    }

    fun play(current: Int) {
        if (current !in songs.indices) return
        val queue = songs.map { NeteaseRepository.toQueueMediaItem(it) }
        scope.launch(Dispatchers.IO) {
            MediaController.prepare(queue[current], queue, queueTitle = "网易云 FM")
        }
    }

    SettingBackground {
        Title(
            title = "网易云画廊",
            onBack = null
        ) {
            when {
                loading -> item("netease_gallery_loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 80.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }

                error != null && songs.isEmpty() -> item("netease_gallery_error") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 40.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = error.orEmpty(),
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f)
                        )
                        Spacer(Modifier.height(12.dp))
                        TextButton(onClick = { reload++ }) { Text("重试") }
                    }
                }

                songs.isNotEmpty() -> {
                    val current = songs.getOrNull(index) ?: songs.first()
                    item("netease_gallery_cover") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            AsyncImage(
                                model = current.artworkUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable { play(index) }
                            )
                            Spacer(Modifier.height(18.dp))
                            Text(
                                text = current.name,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "${current.artists} · ${current.album}",
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
                            )
                            Spacer(Modifier.height(14.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(
                                    onClick = {
                                        if (songs.isNotEmpty()) {
                                            index = (index - 1 + songs.size) % songs.size
                                        }
                                    }
                                ) { Text("上一首") }
                                Button(onClick = { play(index) }) { Text("播放") }
                                TextButton(
                                    onClick = {
                                        if (songs.isNotEmpty()) index = (index + 1) % songs.size
                                    }
                                ) { Text("下一首") }
                            }
                        }
                    }
                    item("netease_gallery_thumbs_title") {
                        Text(
                            text = "FM 歌单",
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    item("netease_gallery_thumbs") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            itemsIndexed(songs, key = { i, song -> "fm:${song.id}:$i" }) { i, song ->
                                AsyncImage(
                                    model = song.artworkUrl,
                                    contentDescription = song.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(92.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .clickable { index = i }
                                )
                            }
                        }
                    }
                    item("netease_gallery_play_all") {
                        PlayAllCard(count = songs.size) { play(0) }
                    }
                    itemsIndexed(
                        songs,
                        key = { i, song -> "gallery:${song.id}:$i" },
                        contentType = { _, _ -> "netease_gallery_song" }
                    ) { i, song ->
                        NeteaseSongRow(song) { play(i) }
                    }
                }
            }
        }
    }
}
