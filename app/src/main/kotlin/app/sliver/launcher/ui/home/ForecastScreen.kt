package app.sliver.launcher.ui.home

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.TextSpec
import app.sliver.core.weather.placeDate
import app.sliver.core.weather.upcomingDays
import app.sliver.launcher.R
import app.sliver.launcher.SliverApp
import app.sliver.launcher.ui.theme.textStyle
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.TextStyle as JavaTextStyle
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.launch

private const val FORECAST_MAX_AGE_MS = 6 * 60 * 60 * 1000L

@Composable
fun ForecastScreen(config: LauncherConfig, onClose: () -> Unit) {
    val app = LocalContext.current.applicationContext as SliverApp
    val repository = app.weatherRepository
    val snapshot by repository.state.collectAsStateWithLifecycle()
    val place = config.weather.place
    val now = if (place != null && config.weather.visible) {
        WeatherRefreshLoop(place, repository).value
    } else {
        repository.now()
    }

    val matching = snapshot.weather?.takeIf { place != null && snapshot.place == place }
    val fresh = matching != null && matching.fetchedAt <= now &&
        now - matching.fetchedAt <= FORECAST_MAX_AGE_MS

    // A reading cached before forecast days existed stays usable for its current values, but
    // opening the forecast asks the repository once for the days it is missing.
    val needsDays = place != null && matching != null && matching.days.isEmpty()
    LaunchedEffect(place, matching?.fetchedAt, matching?.days?.size, needsDays) {
        if (needsDays && place != null) repository.refresh(place, force = true)
    }

    val scope = rememberCoroutineScope()
    val retry: () -> Unit = {
        if (place != null) scope.launch { repository.refresh(place, force = true) }
    }

    val scrollState = rememberScrollState()
    val close by rememberUpdatedState(onClose)
    val density = LocalDensity.current
    val swipeConnection = remember(scrollState, density) {
        object : NestedScrollConnection {
            private var accumulated = 0f

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (scrollState.value == 0 && available.y > 0f) {
                    accumulated += available.y
                    if (accumulated > with(density) { 64.dp.toPx() }) {
                        accumulated = 0f
                        close()
                    }
                } else {
                    accumulated = 0f
                }
                return Offset.Zero
            }
        }
    }

    val align = config.clock.align.alignment()
    val textAlign = config.clock.align.textAlign()
    val ink = MaterialTheme.colorScheme.onSurface
    val faint = MaterialTheme.colorScheme.onSurfaceVariant
    fun thin(sizeSp: Float, weight: Int = 300, color: androidx.compose.ui.graphics.Color = ink) =
        TextSpec(config.clock.text.font, sizeSp, weight).textStyle(color)
            .copy(textAlign = textAlign)

    Surface(Modifier.fillMaxSize().testTag("forecast"), color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxSize().nestedScroll(swipeConnection)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 32.dp),
        ) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(scrollState).fillMaxWidth(),
                horizontalAlignment = align,
            ) {
                Spacer(Modifier.height(56.dp))
                if (fresh && matching != null && place != null) {
                    BasicText(place.name, style = thin(15f, color = faint), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(16.dp))
                    val unit = config.weather.unit
                    val currentValue = displayTemperature(matching.temperature, unit)
                    BasicText(
                        "$currentValue°",
                        style = TextSpec(config.clock.text.font, 64f, 200).textStyle(ink)
                            .copy(textAlign = textAlign),
                        maxLines = 1,
                        softWrap = false,
                        autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = 64.sp, stepSize = 1.sp),
                    )
                    BasicText(
                        stringResource(conditionResource(matching.code)),
                        style = thin(20f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(32.dp))
                    val today = stringResource(R.string.forecast_today)
                    val locale = LocalConfiguration.current.locales[0]
                    val rows = matching.upcomingDays(now).map { day ->
                        val dayLabel = if (upcomingToday(day.date, now, matching.utcOffsetSeconds)) {
                            today
                        } else {
                            shortWeekday(day.date, locale)
                        }
                        val condition = stringResource(conditionResource(day.code))
                        val highValue = displayTemperature(day.high, unit)
                        val lowValue = displayTemperature(day.low, unit)
                        ForecastRow(
                            label = dayLabel,
                            condition = condition,
                            temps = "$highValue° / $lowValue°",
                            sentence = stringResource(
                                R.string.weather_a11y,
                                dayLabel,
                                condition,
                                spokenDegrees(highValue),
                                spokenDegrees(lowValue),
                            ),
                        )
                    }
                    // Size the label and temperature columns to the widest entry, measured in
                    // the row style at the current font scale, so no value is ever cut off and
                    // every row lines up. The condition takes what remains and wraps.
                    val textMeasurer = rememberTextMeasurer()
                    val rowStyle = thin(19f)
                    val dayColumnWidth = with(density) {
                        (rows.maxOfOrNull { textMeasurer.measure(it.label, rowStyle).size.width } ?: 0).toDp()
                    }
                    val tempColumnWidth = with(density) {
                        (rows.maxOfOrNull { textMeasurer.measure(it.temps, rowStyle).size.width } ?: 0).toDp() + 2.dp
                    }
                    rows.forEach { row ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 10.dp)
                                .semantics(mergeDescendants = true) { contentDescription = row.sentence },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BasicText(
                                row.label,
                                Modifier.width(dayColumnWidth),
                                style = rowStyle,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            BasicText(
                                row.condition,
                                Modifier.weight(1f).padding(horizontal = 8.dp),
                                style = rowStyle,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            BasicText(
                                row.temps,
                                Modifier.width(tempColumnWidth),
                                style = rowStyle.copy(textAlign = TextAlign.End),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    Spacer(Modifier.height(32.dp))
                    val updated = updatedTime(config, matching.fetchedAt)
                    BasicText(stringResource(R.string.forecast_updated, updated), style = thin(13f, color = faint))
                    BasicText(stringResource(R.string.set_weather_attribution), style = thin(13f, color = faint))
                } else {
                    BasicText(stringResource(R.string.forecast_unavailable), style = thin(19f))
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = retry) {
                        Text(stringResource(R.string.forecast_retry))
                    }
                }
                Spacer(Modifier.height(40.dp))
            }
        }
    }
}

private data class ForecastRow(
    val label: String,
    val condition: String,
    val temps: String,
    val sentence: String,
)

private fun upcomingToday(date: String, now: Long, utcOffsetSeconds: Int): Boolean =
    date == placeDate(now, utcOffsetSeconds).toString()

private fun shortWeekday(date: String, locale: Locale): String {
    val weekday = try {
        LocalDate.parse(date).dayOfWeek.getDisplayName(JavaTextStyle.SHORT, locale)
    } catch (_: Exception) {
        date
    }
    return weekday.replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
}

@Composable
private fun updatedTime(config: LauncherConfig, fetchedAt: Long): String {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val pattern = if (config.clock.use24h ?: DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
    return remember(fetchedAt, pattern, locale) {
        SimpleDateFormat(pattern, locale)
            .apply { timeZone = TimeZone.getDefault() }
            .format(Date(fetchedAt))
    }
}
