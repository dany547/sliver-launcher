package app.sliver.launcher.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import app.sliver.core.config.Place
import app.sliver.core.config.WeatherConfig
import app.sliver.core.weather.detectedPlace
import app.sliver.launcher.R
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class LocationStatus { IDLE, WORKING, NO_PERMISSION, LOCATION_OFF, UNAVAILABLE }

interface PlaceLocator {
    val status: StateFlow<LocationStatus>
    suspend fun refresh(force: Boolean = false)
}

internal const val LOCATION_REFRESH_MS = 60 * 60 * 1000L
private const val MAX_FIX_AGE_MS = 5 * 60 * 1000L

internal fun Context.hasWeatherLocationPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

internal data class LocationFix(val latitude: Double, val longitude: Double, val elapsedMs: Long)

internal interface WeatherLocationSource {
    fun hasPermission(): Boolean
    fun isEnabled(): Boolean
    fun lastKnown(): List<LocationFix>
    suspend fun current(): LocationFix?
    suspend fun name(latitude: Double, longitude: Double): String?
}

internal class AutomaticPlaceLocator(
    private val source: WeatherLocationSource,
    private val weather: () -> WeatherConfig?,
    private val update: suspend ((WeatherConfig) -> WeatherConfig) -> Unit,
    private val fallbackName: () -> String,
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val fixTimeoutMs: Long = 15_000,
    private val nameTimeoutMs: Long = 4_000,
) : PlaceLocator {
    private val mutableStatus = MutableStateFlow(LocationStatus.IDLE)
    override val status: StateFlow<LocationStatus> = mutableStatus
    private val mutex = Mutex()
    private val consent = AtomicInteger()
    private data class Attempt(val generation: Int, val time: Long, val result: LocationStatus)
    private var lastAttempt: Attempt? = null

    // Invalidates any result in flight and lets a new opt-in bypass the hourly throttle.
    fun consentChanged(denied: Boolean = false) {
        consent.incrementAndGet()
        mutableStatus.value = if (denied) LocationStatus.NO_PERMISSION else LocationStatus.IDLE
    }

    override suspend fun refresh(force: Boolean) = mutex.withLock {
        val generation = consent.get()
        val initial = weather()?.takeIf { it.auto && it.visible } ?: return@withLock
        val startedAt = now()
        try {
            blocked()?.let {
                mutableStatus.value = it
                return@withLock
            }
            val previous = lastAttempt
            if (!force && previous?.generation == generation && startedAt - previous.time in 0 until LOCATION_REFRESH_MS) {
                mutableStatus.value = if (previous.result == LocationStatus.UNAVAILABLE) previous.result else LocationStatus.IDLE
                return@withLock
            }
            // Count the attempt even if leaving the screen cancels it.
            lastAttempt = Attempt(generation, startedAt, LocationStatus.IDLE)
            mutableStatus.value = LocationStatus.WORKING
            val fix = source.lastKnown().filter(::isRecent).maxByOrNull { it.elapsedMs }
                ?: withTimeoutOrNull(fixTimeoutMs) { source.current() }?.takeIf(::isRecent)
            if (fix == null) {
                finish(generation, startedAt, blocked() ?: LocationStatus.UNAVAILABLE)
                return@withLock
            }
            val latitude = round(fix.latitude * 100) / 100
            val longitude = round(fix.longitude * 100) / 100
            val name = withTimeoutOrNull(nameTimeoutMs) { source.name(latitude, longitude) }
            val unavailable = blocked()
            if (unavailable != null) {
                finish(generation, startedAt, unavailable)
                return@withLock
            }
            currentCoroutineContext().ensureActive()
            update { latest ->
                // The store may have changed while location or geocoding was in flight.
                val active = latest.place
                if (consent.get() != generation || !latest.visible || !latest.auto || active != initial.place) {
                    return@update latest
                }
                if (active != null && (name == null || active.name.trim().equals(name.trim(), ignoreCase = true)) &&
                    isNearby(active, latitude, longitude)
                ) {
                    // A missing name is not evidence that the city changed.
                    if (name == null) latest else latest.detectedPlace(active, remember = true)
                } else {
                    latest.detectedPlace(Place(name ?: fallbackName(), latitude, longitude), remember = name != null)
                }
            }
            finish(generation, startedAt, LocationStatus.IDLE)
        } catch (_: SecurityException) {
            finish(generation, startedAt, blocked() ?: LocationStatus.UNAVAILABLE)
        } catch (_: IllegalArgumentException) {
            finish(generation, startedAt, blocked() ?: LocationStatus.UNAVAILABLE)
        } finally {
            if (consent.get() == generation && mutableStatus.value == LocationStatus.WORKING) {
                mutableStatus.value = LocationStatus.IDLE
            }
        }
    }

    private fun blocked(): LocationStatus? = when {
        !source.hasPermission() -> LocationStatus.NO_PERMISSION
        !source.isEnabled() -> LocationStatus.LOCATION_OFF
        else -> null
    }

    private fun finish(generation: Int, startedAt: Long, result: LocationStatus) {
        if (consent.get() != generation) return
        lastAttempt = Attempt(generation, startedAt, result)
        mutableStatus.value = result
    }

    private fun isRecent(fix: LocationFix): Boolean =
        now() - fix.elapsedMs in 0..MAX_FIX_AGE_MS && fix.latitude in -90.0..90.0 && fix.longitude in -180.0..180.0

    private fun isNearby(place: Place, latitude: Double, longitude: Double): Boolean {
        val deltaLon = (longitude - place.longitude + 540) % 360 - 180
        val scaledLon = deltaLon * cos(Math.toRadians((place.latitude + latitude) / 2))
        return hypot(latitude - place.latitude, scaledLon) * 111.2 <= 5.0
    }
}

