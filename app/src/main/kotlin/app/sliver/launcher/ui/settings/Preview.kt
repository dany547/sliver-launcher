package app.sliver.launcher.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import app.sliver.core.apps.Surface
import app.sliver.core.apps.iconText
import app.sliver.core.apps.visibleApps
import app.sliver.core.config.DrawerLayout
import app.sliver.core.config.LauncherConfig
import app.sliver.core.model.AppEntry
import app.sliver.core.model.AppKey
import app.sliver.launcher.R
import app.sliver.launcher.ui.drawer.LetterIcon
import app.sliver.launcher.ui.home.alignment
import app.sliver.launcher.ui.home.rememberClock
import app.sliver.launcher.ui.theme.isDark
import app.sliver.launcher.ui.theme.textStyle
import androidx.compose.ui.res.stringArrayResource

/**
 * The first few visible apps, or the sample names when none are installed yet.
 * Memoized on everything [visibleApps] for the drawer depends on, so style and
 * typography drags (which never change visibility or order) do not re-sort every frame.
 */
@Composable
internal fun rememberPreviewApps(apps: List<AppEntry>?, config: LauncherConfig): List<AppEntry> {
    val samples = stringArrayResource(R.array.preview_apps)
    return remember(apps, config.hidden.apps, config.overrides, config.drawer.sort, samples) {
        visibleApps(apps.orEmpty(), config, Surface.DRAWER).take(4).ifEmpty {
            samples.mapIndexed { index, name -> AppEntry(AppKey("preview.$index", "preview", 0), name, 0) }
        }
    }
}

/** A small picture of the current clock and drawer style. */
@Composable
fun StylePreview(apps: List<AppEntry>?, config: LauncherConfig, showClock: Boolean = true) {
    val shown = rememberPreviewApps(apps, config)
    val ink = MaterialTheme.colorScheme.onSurface
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp).testTag("preview")
            .padding(horizontal = 4.dp).clearAndSetSemantics {},
    ) {
        if (showClock && config.clock.visible) {
            val clock = rememberClock(config.clock)
            // The home part mirrors home: light theme gets dark text on a white veil, dark theme white on black.
            val darkTheme = config.style.isDark()
            val homeInk = if (darkTheme) Color.White else Color(0xFF111111)
            val homeVeil = if (darkTheme) Color.Black else Color.White
            val dim = config.style.wallpaperDim.coerceIn(0f, 1f)
            Column(
                Modifier.fillMaxWidth()
                    .background(homeVeil.copy(alpha = dim), RoundedCornerShape(8.dp))
                    .padding(12.dp),
                horizontalAlignment = config.clock.align.alignment(),
            ) {
                // Half size keeps the preview small while showing weight, font and spacing.
                val spec = config.clock.text.copy(sizeSp = config.clock.text.sizeSp / 2)
                Text(clock.time, style = spec.textStyle(homeInk), maxLines = 1)
                if (config.clock.showDate) {
                    Text(clock.date, style = MaterialTheme.typography.bodySmall.copy(color = homeInk))
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        if (config.drawer.layout == DrawerLayout.LIST) {
            shown.take(3).forEach {
                Text(it.label, Modifier.padding(vertical = 6.dp), style = config.style.list.textStyle(ink))
            }
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val cell = (maxWidth - 24.dp) / 4
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    shown.forEach { app ->
                        Column(Modifier.width(cell), horizontalAlignment = Alignment.CenterHorizontally) {
                            val glyph = config.overrides.firstOrNull { it.key == app.key }?.glyph
                            LetterIcon(
                                iconText(app.label, config.style.icon.letterCount, glyph),
                                config.style.icon,
                                min(config.style.icon.sizeDp.dp, cell),
                            )
                            if (config.drawer.showLabels) {
                                Text(
                                    app.label,
                                    Modifier.padding(top = 6.dp),
                                    style = config.style.label.textStyle(ink),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
