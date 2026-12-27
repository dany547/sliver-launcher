package app.sliver.launcher.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.sliver.core.gesture.Zone

enum class Screen { HOME, DRAWER, HIDDEN, SETTINGS, ONBOARDING, FORECAST }

enum class Page {
    MAIN, STYLE, STYLE_ADVANCED, WALLPAPER, WALLPAPER_SOURCES, WALLPAPER_ADVANCED,
    FONTS, CLOCK_TEXT, LETTER_TEXT, LABEL_TEXT, LIST_TEXT,
    HOME, WEATHER, STATS,
    DRAWER, DRAWER_ADVANCED, TOP_ROW,
    GESTURES, ZONE, ZONE_ADVANCED,
    HIDDEN, HIDDEN_APPS, HIDDEN_LOOK,
    ACCESS, UPDATES, ABOUT;

    /** Pages that exist only for hidden apps and need authentication when it is on. */
    val gated: Boolean get() = this == HIDDEN || this == HIDDEN_APPS || this == HIDDEN_LOOK

    val gestureSettings: Boolean get() = this == GESTURES || this == ZONE || this == ZONE_ADVANCED

    fun isSensitive(requireAuth: Boolean): Boolean = gated || (requireAuth && gestureSettings)
}

data class Route(val page: Page, val zone: Zone = Zone.HOME)

/** What to do once authentication succeeds. */
enum class Destination { HIDDEN_DRAWER, SETTINGS_HIDDEN, UNLOCK, ENABLE_AUTH }

data class AuthRequest(val destination: Destination, val route: Route? = null)

enum class Notice { LOCK_SERVICE, NOTIFICATION_PANEL, NO_SCREEN_LOCK }

/**
 * UI state. It outlives configuration changes but never process death, so an open or unlocked
 * hidden surface or pending authentication is never restored from saved instance state.
 */
class LauncherModel : ViewModel() {
    var screen by mutableStateOf(Screen.HOME)
    var routes by mutableStateOf(listOf(Route(Page.MAIN)))
    var pending: AuthRequest? = null
        set(value) {
            field = value
            pendingWasStopped = false
        }
    var pendingWasStopped = false
        private set
    var unlocked by mutableStateOf(false)
    var focusSearch by mutableStateOf(false)
    var notice by mutableStateOf<Notice?>(null)

    /** Bumped to throw away any open dialog. */
    var epoch by mutableIntStateOf(0)

    fun push(route: Route) {
        routes = routes + route
    }

    fun isSensitive(requireAuth: Boolean): Boolean =
        screen == Screen.HIDDEN || (screen == Screen.SETTINGS && routes.last().page.isSensitive(requireAuth))

    fun back(requireAuth: Boolean) {
        if (screen == Screen.SETTINGS && routes.size > 1) {
            routes = routes.dropLast(1)
            if (routes.none { it.page.isSensitive(requireAuth) }) unlocked = false
        } else {
            home()
        }
    }

    fun home() {
        screen = Screen.HOME
        routes = listOf(Route(Page.MAIN))
        unlocked = false
        focusSearch = false
    }

    fun closeOverlays() {
        home()
        pending = null
        notice = null
        epoch++
    }

    /** Leaving the app: hidden surfaces close, but an authentication in progress is kept. */
    fun onLeave(requireAuth: Boolean) {
        pendingWasStopped = pending != null
        if (screen == Screen.HIDDEN) {
            home()
            epoch++
        }
        unlocked = false
        closeSensitiveSettings(requireAuth)
    }

    fun closeSensitiveSettings(requireAuth: Boolean) {
        if (screen != Screen.SETTINGS) return
        val safeRoutes = routes.takeWhile { !it.page.isSensitive(requireAuth) }
        if (safeRoutes.size != routes.size) {
            routes = safeRoutes.ifEmpty { listOf(Route(Page.MAIN)) }
            epoch++
        }
    }
}
