package app.sliver.launcher.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sliver.core.apps.Surface
import app.sliver.core.apps.visibleApps
import app.sliver.core.config.HorizontalAlign
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.TextSpec
import app.sliver.core.gesture.Action
import app.sliver.core.gesture.Gesture
import app.sliver.core.gesture.Zone
import app.sliver.core.model.AppEntry
import app.sliver.launcher.R
import app.sliver.launcher.system.NotificationDots
import app.sliver.launcher.system.launcherGestures
import app.sliver.launcher.ui.common.AppActions
import app.sliver.launcher.ui.common.AppMenu
import app.sliver.launcher.ui.common.BoundsRef
import app.sliver.launcher.ui.common.Dot
import app.sliver.launcher.ui.common.PressGuard
import app.sliver.launcher.ui.common.appPress
import app.sliver.launcher.ui.common.actionLabel
import app.sliver.launcher.ui.common.hasDot
import app.sliver.launcher.ui.theme.textStyle

fun HorizontalAlign.alignment(): Alignment.Horizontal = when (this) {
    HorizontalAlign.START -> Alignment.Start
    HorizontalAlign.CENTER -> Alignment.CenterHorizontally
    HorizontalAlign.END -> Alignment.End
}

internal fun HorizontalAlign.textAlign(): TextAlign = when (this) {
    HorizontalAlign.START -> TextAlign.Start
    HorizontalAlign.CENTER -> TextAlign.Center
    HorizontalAlign.END -> TextAlign.End
}

internal data class HomeInk(val ink: Color, val halo: Color, val shadow: Shadow)

@Composable
internal fun rememberHomeInk(darkText: Boolean): HomeInk {
    val density = LocalDensity.current
    return remember(darkText, density) {
        val ink = if (darkText) Color(0xFF111111) else Color.White
        val halo = if (darkText) Color.White else Color.Black
        // A soft halo keeps text readable on busy wallpaper even with no dimming.
        val shadow = with(density) {
            Shadow(halo.copy(alpha = 0.7f), Offset(0f, 0.5.dp.toPx()), blurRadius = 5.dp.toPx())
        }
        HomeInk(ink, halo, shadow)
    }
}

private val AllGestures = Gesture.entries.toSet()

@Composable
private fun ClockHeader(
    config: LauncherConfig,
    homeInk: HomeInk,
    textAlign: TextAlign,
    clockBounds: BoundsRef,
    dateBounds: BoundsRef,
) {
    val clock = rememberClock(config.clock)
    fun style(spec: TextSpec) = spec.textStyle(homeInk.ink).copy(shadow = homeInk.shadow)
    BasicText(
        clock.time,
        Modifier.onGloballyPositioned { clockBounds.rect = it.boundsInRoot() },
        style = style(config.clock.text),
        maxLines = 1,
        softWrap = false,
        autoSize = TextAutoSize.StepBased(
            minFontSize = 20.sp, maxFontSize = config.clock.text.sizeSp.sp, stepSize = 1.sp,
        ),
    )
    if (config.clock.showDate) {
        BasicText(
            clock.date,
            Modifier.onGloballyPositioned { dateBounds.rect = it.boundsInRoot() }.padding(vertical = 4.dp),
            style = style(TextSpec(config.clock.text.font, 17f, 300)).copy(textAlign = textAlign),
        )
    }
}

