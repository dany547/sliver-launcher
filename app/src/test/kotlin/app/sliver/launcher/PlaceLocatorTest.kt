package app.sliver.launcher

import app.sliver.core.config.Place
import app.sliver.core.config.WeatherConfig
import app.sliver.core.weather.choosePlace
import app.sliver.launcher.data.AutomaticPlaceLocator
import app.sliver.launcher.data.LOCATION_REFRESH_MS
import app.sliver.launcher.data.LocationFix
import app.sliver.launcher.data.LocationStatus
import app.sliver.launcher.data.WeatherLocationSource
import app.sliver.launcher.data.weatherPlaceName
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaceLocatorTest {
    private val city = "Cluj-Napoca, Cluj, Romania"
    private val original = Place(city, 46.77, 23.60)

    private inner class Fixture {
        var now = 1_000_000L
        var weather = WeatherConfig(auto = true)
        var permission = true
        var enabled = true
        var cached = emptyList<LocationFix>()
        var current: suspend () -> LocationFix? = { fix() }
        var name: suspend () -> String? = { city }
        var reads = 0
        var requests = 0
        val geocoded = mutableListOf<Pair<Double, Double>>()
        val source = object : WeatherLocationSource {
            override fun hasPermission() = permission
            override fun isEnabled() = enabled
            override fun lastKnown(): List<LocationFix> {
                reads++
                return cached
            }
            override suspend fun current(): LocationFix? {
                requests++
                return this@Fixture.current()
            }
            override suspend fun name(latitude: Double, longitude: Double): String? {
                geocoded.add(latitude to longitude)
                return this@Fixture.name()
            }
        }
        val locator = AutomaticPlaceLocator(source, { weather }, { weather = it(weather) }, { "Current location" },
            now = { now }, fixTimeoutMs = 100, nameTimeoutMs = 100)
        fun fix(age: Long = 0) = LocationFix(46.765432, 23.604321, now - age)
    }

    @Test
    fun freshCachedFixWinsAndCoordinatesAreRoundedBeforeNamingOrSaving() = runBlocking {
        val f = Fixture()
        f.cached = listOf(LocationFix(30.0, 30.0, f.now - 200), f.fix(100))
        f.locator.refresh()
        assertEquals(0, f.requests)
        assertEquals(listOf(46.77 to 23.60), f.geocoded)
        assertEquals(original, f.weather.place)
        assertEquals(listOf(original), f.weather.places)
        assertEquals(LocationStatus.IDLE, f.locator.status.value)
    }

    @Test
    fun staleCacheAndFutureFixAreIgnoredAndOnlyOneFixIsRequested() = runBlocking {
        val f = Fixture()
        f.cached = listOf(f.fix(6 * 60_000L), f.fix(-1))
        f.current = { f.fix(8 * 60_000L) }
        f.locator.refresh()
        assertEquals(1, f.requests)
        assertEquals(emptyList<Pair<Double, Double>>(), f.geocoded)
        assertEquals(null, f.weather.place)
        assertEquals(LocationStatus.UNAVAILABLE, f.locator.status.value)
    }

    @Test
    fun refreshRequiresOptInAndVisibleWeatherAndThrottlesUnlessForced() = runBlocking {
        val f = Fixture()
        f.weather = f.weather.copy(auto = false)
        f.locator.refresh(force = true)
        f.weather = f.weather.copy(auto = true, visible = false)
        f.locator.refresh(force = true)
        assertEquals(0, f.reads)
        f.weather = f.weather.copy(visible = true)
        f.locator.refresh()
        f.now += LOCATION_REFRESH_MS - 1
        f.locator.refresh()
        assertEquals(1, f.requests)
        f.now++
        f.locator.refresh()
        assertEquals(2, f.requests)
        f.locator.refresh(force = true)
        assertEquals(3, f.requests)
        f.locator.consentChanged()
        f.locator.refresh()
        assertEquals(4, f.requests)
    }

    @Test
    fun revokedPermissionAndLocationOffAreReportedEvenDuringCooldown() = runBlocking {
        val f = Fixture()
        f.locator.refresh()
        f.permission = false
        f.locator.refresh()
        assertEquals(LocationStatus.NO_PERMISSION, f.locator.status.value)
        f.permission = true
        f.enabled = false
        f.locator.refresh()
        assertEquals(LocationStatus.LOCATION_OFF, f.locator.status.value)
        assertEquals(1, f.requests)
        assertEquals(original, f.weather.place)
    }

    @Test
    fun timeoutAndNoProviderLeaveTheLastPlaceAndHistoryAlone() = runBlocking {
        val f = Fixture()
        val initial = f.weather.copy(place = original, places = listOf(original))
        f.weather = initial
        f.current = { awaitCancellation() }
        f.locator.refresh()
        assertEquals(LocationStatus.UNAVAILABLE, f.locator.status.value)
        assertEquals(initial, f.weather)
        f.current = { null }
        f.locator.refresh(force = true)
        assertEquals(LocationStatus.UNAVAILABLE, f.locator.status.value)
        assertEquals(initial, f.weather)
    }

    @Test
    fun unnameableFixAndGeocoderTimeoutUseAnUnrememberedFallback() = runBlocking {
        val f = Fixture()
        f.weather = f.weather.copy(places = listOf(original))
        f.name = { null }
        f.locator.refresh()
        val fallback = original.copy(name = "Current location")
        assertEquals(fallback, f.weather.place)
        assertEquals(listOf(original), f.weather.places)
        f.weather = f.weather.copy(place = null)
        f.name = { awaitCancellation() }
        f.locator.refresh(force = true)
        assertEquals(fallback, f.weather.place)
        assertEquals(listOf(original), f.weather.places)
        assertEquals("Iași, Romania", weatherPlaceName(" Iași ", "IAȘI", "Romania"))
        assertEquals(city, weatherPlaceName("Cluj-Napoca", "Cluj", "Romania"))
        assertEquals(null, weatherPlaceName(" ", "Cluj", "Romania"))
    }

    @Test
    fun missingGeocoderNameKeepsANearbyActivePlaceExactlyAsItWas() = runBlocking {
        val f = Fixture()
        val active = original.copy(latitude = 46.75, longitude = 23.61)
        val initial = f.weather.copy(place = active, places = listOf(original))
        f.weather = initial
        f.name = { null }
        f.locator.refresh()
        assertEquals(initial, f.weather)
        f.name = { awaitCancellation() }
        f.locator.refresh(force = true)
        assertEquals(initial, f.weather)
    }

    @Test
    fun missingGeocoderNameFarFromTheActivePlaceUsesAnUnrememberedFallback() = runBlocking {
        val f = Fixture()
        f.weather = f.weather.copy(place = original, places = listOf(original))
        f.current = { f.fix().copy(latitude = 46.85) }
        f.name = { null }
        f.locator.refresh()
        assertEquals(original.copy(name = "Current location", latitude = 46.85), f.weather.place)
        assertEquals(listOf(original), f.weather.places)
    }

    @Test
    fun jitterWithTheSameNameKeepsTheExactActivePlace() = runBlocking {
        val f = Fixture()
        val active = original.copy(latitude = 46.75, longitude = 23.61)
        f.weather = f.weather.copy(place = active, places = listOf(active))
        f.locator.refresh()
        assertEquals(active, f.weather.place)
        assertEquals(listOf(active), f.weather.places)
        f.current = { f.fix().copy(latitude = 46.85) }
        f.locator.refresh(force = true)
        assertEquals(original.copy(latitude = 46.85), f.weather.place)
        assertEquals(listOf(active), f.weather.places)
    }

    @Test
    fun lateResultsCannotOverwriteManualChoiceOrAnOffOnCycle() = runBlocking {
        val f = Fixture()
        val manual = Place("Bucharest, Romania", 44.43, 26.10)
        f.name = { f.weather = f.weather.choosePlace(manual); city }
        f.locator.refresh()
        assertEquals(WeatherConfig().choosePlace(manual), f.weather)

        f.weather = f.weather.copy(auto = true)
        f.name = { f.weather = f.weather.copy(auto = false); city }
        f.locator.refresh(force = true)
        assertEquals(WeatherConfig().choosePlace(manual), f.weather)

        f.weather = f.weather.copy(auto = true)
        f.name = { f.locator.consentChanged(); f.locator.consentChanged(); city }
        f.locator.refresh(force = true)
        assertEquals(manual, f.weather.place)
        assertEquals(listOf(manual), f.weather.places)
    }

    @Test
    fun cancellationReleasesTheRequestAndNeverWritesAFix() = runBlocking {
        val f = Fixture()
        val entered = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        f.current = {
            entered.complete(Unit)
            try { awaitCancellation() } finally { cancelled.complete(Unit) }
        }
        val refresh = launch { f.locator.refresh() }
        entered.await()
        refresh.cancelAndJoin()
        cancelled.await()
        f.locator.refresh()
        assertEquals(1, f.requests)
        assertEquals(null, f.weather.place)
        assertEquals(LocationStatus.IDLE, f.locator.status.value)
    }
}
