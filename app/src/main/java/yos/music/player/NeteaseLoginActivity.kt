package yos.music.player

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import yos.music.player.data.objects.NeteaseAccountState
import yos.music.player.ui.onboarding.OnboardingPrefs
import yos.music.player.ui.pages.settings.account.NeteaseLoginContent
import yos.music.player.ui.theme.YosMusicTheme
import yos.music.player.ui.widgets.basic.ProvideRawWindowInsets
import yos.music.player.ui.widgets.basic.SonifyDialogHost

/**
 * 启动登录页。MainActivity 在未登录时转入这里，登录成功后再进入主界面。
 * 从“关于 → 网易云账号”进入时允许返回上一次页面。
 */
class NeteaseLoginActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        yos.music.player.code.systemui.GlobalHighRefresh.apply(this)
        val fromStartup = intent.getBooleanExtra(EXTRA_FROM_STARTUP, false)
        if (fromStartup && NeteaseAccountState.isLoggedIn) {
            openMain()
            return
        }
        enableEdgeToEdge()
        setContent {
            YosMusicTheme {
                ProvideRawWindowInsets {
                    SonifyDialogHost {
                        NeteaseLoginContent(
                            onBack = if (fromStartup) null else ({ finish() }),
                            onDone = {
                                if (fromStartup) openMain() else finish()
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        yos.music.player.code.systemui.GlobalHighRefresh.apply(this)
    }

    private fun openMain() {
        OnboardingPrefs.completed = true
        startActivity(
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            )
        )
        finish()
    }

    companion object {
        const val EXTRA_FROM_STARTUP = "netease_from_startup"
    }
}
