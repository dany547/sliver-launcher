package app.sliver.launcher.ui.drawer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sliver.core.apps.Surface as AppSurface
import app.sliver.core.apps.autoFolders
import app.sliver.core.apps.BestMatch
import app.sliver.core.apps.bestMatchSuggestion
import app.sliver.core.apps.iconText
import app.sliver.core.apps.letterIndex
import app.sliver.core.apps.matchesSecretWord
import app.sliver.core.apps.searchApps
import app.sliver.core.apps.visibleApps
import app.sliver.core.config.DrawerLayout
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.SortMode
import app.sliver.core.gesture.Action
import app.sliver.core.gesture.Gesture
import app.sliver.core.gesture.Trigger
import app.sliver.core.gesture.Zone
import app.sliver.core.gesture.actionFor
import app.sliver.core.model.AppCategory
import app.sliver.core.model.AppEntry
import app.sliver.core.model.AppKey
import app.sliver.launcher.R
import app.sliver.launcher.system.NotificationDots
import app.sliver.launcher.system.launcherGestures
import app.sliver.launcher.ui.common.AppActions
import app.sliver.launcher.ui.common.AppMenu
import app.sliver.launcher.ui.common.BoundsRef
import app.sliver.launcher.ui.common.Dot
import app.sliver.launcher.ui.common.NoLearnTextInput
import app.sliver.launcher.ui.common.PressGuard
import app.sliver.launcher.ui.common.actionLabel
import app.sliver.launcher.ui.common.appPress
import app.sliver.launcher.ui.common.glyphMap
import app.sliver.launcher.ui.common.hasDot
import app.sliver.launcher.ui.home.effectiveBindings
import app.sliver.launcher.ui.theme.textStyle
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/** Vertical swipes belong to scrolling. */
private val DrawerGestures = Gesture.entries.toSet() -
    setOf(Gesture.SWIPE_UP, Gesture.SWIPE_DOWN, Gesture.TWO_FINGER_UP, Gesture.TWO_FINGER_DOWN)

private data class BestRequest(val id: Int, val query: String, val session: Int, val suggestion: BestMatch)

