package app.sliver.launcher

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.Place
import app.sliver.core.config.TemperatureUnit
import app.sliver.core.config.WeatherConfig
import app.sliver.core.weather.Weather
import app.sliver.launcher.data.HttpWeatherTransport
import app.sliver.launcher.data.WeatherRepository
import app.sliver.launcher.data.WeatherState
import app.sliver.launcher.data.WeatherTransport
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi")
class WeatherTest {
    @get:Rule val compose = createEmptyComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private val place = Place("Cluj-Napoca, Cluj, Romania", 46.76667, 23.6)
    private val secondPlace = Place("Iași, Iași, Romania", 47.1585, 27.6014)

    private val forecastJson =
        """{"current":{"temperature_2m":7.0,"weather_code":3},""" +
            """"daily":{"temperature_2m_max":[9.0],"temperature_2m_min":[2.0]}}"""

    private val geocodingJson =
        """{"results":[{"name":"Cluj-Napoca","latitude":46.76667,"longitude":23.6,"admin1":"Cluj","country":"Romania"},""" +
            """{"name":"Cluj-Napoca International Airport","latitude":46.78517,"longitude":23.68617,"admin1":"Cluj","country":"Romania"}]}"""

    private class Clock(var value: Long = 1_000_000L) {
        fun now(): Long = value
    }

    private class FakeTransport(private val handler: suspend (String) -> String?) : WeatherTransport {
        val urls = CopyOnWriteArrayList<String>()
        override suspend fun get(url: String): String? {
            urls += url
            return handler(url)
        }
    }

    private class FakeRepository(
        override val state: MutableStateFlow<WeatherState>,
        private val delayMs: () -> Long = { 60_000L },
        private val refreshAction: suspend (Place) -> Unit = {},
    ) : WeatherRepository() {
        override suspend fun refresh(place: Place, force: Boolean) = refreshAction(place)
        override fun nextRefreshDelay(place: Place): Long = delayMs()
    }

    private fun forecast(temp: Double = 7.0, code: Int = 3, high: Double = 9.0, low: Double = 2.0) =
        """{"current":{"temperature_2m":$temp,"weather_code":$code},""" +
            """"daily":{"temperature_2m_max":[$high],"temperature_2m_min":[$low]}}"""

    private fun weatherConfig(
        place: Place? = this.place,
        visible: Boolean = true,
        unit: TemperatureUnit = TemperatureUnit.CELSIUS,
    ) = LauncherConfig(weather = WeatherConfig(visible = visible, place = place, unit = unit))

    private fun responseFor(url: String): String =
        if (url.contains("latitude=${place.latitude}")) forecastJson else forecast(3.0, code = 1, high = 5.0, low = -1.0)

    // WeatherRepository

    @Test
    fun refreshPersistsResultWithPlaceAtomicallyAndReloadsCached() = runBlocking {
        val file = File(temp.root, "weather.json")
        val clock = Clock()
        val transport = FakeTransport { forecastJson }
        val repository = WeatherRepository(file, transport, clock::now)

        repository.refresh(place)

        assertEquals(WeatherState(place, Weather(7.0, 3, 9.0, 2.0, clock.value)), repository.state.value)
        assertEquals(1, transport.urls.size)
        val url = transport.urls.single()
        assertTrue(url.startsWith("https://api.open-meteo.com/v1/forecast?"))
        assertTrue(url.contains("latitude=46.76667"))
        assertTrue(url.contains("longitude=23.6"))
        assertTrue(url.contains("current=temperature_2m,weather_code"))
        assertTrue(url.contains("daily=temperature_2m_max,temperature_2m_min"))
        assertTrue(url.contains("timezone=auto"))
        assertTrue(url.contains("temperature_unit=celsius"))
        assertTrue(file.isFile)
        assertFalse(File(temp.root, "weather.json.tmp").exists())
        assertTrue(file.readText().contains("Cluj-Napoca, Cluj, Romania"))

        val otherTransport = FakeTransport { null }
        val reloaded = WeatherRepository(file, otherTransport, clock::now)
        clock.value += 60_000L
        reloaded.refresh(place)
        assertEquals(place, reloaded.state.value.place)
        assertEquals(Weather(7.0, 3, 9.0, 2.0, 1_000_000L), reloaded.state.value.weather)
        assertTrue(otherTransport.urls.isEmpty())
    }

