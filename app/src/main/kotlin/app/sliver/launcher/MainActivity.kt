package app.sliver.launcher

import android.Manifest
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.WallpaperSource
import app.sliver.core.gesture.Action
import app.sliver.core.model.AppEntry
import app.sliver.core.model.AppKey
import app.sliver.launcher.data.AutomaticPlaceLocator
import app.sliver.launcher.data.hasWeatherLocationPermission
import app.sliver.launcher.system.ActionRunner
import app.sliver.launcher.system.HiddenAuth
import app.sliver.launcher.system.HomeRole
import app.sliver.launcher.system.launchNotificationAccessSettings
import app.sliver.launcher.ui.AuthRequest
import app.sliver.launcher.ui.Destination
import app.sliver.launcher.ui.LauncherModel
import app.sliver.launcher.ui.Notice
import app.sliver.launcher.ui.Page
import app.sliver.launcher.ui.Route
import app.sliver.launcher.ui.Screen
import app.sliver.launcher.ui.common.AppActions
import app.sliver.launcher.ui.drawer.AppDrawer
import app.sliver.launcher.ui.home.AutoWeatherLocation
import app.sliver.launcher.ui.home.ForecastScreen
import app.sliver.launcher.ui.home.HomeScreen
import app.sliver.launcher.ui.onboarding.OnboardingScreen
import app.sliver.launcher.ui.settings.SettingsHost
import app.sliver.launcher.ui.settings.SettingsScreen
import app.sliver.launcher.ui.theme.SliverTheme
import app.sliver.launcher.ui.theme.isDark
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val LOCATION_PERMISSION_REQUEST = "locationPermissionRequest"

class MainActivity : FragmentActivity(), AppActions, SettingsHost {
    private val model: LauncherModel by viewModels()
    private val store by lazy { (application as SliverApp).configStore }
    private lateinit var auth: HiddenAuth
    private lateinit var runner: ActionRunner
    private var started by mutableStateOf(false)
    private var drawerSession by mutableIntStateOf(0)
    private var torchJob: Job? = null
    private var watchingScreenOff = false
    private var holdSecureUntilStart by mutableStateOf(false)
    private var secureWindow = false

    // Until the config loads, do not assume authentication is disabled.
    private val requireAuth get() = store.config.value?.hidden?.requireAuth != false

    private val roleRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {}

