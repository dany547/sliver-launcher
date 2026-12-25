package app.sliver.launcher.ui.home

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import app.sliver.core.config.ClockConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class ClockText(val time: String, val date: String)

private fun format(context: Context, locale: Locale, clock: ClockConfig): ClockText {
    val now = Date()
    val hours = if (clock.use24h ?: DateFormat.is24HourFormat(context)) "Hm" else "hm"
    fun text(skeleton: String) = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
        .apply { timeZone = TimeZone.getDefault() }
        .format(now)
    return ClockText(text(hours), text("EEEEdMMMM").replaceFirstChar { it.titlecase(locale) })
}

/** Time and date, refreshed every minute and on time, timezone and locale changes. */
@Composable
fun rememberClock(clock: ClockConfig): ClockText {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    var tick by remember { mutableIntStateOf(0) }
    LifecycleStartEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                tick++
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_LOCALE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        tick++
        onStopOrDispose { context.unregisterReceiver(receiver) }
    }
    return remember(tick, clock.use24h, locale) { format(context, locale, clock) }
}
