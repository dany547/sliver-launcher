package app.sliver.launcher.ui.home

import androidx.annotation.StringRes
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.sliver.core.config.HorizontalAlign
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.Place
import app.sliver.core.config.TemperatureUnit
import app.sliver.core.config.UpdateMode
import app.sliver.core.config.TextSpec
import app.sliver.launcher.R
import app.sliver.launcher.SliverApp
import app.sliver.launcher.data.LOCATION_REFRESH_MS
import app.sliver.launcher.data.WeatherRepository
import app.sliver.launcher.ui.common.PressGuard
import app.sliver.launcher.ui.theme.textStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MAX_WEATHER_AGE_MS = 6 * 60 * 60 * 1000L
private const val STATS_INTERVAL_MS = 60 * 1000L

@Composable
internal fun AutoWeatherLocation(config: LauncherConfig) {
    if (!config.weather.visible || !config.weather.auto) return
    val app = LocalContext.current.applicationContext as SliverApp
    val locator = app.placeLocator
    val optIn by app.autoLocationOptIns.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(locator, optIn, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                locator.refresh()
                delay(LOCATION_REFRESH_MS)
            }
        }
    }
}

@Composable
fun WeatherLine(
    config: LauncherConfig,
    darkText: Boolean,
    guard: PressGuard,
    onOpenForecast: () -> Unit,
) {
    AutoWeatherLocation(config)
    val place = config.weather.place
    if (!config.weather.visible || place == null) return

    val app = LocalContext.current.applicationContext as SliverApp
    val repository = app.weatherRepository
    val snapshot by repository.state.collectAsStateWithLifecycle()
    val now by WeatherRefreshLoop(place, repository)

    val current = snapshot.weather ?: return
    if (snapshot.place != place) return
    if (current.fetchedAt > now) return
    if (now - current.fetchedAt > MAX_WEATHER_AGE_MS) return

    val unit = config.weather.unit
    val currentValue = displayTemperature(current.temperature, unit)
    val highValue = displayTemperature(current.high, unit)
    val lowValue = displayTemperature(current.low, unit)
    val description = stringResource(conditionResource(current.code))
    val currentText = "$currentValue°"
    val highText = "$highValue°"
    val lowText = "$lowValue°"
    val line = "$currentText $description  $highText / $lowText"
    val sentence = stringResource(
        R.string.weather_a11y,
        spokenDegrees(currentValue),
        description,
        spokenDegrees(highValue),
        spokenDegrees(lowValue),
    )
    val openLabel = stringResource(R.string.forecast_open)
    PressableLine(line, sentence, openLabel, guard, onOpenForecast, config, darkText)
}

@Composable
fun UpdateLine(
    config: LauncherConfig,
    darkText: Boolean,
    guard: PressGuard,
    onOpenUpdates: () -> Unit,
) {
    if (config.updates.mode == UpdateMode.OFF) return
    val app = LocalContext.current.applicationContext as SliverApp
    val updateState by app.updater.state.collectAsStateWithLifecycle()
    val available = updateState.available ?: return
    val line = stringResource(R.string.upd_home, available.versionName)
    val openLabel = stringResource(R.string.upd_open)
    PressableLine(line, line, openLabel, guard, onOpenUpdates, config, darkText)
}

@Composable
private fun PressableLine(
    text: String,
    spoken: String,
    clickLabel: String,
    guard: PressGuard,
    onOpen: () -> Unit,
    config: LauncherConfig,
    darkText: Boolean,
) {
    val alignment = when (config.clock.align) {
        HorizontalAlign.START -> Alignment.TopStart
        HorizontalAlign.CENTER -> Alignment.TopCenter
        HorizontalAlign.END -> Alignment.TopEnd
    }
    Layout(
        content = {
            Box(
                Modifier.weatherPress(guard, clickLabel, onOpen),
                contentAlignment = alignment,
            ) {
                BasicText(
                    text,
                    Modifier.padding(vertical = 2.dp).semantics { contentDescription = spoken },
                    style = thinLineStyle(config, darkText, 15f),
                )
            }
        },
        measurePolicy = { measurables, constraints ->
            val measurable = measurables.single()
            val touchMin = 48.dp.roundToPx()
            val intrinsicWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else constraints.minWidth
            val naturalHeight = measurable.minIntrinsicHeight(intrinsicWidth)
            val touchHeight = maxOf(naturalHeight, touchMin)
            // Report the natural height so the line below keeps its place, but give the
            // touch target its full 48dp, starting at the text top.
            val placeable = measurable.measure(constraints.copy(minHeight = touchHeight))
            val reportHeight = minOf(naturalHeight, placeable.height).coerceAtLeast(0)
            layout(placeable.width, reportHeight) { placeable.place(0, 0) }
        },
    )
}

/**
 * The one weather loop, shared by the home line and the forecast screen: refresh on the
 * repository cadence while started, and track the current time so readings expire on time.
 */