    @Test
    fun throttleIsPerPlaceAndNewPlaceFetchesAtOnce() = runBlocking {
        val clock = Clock()
        val transport = FakeTransport { url -> responseFor(url) }
        val repository = WeatherRepository(null, transport, clock::now)

        repository.refresh(place)
        assertEquals(1, transport.urls.size)
        clock.value += 60_000L
        repository.refresh(place)
        assertEquals(1, transport.urls.size)

        repository.refresh(secondPlace)
        assertEquals(2, transport.urls.size)
        assertEquals(secondPlace, repository.state.value.place)
        assertEquals(3.0, repository.state.value.weather!!.temperature, 0.0)

        clock.value += 60_000L
        repository.refresh(place)
        assertEquals(2, transport.urls.size)
        assertEquals(place, repository.state.value.place)
        assertEquals(7.0, repository.state.value.weather!!.temperature, 0.0)

        repository.refresh(secondPlace)
        assertEquals(2, transport.urls.size)
        assertEquals(secondPlace, repository.state.value.place)
        assertEquals(3.0, repository.state.value.weather!!.temperature, 0.0)
    }

    @Test
    fun failedRefreshRetriesAfterFiveMinutesAndAcrossRestart() = runBlocking {
        val file = File(temp.root, "weather.json")
        val clock = Clock()
        var failing = true
        val transport = FakeTransport { if (failing) null else forecastJson }
        val repository = WeatherRepository(file, transport, clock::now)

        repository.refresh(place)
        assertEquals(1, transport.urls.size)
        assertNull(repository.state.value.weather)
        assertEquals(5 * 60 * 1000L, repository.nextRefreshDelay(place))

        clock.value += 4 * 60 * 1000L + 59_000L
        repository.refresh(place)
        assertEquals(1, transport.urls.size)
        clock.value += 1_000L
        failing = false
        repository.refresh(place)
        assertEquals(2, transport.urls.size)
        assertEquals(7.0, repository.state.value.weather!!.temperature, 0.0)

        clock.value += 29 * 60 * 1000L
        repository.refresh(place)
        assertEquals(2, transport.urls.size)
        clock.value += 60 * 1000L
        repository.refresh(place)
        assertEquals(3, transport.urls.size)

        val restartFile = File(temp.root, "restart.json")
        val restartClock = Clock(2_000_000L)
        val beforeRestart = WeatherRepository(restartFile, FakeTransport { null }, restartClock::now)
        beforeRestart.refresh(place)

        restartClock.value += 4 * 60 * 1000L + 59_000L
        val tooEarly = FakeTransport { forecastJson }
        WeatherRepository(restartFile, tooEarly, restartClock::now).refresh(place)
        assertTrue(tooEarly.urls.isEmpty())

        restartClock.value += 1_000L
        val afterRetry = FakeTransport { forecastJson }
        val reloaded = WeatherRepository(restartFile, afterRetry, restartClock::now)
        reloaded.refresh(place)
        assertEquals(1, afterRetry.urls.size)
        assertEquals(7.0, reloaded.state.value.weather!!.temperature, 0.0)
    }

    @Test
    fun failedRefreshKeepsOldDataForTheSamePlace() = runBlocking {
        val clock = Clock()
        var response: String? = forecastJson
        val transport = FakeTransport { response }
        val repository = WeatherRepository(null, transport, clock::now)

        repository.refresh(place)
        clock.value += 30 * 60 * 1000L
        response = null
        repository.refresh(place)

        assertEquals(2, transport.urls.size)
        assertEquals(place, repository.state.value.place)
        assertEquals(7.0, repository.state.value.weather!!.temperature, 0.0)
        assertEquals(5 * 60 * 1000L, repository.nextRefreshDelay(place))
    }

