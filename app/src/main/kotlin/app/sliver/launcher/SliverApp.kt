package app.sliver.launcher

import android.app.Application
import app.sliver.core.model.AppEntry
import app.sliver.launcher.data.AndroidWeatherLocation
import app.sliver.launcher.data.AppRepository
import app.sliver.launcher.data.AppSource
import app.sliver.launcher.data.AutomaticPlaceLocator
import app.sliver.launcher.data.ConfigStore
import app.sliver.launcher.data.DeviceStats
import app.sliver.launcher.data.GitHubUpdater
import app.sliver.launcher.data.LaunchHistory
import app.sliver.launcher.data.PlaceLocator
import app.sliver.launcher.data.Updater
import app.sliver.launcher.data.WallpaperChanger
import app.sliver.launcher.data.WeatherRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Process-wide owners: DataStore allows one instance per file, and the app list survives recreation. */
class SliverApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val configStore by lazy { ConfigStore(File(filesDir, "datastore/config.json"), scope) }

    /** Replaced by tests before the first activity starts. */
    var appSource: AppSource? = null

    /** Built lazily so the application context is attached; tests may replace it. */
    private val defaultWeather by lazy { WeatherRepository(File(filesDir, "weather.json")) }
    private var weatherReplacement: WeatherRepository? = null
    var weatherRepository: WeatherRepository
        get() = weatherReplacement ?: defaultWeather
        set(value) { weatherReplacement = value }

    internal val autoLocationOptIns = MutableStateFlow(0)

    private val defaultPlaceLocator by lazy {
        AutomaticPlaceLocator(
            AndroidWeatherLocation(this),
            weather = { configStore.config.value?.weather },
            update = { transform -> configStore.update { it.copy(weather = transform(it.weather)) } },
            fallbackName = { getString(R.string.weather_current_location) },
        )
    }
    private var placeLocatorReplacement: PlaceLocator? = null
    var placeLocator: PlaceLocator
        get() = placeLocatorReplacement ?: defaultPlaceLocator
        set(value) { placeLocatorReplacement = value }

    private val defaultLaunchHistory by lazy {
        LaunchHistory(File(filesDir, LaunchHistory.FILE_NAME), scope, configStore.config)
    }
    private var launchHistoryReplacement: LaunchHistory? = null
    var launchHistory: LaunchHistory
        get() = launchHistoryReplacement ?: defaultLaunchHistory
        set(value) { launchHistoryReplacement = value }

    var deviceStats: DeviceStats = DeviceStats(this)

    /** Built lazily; tests may replace it. */
    private val defaultWallpaper by lazy {
        WallpaperChanger(this, configSupplier = { configStore.config.value })
    }
    private var wallpaperReplacement: WallpaperChanger? = null
    var wallpaperChanger: WallpaperChanger
        get() = wallpaperReplacement ?: defaultWallpaper
        set(value) { wallpaperReplacement = value }

    private val defaultUpdater by lazy { GitHubUpdater(this) }
    @Volatile private var updaterReplacement: Updater? = null
    var updater: Updater
        get() = updaterReplacement ?: defaultUpdater
        set(value) { updaterReplacement = value }

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            configStore.config.collect { config ->
                if (config != null) {
                    wallpaperChanger.onConfigChanged(config)
                    try {
                        updater.onConfigChanged(config)
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    /** Null until the first load, so that "no apps" is never shown too early. */
    val apps: StateFlow<List<AppEntry>?> by lazy {
        (appSource ?: AppRepository(this)).apps.stateIn(scope, SharingStarted.Eagerly, null)
    }
}
