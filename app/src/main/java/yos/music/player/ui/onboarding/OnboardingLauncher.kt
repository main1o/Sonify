package yos.music.player.ui.onboarding

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import yos.music.player.NeteaseLoginActivity
import yos.music.player.R

/**
 * 旧的引导入口保留给“关于”页使用，但实际进入网易云账号页。
 * 启动路径由 MainActivity 直接跳转 NeteaseLoginActivity，不再展示酷狗引导。
 */
object OnboardingLauncher {

    fun open(context: Context, forceLogin: Boolean = true, fadeEnter: Boolean = false) {
        val intent = Intent(context, NeteaseLoginActivity::class.java).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (fadeEnter && context is Activity) {
            val options = ActivityOptions.makeCustomAnimation(
                context,
                R.anim.onboarding_fade_in,
                0
            ).toBundle()
            context.startActivity(intent, options)
        } else {
            context.startActivity(intent)
        }
    }
}
