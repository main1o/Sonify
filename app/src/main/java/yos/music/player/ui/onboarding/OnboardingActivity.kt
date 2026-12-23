package yos.music.player.ui.onboarding

import android.app.Activity
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import yos.music.player.R
import yos.music.player.ui.pages.settings.account.NeteaseLoginContent
import yos.music.player.ui.theme.YosMusicTheme
import yos.music.player.ui.widgets.basic.ProvideRawWindowInsets
import yos.music.player.ui.widgets.basic.SonifyDialogHost

/**
 * 旧引导 Activity 保留给历史任务恢复路径使用，但内容已替换为网易云登录。
 * 正常启动由 MainActivity → NeteaseLoginActivity 接管。
 */
class OnboardingActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_CLOSE,
                R.anim.onboarding_fade_in,
                R.anim.onboarding_fade_out
            )
        }
        setContent {
            YosMusicTheme {
                ProvideRawWindowInsets {
                    SonifyDialogHost {
                        NeteaseLoginContent(
                            onBack = { finishWithFade() },
                            onDone = { finishWithFade() }
                        )
                    }
                }
            }
        }
    }

    private fun finishWithFade() {
        finish()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.onboarding_fade_in, R.anim.onboarding_fade_out)
        }
    }

    companion object {
        const val EXTRA_FORCE_LOGIN = "force_login"
    }
}