@SuppressLint("MissingPermission") // AutomaticPlaceLocator checks and handles revocation during a request.
internal class AndroidWeatherLocation(private val context: Context) : WeatherLocationSource {
    private val manager get() = context.getSystemService(LocationManager::class.java)

    override fun hasPermission() = context.hasWeatherLocationPermission()
    override fun isEnabled() = manager?.isLocationEnabled ?: true

    override fun lastKnown(): List<LocationFix> {
        val manager = manager ?: return emptyList()
        return manager.getProviders(true).mapNotNull { manager.getLastKnownLocation(it)?.fix() }
    }

    override suspend fun current(): LocationFix? {
        val manager = manager ?: return null
        val enabled = manager.getProviders(true)
        val provider = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .firstOrNull { it in enabled } ?: return null
        return if (Build.VERSION.SDK_INT >= 30) {
            suspendCancellableCoroutine { result ->
                val signal = CancellationSignal()
                result.invokeOnCancellation { signal.cancel() }
                manager.getCurrentLocation(provider, signal, context.mainExecutor) { result.resume(it?.fix()) }
            }
        } else {
            legacyFix(manager, provider)
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    private suspend fun legacyFix(manager: LocationManager, provider: String): LocationFix? {
        var listener: LocationListener? = null
        return try {
            suspendCancellableCoroutine { result ->
                listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        if (result.isActive) result.resume(location.fix())
                    }
                    override fun onProviderDisabled(provider: String) {
                        if (result.isActive) result.resume(null)
                    }
                    override fun onProviderEnabled(provider: String) = Unit
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                }
                manager.requestSingleUpdate(provider, checkNotNull(listener), Looper.getMainLooper())
            }
        } finally {
            listener?.let { manager.removeUpdates(it) }
        }
    }

    private fun Location.fix() = LocationFix(latitude, longitude, elapsedRealtimeNanos / 1_000_000L)

    override suspend fun name(latitude: Double, longitude: Double): String? {
        val addresses = try {
            if (Build.VERSION.SDK_INT >= 33) {
                withContext(Dispatchers.IO) {
                    if (!Geocoder.isPresent()) return@withContext null
                    suspendCancellableCoroutine { result ->
                        Geocoder(context, Locale.ENGLISH).getFromLocation(latitude, longitude, 3,
                            object : Geocoder.GeocodeListener {
                                override fun onGeocode(addresses: MutableList<Address>) = result.resume(addresses)
                                override fun onError(errorMessage: String?) = result.resume(null)
                            },
                        )
                    }
                }
            } else {
                legacyAddresses(latitude, longitude)
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: SecurityException) {
            null
        }
        return addresses.orEmpty().firstNotNullOfOrNull { weatherPlaceName(it.locality, it.adminArea, it.countryName) }
    }

    @Suppress("DEPRECATION")
    private suspend fun legacyAddresses(latitude: Double, longitude: Double): List<Address>? =
        suspendCancellableCoroutine { result ->
            // Old Geocoder calls can block without an interrupt API. Keep the caller cancellable.
            legacyGeocoder.dispatch(result.context, Runnable {
                if (!result.isActive) return@Runnable
                val reply = try {
                    if (Geocoder.isPresent()) Geocoder(context, Locale.ENGLISH).getFromLocation(latitude, longitude, 3)
                    else null
                } catch (_: IOException) {
                    null
                } catch (_: IllegalArgumentException) {
                    null
                } catch (_: SecurityException) {
                    null
                }
                result.resume(reply)
            })
        }

    private companion object {
        val legacyGeocoder = Dispatchers.IO.limitedParallelism(1)
    }
}

internal fun weatherPlaceName(locality: String?, region: String?, country: String?): String? {
    if (locality.isNullOrBlank()) return null
    return listOfNotNull(locality, region, country).map(String::trim).filter(String::isNotEmpty)
        .distinctBy { it.lowercase(Locale.ROOT) }.joinToString(", ")
}
