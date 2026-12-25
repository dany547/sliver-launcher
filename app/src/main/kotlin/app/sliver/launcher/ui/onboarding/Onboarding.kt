package app.sliver.launcher.ui.onboarding

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.sliver.core.apps.iconText
import app.sliver.core.config.DrawerLayout
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.Preset
import app.sliver.core.config.applyPreset
import app.sliver.core.gesture.Action
import app.sliver.core.gesture.Gesture
import app.sliver.core.gesture.Trigger
import app.sliver.core.gesture.Zone
import app.sliver.core.gesture.actionFor
import app.sliver.core.model.AppEntry
import app.sliver.core.weather.choosePlace
import app.sliver.launcher.R
import app.sliver.launcher.SliverApp
import app.sliver.launcher.system.isDefaultHome
import app.sliver.launcher.system.isLockServiceEnabled
import app.sliver.launcher.system.isNotificationAccessEnabled
import app.sliver.launcher.system.launchNotificationAccessSettings
import app.sliver.launcher.ui.common.actionLabel
import app.sliver.launcher.ui.common.presetLabel
import app.sliver.launcher.ui.common.rememberCitySearch
import app.sliver.launcher.ui.drawer.LetterIcon
import app.sliver.launcher.ui.home.effectiveBindings
import app.sliver.launcher.ui.home.rememberClock
import app.sliver.launcher.ui.settings.SettingsHost
import app.sliver.launcher.ui.settings.rememberPreviewApps
import app.sliver.launcher.ui.theme.Inter
import app.sliver.launcher.ui.theme.textStyle

private const val StepCount = 6
private const val StepFadeMs = 160

private data class GestureItem(val labelRes: Int, val trigger: Trigger)

private val BasicGestures = listOf(
    GestureItem(R.string.onboarding_gesture_swipe_up, Trigger(Zone.HOME, Gesture.SWIPE_UP)),
    GestureItem(R.string.onboarding_gesture_swipe_down, Trigger(Zone.HOME, Gesture.SWIPE_DOWN)),
    GestureItem(R.string.onboarding_gesture_hold, Trigger(Zone.HOME, Gesture.LONG_PRESS)),
    GestureItem(R.string.onboarding_gesture_clock, Trigger(Zone.CLOCK, Gesture.LONG_PRESS)),
)

