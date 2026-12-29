package yos.music.player.data.objects

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 网易云账号的全局可观察状态。
 *
 * 持久层由 [yos.music.player.data.repositories.NeteaseRepository] 写入 MMKV
 * （netease_auth），这里只保存 UI 需要读取的镜像，避免设置页、登录页和
 * 音乐页各自维护一份登录态。
 */
object NeteaseAccountState {

    var isLoggedIn by mutableStateOf(false)
        private set

    var userId by mutableStateOf<String?>(null)
        private set

    var nickname by mutableStateOf<String?>(null)
        private set

    var avatarUrl by mutableStateOf<String?>(null)
        private set

    var isVip by mutableStateOf(false)
        private set

    /** 账户展示名：VIP 账号在昵称后追加 VIP 标识。 */
    val displayName: String
        get() = (nickname ?: "网易云用户") + if (isVip) " VIP" else ""

    fun apply(
        loggedIn: Boolean,
        userId: String?,
        nickname: String?,
        avatarUrl: String?,
        isVip: Boolean = false
    ) {
        this.isLoggedIn = loggedIn
        this.userId = userId?.takeIf { it.isNotBlank() }
        this.nickname = nickname?.takeIf { it.isNotBlank() }
        this.avatarUrl = avatarUrl?.takeIf { it.isNotBlank() }
        this.isVip = isVip
    }

    fun clear() {
        isLoggedIn = false
        userId = null
        nickname = null
        avatarUrl = null
        isVip = false
    }
}
