package yos.music.player.code.systemui

import android.app.Activity
import android.view.Display

/**
 * 全局高刷：在 Activity 窗口上锁定当前分辨率下的最高刷新率。
 *
 * 只选与当前物理分辨率相同的模式，避免为了高刷触发分辨率切换；
 * 若设备没有同分辨率高刷模式，再退回到全设备最高刷新率模式。
 */
internal object GlobalHighRefresh {
    @Volatile
    var targetHz: Float = 0f
        private set

    fun apply(activity: Activity) {
        val window = activity.window ?: return
        val display = activity.display ?: return
        val modes = display.supportedModes
        if (modes.isEmpty()) return

        val current = display.mode
        val sameResolution = modes.filter {
            it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
        }
        val candidates = sameResolution.ifEmpty { modes.toList() }
        val best = candidates.maxByOrNull { it.refreshRate } ?: return
        targetHz = best.refreshRate

        val lp = window.attributes
        if (lp.preferredDisplayModeId != best.modeId ||
            lp.preferredRefreshRate != best.refreshRate
        ) {
            lp.preferredDisplayModeId = best.modeId
            lp.preferredRefreshRate = best.refreshRate
            window.attributes = lp
        }
    }
}