    private val wallpaperFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(::onWallpaperFolderPicked)
    }

    // Null means no dialog is outstanding; false means the user switched off while it was open.
    private var locationPermissionRequest: Boolean? = null
    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val enable = locationPermissionRequest == true
        locationPermissionRequest = null
        val allowed = granted && hasWeatherLocationPermission()
        if (enable) applyAutoLocation(allowed, denied = !allowed)
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_SCREEN_OFF || !watchingScreenOff) return
            drawerSession++
            if (model.isSensitive(requireAuth) || model.unlocked) holdSecureUntilStart = true
            cancelAuthentication()
            model.onLeave(requireAuth)
            updateScreenOffReceiver(false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState?.containsKey(LOCATION_PERMISSION_REQUEST) == true) {
            locationPermissionRequest = savedInstanceState.getBoolean(LOCATION_PERMISSION_REQUEST)
        }
        // HiddenAuth and the ViewModel keep a request only across configuration changes.
        auth = HiddenAuth(this, ::onAuthResult)
        runner = ActionRunner(this)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        setContent { Content() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        locationPermissionRequest?.let { outState.putBoolean(LOCATION_PERMISSION_REQUEST, it) }
    }

    @Composable
    private fun Content() {
        val app = application as SliverApp
        val loaded by store.config.collectAsStateWithLifecycle()
        val apps by app.apps.collectAsStateWithLifecycle()
        BackHandler(onBack = ::back)
        // Nothing is drawn over the wallpaper until the stored style is known.
        val config = loaded ?: return
        val updater = app.updater
        val updateState by updater.state.collectAsStateWithLifecycle()
        val confirmation = updateState.confirmation
        val authPending = model.pending != null
        LaunchedEffect(confirmation, authPending, started) { maybeStartConfirmation() }
        val darkText = rememberBrightWallpaper() && !config.style.isDark()
        val screen = model.screen
        val epoch = model.epoch
        val showGuide = !config.onboarded || screen == Screen.ONBOARDING
        val route = model.routes.last()
        val sensitive = model.isSensitive(config.hidden.requireAuth)
        val unlocked = model.unlocked
        val foreground = started
        val keepSecure = holdSecureUntilStart
        val lockedRoute = screen == Screen.SETTINGS && sensitive && config.hidden.requireAuth && !unlocked
        SideEffect {
            // Clear protection only after safe content has been committed, never on a
            // screen-off or stop that may still expose the previous frame to Recents.
            if (sensitive || (foreground && !keepSecure)) setSecure(sensitive)
            updateScreenOffReceiver(foreground && (sensitive || unlocked || screen == Screen.DRAWER))
        }
        LaunchedEffect(lockedRoute) {
            if (lockedRoute) model.closeSensitiveSettings(requireAuth)
        }

        if (!showGuide && screen == Screen.SETTINGS && !lockedRoute) AutoWeatherLocation(config)

        SliverTheme(config.style) {
            val lightBackground = if (screen == Screen.HOME) darkText else !config.style.isDark()
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).run {
                    isAppearanceLightStatusBars = lightBackground
                    isAppearanceLightNavigationBars = lightBackground
                }
            }
            // The epoch only rebuilds the content, so a Home press on home does not fade it again.
            FadeIn(
                target = if (showGuide) Screen.ONBOARDING to null else screen to route,
                opaque = showGuide || screen == Screen.SETTINGS,
            ) {
                key(epoch) {
                    if (showGuide) {
                        OnboardingScreen(config, apps, this) {
                            if (config.onboarded) model.home()
                            else edit { it.copy(onboarded = true) }
                        }
                    } else when (screen) {
                        Screen.ONBOARDING -> Unit
                        Screen.HOME -> HomeScreen(
                            apps, config, darkText, this, ::perform,
                            onOpenForecast = { model.screen = Screen.FORECAST },
                            onOpenUpdates = ::openUpdates,
                        )
                        Screen.FORECAST -> ForecastScreen(config) { model.home() }
                        Screen.DRAWER, Screen.HIDDEN -> key(screen) {
                            AppDrawer(
                                apps, config,
                                hidden = screen == Screen.HIDDEN,
                                focusSearch = model.focusSearch,
                                actions = this,
                                activeSession = { activeDrawerSession(screen, epoch) },
                                onAction = ::perform,
                                onSettings = ::openSettings,
                                onSecret = { request(Destination.HIDDEN_DRAWER) },
                            )
                        }
                        Screen.SETTINGS -> key(route) {
                            if (!lockedRoute) SettingsScreen(route, config, apps, unlocked, this)
                        }
                    }
                }
            }
            NoticeDialog()
        }
    }

    /**
     * Short fade; Compose skips it when the system has animations turned off. Between two [opaque]
     * pages the background stays drawn, so the wallpaper never flashes through.
     */
    @Composable
    private fun FadeIn(target: Any, opaque: Boolean, content: @Composable () -> Unit) {
        var previousTarget by remember { mutableStateOf(target) }
        var previousOpaque by remember { mutableStateOf(opaque) }
        val backing = remember(target) { opaque && previousOpaque }
        val alpha = remember(target) { Animatable(if (previousTarget == target) 1f else 0f) }
        SideEffect {
            previousTarget = target
            previousOpaque = opaque
        }
        LaunchedEffect(alpha) { if (alpha.value != 1f) alpha.animateTo(1f, tween(120)) }
        val background = if (backing) Modifier.background(MaterialTheme.colorScheme.background) else Modifier
        Box(Modifier.fillMaxSize().then(background)) {
            key(target) {
                Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value }) { content() }
            }
        }
    }

    @Composable
    private fun NoticeDialog() {
        val notice = model.notice ?: return
        val accessibility = notice != Notice.NO_SCREEN_LOCK
        val (title, text) = when (notice) {
            Notice.LOCK_SERVICE -> R.string.lock_service_off to R.string.lock_explanation
            Notice.NOTIFICATION_PANEL -> R.string.notification_panel_unavailable to R.string.notification_panel_explanation
            Notice.NO_SCREEN_LOCK -> R.string.hidden_auth_title to R.string.hidden_auth_no_screen_lock
        }
        val canShowHelp = accessibility && Build.VERSION.SDK_INT >= 33
        var help by remember(notice) { mutableStateOf(false) }
        fun dismiss() {
            if (help) help = false else model.notice = null
        }
        AlertDialog(
            onDismissRequest = ::dismiss,
            title = { Text(stringResource(if (help) R.string.restricted_help_title else title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (help) {
                        Text(stringResource(R.string.restricted_help_steps) + "\n\n" +
                            stringResource(R.string.restricted_help_missing))
                    } else {
                        Text(stringResource(text))
                        if (canShowHelp) TextButton(onClick = { help = true }) {
                            Text(stringResource(R.string.restricted_help_action))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (help) {
                        help = false
                        openOwnAppInfo()
                    } else {
                        model.notice = null
                        if (accessibility) openAccessibilitySettings() else open(Intent(Settings.ACTION_SECURITY_SETTINGS))
                    }
                }) {
                    Text(stringResource(when {
                        help -> R.string.restricted_app_info_action
                        accessibility -> R.string.accessibility_settings
                        else -> R.string.security_settings
                    }))
                }
            },
            dismissButton = {
                TextButton(onClick = ::dismiss) {
                    Text(stringResource(if (help) R.string.onboarding_back else android.R.string.cancel))
                }
            },
        )
    }

    /** Dark text on home needs a wallpaper that Android reports as bright (Android 12 and later). */
    @Composable
    private fun rememberBrightWallpaper(): Boolean {
        if (Build.VERSION.SDK_INT < 31) return false
        val context = LocalContext.current
        val manager = remember { WallpaperManager.getInstance(context) }
        fun bright(colors: WallpaperColors?) =
            colors != null && colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
        var value by remember { mutableStateOf(false) }
        LifecycleStartEffect(manager) {
            val listener = WallpaperManager.OnColorsChangedListener { colors, which ->
                if (which and WallpaperManager.FLAG_SYSTEM != 0) value = bright(colors)
            }
            manager.addOnColorsChangedListener(listener, Handler(mainLooper))
            value = bright(manager.getWallpaperColors(WallpaperManager.FLAG_SYSTEM))
            onStopOrDispose { manager.removeOnColorsChangedListener(listener) }
        }
        return value
    }

    /** Keeps hidden surfaces out of screenshots and the recents preview. */
    private fun setSecure(secure: Boolean) {
        if (secureWindow == secure) return
        secureWindow = secure
        if (secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!secure)
    }

    private fun updateScreenOffReceiver(watch: Boolean) {
        if (watchingScreenOff == watch) return
        watchingScreenOff = watch
        if (watch) {
            ContextCompat.registerReceiver(
                this, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        } else {
            unregisterReceiver(screenOff)
        }
    }

    private fun protectCurrentSurface() {
        val sensitive = model.isSensitive(requireAuth)
        if (sensitive) setSecure(true)
        updateScreenOffReceiver(started && (sensitive || model.unlocked || model.screen == Screen.DRAWER))
    }

    private fun LauncherConfig?.usesTorch(): Boolean = this?.bindings?.any { it.action == Action.ToggleFlashlight } == true

    override fun onStart() {
        super.onStart()
        holdSecureUntilStart = false
        started = true
        protectCurrentSurface()
        runner.start(store.config.value.usesTorch())
        torchJob = lifecycleScope.launch {
            store.config.map { it.usesTorch() }.distinctUntilChanged().collect(runner::start)
        }
    }

    override fun onPause() {
        drawerSession++
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (!hasFocus) drawerSession++
        super.onWindowFocusChanged(hasFocus)
    }

    private fun activeDrawerSession(screen: Screen, epoch: Int): Int? {
        val session = drawerSession
        return session.takeIf {
            lifecycle.currentState == Lifecycle.State.RESUMED && hasWindowFocus() &&
                model.screen == screen && model.epoch == epoch && model.notice == null && model.pending == null
        }
    }

    override fun onStop() {
        started = false
        torchJob?.cancel()
        torchJob = null
        runner.stop()
        updateScreenOffReceiver(false)
        // The device credential screen can itself stop this activity.
        if (!isChangingConfigurations) model.onLeave(requireAuth)
        super.onStop()
    }

    override fun onDestroy() {
        runner.close()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        cancelAuthentication()
        model.closeOverlays()
    }

    private fun cancelAuthentication() {
        model.pending = null
        auth.cancel()
    }

    private fun perform(action: Action) = execute(action, allowHiddenLaunch = false)

    private fun execute(action: Action, allowHiddenLaunch: Boolean) {
        var launchConfig: LauncherConfig? = null
        if (action is Action.LaunchApp) {
            val config = store.config.value ?: return
            if (action.key in config.hidden.apps && !allowHiddenLaunch) return
            launchConfig = config
        }
        when (val result = runner.run(action)) {
            ActionRunner.Result.Done -> if (action is Action.LaunchApp) {
                cancelAuthentication()
                model.closeOverlays()
                if (action.key !in (launchConfig?.hidden?.apps ?: emptySet())) {
                    (application as SliverApp).launchHistory.record(action.key)
                }
            }
            ActionRunner.Result.NeedsLockService -> model.notice =
                if (action == Action.OpenNotifications) Notice.NOTIFICATION_PANEL else Notice.LOCK_SERVICE
            ActionRunner.Result.Failed -> toast(
                when (action) {
                    Action.LockScreen -> R.string.lock_unavailable
                    is Action.LaunchApp -> R.string.app_unavailable
                    else -> R.string.action_unavailable
                },
            )
            is ActionRunner.Result.Navigate -> navigate(result.action)
        }
    }

    private fun navigate(action: Action) {
        when (action) {
            Action.OpenDrawer, Action.OpenSearch -> {
                model.focusSearch = action == Action.OpenSearch
                model.screen = Screen.DRAWER
            }
            Action.OpenHiddenDrawer -> request(Destination.HIDDEN_DRAWER)
            Action.OpenSettings -> openSettings()
            else -> Unit
        }
    }

    private fun openSettings() {
        cancelAuthentication()
        model.unlocked = false
        model.routes = listOf(Route(Page.MAIN))
        model.screen = Screen.SETTINGS
    }

    private fun openUpdates() {
        cancelAuthentication()
        model.unlocked = false
        model.routes = listOf(Route(Page.MAIN), Route(Page.UPDATES))
        model.screen = Screen.SETTINGS
    }

    private fun maybeStartConfirmation() {
        if (model.pending != null || !started ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        ) return
        val updater = (application as SliverApp).updater
        val intent = updater.state.value.confirmation ?: return
        try {
            updater.confirmationShown()
        } catch (_: Exception) {
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
        }
    }

    /** Goes to [destination], through authentication when the user asked for it. */
    private fun request(destination: Destination, route: Route? = null) {
        if (destination == Destination.UNLOCK && model.screen != Screen.SETTINGS) return
        if (model.pending != null) {
            // Recents can bring our task back without returning a credential result.
            // Only a new request in our focused window can replace that prompt.
            if (!model.pendingWasStopped || !started || !hasWindowFocus()) return
            cancelAuthentication()
        }
        val request = AuthRequest(destination, route)
        val required = destination == Destination.ENABLE_AUTH ||
            (requireAuth && (destination == Destination.HIDDEN_DRAWER || !model.unlocked))
        if (required) {
            drawerSession++
            model.pending = request
            auth.authenticate()
        } else {
            arrive(request, authenticated = false)
        }
    }

    private fun arrive(request: AuthRequest, authenticated: Boolean) {
        when (request.destination) {
            Destination.HIDDEN_DRAWER -> {
                setSecure(true)
                model.focusSearch = false
                model.screen = Screen.HIDDEN
            }
            Destination.SETTINGS_HIDDEN, Destination.ENABLE_AUTH -> {
                val enabling = request.destination == Destination.ENABLE_AUTH
                if (enabling && (model.screen != Screen.SETTINGS || !authenticated)) return
                // Stopping for device credentials may have popped Hidden apps back to Main.
                setSecure(true)
                model.routes = listOf(Route(Page.MAIN), Route(Page.HIDDEN))
                model.screen = Screen.SETTINGS
                if (authenticated) model.unlocked = true
                if (enabling) edit { it.copy(hidden = it.hidden.copy(requireAuth = true)) }
            }
            Destination.UNLOCK -> {
                if (model.screen != Screen.SETTINGS) return
                if ((request.route ?: model.routes.last()).page == Page.MAIN) return
                if (authenticated) model.unlocked = true
                request.route?.let(::pushSettingsRoute)
            }
        }
        protectCurrentSurface()
    }

    private fun onAuthResult(result: HiddenAuth.Result) {
        val request = model.pending ?: return
        model.pending = null
        when (result) {
            HiddenAuth.Result.Authenticated -> arrive(request, authenticated = true)
            HiddenAuth.Result.NoScreenLock -> model.notice = Notice.NO_SCREEN_LOCK
            HiddenAuth.Result.Cancelled -> Unit
            HiddenAuth.Result.Failed -> toast(R.string.auth_failed)
        }
        maybeStartConfirmation()
    }

    // SettingsHost

    override fun edit(transform: (LauncherConfig) -> LauncherConfig) = store.edit(transform)

    override fun open(route: Route) {
        when {
            route.page == Page.HIDDEN -> request(Destination.SETTINGS_HIDDEN)
            model.screen != Screen.SETTINGS -> Unit
            requireAuth && !model.unlocked && route.page.isSensitive(requireAuth = true) ->
                request(Destination.UNLOCK, route)
            else -> pushSettingsRoute(route)
        }
    }

    private fun pushSettingsRoute(route: Route) {
        if (route.page.isSensitive(requireAuth)) setSecure(true)
        model.push(route)
        protectCurrentSurface()
    }

    override fun back() {
        cancelAuthentication()
        model.back(requireAuth)
    }

    override fun requestUnlock() = request(Destination.UNLOCK)

    override fun setRequireAuth(required: Boolean) {
        if (required) request(Destination.ENABLE_AUTH)
        else edit { it.copy(hidden = it.hidden.copy(requireAuth = false)) }
    }

    override fun setAutoLocation(enabled: Boolean) {
        if (!enabled) {
            if (locationPermissionRequest != null) locationPermissionRequest = false
            applyAutoLocation(false)
        } else if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            when {
                locationPermissionRequest != null -> locationPermissionRequest = true
                hasWeatherLocationPermission() -> applyAutoLocation(true)
                else -> {
                    locationPermissionRequest = true
                    // Android suppresses the dialog after permanent denial. Never request on resume.
                    locationPermission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                }
            }
        }
    }

    private fun applyAutoLocation(enabled: Boolean, denied: Boolean = false) {
        val app = application as SliverApp
        (app.placeLocator as? AutomaticPlaceLocator)?.consentChanged(denied)
        edit { it.copy(weather = it.weather.copy(auto = enabled)) }
        if (enabled) app.autoLocationOptIns.value++
    }

    override fun chooseHomeApp() = openSystemSettings {
        // The role request only works when started for a result.
        roleRequest.launch(HomeRole.requestIntent(this))
    }

    override fun openAccessibilitySettings() = open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

    override fun openOwnAppInfo() = open(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
    )

    override fun openUnknownAppSources() {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.fromParts("package", packageName, null),
        )
        try {
            startActivity(intent)
        } catch (_: Exception) {
            openOwnAppInfo()
        }
    }

    override fun openNotificationAccess() = openSystemSettings { launchNotificationAccessSettings() }

    override fun pickWallpaperFolder() {
        try {
            wallpaperFolder.launch(null)
        } catch (_: ActivityNotFoundException) {
            toast(R.string.settings_unavailable)
        } catch (_: SecurityException) {
            toast(R.string.settings_unavailable)
        }
    }

    /** Keeps read access to the picked folder and stores it as a wallpaper source. */
    internal fun onWallpaperFolderPicked(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            toast(R.string.settings_unavailable)
            return
        }
        edit {
            it.copy(
                wallpaper = it.wallpaper.copy(
                    folder = uri.toString(),
                    sources = it.wallpaper.sources + WallpaperSource.FOLDER,
                ),
            )
        }
    }

    override fun openLink(url: String) {
        val uri = runCatching { Uri.parse(url) }.getOrNull()
        if (uri?.scheme != "https" || uri.host.isNullOrBlank()) return
        open(Intent(Intent.ACTION_VIEW, uri))
    }

    override fun startOnboarding() {
        cancelAuthentication()
        if (store.config.value?.onboarded != true) return
        model.home()
        model.screen = Screen.ONBOARDING
    }

    // AppActions

    override fun launch(key: AppKey) = execute(Action.LaunchApp(key), allowHiddenLaunch = model.screen == Screen.HIDDEN)

    private fun userFor(key: AppKey): UserHandle? =
        getSystemService(UserManager::class.java)?.getUserForSerialNumber(key.userSerial)

    override fun appInfo(key: AppKey) {
        val user = userFor(key) ?: return toast(R.string.app_unavailable)
        try {
            getSystemService(LauncherApps::class.java)!!.startAppDetailsActivity(
                android.content.ComponentName(key.packageName, key.className), user, null, null,
            )
        } catch (_: Exception) {
            toast(R.string.settings_unavailable)
        }
    }

    override fun uninstall(key: AppKey) {
        val user = userFor(key) ?: return toast(R.string.app_unavailable)
        try {
            startActivity(
                Intent(Intent.ACTION_DELETE, Uri.fromParts("package", key.packageName, null))
                    .putExtra(Intent.EXTRA_USER, user),
            )
        } catch (_: Exception) {
            toast(R.string.settings_unavailable)
        }
    }

    private fun open(intent: Intent) = openSystemSettings { startActivity(intent) }

    private inline fun openSystemSettings(launch: () -> Unit) {
        try {
            launch()
        } catch (_: ActivityNotFoundException) {
            toast(R.string.settings_unavailable)
        } catch (_: SecurityException) {
            toast(R.string.settings_unavailable)
        }
    }

    private fun toast(message: Int) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