/** [darkText] is for bright wallpaper in the light theme; the veil always takes the opposite tone. */
@Composable
fun HomeScreen(
    apps: List<AppEntry>?,
    config: LauncherConfig,
    darkText: Boolean,
    actions: AppActions,
    onAction: (Action) -> Unit,
    onOpenForecast: () -> Unit,
    onOpenUpdates: () -> Unit = {},
) {
    val homeInk = rememberHomeInk(darkText)
    val ink = homeInk.ink
    val halo = homeInk.halo
    fun style(spec: TextSpec) = spec.textStyle(ink).copy(shadow = homeInk.shadow)

    val favorites = remember(apps, config) { visibleApps(apps.orEmpty(), config, Surface.HOME) }
    val dots by if (config.notificationDots) {
        NotificationDots.apps.collectAsStateWithLifecycle()
    } else {
        remember { mutableStateOf(emptySet<Pair<String, Long>>()) }
    }
    val hasNotifications = stringResource(R.string.has_notifications)
    val guard = remember { PressGuard() }
    var menu by remember { mutableStateOf<AppEntry?>(null) }
    val clockBounds = remember { BoundsRef() }
    val dateBounds = remember { BoundsRef() }
    val clockShown = config.clock.visible
    val dateShown = clockShown && config.clock.showDate
    val bindings = remember(config) { effectiveBindings(config) }
    val actionsList = remember(config) { homeActions(config) }
    val reachable = remember(config) { settingsReachable(config) }

    val accessibilityActions = actionsList.map { action ->
        CustomAccessibilityAction(actionLabel(action, apps, config)) { onAction(action); true }
    }
    val homeLabel = stringResource(R.string.home_screen)
    val align = config.clock.align.alignment()
    val textAlign = config.clock.align.textAlign()

    Box(
        Modifier.fillMaxSize().testTag("home")
            .background(halo.copy(alpha = config.style.wallpaperDim))
            .semantics(mergeDescendants = true) {
                customActions = accessibilityActions
                if (!clockShown) contentDescription = homeLabel
            }
            .launcherGestures(bindings, AllGestures, zoneAt = { position ->
                when {
                    dateShown && dateBounds.rect.contains(position) -> Zone.DATE
                    clockShown && clockBounds.rect.contains(position) -> Zone.CLOCK
                    else -> Zone.HOME
                }
            }) { if (!guard.held) onAction(it) }
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 32.dp),
    ) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = align) {
            Spacer(Modifier.height(56.dp))
            if (clockShown) {
                ClockHeader(config, homeInk, textAlign, clockBounds, dateBounds)
            }
            WeatherLine(config, darkText, guard, onOpenForecast)
            UpdateLine(config, darkText, guard, onOpenUpdates)
            StatsLine(config, darkText)
            Spacer(Modifier.weight(1f))
            val scroll = rememberScrollState()
            Column(
                // Scrolling takes vertical swipes, so it is on only when the list does not fit.
                Modifier.weight(3f, fill = false).verticalScroll(scroll, enabled = scroll.maxValue > 0),
                horizontalAlignment = align,
            ) {
                val longLabel = stringResource(R.string.app_options)
                favorites.forEach { app ->
                    val dot = config.hasDot(app.key, dots)
                    Box(
                        Modifier.heightIn(min = 52.dp).widthIn(min = 48.dp)
                            .appPress(guard, longLabel, { actions.launch(app.key) }) { menu = app }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            BasicText(app.label, style = style(config.style.list).copy(textAlign = textAlign))
                            if (dot) Dot(color = ink, description = hasNotifications)
                        }
                    }
                }
                if (favorites.isEmpty() && apps != null) {
                    BasicText(
                        stringResource(R.string.no_favorites),
                        style = style(TextSpec(config.style.list.font, 15f, 300)).copy(textAlign = textAlign),
                    )
                }
            }
            if (!reachable) {
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { onAction(Action.OpenDrawer) },
                    contentAlignment = when (config.clock.align) {
                        HorizontalAlign.START -> Alignment.CenterStart
                        HorizontalAlign.CENTER -> Alignment.Center
                        HorizontalAlign.END -> Alignment.CenterEnd
                    },
                ) {
                    BasicText(stringResource(R.string.drawer_title), style = style(TextSpec(config.style.list.font, 15f, 400)))
                }
            }
            Spacer(Modifier.height(40.dp))
        }
    }
    menu?.let { AppMenu(it, config, actions) { menu = null } }
}
