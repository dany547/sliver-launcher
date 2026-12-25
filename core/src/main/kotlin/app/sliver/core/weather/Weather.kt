package app.sliver.core.weather

import app.sliver.core.config.Place
import app.sliver.core.config.isValid
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

data class ForecastDay(
    val date: String,
    val code: Int,
    val high: Double,
    val low: Double,
)

data class Weather(
    val temperature: Double,
    val code: Int,
    val high: Double,
    val low: Double,
    val fetchedAt: Long,
    val days: List<ForecastDay> = emptyList(),
    val utcOffsetSeconds: Int = 0,
)

private val forecastDateFormat: DateTimeFormatter =
    DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT)

internal fun parseForecastDate(date: String): LocalDate? = try {
    LocalDate.parse(date, forecastDateFormat)
} catch (_: Exception) {
    null
}

/** The calendar date at the place, given its UTC offset in seconds. */
fun placeDate(now: Long, utcOffsetSeconds: Int): LocalDate =
    Instant.ofEpochMilli(now)
        .atOffset(ZoneOffset.ofTotalSeconds(utcOffsetSeconds.coerceIn(-64_800, 64_800)))
        .toLocalDate()

/** Days from today at the place onwards, at most five, skipping unusable dates. */
fun Weather.upcomingDays(now: Long): List<ForecastDay> {
    val today = placeDate(now, utcOffsetSeconds)
    return days.asSequence()
        .mapNotNull { day -> parseForecastDate(day.date)?.let { day to it } }
        .filter { !it.second.isBefore(today) }
        .map { it.first }
        .take(5)
        .toList()
}

object WeatherCodec {
    const val MAX_PLACES = 8

    private const val MIN_TEMPERATURE_C = -100.0
    private const val MAX_TEMPERATURE_C = 100.0
    private val whitespace = Regex("\\s+")

    /** WMO weather interpretation codes documented by Open-Meteo. */
    private val weatherCodes = setOf(
        0, 1, 2, 3, 45, 48, 51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 71, 73, 75, 77,
        80, 81, 82, 85, 86, 95, 96, 97, 99,
    )

    fun forecast(json: String, now: Long): Weather? = try {
        val root = Json.parseToJsonElement(json) as? JsonObject ?: return null
        val current = root["current"] as? JsonObject ?: return null
        val daily = root["daily"] as? JsonObject ?: return null
        val temperature = current.number("temperature_2m") ?: return null
        val code = current.code() ?: return null
        val high = daily.firstNumber("temperature_2m_max") ?: return null
        val low = daily.firstNumber("temperature_2m_min") ?: return null
        if (!validTemperature(temperature) || !validTemperature(high) || !validTemperature(low)) return null
        val offset = (root["utc_offset_seconds"] as? JsonPrimitive)
            ?.takeIf { !it.isString }?.intOrNull
            ?.takeIf { it in -64_800..64_800 } ?: 0
        Weather(temperature, code, high, low, now, forecastDays(daily), offset)
    } catch (_: Exception) {
        null
    }

    /** Each usable daily entry becomes a day; an invalid one is skipped, never fatal. */
    private fun forecastDays(daily: JsonObject): List<ForecastDay> {
        val times = daily["time"] as? JsonArray ?: return emptyList()
        val maxes = daily["temperature_2m_max"] as? JsonArray ?: return emptyList()
        val mins = daily["temperature_2m_min"] as? JsonArray ?: return emptyList()
        val codes = daily["weather_code"] as? JsonArray
        val count = minOf(times.size, maxes.size, mins.size, codes?.size ?: Int.MAX_VALUE)
        val seen = mutableSetOf<String>()
        return (0 until count).mapNotNull { index ->
            val date = (times[index] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?.takeIf { parseForecastDate(it) != null } ?: return@mapNotNull null
            if (!seen.add(date)) return@mapNotNull null
            val dayHigh = (maxes[index] as? JsonPrimitive)?.takeIf { !it.isString }
                ?.doubleOrNull?.takeIf { validTemperature(it) } ?: return@mapNotNull null
            val dayLow = (mins[index] as? JsonPrimitive)?.takeIf { !it.isString }
                ?.doubleOrNull?.takeIf { validTemperature(it) } ?: return@mapNotNull null
            val dayCode = (codes?.get(index) as? JsonPrimitive)?.takeIf { !it.isString }
                ?.intOrNull?.takeIf { it in weatherCodes } ?: return@mapNotNull null
            ForecastDay(date, dayCode, dayHigh, dayLow)
        }
    }

    fun places(json: String): List<Place> = try {
        val root = Json.parseToJsonElement(json) as? JsonObject ?: return emptyList()
        val results = root["results"] as? JsonArray ?: return emptyList()
        results.asSequence().mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val name = item.cleanString("name") ?: return@mapNotNull null
            val latitude = item.number("latitude") ?: return@mapNotNull null
            val longitude = item.number("longitude") ?: return@mapNotNull null
            val parts = mutableListOf<String>()
            fun add(part: String?) {
                if (part != null && parts.none { it.equals(part, ignoreCase = true) }) parts += part
            }
            add(name)
            add(item.cleanString("admin1"))
            add(item.cleanString("country"))
            Place(parts.joinToString(", "), latitude, longitude).takeIf { it.isValid() }
        }.take(MAX_PLACES).toList()
    } catch (_: Exception) {
        emptyList()
    }

    fun isValid(day: ForecastDay): Boolean =
        parseForecastDate(day.date) != null &&
            day.code in weatherCodes &&
            validTemperature(day.high) &&
            validTemperature(day.low)

    /** One validity check for a parsed or cached weather reading. */
    fun isValid(weather: Weather): Boolean =
        validTemperature(weather.temperature) &&
            validTemperature(weather.high) &&
            validTemperature(weather.low) &&
            weather.code in weatherCodes &&
            weather.fetchedAt >= 0L &&
            weather.utcOffsetSeconds in -64_800..64_800 &&
            weather.days.all { isValid(it) }

    private fun validTemperature(value: Double): Boolean =
        value.isFinite() && value in MIN_TEMPERATURE_C..MAX_TEMPERATURE_C

    private fun JsonObject.cleanString(key: String): String? =
        string(key)?.replace(whitespace, " ")?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.string(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        return primitive.content
    }

    private fun JsonObject.number(key: String): Double? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.doubleOrNull?.takeIf { it.isFinite() }
    }

    private fun JsonObject.code(): Int? {
        val primitive = this["weather_code"] as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.intOrNull?.takeIf { it in weatherCodes }
    }

    private fun JsonObject.firstNumber(key: String): Double? {
        val array = this[key] as? JsonArray ?: return null
        val primitive = array.firstOrNull() as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.doubleOrNull?.takeIf { it.isFinite() }
    }
}
