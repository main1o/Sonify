package yos.music.player.ui.pages.settings.account

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.data.objects.NeteaseAccountState
import yos.music.player.data.repositories.NeteaseQrStatus
import yos.music.player.data.repositories.NeteaseRepository
import yos.music.player.ui.UI
import yos.music.player.ui.navigation.popBackStackSafely
import yos.music.player.ui.pages.settings.DefaultItem
import yos.music.player.ui.pages.settings.Divider
import yos.music.player.ui.pages.settings.GroupSpacer
import yos.music.player.ui.pages.settings.LabelItem
import yos.music.player.ui.pages.settings.ListHeader
import yos.music.player.ui.pages.settings.SettingBackground
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.RoundColumn
import yos.music.player.ui.widgets.basic.Title

private enum class NeteaseQrUiState { LOADING, WAITING, SCANNED, EXPIRED, FAILED }

/**
 * 网易云账号页：与 SPlayer 的二维码登录链一致（unikey → 轮询 800/801/802/803），
 * 登录成功后 Cookie 由 [NeteaseRepository] 落盘并驱动全局账号状态。
 */
@Composable
fun NeteaseLogin(navController: NavController) {
    NeteaseLoginContent(
        onBack = { navController.popBackStackSafely() },
        onOpenHome = { navController.toUI(UI.Settings.NeteaseHome) }
    )
}

/**
 * 可复用的网易云登录/账号页。
 *
 * [onBack] 为空时不显示返回箭头（启动登录页使用）；[onDone] 只在
 * “未登录 → 已登录”的跃迁时触发，避免已登录用户从关于页打开账号页时被立刻关闭。
 */
@Composable
fun NeteaseLoginContent(
    onBack: (() -> Unit)?,
    onOpenHome: (() -> Unit)? = null,
    onDone: (() -> Unit)? = null
) {
    val scope = rememberCoroutineScope()
    var hadLogin by remember { mutableStateOf(NeteaseAccountState.isLoggedIn) }
    LaunchedEffect(NeteaseAccountState.isLoggedIn) {
        val now = NeteaseAccountState.isLoggedIn
        if (now && !hadLogin) onDone?.invoke()
        hadLogin = now
    }
    SettingBackground {
        Title(
            title = "网易云音乐",
            onBack = onBack,
            titleHorizontalPadding = 34.5.dp
        ) {
            item("netease_login") {
                Column(Modifier.fillMaxWidth()) {
                    if (NeteaseAccountState.isLoggedIn) {
                        ListHeader(content = "网易云账号")
                        RoundColumn {
                            DefaultItem(
                                title = NeteaseAccountState.nickname ?: "网易云用户",
                                desc = NeteaseAccountState.userId?.let { "UID $it" } ?: "已登录",
                                onClick = onOpenHome
                            )
                        }
                        if (onOpenHome != null) {
                            GroupSpacer()
                            RoundColumn {
                                LabelItem(
                                    title = "进入网易云音乐",
                                    desc = "搜索歌曲并使用现有播放器播放",
                                    onClick = onOpenHome
                                )
                            }
                        }
                        GroupSpacer()
                        RoundColumn {
                            LabelItem(
                                title = "退出登录",
                                onClick = {
                                    scope.launch { NeteaseRepository.logout() }
                                }
                            )
                        }
                    } else {
                        ListHeader(content = "扫码登录网易云音乐")
                        NeteaseQrLoginSection()
                    }
                }
            }
        }
    }
}

@Composable
private fun NeteaseQrLoginSection() {
    var attempt by remember { mutableIntStateOf(0) }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var uiState by remember { mutableStateOf(NeteaseQrUiState.LOADING) }
    var detail by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(attempt) {
        qrBitmap = null
        detail = null
        uiState = NeteaseQrUiState.LOADING

        val keyResult = NeteaseRepository.createQrKey()
        val key = keyResult.getOrNull()
        if (key == null) {
            uiState = NeteaseQrUiState.FAILED
            detail = keyResult.exceptionOrNull()?.message ?: "获取二维码失败"
            return@LaunchedEffect
        }

        val bitmap = withContext(Dispatchers.Default) {
            generateNeteaseQrBitmap(NeteaseRepository.qrContent(key))
        }
        if (bitmap == null) {
            uiState = NeteaseQrUiState.FAILED
            detail = "二维码生成失败"
            return@LaunchedEffect
        }
        qrBitmap = bitmap
        uiState = NeteaseQrUiState.WAITING

        var attempts = 0
        while (attempts < 120 && !NeteaseAccountState.isLoggedIn) {
            delay(1500)
            attempts++
            val check = NeteaseRepository.checkQr(key)
            when (check.status) {
                NeteaseQrStatus.WAITING -> {
                    uiState = NeteaseQrUiState.WAITING
                }

                NeteaseQrStatus.SCANNED -> {
                    uiState = NeteaseQrUiState.SCANNED
                    detail = check.nickname?.let { "已扫码：$it，请在手机上确认登录" }
                        ?: "已扫码，请在手机上确认登录"
                }

                NeteaseQrStatus.SUCCESS -> {
                    detail = "登录成功"
                    break
                }

                NeteaseQrStatus.EXPIRED -> {
                    uiState = NeteaseQrUiState.EXPIRED
                    detail = check.message ?: "二维码已过期，请重新生成"
                    break
                }

                NeteaseQrStatus.ERROR -> {
                    uiState = NeteaseQrUiState.FAILED
                    detail = check.message ?: "二维码检查失败"
                    break
                }
            }
        }
        if (!NeteaseAccountState.isLoggedIn && uiState == NeteaseQrUiState.WAITING) {
            uiState = NeteaseQrUiState.FAILED
            detail = "二维码已超时，请重新生成"
        }
    }

    val statusText = detail ?: when (uiState) {
        NeteaseQrUiState.LOADING -> "正在生成二维码…"
        NeteaseQrUiState.WAITING -> "请打开网易云音乐 App 扫码登录"
        NeteaseQrUiState.SCANNED -> "已扫码，请在手机上确认登录"
        NeteaseQrUiState.EXPIRED -> "二维码已过期，请重新生成"
        NeteaseQrUiState.FAILED -> "二维码加载失败，请重试"
    }

    RoundColumn {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            when {
                qrBitmap != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(
                        bitmap = qrBitmap!!.asImageBitmap(),
                        contentDescription = "网易云登录二维码",
                        modifier = Modifier
                            .size(220.dp)
                            .background(Color.White)
                            .padding(10.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = statusText,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
                    )
                }

                uiState == NeteaseQrUiState.LOADING -> CircularProgressIndicator(
                    modifier = Modifier.size(36.dp),
                    strokeWidth = 3.dp
                )

                else -> Text(
                    text = statusText,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(vertical = 40.dp),
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
                )
            }
        }
    }

    GroupSpacer()
    RoundColumn {
        LabelItem(
            title = if (uiState == NeteaseQrUiState.EXPIRED || uiState == NeteaseQrUiState.FAILED) {
                "重新生成二维码"
            } else {
                "刷新二维码"
            },
            enabled = uiState != NeteaseQrUiState.LOADING,
            onClick = { attempt++ }
        )
    }
}
