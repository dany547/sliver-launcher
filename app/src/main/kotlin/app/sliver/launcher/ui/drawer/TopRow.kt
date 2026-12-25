package app.sliver.launcher.ui.drawer

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sliver.core.apps.iconText
import app.sliver.core.apps.topRowApps
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.TopRowMode
import app.sliver.core.model.AppEntry
import app.sliver.core.model.AppKey
import app.sliver.launcher.R
import app.sliver.launcher.SliverApp
import app.sliver.launcher.ui.common.AppActions
import app.sliver.launcher.ui.common.Dot
import app.sliver.launcher.ui.common.PressGuard
import app.sliver.launcher.ui.common.appPress
import app.sliver.launcher.ui.common.glyphMap
import app.sliver.launcher.ui.common.hasDot
import app.sliver.launcher.ui.theme.textStyle

@Composable
fun TopRow(
    apps: List<AppEntry>?,
    config: LauncherConfig,
    dots: Set<Pair<String, Long>>,
    guard: PressGuard,
    actions: AppActions,
    onMenu: (AppEntry) -> Unit,
) {
    if (apps == null || config.topRow.mode == TopRowMode.OFF) return
    val history = (LocalContext.current.applicationContext as SliverApp).launchHistory
    val recent by if (config.topRow.mode == TopRowMode.RECENT) {
        history.recent.collectAsStateWithLifecycle()
    } else {
        remember { mutableStateOf(emptyList<AppKey>()) }
    }
    val row = remember(apps, config, recent) {
        topRowApps(apps, config, recent, System.currentTimeMillis())
    }
    if (row.isEmpty()) return
    val ink = MaterialTheme.colorScheme.onSurface
    val glyphs = remember(config) { config.glyphMap() }
    val hasNotifications = stringResource(R.string.has_notifications)
    val appOptions = stringResource(R.string.app_options)
    val fontScale = LocalDensity.current.fontScale
    val cellWidth = (72f * fontScale).coerceAtLeast(48f).dp
    val iconSize = min(config.style.icon.sizeDp.dp, 36.dp)
    val startPadding = (28f - (cellWidth.value - iconSize.value) / 2f).coerceAtLeast(0f).dp
    val labelStyle = config.style.label.textStyle(ink)
    Row(
        Modifier.fillMaxWidth().testTag("topRow")
            .padding(start = startPadding, end = 16.dp, bottom = 12.dp)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        row.forEach { entry ->
            val hasDot = config.hasDot(entry.key, dots)
            val glyph = glyphs[entry.key]
            Box(
                Modifier.width(cellWidth).heightIn(min = 48.dp)
                    .appPress(guard, appOptions, { actions.launch(entry.key) }) { onMenu(entry) },
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.size(iconSize).testTag("topRowIcon"),
                        contentAlignment = Alignment.Center,
                    ) {
                        LetterIcon(iconText(entry.label, config.style.icon.letterCount, glyph), config.style.icon, iconSize)
                        if (hasDot) {
                            Dot(
                                color = ink,
                                modifier = Modifier.align(Alignment.TopEnd),
                                description = hasNotifications,
                            )
                        }
                    }
                    Text(
                        entry.label,
                        Modifier.fillMaxWidth().padding(top = 4.dp).testTag("topRowLabel"),
                        style = labelStyle,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