    @Test
    fun futureAttemptIsTreatedAsExpired() = runBlocking {
        val clock = Clock(1_000_000L)
        val transport = FakeTransport { forecastJson }
        val repository = WeatherRepository(null, transport, clock::now)

        repository.refresh(place)
        assertEquals(1, transport.urls.size)

        clock.value = 500_000L
        repository.refresh(place)
        assertEquals(2, transport.urls.size)
        assertEquals(500_000L, repository.state.value.weather!!.fetchedAt)
    }

    @Test
    fun changedPlaceNeverShowsWeatherOfTheOldPlace() = runBlocking {
        val clock = Clock()
        val release = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        val transport = WeatherTransport { url ->
            if (url.contains("latitude=${place.latitude}")) {
                forecastJson
            } else {
                secondStarted.complete(Unit)
                release.await()
                forecast(3.0, code = 1, high = 5.0, low = -1.0)
            }
        }
        val repository = WeatherRepository(null, transport, clock::now)

        repository.refresh(place)
        assertEquals(WeatherState(place, Weather(7.0, 3, 9.0, 2.0, clock.value)), repository.state.value)

        val job = launch(Dispatchers.Default) { repository.refresh(secondPlace) }
        withTimeout(5_000) { secondStarted.await() }
        assertEquals(WeatherState(secondPlace, null), repository.state.value)
        release.complete(Unit)
        job.join()
        assertEquals(secondPlace, repository.state.value.place)
        assertEquals(3.0, repository.state.value.weather!!.temperature, 0.0)
    }

    @Test
    fun searchEncodesNameParsesPlacesAndFailsSoftly() = runBlocking {
        val transport = FakeTransport { geocodingJson }
        val repository = WeatherRepository(null, transport, { 1L })

        val places = repository.search("New York")
        assertEquals(2, places!!.size)
        assertEquals("Cluj-Napoca, Cluj, Romania", places[0].name)
        val url = transport.urls.single()
        assertTrue(url.startsWith("https://geocoding-api.open-meteo.com/v1/search?name=New+York&"))
        assertTrue(url.contains("count=8"))
        assertFalse(url.contains("latitude"))

        assertNull(repository.search("   "))
        assertEquals(1, transport.urls.size)

        val failing = WeatherRepository(null, FakeTransport { null }, { 1L })
        assertNull(failing.search("Paris"))

        val malformed = WeatherRepository(null, FakeTransport { "not json" }, { 1L })
        assertEquals(emptyList<Place>(), malformed.search("Paris"))
    }

    @Test
    fun oneNetworkRequestRunsAtATime() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val active = AtomicInteger()
        val maximum = AtomicInteger()
        val transport = object : WeatherTransport {
            override suspend fun get(url: String): String {
                val now = active.incrementAndGet()
                maximum.updateAndGet { maxOf(it, now) }
                try {
                    if (url.contains("geocoding")) {
                        started.complete(Unit)
                        release.await()
                        return geocodingJson
                    }
                    return forecastJson
                } finally {
                    active.decrementAndGet()
                }
            }
        }
        val repository = WeatherRepository(null, transport, { 1L })

        val search = launch(Dispatchers.Default) { repository.search("Cluj") }
        withTimeout(5_000) { started.await() }
        val refresh = launch(Dispatchers.Default) { repository.refresh(place, force = true) }
        delay(100)
        assertNull(repository.state.value.weather)
        release.complete(Unit)
        search.join()
        refresh.join()

