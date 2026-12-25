package app.sliver.launcher.data

import app.sliver.core.config.Place
import app.sliver.core.config.isValid
import app.sliver.core.weather.ForecastDay
import app.sliver.core.weather.Weather
import app.sliver.core.weather.WeatherCodec
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** The single network seam; tests replace it so no test touches the real network. */
fun interface WeatherTransport {
    suspend fun get(url: String): String?
}

/** HTTPS-only GET with timeouts, a response size cap, no redirects and no user data. */
open class HttpWeatherTransport : WeatherTransport {
    protected open fun openConnection(url: URL): HttpURLConnection? =
        url.openConnection() as? HttpURLConnection

    override suspend fun get(url: String): String? {
        val parsed = try {
            URL(url)
        } catch (_: Exception) {
            return null
        }
        if (parsed.protocol != "https" || parsed.host !in allowedHosts) return null
        return withContext(Dispatchers.IO) {
            val connection = try {
                openConnection(parsed)
            } catch (_: Exception) {
                null
            } ?: return@withContext null
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                connection.useCaches = false
                connection.setRequestProperty("User-Agent", USER_AGENT)
                connection.setRequestProperty("Accept", "application/json")
                suspendCancellableCoroutine { continuation ->
                    continuation.invokeOnCancellation {
                        try {
                            connection.disconnect()
                        } catch (_: Exception) {
                        }
                    }
                    if (!continuation.isActive) return@suspendCancellableCoroutine
                    val result = read(connection)
                    if (continuation.isActive) continuation.resume(result)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                null
            } finally {
                try {
                    connection.disconnect()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun read(connection: HttpURLConnection): String? {
        if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
        if (connection.contentLengthLong > MAX_RESPONSE_BYTES) return null
        val bytes = ByteArrayOutputStream()
        var total = 0
        connection.inputStream.use { input ->
            val buffer = ByteArray(4096)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > MAX_RESPONSE_BYTES) return null
                bytes.write(buffer, 0, count)
            }
        }
        return bytes.toString(Charsets.UTF_8.name())
    }

    private companion object {
        const val TIMEOUT_MS = 10_000
        const val MAX_RESPONSE_BYTES = 64 * 1024
        const val USER_AGENT = "Sliver"
        val allowedHosts = setOf("api.open-meteo.com", "geocoding-api.open-meteo.com")
    }
}

/** Place and weather are published as one value so a frame never pairs different places. */
data class WeatherState(val place: Place? = null, val weather: Weather? = null)

open class WeatherRepository(
    private val file: File? = null,
    private val transport: WeatherTransport = HttpWeatherTransport(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private data class Entry(val weather: Weather?, val attemptedAt: Long, val succeeded: Boolean)

    private val mutex = Mutex()
    private val snapshot = MutableStateFlow(WeatherState())
    private val entries = ConcurrentHashMap<Place, Entry>()
    private var loaded = false

    open val state: StateFlow<WeatherState> = snapshot.asStateFlow()

    open fun now(): Long = clock()

    open fun nextRefreshDelay(place: Place): Long {
        val entry = entries[place] ?: return SUCCESS_INTERVAL_MS
        val now = clock()
        if (entry.attemptedAt > now) return 0L
        val interval = if (entry.succeeded) SUCCESS_INTERVAL_MS else RETRY_INTERVAL_MS
        return (interval - (now - entry.attemptedAt)).coerceAtLeast(0L)
    }

    open suspend fun search(name: String): List<Place>? {
        val query = name.trim()
        if (query.isEmpty() || query.length > MAX_SEARCH_LENGTH) return null
        return mutex.withLock {
            withContext(dispatcher) {
                val url = GEOCODING_URL + URLEncoder.encode(query, "UTF-8") +
                    "&count=${WeatherCodec.MAX_PLACES}&language=en&format=json"
                val body = fetch(url)
                currentCoroutineContext().ensureActive()
                body?.let { WeatherCodec.places(it) }
            }
        }
    }

    open suspend fun refresh(place: Place, force: Boolean = false) {
        if (!place.isValid()) return
        mutex.withLock {
            withContext(dispatcher) {
                loadOnce()
                val now = clock()
                publish(place, entries[place]?.weather)
                val entry = entries[place]
                if (!force && entry != null && !expired(entry, now)) return@withContext
                val body = fetch(forecastUrl(place))
                currentCoroutineContext().ensureActive()
                val fetched = body?.let { WeatherCodec.forecast(it, now) }
                val previous = entries[place]?.weather
                if (fetched != null) {
                    entries[place] = Entry(fetched, now, succeeded = true)
                    publish(place, fetched)
                } else {
                    entries[place] = Entry(previous, now, succeeded = false)
                    publish(place, previous)
                }
                prune()
                save()
            }
        }
    }

    private suspend fun fetch(url: String): String? = try {
        transport.get(url)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private fun publish(place: Place, weather: Weather?) {
        snapshot.value = WeatherState(place, weather)
    }

    private fun expired(entry: Entry, now: Long): Boolean {
        if (entry.attemptedAt > now) return true
        val interval = if (entry.succeeded) SUCCESS_INTERVAL_MS else RETRY_INTERVAL_MS
        return now - entry.attemptedAt >= interval
    }

    private fun prune() {
        while (entries.size > MAX_ENTRIES) {
            val oldest = entries.minByOrNull { it.value.attemptedAt }?.key ?: break
            entries.remove(oldest)
        }
    }

    private fun loadOnce() {
        if (loaded) return
        loaded = true
        val source = file?.takeIf { it.isFile } ?: return
        try {
            val array = JSONObject(source.readText()).optJSONArray("entries") ?: return
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val place = item.optJSONObject("place")?.let(::parsePlace) ?: continue
                val attemptedAt = item.optLong("attemptedAt", -1L)
                if (attemptedAt < 0L) continue
                val succeeded = item.optBoolean("succeeded", false)
                val weather = item.optJSONObject("weather")?.let(::parseWeather)
                if (succeeded && weather == null) continue
                entries[place] = Entry(weather, attemptedAt, succeeded)
            }
            prune()
        } catch (_: Exception) {
            // A missing or damaged cache is the same as no cache.
        }
    }

    private fun parsePlace(json: JSONObject): Place? {
        val place = Place(
            name = json.optString("name").replace(whitespace, " ").trim(),
            latitude = json.optDouble("latitude", Double.NaN),
            longitude = json.optDouble("longitude", Double.NaN),
        )
        return place.takeIf { it.isValid() }
    }

    private fun parseWeather(json: JSONObject): Weather? {
        val days = json.optJSONArray("days")?.let { array ->
            (0 until array.length()).mapNotNull { index -> parseForecastDay(array.optJSONObject(index)) }
        } ?: emptyList()
        val offset = json.optInt("utcOffsetSeconds", 0).takeIf { it in -64_800..64_800 } ?: 0
        val weather = Weather(
            temperature = json.optDouble("temperature", Double.NaN),
            code = json.optInt("code", -1),
            high = json.optDouble("high", Double.NaN),
            low = json.optDouble("low", Double.NaN),
            fetchedAt = json.optLong("fetchedAt", -1L),
            days = days.distinctBy { it.date },
            utcOffsetSeconds = offset,
        )
        return weather.takeIf { WeatherCodec.isValid(it) }
    }

    private fun parseForecastDay(json: JSONObject?): ForecastDay? {
        json ?: return null
        val date = json.opt("date") as? String ?: return null
        val day = ForecastDay(
            date = date,
            code = json.optInt("code", -1),
            high = json.optDouble("high", Double.NaN),
            low = json.optDouble("low", Double.NaN),
        )
        return day.takeIf { WeatherCodec.isValid(it) }
    }

    private fun save() {
        val target = file ?: return
        try {
            val array = JSONArray()
            entries.entries.sortedByDescending { it.value.attemptedAt }.take(MAX_ENTRIES).forEach { (place, entry) ->
                val item = JSONObject()
                    .put("place", JSONObject()
                        .put("name", place.name)
                        .put("latitude", place.latitude)
                        .put("longitude", place.longitude))
                    .put("attemptedAt", entry.attemptedAt)
                    .put("succeeded", entry.succeeded)
                entry.weather?.let { weather ->
                    val days = JSONArray()
                    weather.days.forEach { day ->
                        days.put(JSONObject()
                            .put("date", day.date)
                            .put("code", day.code)
                            .put("high", day.high)
                            .put("low", day.low))
                    }
                    item.put("weather", JSONObject()
                        .put("temperature", weather.temperature)
                        .put("code", weather.code)
                        .put("high", weather.high)
                        .put("low", weather.low)
                        .put("fetchedAt", weather.fetchedAt)
                        .put("utcOffsetSeconds", weather.utcOffsetSeconds)
                        .put("days", days))
                }
                array.put(item)
            }
            val bytes = JSONObject().put("entries", array).toString().encodeToByteArray()
            writeFileAtomically(target, bytes)
        } catch (_: Exception) {
            // A full or read-only disk keeps the in-memory cache.
        }
    }

    private fun forecastUrl(place: Place): String =
        "$FORECAST_URL?latitude=${place.latitude}&longitude=${place.longitude}" +
            "&current=temperature_2m,weather_code" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min" +
            "&timezone=auto&temperature_unit=celsius&forecast_days=5"

    private companion object {
        const val FORECAST_URL = "https://api.open-meteo.com/v1/forecast"
        const val GEOCODING_URL = "https://geocoding-api.open-meteo.com/v1/search?name="
        const val SUCCESS_INTERVAL_MS = 30 * 60 * 1000L
        const val RETRY_INTERVAL_MS = 5 * 60 * 1000L
        const val MAX_SEARCH_LENGTH = 128
        const val MAX_ENTRIES = 16
        val whitespace = Regex("\\s+")
    }
}