@Composable
internal fun WeatherRefreshLoop(place: Place, repository: WeatherRepository): State<Long> {
    val state = remember(repository, place) { mutableLongStateOf(repository.now()) }
    var now by state
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(repository, place, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                now = repository.now()
                repository.refresh(place)
                now = repository.now()
                delay(repository.nextRefreshDelay(place))
            }
        }
    }
    val snapshot by repository.state.collectAsStateWithLifecycle()
    val fetchedAt = snapshot.weather?.fetchedAt?.takeIf { snapshot.place == place }
    LaunchedEffect(repository, fetchedAt, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            now = repository.now()
            if (fetchedAt == null || fetchedAt > now) return@repeatOnLifecycle
            val remaining = fetchedAt + MAX_WEATHER_AGE_MS - now
            if (remaining > 0L) {
                delay(remaining)
                now = repository.now()
            }
        }
    }
    return state
}

/**
 * Tap opens the forecast, like a favourite launches its app: the first tap fires even when a
 * double tap is bound elsewhere on home, so double tapping the line opens the forecast instead
 * of locking. Moves stay unconsumed so a swipe still reaches the home recognizer, and at the
 * long press timeout the guard is released so the recognizer can fire its long press.
 */
private fun Modifier.weatherPress(
    guard: PressGuard,
    clickLabel: String,
    onOpen: () -> Unit,
): Modifier = composed {
    val open by rememberUpdatedState(onOpen)
    val label by rememberUpdatedState(clickLabel)
    Modifier
        .semantics(mergeDescendants = true) {
            role = Role.Button
            onClick(label) { open(); true }
        }
        .onKeyEvent {
            val confirm = it.key == Key.Enter || it.key == Key.DirectionCenter
            if (confirm && it.type == KeyEventType.KeyUp) open()
            confirm
        }
        .focusable()
        .pointerInput(guard) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (down.isConsumed) return@awaitEachGesture
                guard.held = true
                try {
                    val tapped = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        var result: Boolean? = null
                        while (result == null) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                            if (change == null || change.isConsumed ||
                                (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                            ) {
                                result = false
                            } else if (!change.pressed) {
                                change.consume()
                                result = true
                            }
                        }
                        result
                    }
                    when (tapped) {
                        true -> open()
                        false -> Unit
                        null -> guard.held = false
                    }
                } finally {
                    guard.held = false
                }
            }
        }
}

@Composable
fun StatsLine(config: LauncherConfig, darkText: Boolean) {
    val kinds = config.stats
    if (kinds.isEmpty()) return

    val app = LocalContext.current.applicationContext as SliverApp
    val stats = app.deviceStats
    val lifecycleOwner = LocalLifecycleOwner.current
    var values by remember(kinds) { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(stats, kinds, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                values = withContext(Dispatchers.IO) {
                    kinds.mapNotNull { kind -> stats.read(kind) }
                }
                delay(STATS_INTERVAL_MS)
            }
        }
    }

    if (values.isEmpty()) return
    val line = values.joinToString("  ")
    val sentence = stringResource(R.string.stats_a11y, values.joinToString(", "))
    BasicText(
        line,
        Modifier.padding(vertical = 2.dp).semantics { contentDescription = sentence },
        style = thinLineStyle(config, darkText, 13f),
    )
}

@Composable
internal fun spokenDegrees(value: Int): String =
    pluralStringResource(R.plurals.weather_degrees, abs(value), value)

internal fun displayTemperature(celsius: Double, unit: TemperatureUnit): Int = when (unit) {
    TemperatureUnit.CELSIUS -> celsius.roundToInt()
    TemperatureUnit.FAHRENHEIT -> (celsius * 9.0 / 5.0 + 32.0).roundToInt()
}

@StringRes
internal fun conditionResource(code: Int): Int = when (code) {
    0 -> R.string.weather_clear
    1 -> R.string.weather_mainly_clear
    2 -> R.string.weather_partly_cloudy
    3 -> R.string.weather_cloudy
    45 -> R.string.weather_fog
    48 -> R.string.weather_rime_fog
    51 -> R.string.weather_light_drizzle
    53 -> R.string.weather_drizzle
    55 -> R.string.weather_dense_drizzle
    56, 57 -> R.string.weather_freezing_drizzle
    61 -> R.string.weather_light_rain
    63 -> R.string.weather_rain
    65 -> R.string.weather_heavy_rain
    66, 67 -> R.string.weather_freezing_rain
    71 -> R.string.weather_light_snow
    73 -> R.string.weather_snow
    75 -> R.string.weather_heavy_snow
    77 -> R.string.weather_snow_grains
    80, 81 -> R.string.weather_rain_showers
    82 -> R.string.weather_heavy_showers
    85 -> R.string.weather_snow_showers
    86 -> R.string.weather_heavy_snow_showers
    95, 97 -> R.string.weather_thunderstorm
    96, 99 -> R.string.weather_thunderstorm_hail
    else -> R.string.weather_cloudy
}

@Composable
internal fun thinLineStyle(config: LauncherConfig, darkText: Boolean, sizeSp: Float): TextStyle {
    val homeInk = rememberHomeInk(darkText)
    return TextSpec(config.clock.text.font, sizeSp, 300).textStyle(homeInk.ink)
        .copy(shadow = homeInk.shadow, textAlign = config.clock.align.textAlign())
}