private fun systemAnimationsOn(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f

private class GuideActions(
    val active: Boolean,
    val isCurrent: () -> Boolean,
    val advance: (() -> Unit) -> Unit,
) {
    fun next() = advance {}
}

private val LocalGuideActions = staticCompositionLocalOf<GuideActions> { error("No guide step") }

@Composable
fun OnboardingScreen(
    config: LauncherConfig,
    apps: List<AppEntry>?,
    host: SettingsHost,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var step by rememberSaveable { mutableIntStateOf(0) }
    var revision by remember { mutableIntStateOf(0) }
    var finished by remember { mutableStateOf(false) }
    var mounted by remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { mounted = false } }
    var animationsOn by remember { mutableStateOf(systemAnimationsOn(context)) }
    LifecycleResumeEffect(context) {
        animationsOn = systemAnimationsOn(context)
        onPauseOrDispose {}
    }

    BackHandler(enabled = !finished && step > 0) {
        revision++
        step--
    }

    Column(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        GuideProgress(step, animationsOn)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Crossfade(
                targetState = step,
                animationSpec = if (animationsOn) tween(StepFadeMs) else snap(),
                label = "onboardingStep",
            ) { target ->
                val renderedRevision = revision
                fun isCurrent() = mounted && !finished && step == target && revision == renderedRevision
                val actions = GuideActions(target == step && !finished, ::isCurrent) { beforeAdvance ->
                    if (isCurrent() && lifecycle.currentState == Lifecycle.State.RESUMED) {
                        beforeAdvance()
                        revision++
                        if (step < StepCount - 1) step++ else {
                            finished = true
                            onDone()
                        }
                    }
                }
                CompositionLocalProvider(LocalGuideActions provides actions) {
                    Box(if (actions.active) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() }) {
                        OnboardingStep(target, config, apps, host)
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingStep(
    step: Int,
    config: LauncherConfig,
    apps: List<AppEntry>?,
    host: SettingsHost,
) {
    when (step) {
        0 -> AccessStep(Access.HOME, config, host)
        1 -> StyleStep(config, apps, host)
        2 -> WeatherStep(config, host)
        3 -> AccessStep(Access.LOCK, config, host)
        4 -> AccessStep(Access.DOTS, config, host)
        else -> GesturesStep(config, apps)
    }
}

@Composable
private fun GuideProgress(step: Int, animationsOn: Boolean) {
    val target = (step + 1).toFloat() / StepCount
    val progress by animateFloatAsState(
        targetValue = target,
        animationSpec = if (animationsOn) tween(StepFadeMs) else snap(),
        label = "onboardingProgress",
    )
    val label = stringResource(R.string.onboarding_progress_label, step + 1, StepCount)
    Box(
        Modifier.fillMaxWidth()
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
            .testTag("onboardingProgress")
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(target, 0f..1f)
                contentDescription = label
            },
    ) {
        Box(
            Modifier.fillMaxWidth(progress)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}

private data class FrameMetrics(val compact: Boolean, val wide: Boolean)

@Composable
private fun GuideStepLayout(
    footer: @Composable () -> Unit,
    content: @Composable ColumnScope.(FrameMetrics) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val metrics = FrameMetrics(compact = maxHeight < 500.dp, wide = maxWidth >= 600.dp)
        val topPad = if (metrics.compact) 16.dp else 60.dp
        val bottomPad = if (metrics.compact) 12.dp else 28.dp
        val footerTopPad = if (metrics.compact) 8.dp else 16.dp
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 32.dp)
                    .padding(top = topPad, bottom = 16.dp),
            ) {
                content(metrics)
            }
            Column(
                Modifier.fillMaxWidth()
                    .padding(horizontal = 32.dp)
                    .padding(top = footerTopPad, bottom = bottomPad),
            ) {
                footer()
            }
        }
    }
}

@Composable
private fun GuideTitle(text: String) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    // Stays 40 sp at normal scale and tapers display growth gently at 2.0x so long words stay intact.
    val sizeSp = (40f * (1f + (scale - 1f) * 0.35f) / scale).sp
    Text(
        text,
        Modifier.semantics { heading() },
        style = MaterialTheme.typography.displaySmall.copy(
            fontFamily = Inter,
            fontWeight = FontWeight.ExtraLight,
            fontSize = sizeSp,
            lineHeight = sizeSp * 1.14f,
            letterSpacing = (-0.02).em,
        ),
        color = MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun GuideText(text: String, lineHeightSp: Int = 24) {
    Text(text, Modifier.widthIn(max = 520.dp).padding(top = 14.dp),
        style = guideBody(16).copy(lineHeight = lineHeightSp.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun guideBody(size: Int, weight: FontWeight = FontWeight.Light) =
    MaterialTheme.typography.bodyLarge.copy(fontFamily = Inter, fontWeight = weight, fontSize = size.sp)

@Composable
private fun GuideStatus(text: String, modifier: Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium.copy(
        fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 14.sp,
    ), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun GuideButton(
    text: String,
    size: Int,
    weight: FontWeight,
    color: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val actions = LocalGuideActions.current
    Box(
        modifier.heightIn(min = 48.dp)
            .clickable(enabled = enabled && actions.active, role = Role.Button) {
                if (actions.isCurrent()) onClick()
            }
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Text(text, style = guideBody(size, weight), color = color) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionBar(
    primaryText: String,
    onPrimary: () -> Unit,
    primaryEnabled: Boolean = true,
    skip: (() -> Unit)? = null,
    status: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        if (status != null) GuideStatus(status, Modifier.padding(bottom = 2.dp))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            GuideButton(primaryText, 17, FontWeight.Medium,
                if (primaryEnabled) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.45f),
                enabled = primaryEnabled, onClick = onPrimary)
            if (skip != null) GuideButton(stringResource(R.string.onboarding_skip), 15,
                FontWeight.Light, colors.onSurfaceVariant, onClick = skip)
        }
    }
}

private enum class Access(
    val read: (Context) -> Boolean,
    val title: Int,
    val text: Int,
    val action: Int,
) {
    HOME(::isDefaultHome, R.string.onboarding_launcher_title, R.string.onboarding_launcher_text,
        R.string.onboarding_launcher_action),
    LOCK(::isLockServiceEnabled, R.string.onboarding_lock_title, R.string.onboarding_lock_text,
        R.string.onboarding_lock_action),
    DOTS(::isNotificationAccessEnabled, R.string.onboarding_dots_title, R.string.onboarding_dots_text,
        R.string.onboarding_dots_action),
}

private fun Context.openGuideSettings(launch: () -> Unit): Boolean {
    try {
        launch()
        return true
    } catch (_: ActivityNotFoundException) {
        // Some devices do not provide this Settings activity.
    } catch (_: SecurityException) {
        // The OEM can also deny launching the activity.
    }
    Toast.makeText(this, R.string.settings_unavailable, Toast.LENGTH_SHORT).show()
    return false
}

@Composable
private fun AccessStep(access: Access, config: LauncherConfig, host: SettingsHost) {
    val context = LocalContext.current
    val actions = LocalGuideActions.current
    var granted by remember { mutableStateOf(access.read(context)) }
    var showHelp by rememberSaveable { mutableStateOf(false) }
    var openingSettings by remember { mutableStateOf(false) }
    if (actions.active) {
        LifecycleResumeEffect(context) {
            if (actions.isCurrent()) {
                granted = access.read(context)
                openingSettings = false
                if (granted) showHelp = false
            }
            onPauseOrDispose {}
        }
    }

    val canShowHelp = !granted && access != Access.HOME && Build.VERSION.SDK_INT >= 33
    val help = canShowHelp && showHelp
    val dots = access == Access.DOTS
    val done = granted && (!dots || config.notificationDots)
    BackHandler(enabled = actions.active && help) {
        if (actions.isCurrent()) showHelp = false
    }
    key(help) {
        GuideStepLayout(footer = {
            if (canShowHelp) {
                GuideButton(
                    stringResource(if (help) R.string.onboarding_back else R.string.restricted_help_action),
                    14, FontWeight.Light, MaterialTheme.colorScheme.onSurfaceVariant,
                ) { showHelp = !help }
            }
            ActionBar(
                primaryText = stringResource(when {
                    help -> R.string.restricted_app_info_action
                    done -> R.string.onboarding_continue
                    dots && config.notificationDots -> R.string.onboarding_dots_open
                    else -> access.action
                }),
                onPrimary = primary@{
                    if (openingSettings) return@primary
                    granted = access.read(context)
                    when {
                        done -> if (granted) actions.next() else Unit
                        help -> {
                            if (!granted) {
                                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null))
                                openingSettings = context.openGuideSettings { context.startActivity(intent) }
                            }
                            if (openingSettings || granted) showHelp = false
                        }
                        else -> {
                            if (dots && !config.notificationDots) host.edit { it.copy(notificationDots = true) }
                            if (!granted) when (access) {
                                Access.HOME -> host.chooseHomeApp()
                                Access.LOCK -> openingSettings = context.openGuideSettings {
                                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                }
                                Access.DOTS -> openingSettings = context.openGuideSettings {
                                    context.launchNotificationAccessSettings()
                                }
                            }
                        }
                    }
                },
                skip = if (done) null else actions::next,
                status = if (done) stringResource(R.string.onboarding_done) else null,
            )
        }) {
            GuideTitle(stringResource(if (help) R.string.restricted_help_title else access.title))
            if (help) {
                GuideText(stringResource(R.string.restricted_help_steps), lineHeightSp = 21)
                GuideStatus(stringResource(R.string.restricted_help_missing), Modifier.padding(top = 14.dp))
            } else {
                GuideText(stringResource(access.text))
                if (!granted && access != Access.HOME) {
                    val service = stringResource(if (dots) R.string.notification_service_name else R.string.lock_service_name)
                    GuideText(stringResource(R.string.onboarding_enable_service, service))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StyleStep(
    config: LauncherConfig,
    apps: List<AppEntry>?,
    host: SettingsHost,
) {
    val actions = LocalGuideActions.current
    GuideStepLayout(
        footer = {
            ActionBar(
                primaryText = stringResource(R.string.onboarding_continue),
                onPrimary = actions::next,
            )
        },
    ) { metrics ->
        GuideTitle(stringResource(R.string.onboarding_style_title))
        GuideText(stringResource(R.string.onboarding_style_text))
        Spacer(Modifier.height(if (metrics.compact) 16.dp else 36.dp))
        OnboardingPreview(config, apps, metrics.compact)
        Spacer(Modifier.height(if (metrics.compact) 12.dp else 28.dp))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Preset.entries.forEach { preset ->
                PresetWord(
                    label = stringResource(presetLabel(preset)),
                    selected = applyPreset(config, preset) == config,
                ) {
                    host.edit { applyPreset(it, preset) }
                }
            }
        }
    }
}

@Composable
private fun PresetWord(label: String, selected: Boolean, onClick: () -> Unit) {
    val actions = LocalGuideActions.current
    Column(
        Modifier.width(IntrinsicSize.Max)
            .heightIn(min = 48.dp)
            .selectable(selected = selected, enabled = actions.active, role = Role.RadioButton) {
                if (actions.isCurrent()) onClick()
            }
            .padding(vertical = 10.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            label,
            style = guideBody(16, if (selected) FontWeight.Medium else FontWeight.Light),
            color = if (selected) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier.fillMaxWidth()
                .height(1.dp)
                .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent),
        )
    }
}

@Composable
private fun OnboardingPreview(config: LauncherConfig, apps: List<AppEntry>?, compact: Boolean) {
    val shown = rememberPreviewApps(apps, config)
    var lastTime by remember { mutableStateOf("") }
    val time = if (LocalGuideActions.current.active) {
        rememberClock(config.clock).time.also { SideEffect { lastTime = it } }
    } else lastTime
    val ink = MaterialTheme.colorScheme.onSurface
    val description = stringResource(R.string.onboarding_style_preview)
    val clockStyle = config.clock.text.copy(sizeSp = if (compact) 36f else 48f).textStyle(ink)
    val fontScale = LocalDensity.current.fontScale

    Column(
        Modifier.fillMaxWidth()
            .heightIn(min = if (compact) 124.dp else 212.dp)
            .clearAndSetSemantics { contentDescription = description },
        verticalArrangement = Arrangement.Top,
    ) {
        BasicText(
            time,
            style = clockStyle,
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(
                minFontSize = 20.sp,
                maxFontSize = if (compact) 36.sp else 48.sp,
                stepSize = 1.sp,
            ),
        )
        Spacer(Modifier.height(if (compact) 12.dp else 20.dp))
        if (config.drawer.layout == DrawerLayout.LIST) {
            shown.take(if (compact) 3 else 4).forEach { app ->
                Text(
                    app.label,
                    Modifier.padding(vertical = 3.dp),
                    style = config.style.list.textStyle(ink),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            val gridApps = if (fontScale >= 1.6f) shown.take(3) else shown
            BoxWithConstraints(Modifier.widthIn(max = 360.dp).fillMaxWidth()) {
                val gap = if (fontScale >= 1.6f) 12.dp else 16.dp
                val cell = ((maxWidth - gap * (gridApps.size - 1)) / gridApps.size).coerceAtLeast(36.dp)
                val iconSize = min(config.style.icon.sizeDp.dp, cell)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    gridApps.forEach { app ->
                        val glyph = config.overrides.firstOrNull { it.key == app.key }?.glyph
                        Column(Modifier.width(cell), horizontalAlignment = Alignment.CenterHorizontally) {
                            LetterIcon(
                                iconText(app.label, config.style.icon.letterCount, glyph),
                                config.style.icon,
                                iconSize,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WeatherStep(config: LauncherConfig, host: SettingsHost) {
    val actions = LocalGuideActions.current
    val context = LocalContext.current
    val repository = remember(context) { (context.applicationContext as SliverApp).weatherRepository }
    val scope = rememberCoroutineScope()
    val fieldBringIntoView = remember { BringIntoViewRequester() }
    val resultsBringIntoView = remember { BringIntoViewRequester() }

    val searchState = rememberCitySearch()
    var focused by remember { mutableStateOf(false) }

    fun search() {
        searchState.search(scope, actions.isCurrent) { q -> repository.search(q) }
    }

    val imeVisible = WindowInsets.isImeVisible
    if (actions.active) {
        DisposableEffect(Unit) { onDispose { searchState.cancelSearch() } }
        LaunchedEffect(imeVisible, focused) {
            if (actions.isCurrent() && imeVisible && focused) fieldBringIntoView.bringIntoView()
        }
        LaunchedEffect(searchState.reply) {
            if (actions.isCurrent() && searchState.reply != null) resultsBringIntoView.bringIntoView()
        }
    }

    val cityLabel = stringResource(R.string.onboarding_weather_city)
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val fieldSizeSp = (28f * (1f + (scale - 1f) * 0.45f) / scale).sp
    val fieldStyle = MaterialTheme.typography.headlineSmall.copy(
        fontFamily = Inter,
        fontWeight = FontWeight.ExtraLight,
        fontSize = fieldSizeSp,
        lineHeight = fieldSizeSp * 1.2f,
        color = MaterialTheme.colorScheme.onSurface,
    )

    val canKeepExisting = config.weather.place != null && searchState.query.isBlank()
    GuideStepLayout(
        footer = {
            ActionBar(
                primaryText = stringResource(when {
                    canKeepExisting -> R.string.onboarding_continue
                    searchState.searching -> R.string.onboarding_weather_searching
                    else -> R.string.onboarding_weather_search
                }),
                onPrimary = if (canKeepExisting) actions::next else ::search,
                primaryEnabled = canKeepExisting || (searchState.query.isNotBlank() && !searchState.searching),
                skip = if (canKeepExisting) null else ({ actions.advance(searchState::cancelSearch) }),
            )
        },
    ) { metrics ->
        GuideTitle(stringResource(R.string.onboarding_weather_title))
        GuideText(stringResource(R.string.onboarding_weather_text))
        config.weather.place?.let { place ->
            GuideStatus(stringResource(R.string.onboarding_weather_current, place.name), Modifier.padding(top = 12.dp))
        }
        Spacer(Modifier.height(if (metrics.compact) 16.dp else 36.dp))
        Column(Modifier.widthIn(max = 460.dp).fillMaxWidth().bringIntoViewRequester(fieldBringIntoView)) {
            Box(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (searchState.query.isEmpty()) {
                    Text(
                        cityLabel,
                        style = fieldStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = searchState.query,
                    onValueChange = {
                        if (actions.isCurrent()) searchState.onQueryChange(it)
                    },
                    enabled = actions.active,
                    modifier = Modifier.fillMaxWidth()
                        .testTag("onboardingCity")
                        .onFocusChanged { if (actions.isCurrent()) focused = it.isFocused }
                        .semantics { contentDescription = cityLabel },
                    singleLine = true,
                    textStyle = fieldStyle,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() }),
                )
            }
            Box(
                Modifier.fillMaxWidth()
                    .height(1.dp)
                    .background(
                        if (focused) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant,
                    ),
            )
        }
        Column(Modifier.widthIn(max = 460.dp).fillMaxWidth().bringIntoViewRequester(resultsBringIntoView)) {
            searchState.reply?.let { found ->
                val places = found.places
                when {
                    places == null -> GuideText(stringResource(R.string.onboarding_weather_failed))
                    places.isEmpty() -> GuideText(stringResource(R.string.onboarding_weather_none))
                    else -> {
                        Spacer(Modifier.height(12.dp))
                        places.forEach { place ->
                            GuideButton(place.name, 18, FontWeight.Light, MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.fillMaxWidth()) {
                                actions.advance {
                                    searchState.cancelSearch()
                                    host.edit { it.copy(weather = it.weather.copy(visible = true).choosePlace(place)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GesturesStep(config: LauncherConfig, apps: List<AppEntry>?) {
    val actions = LocalGuideActions.current
    val bindings = remember(config) { effectiveBindings(config) }
    val items = BasicGestures.mapNotNull { item ->
        if (item.trigger.zone == Zone.CLOCK) {
            if (!config.clock.visible) return@mapNotNull null
            if (bindings.none { it.trigger == item.trigger }) return@mapNotNull null
        }
        val action = actionFor(bindings, item.trigger)
        if (action == Action.None) return@mapNotNull null
        if (action == Action.OpenHiddenDrawer && config.hidden.requireAuth) return@mapNotNull null
        item.labelRes to action
    }

    GuideStepLayout(
        footer = {
            ActionBar(
                primaryText = stringResource(R.string.onboarding_start),
                onPrimary = actions::next,
            )
        },
    ) { metrics ->
        GuideTitle(stringResource(R.string.onboarding_gestures_title))
        GuideText(stringResource(R.string.onboarding_gestures_text))
        if (items.isNotEmpty()) {
            Spacer(Modifier.height(if (metrics.compact) 12.dp else 28.dp))
            if (metrics.wide && items.size > 2) {
                items.chunked(2).forEach { pair ->
                    Row(
                        Modifier.widthIn(max = 640.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(32.dp),
                    ) {
                        pair.forEach { (labelRes, action) ->
                            GestureRow(
                                gesture = stringResource(labelRes),
                                action = actionLabel(action, apps, config),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            } else {
                items.forEach { (labelRes, action) ->
                    GestureRow(
                        gesture = stringResource(labelRes),
                        action = actionLabel(action, apps, config),
                    )
                }
            }
        }
    }
}

@Composable
private fun GestureRow(gesture: String, action: String, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth()
            .padding(vertical = 9.dp)
            .semantics(mergeDescendants = true) {},
    ) {
        Text(
            gesture,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = Inter,
                fontWeight = FontWeight.Normal,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            action,
            Modifier.padding(top = 2.dp),
            style = guideBody(19).copy(lineHeight = 25.sp),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
