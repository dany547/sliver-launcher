package app.sliver.launcher.ui.drawer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sliver.core.config.IconFill
import app.sliver.core.config.IconSpec
import app.sliver.launcher.ui.theme.textStyle

@Composable
fun LetterIcon(text: String, spec: IconSpec, size: Dp = spec.sizeDp.dp) {
    val ink = MaterialTheme.colorScheme.onSurface
    val shape = RoundedCornerShape(percent = spec.cornerPercent)
    val fill = when (spec.fill) {
        IconFill.TRANSPARENT -> Color.Transparent
        IconFill.TINTED -> ink.copy(alpha = 0.12f)
        IconFill.SOLID -> ink
    }
    var modifier = Modifier.size(size).clip(shape).background(fill)
    if (spec.borderDp > 0f) modifier = modifier.border(spec.borderDp.dp, ink.copy(alpha = spec.borderAlpha), shape)
    Box(modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        val color = if (spec.fill == IconFill.SOLID) MaterialTheme.colorScheme.surface else ink
        BasicText(
            text,
            Modifier.padding(size / 10),
            style = spec.letter.textStyle(color),
            maxLines = 1,
            softWrap = false,
            // Large system fonts shrink the letter instead of clipping it.
            autoSize = TextAutoSize.StepBased(minFontSize = 6.sp, maxFontSize = spec.letter.sizeSp.sp, stepSize = 1.sp),
        )
    }
}