/**
 * The normal drawer, or the hidden one when [hidden] is set. [apps] is the raw app list
 * (null while loading); everything shown goes through [visibleApps].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppDrawer(
    apps: List<AppEntry>?,
    config: LauncherConfig,
    hidden: Boolean,
    focusSearch: Boolean,
    actions: AppActions,
    activeSession: () -> Int?,
    onAction: (Action) -> Unit,
    onSettings: () -> Unit,
    onSecret: () -> Unit,
) {
    val drawer = if (hidden) config.hidden.drawer ?: config.drawer else config.drawer
    var query by remember { mutableStateOf("") }
    var bestCounter by remember { mutableStateOf(0) }
    var pendingBest by remember { mutableStateOf<BestRequest?>(null) }
    var menu by remember { mutableStateOf<AppEntry?>(null) }
    var selectedFolder by remember { mutableStateOf<AppCategory?>(null) }
    val searchBounds = remember { BoundsRef() }
    val dots by if (config.notificationDots) {
        NotificationDots.apps.collectAsStateWithLifecycle()
    } else {
        remember { mutableStateOf(emptySet<Pair<String, Long>>()) }
    }
    val hasNotifications = stringResource(R.string.has_notifications)
    val scope = rememberCoroutineScope()
    val jumpState = remember { object { var job: Job? = null } }
    val guard = remember { PressGuard() }
    val focus = remember { FocusRequester() }
    val containerFocus = remember { FocusRequester() }
    var searchFocused by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val showSearch = drawer.searchVisible || focusSearch
    val bindings = remember(config) { effectiveBindings(config) }
    val tapBound = actionFor(bindings, Trigger(Zone.DRAWER_SEARCH, Gesture.TAP)) != Action.None
    val drawerActions = remember(bindings, config.hidden.requireAuth) {
        buildList {
            listOf(Zone.DRAWER, Zone.DRAWER_SEARCH).forEach { zone ->
                DrawerGestures.forEach { gesture ->
                    val action = actionFor(bindings, Trigger(zone, gesture))
                    if (action != Action.None && !(action == Action.OpenHiddenDrawer && config.hidden.requireAuth)) add(action)
                }
            }
        }.distinct()
    }
    val accessibilityActions = drawerActions.map { action ->
        CustomAccessibilityAction(actionLabel(action, apps, config)) {
            pendingBest = null
            onAction(action)
            true
        }
    }

    val baseApps = remember(apps, config, hidden) {
        visibleApps(apps.orEmpty(), config, if (hidden) AppSurface.HIDDEN else AppSurface.DRAWER)
    }
    val shown = remember(baseApps, query) { searchApps(baseApps, query) }
    val folderMode = !hidden && config.folders
    val folders = remember(apps, config, folderMode) {
        if (folderMode) autoFolders(apps.orEmpty(), config) else emptyList()
    }
    val activeFolder = if (folderMode && query.isBlank() && selectedFolder != null) {
        folders.firstOrNull { it.category == selectedFolder }
    } else null
    val showingFolderList = folderMode && query.isBlank() && activeFolder == null
    val displayApps = when {
        showingFolderList -> emptyList()
        activeFolder != null -> activeFolder.apps
        else -> shown
    }
    val canShowRail = drawer.letterRail &&
        drawer.sort == SortMode.ALPHABETICAL &&
        query.isBlank() &&
        !folderMode &&
        apps != null &&
        displayApps.isNotEmpty()
    val letters = remember(displayApps, canShowRail) {
        if (canShowRail) letterIndex(displayApps) else emptyList()
    }
    val railVisible = canShowRail && letters.size > 1
    val railSpace = if (railVisible) 44.dp else 0.dp
    val glyphs = remember(config) { config.glyphMap() }

    fun launchApp(key: AppKey) {
        pendingBest = null
        actions.launch(key)
    }

    fun type(text: String) {
        val previous = query
        if (text == previous) return
        if (!hidden && matchesSecretWord(text, config)) {
            query = ""
            pendingBest = null
            onSecret()
            return
        }
        query = text
        if (text.isBlank()) {
            pendingBest = null
            return
        }
        // While the text can still grow into the secret word, nothing launches by itself.
        if (!hidden && config.hidden.secretWord.startsWith(text.trim(), ignoreCase = true)) {
            pendingBest = null
            return
        }
        if (drawer.autoLaunchSingle) {
            searchApps(baseApps, text).singleOrNull()?.let { single ->
                launchApp(single.key)
                return
            }
        }
        val session = activeSession()
        if (!drawer.autoLaunchBest || text.length <= previous.length || session == null || menu != null) {
            pendingBest = null
            return
        }
        val suggestion = bestMatchSuggestion(baseApps, text, drawer.autoLaunchBestChars)
        if (suggestion == null) {
            pendingBest = null
            return
        }
        if (suggestion.waitMs == 0L) {
            launchApp(suggestion.app.key)
            return
        }
        bestCounter += 1
        pendingBest = BestRequest(bestCounter, text, session, suggestion)
    }

    val session = activeSession()
    LaunchedEffect(pendingBest, session, drawer.autoLaunchBest, baseApps, hidden, config.hidden.secretWord) {
        val request = pendingBest ?: return@LaunchedEffect
        if (!drawer.autoLaunchBest || request.session != session) {
            pendingBest = null
            return@LaunchedEffect
        }
        delay(request.suggestion.waitMs)
        if (pendingBest != request) return@LaunchedEffect
        if (!drawer.autoLaunchBest || request.query != query || request.session != activeSession() || menu != null) {
            pendingBest = null
            return@LaunchedEffect
        }
        // Re-check the secret word after the wait in case it changed meanwhile.
        if (!hidden && config.hidden.secretWord.startsWith(request.query.trim(), ignoreCase = true)) {
            pendingBest = null
            return@LaunchedEffect
        }
        launchApp(request.suggestion.app.key)
    }

    LaunchedEffect(showSearch, focusSearch) {
        if (showSearch && (focusSearch || drawer.autoKeyboard)) {
            focus.requestFocus()
            keyboard?.show()
        }
    }
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    fun jump(position: Int) {
        jumpState.job?.cancel()
        val target = position.coerceAtLeast(0)
        jumpState.job = scope.launch {
            if (drawer.layout == DrawerLayout.LIST) listState.scrollToItem(target)
            else gridState.scrollToItem(target)
        }
    }
    BackHandler(enabled = activeFolder != null) { selectedFolder = null }
    LaunchedEffect(query) {
        if (query.isNotBlank()) selectedFolder = null
    }
    LaunchedEffect(query, selectedFolder) {
        listState.scrollToItem(0)
        gridState.scrollToItem(0)
    }
    LaunchedEffect(folders, selectedFolder, query) {
        if (selectedFolder != null && query.isBlank() && folders.none { it.category == selectedFolder }) {
            selectedFolder = null
        }
    }
    LaunchedEffect(listState, gridState) {
        // Only the user's own drags clear the field; programmatic resets when the query changes do not.
        merge(listState.interactionSource.interactions, gridState.interactionSource.interactions)
            .filterIsInstance<DragInteraction.Start>()
            .collect {
                pendingBest = null
                containerFocus.requestFocus()
                keyboard?.hide()
            }
    }
    val imeVisible = WindowInsets.isImeVisible
    var imeShown by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible, searchFocused) {
        if (imeVisible) {
            imeShown = true
        } else if (imeShown) {
            imeShown = false
            if (searchFocused) containerFocus.requestFocus()
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxSize().testTag(if (hidden) "hiddenDrawer" else "drawer")
                .semantics { customActions = accessibilityActions }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Scroll || event.changes.any { it.changedToDownIgnoreConsumed() }) {
                                pendingBest = null
                            }
                        }
                    }
                }
                .launcherGestures(bindings, DrawerGestures, zoneAt = {
                    if (showSearch && searchBounds.rect.contains(it)) Zone.DRAWER_SEARCH else Zone.DRAWER
                }) {
                    pendingBest = null
                    if (!guard.held) onAction(it)
                }
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Box(
                Modifier.size(0.dp).focusRequester(containerFocus).focusable()
                    .clearAndSetSemantics {},
            )
            Row(
                Modifier.fillMaxWidth().padding(start = 28.dp, end = 12.dp, top = 16.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val title = stringResource(if (hidden) R.string.hidden_apps else R.string.drawer_title)
                val headerStyle = config.style.list.textStyle(MaterialTheme.colorScheme.onSurface)
                if (showSearch) {
                    val label = stringResource(if (hidden) R.string.search_hidden else R.string.search)
                    Box(
                        Modifier.weight(1f).heightIn(min = 48.dp)
                            .onGloballyPositioned { searchBounds.rect = it.boundsInRoot() },
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (query.isEmpty()) {
                            Text(label, style = headerStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        val searchField: @Composable () -> Unit = {
                            BasicTextField(
                                query,
                                ::type,
                                Modifier.fillMaxWidth().testTag("search").focusRequester(focus)
                                    .onFocusChanged { searchFocused = it.isFocused }
                                    .semantics { contentDescription = label },
                                singleLine = true,
                                textStyle = headerStyle,
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                                // No autocorrect: the keyboard should not learn or suggest the secret word.
                                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(onGo = {
                                    if (query.isNotBlank()) shown.firstOrNull()?.let { launchApp(it.key) }
                                }),
                            )
                        }
                        if (config.hidden.secretWord.isNotEmpty()) NoLearnTextInput(searchField) else searchField()
                        if (!searchFocused) {
                            SearchCover(
                                waitForMoreTaps = actionFor(bindings, Trigger(Zone.DRAWER_SEARCH, Gesture.DOUBLE_TAP)) != Action.None ||
                                    actionFor(bindings, Trigger(Zone.DRAWER_SEARCH, Gesture.TRIPLE_TAP)) != Action.None,
                                tapBound = tapBound,
                                modifier = Modifier.matchParentSize(),
                                onTap = {
                                    focus.requestFocus()
                                    keyboard?.show()
                                },
                            )
                        }
                    }
                } else {
                    Text(
                        title,
                        Modifier.weight(1f).semantics { heading() },
                        style = headerStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Box(
                    Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) {
                        pendingBest = null
                        onSettings()
                    }
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(R.string.settings),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Light),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            if (!hidden && query.isBlank()) {
                TopRow(apps, config, dots, guard, actions) { menu = it }
            }
            val longLabel = stringResource(R.string.app_options)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val contentModifier = Modifier.fillMaxSize().padding(end = railSpace)
                when {
                    apps == null -> Unit
                    showingFolderList -> {
                        if (folders.isEmpty()) {
                            Text(
                                stringResource(R.string.no_apps),
                                Modifier.padding(horizontal = 28.dp, vertical = 16.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            LazyColumn(
                                contentModifier, listState, PaddingValues(bottom = 24.dp),
                            ) {
                                items(folders, key = { it.category.name }) { folder ->
                                    FolderRow(folder, config, guard) { selectedFolder = folder.category }
                                }
                            }
                        }
                    }
                    displayApps.isEmpty() -> Text(
                        stringResource(
                            when {
                                query.isNotBlank() -> R.string.no_results
                                hidden -> R.string.no_hidden_apps
                                else -> R.string.no_apps
                            },
                        ),
                        Modifier.padding(horizontal = 28.dp, vertical = 16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    drawer.layout == DrawerLayout.LIST -> LazyColumn(
                        contentModifier, listState, PaddingValues(bottom = 24.dp),
                    ) {
                        items(displayApps, key = { it.key.toString() }) { app ->
                            val dot = config.hasDot(app.key, dots)
                            Box(
                                Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                    .appPress(guard, longLabel, { launchApp(app.key) }) { pendingBest = null; menu = app }
                                    .padding(horizontal = 28.dp, vertical = 12.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        app.label,
                                        Modifier.weight(1f, fill = false),
                                        style = config.style.list.textStyle(MaterialTheme.colorScheme.onSurface),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (dot) {
                                        Dot(
                                            color = MaterialTheme.colorScheme.onSurface,
                                            description = hasNotifications,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    else -> BoxWithConstraints(contentModifier) {
                      // Large system fonts need wider cells, or labels break inside words.
                      val fontScale = LocalDensity.current.fontScale
                      val fitting = ((maxWidth - 24.dp) / (48.dp * fontScale)).toInt().coerceAtLeast(3)
                      val columns = if (drawer.showLabels) drawer.columns.coerceAtMost(fitting) else drawer.columns
                      LazyVerticalGrid(
                        GridCells.Fixed(columns), Modifier.fillMaxSize(), gridState,
                        PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
                      ) {
                        items(displayApps, key = { it.key.toString() }) { app ->
                            val glyph = glyphs[app.key]
                            val dot = config.hasDot(app.key, dots)
                            BoxWithConstraints(
                                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                    .appPress(guard, longLabel, { launchApp(app.key) }) { pendingBest = null; menu = app }
                                    .semantics { if (!drawer.showLabels) contentDescription = app.label }
                                    .padding(vertical = 12.dp),
                            ) {
                                val size = min(config.style.icon.sizeDp.dp, maxWidth - 4.dp)
                                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
                                        LetterIcon(iconText(app.label, config.style.icon.letterCount, glyph), config.style.icon, size)
                                        if (dot) {
                                            Dot(
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.align(Alignment.TopEnd),
                                                description = hasNotifications,
                                            )
                                        }
                                    }
                                    if (drawer.showLabels) {
                                        Text(
                                            app.label,
                                            Modifier.fillMaxWidth().padding(top = 8.dp, start = 2.dp, end = 2.dp),
                                            style = config.style.label.textStyle(MaterialTheme.colorScheme.onSurface),
                                            textAlign = TextAlign.Center,
                                            // One word is shortened rather than split across lines.
                                            maxLines = if (app.label.trim().contains(' ')) 2 else 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                      }
                    }
                }
                if (railVisible) {
                    Box(
                        Modifier.align(Alignment.CenterEnd)
                            .padding(end = 12.dp, top = 4.dp, bottom = 4.dp),
                    ) {
                        LetterRail(
                            letters = letters,
                            config = config,
                            modifier = Modifier.width(32.dp).fillMaxHeight(),
                            onTouch = {
                                containerFocus.requestFocus()
                                keyboard?.hide()
                            },
                            onJump = ::jump,
                        )
                    }
                }
            }
        }
    }
    menu?.let { AppMenu(it, config, actions) { menu = null } }
}

/**
 * A text field consumes every touch, which would hide the search zone gestures. Until the field has
 * focus this takes the touches instead, leaves them unconsumed, and focuses the field on a plain tap.
 */