        assertEquals(1, maximum.get())
        assertEquals(7.0, repository.state.value.weather!!.temperature, 0.0)
    }

    @Test
    fun cancellingSuspendingTransportStopsAndReleasesTheRepository() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        var suspend = true
        val transport = WeatherTransport { _ ->
            if (suspend) {
                started.complete(Unit)
                suspendCancellableCoroutine<Nothing> { continuation ->
                    continuation.invokeOnCancellation { cancelled.complete(Unit) }
                }
            } else {
                forecastJson
            }
        }
        val repository = WeatherRepository(null, transport, { 1L })
        val job = launch(Dispatchers.Default) { repository.refresh(place) }
        withTimeout(5_000) { started.await() }
        job.cancelAndJoin()
        withTimeout(5_000) { cancelled.await() }
        assertNull(repository.state.value.weather)

        suspend = false
        repository.refresh(place)
        assertEquals(7.0, repository.state.value.weather!!.temperature, 0.0)
    }

    private class BlockingConnection : HttpURLConnection(URL("https://api.open-meteo.com/v1/forecast")) {
        val started = CountDownLatch(1)
        val disconnected = CountDownLatch(1)
        override fun disconnect() {
            disconnected.countDown()
        }
        override fun usingProxy(): Boolean = false
        override fun connect() = Unit
        override fun getResponseCode(): Int = 200
        override fun getContentLengthLong(): Long = -1L
        override fun getInputStream(): InputStream = object : InputStream() {
            override fun read(): Int {
                started.countDown()
                if (!disconnected.await(3, TimeUnit.SECONDS)) throw IOException("read timeout")
                throw IOException("disconnected")
            }
        }
    }

    private class BodyConnection(private val body: String) :
        HttpURLConnection(URL("https://api.open-meteo.com/v1/forecast")) {
        private val bytes = body.encodeToByteArray()
        override fun disconnect() = Unit
        override fun usingProxy(): Boolean = false
        override fun connect() = Unit
        override fun getResponseCode(): Int = 200
        override fun getContentLengthLong(): Long = bytes.size.toLong()
        override fun getInputStream(): InputStream = ByteArrayInputStream(bytes)
    }

    @Test
    fun cancellingBlockingHttpRequestDisconnectsImmediately() = runBlocking {
        val blocking = BlockingConnection()
        val calls = AtomicInteger()
        val transport = object : HttpWeatherTransport() {
            override fun openConnection(url: URL): HttpURLConnection {
                return if (calls.incrementAndGet() == 1) blocking else BodyConnection(forecastJson)
            }
        }
        val repository = WeatherRepository(null, transport, { 1_000_000L })

        val job = launch(Dispatchers.Default) { repository.refresh(place) }
        assertTrue(blocking.started.await(5, TimeUnit.SECONDS))
        val start = System.nanoTime()
        withTimeout(2_000) { job.cancelAndJoin() }
        val elapsedMs = (System.nanoTime() - start) / 1_000_000L
        assertTrue(blocking.disconnected.await(1, TimeUnit.SECONDS))
        assertTrue("Cancellation took $elapsedMs ms", elapsedMs < 1_500L)
        assertNull(repository.state.value.weather)

        repository.refresh(place)
        assertEquals(7.0, repository.state.value.weather!!.temperature, 0.0)
    }

    @Test
    fun concurrentDelayReadsStayValidWhileEntriesChangeAndPrune() = runBlocking {
        val clock = Clock()
        val places = (0 until 20).map { Place("City $it", 1.0 + it, 2.0 + it) }
        val transport = FakeTransport { forecast(3.0, code = 1, high = 5.0, low = -1.0) }
        val repository = WeatherRepository(null, transport, clock::now)
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val reader = launch(Dispatchers.Default) {
            var index = 0
            while (!done.get()) {
                val delay = repository.nextRefreshDelay(places[index % places.size])
                assertTrue(delay in 0L..(30 * 60 * 1000L))
                index++
            }
        }
        val writer = launch(Dispatchers.Default) {
            repeat(8) {
                clock.value += 31 * 60 * 1000L
                for (place in places) repository.refresh(place)
            }
            done.set(true)
        }
        writer.join()
        reader.join()
        assertEquals(places.last(), repository.state.value.place)
    }

    @Test
    fun cancelledHttpCallDoesNotReadBodyAfterConnectReturns() = runBlocking {
        val opened = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reads = AtomicInteger()
        val connection = object : HttpURLConnection(URL("https://api.open-meteo.com/v1/forecast")) {
            override fun disconnect() = Unit
            override fun usingProxy(): Boolean = false
            override fun connect() = Unit
            override fun getResponseCode(): Int {
                reads.incrementAndGet()
                return 200
            }
            override fun getContentLengthLong(): Long = -1L
            override fun getInputStream(): InputStream {
                reads.incrementAndGet()
                return ByteArrayInputStream(forecastJson.encodeToByteArray())
            }
        }
        val transport = object : HttpWeatherTransport() {
            override fun openConnection(url: URL): HttpURLConnection {
                opened.countDown()
                release.await(5, TimeUnit.SECONDS)
                return connection
            }
        }
        val job = launch(Dispatchers.Default) {
            transport.get("https://api.open-meteo.com/v1/forecast")
        }
        assertTrue(opened.await(5, TimeUnit.SECONDS))
        job.cancel()
        release.countDown()
        job.join()
        assertEquals(0, reads.get())
    }

    @Test
    fun cacheIsNotReadByGettersAndLoadsOnTheDispatcher() = runBlocking {
        val file = File(temp.root, "weather.json")
        val clock = Clock()
        WeatherRepository(file, FakeTransport { forecastJson }, clock::now).refresh(place)

        val executor = Executors.newSingleThreadExecutor { Thread(it, "weather-cache") }
        val loader = executor.asCoroutineDispatcher()
        val loaderThread = AtomicReference<String?>()
        val observing = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                executor.execute {
                    loaderThread.set(Thread.currentThread().name)
                    block.run()
                }
            }
        }
        try {
            val transport = FakeTransport { null }
            val loaded = WeatherRepository(file, transport, clock::now, observing)
            assertNull(loaded.state.value.place)
            assertNull(loaded.state.value.weather)

            clock.value += 60_000L
            loaded.refresh(place)
            assertEquals("weather-cache", loaderThread.get())
            assertEquals(place, loaded.state.value.place)
            assertEquals(7.0, loaded.state.value.weather?.temperature ?: Double.NaN, 0.0)
            assertTrue(transport.urls.isEmpty())
        } finally {
            loader.close()
        }
    }

    // WeatherLine

    @Test
    fun weatherLineShowsThinTextAndTalkBackSentence() {
        val transport = FakeTransport { forecastJson }
        sliver().weatherRepository = WeatherRepository(null, transport, { System.currentTimeMillis() })
        startHome(weatherConfig()).use {
            compose.awaitTag("home")
            compose.awaitText("7° Cloudy  9° / 2°")
            compose.onNodeWithContentDescription("7 degrees, Cloudy, high 9 degrees, low 2 degrees.")
                .assertIsDisplayed()
            assertTrue(transport.urls.single().startsWith("https://api.open-meteo.com/v1/forecast?"))
        }
    }

    @Test
    fun weatherLineConvertsToFahrenheitForDisplay() {
        sliver().weatherRepository = WeatherRepository(
            null, FakeTransport { forecastJson }, { System.currentTimeMillis() },
        )
        startHome(weatherConfig(unit = TemperatureUnit.FAHRENHEIT)).use {
            compose.awaitTag("home")
            compose.awaitText("45° Cloudy  48° / 36°")
            compose.onNodeWithContentDescription("45 degrees, Cloudy, high 48 degrees, low 36 degrees.")
                .assertIsDisplayed()
        }
    }

    @Test
    fun weatherLineHidesDataOlderThanSixHours() {
        val old = System.currentTimeMillis() - 7 * 60 * 60 * 1000L
        val state = MutableStateFlow(WeatherState(place, Weather(7.0, 3, 9.0, 2.0, old)))
        sliver().weatherRepository = FakeRepository(state)
        startHome(weatherConfig()).use {
            compose.awaitTag("home")
            compose.waitForIdle()
            compose.onNodeWithText("7° Cloudy  9° / 2°").assertDoesNotExist()
        }
    }

    @Test
    fun weatherLineHidesFutureWeatherData() {
        val future = System.currentTimeMillis() + 60 * 60 * 1000L
        val state = MutableStateFlow(WeatherState(place, Weather(7.0, 3, 9.0, 2.0, future)))
        sliver().weatherRepository = FakeRepository(state)
        startHome(weatherConfig()).use {
            compose.awaitTag("home")
            compose.waitForIdle()
            compose.onNodeWithText("7° Cloudy  9° / 2°").assertDoesNotExist()
        }
    }

    @Test
    fun weatherLineNeverDrawsWeatherFromAnotherOrNullPlace() {
        val state = MutableStateFlow(
            WeatherState(place = null, weather = Weather(7.0, 3, 9.0, 2.0, System.currentTimeMillis())),
        )
        sliver().weatherRepository = FakeRepository(state)
        startHome(weatherConfig()).use {
            compose.awaitTag("home")
            compose.waitForIdle()
            compose.onNodeWithText("7° Cloudy  9° / 2°").assertDoesNotExist()

            state.value = WeatherState(
                place = secondPlace,
                weather = Weather(7.0, 3, 9.0, 2.0, System.currentTimeMillis()),
            )
            compose.waitForIdle()
            compose.onNodeWithText("7° Cloudy  9° / 2°").assertDoesNotExist()

            state.value = WeatherState(
                place = place,
                weather = Weather(7.0, 3, 9.0, 2.0, System.currentTimeMillis()),
            )
            compose.awaitText("7° Cloudy  9° / 2°")
        }
    }

    @Test
    fun noPlaceAndHiddenWeatherMakeNoNetworkCall() {
        val transport = FakeTransport { forecastJson }
        sliver().weatherRepository = WeatherRepository(null, transport, { System.currentTimeMillis() })
        startHome(weatherConfig(place = null)).use {
            compose.awaitTag("home")
            compose.waitForIdle()
            assertTrue(transport.urls.isEmpty())
            compose.onNodeWithText("7° Cloudy  9° / 2°").assertDoesNotExist()
        }
    }

    @Test
    fun hiddenWeatherWithPlaceMakesNoNetworkCall() {
        val transport = FakeTransport { forecastJson }
        sliver().weatherRepository = WeatherRepository(null, transport, { System.currentTimeMillis() })
        startHome(weatherConfig(visible = false)).use {
            compose.awaitTag("home")
            compose.waitForIdle()
            assertTrue(transport.urls.isEmpty())
            compose.onNodeWithText("7° Cloudy  9° / 2°").assertDoesNotExist()
        }
    }

    @Test
    fun weatherLineRetriesWhileHomeIsVisible() {
        val calls = AtomicInteger()
        val state = MutableStateFlow<WeatherState>(WeatherState(place, null))
        val repository = FakeRepository(
            state,
            delayMs = { if (calls.get() == 1) 0L else 60_000L },
            refreshAction = { requested ->
                if (calls.incrementAndGet() == 2) {
                    state.value = WeatherState(
                        requested,
                        Weather(7.0, 3, 9.0, 2.0, System.currentTimeMillis()),
                    )
                }
            },
        )
        sliver().weatherRepository = repository
        startHome(weatherConfig()).use {
            compose.awaitTag("home")
            compose.awaitText("7° Cloudy  9° / 2°")
            assertTrue(calls.get() >= 2)
        }
    }

    @Test
    fun weatherRefreshesWhenHomeStartsAndAgainAfterRestart() {
        val calls = AtomicInteger()
        val state = MutableStateFlow<WeatherState>(WeatherState(place, null))
        sliver().weatherRepository = FakeRepository(state, refreshAction = { calls.incrementAndGet() })
        startHome(weatherConfig()).use { controller ->
            compose.awaitTag("home")
            compose.waitUntil(5_000) { calls.get() >= 1 }
            val started = calls.get()
            controller.pause().stop()
            compose.waitForIdle()
            assertEquals(started, calls.get())
            controller.restart().start().resume().visible()
            compose.waitUntil(5_000) { calls.get() > started }
        }
    }
}
