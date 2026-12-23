package yos.music.player.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import yos.music.player.ui.theme.YosRoundedCornerShape

/** 旧引导页控件卡（测试引用），引导流程已替换为网易云登录。 */
@Composable
internal fun ControlCard(
    colors: OnboardingColors,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = YosRoundedCornerShape(Ob.ControlCorner)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.card.copy(alpha = 0.72f))
            .border(Ob.CardStrokeWidth, colors.cardStroke, shape)
            .padding(horizontal = Ob.S16, vertical = Ob.S12),
        content = content,
    )
}