@Composable
private fun SearchCover(
    waitForMoreTaps: Boolean,
    tapBound: Boolean,
    modifier: Modifier,
    onTap: () -> Unit,
) {
    val tap by rememberUpdatedState(onTap)
    Box(
        modifier.testTag("searchCover").pointerInput(waitForMoreTaps, tapBound) {
            coroutineScope {
                val multiTapWindow = viewConfiguration.doubleTapTimeoutMillis
                var pending: Job? = null
                var reset: Job? = null
                var taps = 0
                var lastTapUpTime = 0L
                try {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        pending?.cancel()
                        pending = null
                        reset?.cancel()
                        reset = null
                        if (waitForMoreTaps && taps > 0 && down.uptimeMillis - lastTapUpTime >= multiTapWindow) {
                            taps = 0
                        }
                        val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            waitForUpOrCancellation()
                        }
                        if (up == null) {
                            taps = 0
                            return@awaitEachGesture
                        }
                        // The parent's gesture handler sees the up after us in the Main pass.
                        val final = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == up.id }
                        val inPlace = (up.position - down.position).getDistance() <= viewConfiguration.touchSlop
                        val accepted = !tapBound && inPlace && final != null &&
                            (waitForMoreTaps || !final.isConsumed)
                        if (!accepted) {
                            taps = 0
                            return@awaitEachGesture
                        }
                        if (!waitForMoreTaps) {
                            pending = launch { tap() }
                            return@awaitEachGesture
                        }
                        taps += 1
                        lastTapUpTime = up.uptimeMillis
                        if (taps == 1) {
                            // Focusing at once would hand a second tap to the field and lose a multi-tap gesture.
                            pending = launch {
                                delay(multiTapWindow)
                                taps = 0
                                tap()
                            }
                        } else {
                            // Second and later ups must not schedule a focus; reset only after the window.
                            reset = launch {
                                delay(multiTapWindow)
                                taps = 0
                            }
                        }
                    }
                } finally {
                    pending?.cancel()
                    reset?.cancel()
                }
            }
        },
    )
}
