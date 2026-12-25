package app.sliver.launcher.data

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import app.sliver.core.config.StatKind
import app.sliver.launcher.R
import java.util.Locale
import kotlin.math.roundToInt

open class DeviceStats(private val context: Context? = null) {
    open fun read(kind: StatKind): String? {
        val context = context ?: return null
        return try {
            when (kind) {
                StatKind.BATTERY -> batteryPercent(context)?.let {
                    context.getString(R.string.stat_battery, "$it%")
                }
                StatKind.MEMORY -> freeMemory(context)?.let {
                    context.getString(R.string.stat_memory, formatBytes(context, it))
                }
                StatKind.STORAGE -> freeStorage()?.let {
                    context.getString(R.string.stat_storage, formatBytes(context, it))
                }
                StatKind.UPTIME -> context.getString(R.string.stat_uptime, formatDuration(context, SystemClock.elapsedRealtime()))
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun batteryPercent(context: Context): Int? {
        val manager = context.getSystemService(BatteryManager::class.java)
        val capacity = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (capacity != null && capacity in 0..100) return capacity
        val status = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = status?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = status?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        if (level < 0 || scale <= 0) return null
        return (level * 100f / scale).roundToInt().coerceIn(0, 100)
    }

    private fun freeMemory(context: Context): Long? {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return null
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.availMem.takeIf { it >= 0L }
    }

    private fun freeStorage(): Long? = try {
        StatFs(Environment.getDataDirectory().absolutePath).availableBytes.takeIf { it >= 0L }
    } catch (_: Exception) {
        null
    }

    private fun formatBytes(context: Context, bytes: Long): String {
        val locale = localeOf(context)
        return when {
            bytes >= GIB -> formatNumber(locale, bytes / GIB.toDouble(), if (bytes >= 10L * GIB) 0 else 1) + " GB"
            else -> String.format(locale, "%.0f", bytes / MIB.toDouble()) + " MB"
        }
    }

    private fun formatNumber(locale: Locale, value: Double, decimals: Int): String =
        String.format(locale, "%.${decimals}f", value)

    private fun formatDuration(context: Context, millis: Long): String {
        val minutes = millis.coerceAtLeast(0L) / 60_000L
        val days = minutes / 1_440L
        val hours = (minutes % 1_440L) / 60L
        val mins = minutes % 60L
        val day = context.getString(R.string.stat_unit_days)
        val hour = context.getString(R.string.stat_unit_hours)
        val minute = context.getString(R.string.stat_unit_minutes)
        return when {
            days > 0L -> "$days$day $hours$hour"
            hours > 0L -> "$hours$hour $mins$minute"
            else -> "$mins$minute"
        }
    }

    private fun localeOf(context: Context): Locale =
        context.resources.configuration.locales[0]

    private companion object {
        const val MIB = 1024L * 1024L
        const val GIB = 1024L * 1024L * 1024L
    }
}
