package app.sliver.launcher.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.sliver.core.config.FontChoice
import app.sliver.core.config.StyleSpec
import app.sliver.core.config.TextSpec
import app.sliver.core.config.ThemeMode
import app.sliver.launcher.R

/**
 * The whole variable range in steps of 50. Compose adds the system bold-text adjustment to the
 * requested weight and then picks the closest of these, so bold text thickens without extra work.
 */
val Inter = FontFamily(
    (100..900 step 50).map {
        Font(R.font.inter, weight = FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
    },
)

fun FontChoice.family(): FontFamily = when (this) {
    FontChoice.INTER -> Inter
    FontChoice.SYSTEM -> FontFamily.Default
    FontChoice.MONOSPACE -> FontFamily.Monospace
    FontChoice.SERIF -> FontFamily.Serif
}

fun TextSpec.textStyle(color: Color = Color.Unspecified): TextStyle = TextStyle(
    color = color,
    fontFamily = font.family(),
    fontSize = sizeSp.sp,
    // Inter is exact to the nearest 50; the system faces snap to what they ship.
    fontWeight = FontWeight(weight.coerceIn(100, 900)),
    letterSpacing = letterSpacingEm.em,
)

@Composable
fun StyleSpec.isDark(): Boolean = when (theme) {
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
}

private val Dark = darkColorScheme(
    primary = Color(0xFFEDEDED), onPrimary = Color(0xFF111111),
    primaryContainer = Color(0xFF333333), onPrimaryContainer = Color(0xFFF2F2F2),
    secondary = Color(0xFFC6C6C6), onSecondary = Color(0xFF111111),
    secondaryContainer = Color(0xFF2C2C2C), onSecondaryContainer = Color(0xFFEDEDED),
    background = Color(0xFF0E0E0E), onBackground = Color(0xFFEDEDED),
    surface = Color(0xFF0E0E0E), onSurface = Color(0xFFEDEDED),
    surfaceVariant = Color(0xFF232323), onSurfaceVariant = Color(0xFFA6A6A6),
    surfaceContainerLowest = Color(0xFF0A0A0A), surfaceContainerLow = Color(0xFF141414),
    surfaceContainer = Color(0xFF191919), surfaceContainerHigh = Color(0xFF1F1F1F),
    surfaceContainerHighest = Color(0xFF282828),
    outline = Color(0xFF777777), outlineVariant = Color(0xFF333333),
)

private val Light = lightColorScheme(
    primary = Color(0xFF151515), onPrimary = Color(0xFFFAFAFA),
    primaryContainer = Color(0xFFE2E2E2), onPrimaryContainer = Color(0xFF111111),
    secondary = Color(0xFF444444), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE6E6E6), onSecondaryContainer = Color(0xFF151515),
    background = Color(0xFFFAFAFA), onBackground = Color(0xFF151515),
    surface = Color(0xFFFAFAFA), onSurface = Color(0xFF151515),
    surfaceVariant = Color(0xFFE8E8E8), onSurfaceVariant = Color(0xFF5C5C5C),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF4F4F4),
    surfaceContainer = Color(0xFFEFEFEF), surfaceContainerHigh = Color(0xFFEAEAEA),
    surfaceContainerHighest = Color(0xFFE4E4E4),
    outline = Color(0xFF777777), outlineVariant = Color(0xFFD4D4D4),
)

private val SliverTypography = Typography().run {
    fun TextStyle.inter() = copy(fontFamily = Inter)
    Typography(
        displayLarge.inter(), displayMedium.inter(), displaySmall.inter(),
        headlineLarge.inter(), headlineMedium.inter(), headlineSmall.inter(),
        titleLarge.inter(), titleMedium.inter(), titleSmall.inter(),
        bodyLarge.inter(), bodyMedium.inter(), bodySmall.inter(),
        labelLarge.inter(), labelMedium.inter(), labelSmall.inter(),
    )
}

@Composable
fun SliverTheme(style: StyleSpec, content: @Composable () -> Unit) {
    val dark = style.isDark()
    val scheme: ColorScheme = if (style.dynamicColor && Build.VERSION.SDK_INT >= 31) {
        val context = LocalContext.current
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else if (dark) Dark else Light
    MaterialTheme(colorScheme = scheme, typography = SliverTypography, content = content)
}
