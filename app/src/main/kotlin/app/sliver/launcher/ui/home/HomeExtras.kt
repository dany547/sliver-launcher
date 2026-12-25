package app.sliver.launcher.ui.home

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.TemperatureUnit
import app.sliver.core.config.TextSpec
import app.sliver.launcher.R
import app.sliver.launcher.SliverApp
import app.sliver.launcher.ui.theme.textStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MAX_WEATHER_AGE_MS = 6 * 60 * 60 * 1000L
private const val STATS_INTERVAL_MS = 60 * 1000L

@Composable
fun WeatherLine(config: LauncherConfig, darkText: Boolean) {
    val place = config.weather.place
    if (!config.weather.visible || place == null) return

    val app = LocalContext.current.applicationContext as SliverApp
    val repository = app.weatherRepository
    val snapshot by repository.state.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(repository.now()) }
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
    BasicText(
        line,
        Modifier.padding(vertical = 2.dp).semantics { contentDescription = sentence },
        style = thinLineStyle(config, darkText, 15f),
    )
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
private fun spokenDegrees(value: Int): String =
    pluralStringResource(R.plurals.weather_degrees, abs(value), value)

private fun displayTemperature(celsius: Double, unit: TemperatureUnit): Int = when (unit) {
    TemperatureUnit.CELSIUS -> celsius.roundToInt()
    TemperatureUnit.FAHRENHEIT -> (celsius * 9.0 / 5.0 + 32.0).roundToInt()
}

@StringRes
private fun conditionResource(code: Int): Int = when (code) {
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
private fun thinLineStyle(config: LauncherConfig, darkText: Boolean, sizeSp: Float): TextStyle {
    val homeInk = rememberHomeInk(darkText)
    return TextSpec(config.clock.text.font, sizeSp, 300).textStyle(homeInk.ink)
        .copy(shadow = homeInk.shadow, textAlign = config.clock.align.textAlign())
}
