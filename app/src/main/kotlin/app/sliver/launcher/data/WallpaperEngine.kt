package app.sliver.launcher.data

import android.content.Context
import android.graphics.Bitmap
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.WallpaperConfig
import app.sliver.core.config.WallpaperSource
import app.sliver.core.config.WallpaperStyle
import app.sliver.core.config.WallpaperTarget
import app.sliver.core.config.WallpaperTone
import app.sliver.core.wallpaper.CommonsSizing
import app.sliver.core.wallpaper.WallpaperArt
import app.sliver.core.wallpaper.WallpaperCandidate
import app.sliver.core.wallpaper.WallpaperGeometry
import app.sliver.core.wallpaper.WallpaperLimits
import app.sliver.core.wallpaper.WallpaperParsing
import app.sliver.core.wallpaper.WallpaperPool
import app.sliver.core.wallpaper.WallpaperQueries
import app.sliver.core.wallpaper.WallpaperRotation
import app.sliver.core.wallpaper.WallpaperSearchCursor
import app.sliver.core.wallpaper.WallpaperToneJudge
import app.sliver.launcher.system.WallpaperJob
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal class WallpaperEngine(
    private val context: Context,
    private val deps: WallpaperDeps,
    private val configSupplier: (() -> LauncherConfig?)? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + deps.dispatcher)
    private val mutex = Mutex()
    private val store = WallpaperStore(deps.baseDir)
    private val _state = MutableStateFlow(WallpaperState())
    val state: StateFlow<WallpaperState> = _state.asStateFlow()

    @Volatile
    private var config: LauncherConfig? = null

    private val requests = Any()
    private var initialConfig: LauncherConfig? = null
    private var pendingDebounce: Job? = null
    private var manual: Job? = null
    private var active: Job? = null
    private var generatedNonce = Random.nextLong()
    private var loaded = false
    private var snapshot = WallpaperStore.Snapshot()

    init {
        scope.launch {
            mutex.withLock { ensureLoaded() }
        }
    }

    fun next() {
        synchronized(requests) {
            if (manual?.isCompleted == false || active?.isCompleted == false) return
            val job = scope.launch(start = CoroutineStart.LAZY) {
                mutex.withLock {
                    val current = resolveConfig()
                    prepare(current)
                    change(current, manualNext = true, fromPendingJob = false)
                }
            }
            manual = job
            job.start()
        }
    }

    fun runScheduled(pendingOnly: Boolean, onFinished: (retry: Boolean) -> Unit): Job {
        var retry = false
        val job = scope.launch(start = CoroutineStart.LAZY) {
            // A recovery job can become eligible while the live debounce still owns this request.
            var waitedForDebounce = false
            while (true) {
                val debounce = mutex.withLock {
                    val current = resolveConfig()
                    synchronized(requests) { pendingDebounce?.takeUnless { it.isCompleted } }
                        ?.let { return@withLock it }
                    prepare(current)
                    if (!current.wallpaper.enabled) return@launch
                    // The live attempt already reported the failure; don't repeat it immediately.
                    if (waitedForDebounce && snapshot.targetPending && snapshot.error == WallpaperError.FAILED) return@launch
                    if (!snapshot.hasPending && (pendingOnly || snapshot.changedAt?.let(::dayOf) == dayOf(deps.clock()))) {
                        return@launch
                    }
                    retry = change(current, manualNext = false, fromPendingJob = pendingOnly)
                    return@launch
                }
                debounce.join()
                waitedForDebounce = true
            }
        }
        job.invokeOnCompletion { cause -> onFinished(cause == null && retry) }
        job.start()
        return job
    }

    fun onConfigChanged(newConfig: LauncherConfig) {
        synchronized(requests) {
            val old = config
            val initial = initialConfig ?: newConfig.also { initialConfig = it }
            config = newConfig
            if (old != null && sameRequest(old, newConfig)) return
            if (old != null) {
                active?.cancel()
                manual?.cancel()
            }
            pendingDebounce?.cancel()
            WallpaperJob.schedule(context, newConfig.wallpaper)
            pendingDebounce = scope.launch {
                // Persist the intent before waiting for a burst of settings changes to settle.
                mutex.withLock {
                    ensureLoaded()
                    if (snapshot.configKey == null && old != null) prepare(initial)
                    prepare(newConfig)
                    if (snapshot.targetPending && snapshot.imageCached) {
                        // Keep a network-free recovery job in case the process dies during debounce.
                        val local = newConfig.wallpaper.copy(sources = setOf(WallpaperSource.GENERATED))
                        WallpaperJob.schedulePending(context, local, "target:${configKey(newConfig)}")
                    }
                    if (old == null && !snapshot.targetPending) {
                        if (snapshot.pending && !allSourcesBlockedLong(newConfig)) {
                            WallpaperJob.schedulePending(context, newConfig.wallpaper, configKey(newConfig))
                        } else if (!snapshot.hasPending) {
                            WallpaperJob.cancelPending(context)
                        }
                        return@launch
                    }
                }
                delay(deps.debounceMs)
                mutex.withLock {
                    if (snapshot.hasPending) change(newConfig, manualNext = false, fromPendingJob = false)
                    else WallpaperJob.cancelPending(context)
                }
            }
        }
    }

    // Keep the persisted key format: an upgrade alone is not a new request.
    private fun configKey(config: LauncherConfig, target: WallpaperTarget? = config.wallpaper.target): String = with(config.wallpaper) {
        JSONArray(listOf(enabled, sources.map { it.name }.sorted().joinToString(","), style.name,
            query.trim().takeIf { style == WallpaperStyle.CUSTOM }, tone.name, target?.name,
            config.style.theme.name.takeIf { tone == WallpaperTone.AUTO }, folder)).toString()
    }

    private fun sameRequest(first: LauncherConfig, second: LauncherConfig): Boolean =
        first.wallpaper.wifiOnly == second.wallpaper.wifiOnly && configKey(first) == configKey(second)

    private suspend fun prepare(current: LauncherConfig) {
        currentCoroutineContext().ensureActive()
        ensureLoaded()
        val key = configKey(current)
        val wifiOnly = current.wallpaper.wifiOnly
        val previousKey = snapshot.configKey
        if (previousKey == key) {
            if (snapshot.wifiOnly != wifiOnly) {
                val otherChange = snapshot.wifiOnly != null && snapshot.targetPending
                updateSnapshot(snapshot.copy(
                    wifiOnly = wifiOnly,
                    pending = snapshot.pending || otherChange,
                    targetPending = snapshot.targetPending && !otherChange,
                ))
            }
            return
        }
        val previous = previousKey?.let {
            try { JSONArray(it) } catch (_: JSONException) { null }
        }
        val previousTarget = WallpaperTarget.entries.firstOrNull { it.name == previous?.optString(TARGET_INDEX) }
        val target = current.wallpaper.target
        val onlyTarget = previousTarget != null && previousTarget != target &&
            (snapshot.wifiOnly == null || snapshot.wifiOnly == wifiOnly) &&
            previous?.put(TARGET_INDEX, JSONObject.NULL)?.toString() == configKey(current, target = null)
        val enabled = current.wallpaper.enabled
        // Older snapshots can only tell us the previous setting, not which screens were set.
        val applied = snapshot.appliedTarget ?: previousTarget.takeUnless { snapshot.pending }
        updateSnapshot(snapshot.copy(
            configKey = key,
            wifiOnly = wifiOnly,
            appliedTarget = applied,
            pending = enabled && previousKey != null && (snapshot.pending || !onlyTarget),
            targetPending = enabled && onlyTarget && !snapshot.pending &&
                applied != target && applied != WallpaperTarget.BOTH,
        ))
    }

    private suspend fun change(current: LauncherConfig, manualNext: Boolean, fromPendingJob: Boolean): Boolean {
        val job = currentCoroutineContext()[Job]!!
        synchronized(requests) {
            job.ensureActive()
            ensureCurrent(current)
            active = job
        }
        try {
            val wasTargetPending = snapshot.targetPending
            val retry = performChange(current, manualNext)
            if (snapshot.pending && retry && (!fromPendingJob || wasTargetPending)) {
                WallpaperJob.schedulePending(context, current.wallpaper, configKey(current))
            } else if (!fromPendingJob) {
                WallpaperJob.cancelPending(context)
            }
            return retry
        } finally {
            synchronized(requests) {
                if (active === job) active = null
                if (manual === job) manual = null
                // Don't show an idle UI until a new manual request can actually start.
                _state.value = _state.value.copy(working = false)
            }
        }
    }

    private fun ensureCurrent(current: LauncherConfig) {
        val latest = configSupplier?.invoke() ?: config
        if (latest != null && !sameRequest(latest, current)) throw CancellationException("Wallpaper settings changed")
    }

    private suspend fun resolveConfig(): LauncherConfig {
        configSupplier?.invoke()?.let { return it }
        config?.let { return it }
        if (configSupplier != null) {
            repeat(CONFIG_WAIT_STEPS) {
                delay(CONFIG_WAIT_MS)
                configSupplier.invoke()?.let { return it }
            }
        }
        return LauncherConfig()
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val persisted = store.load()
        snapshot = persisted
        if (!_state.value.working) {
            _state.value = _state.value.copy(
                credit = persisted.credit,
                changedAt = persisted.changedAt,
                error = persisted.error,
            )
        }
    }

    private suspend fun ensureCanSet(config: LauncherConfig) {
        val job = currentCoroutineContext()[Job]!!
        synchronized(requests) {
            job.ensureActive()
            ensureCurrent(config)
        }
    }

    private fun wallpaperIdentity(): String? = try {
        deps.wallpaperIdentity?.invoke()
    } catch (_: Exception) {
        null
    }

    private suspend fun performChange(config: LauncherConfig, manualNext: Boolean): Boolean {
        val previous = _state.value
        _state.value = previous.copy(working = true, error = null)
        try {
            val target = config.wallpaper.target
            if (!manualNext && snapshot.targetPending) {
                // If storage was unwritable, both the old JPEG and its old snapshot may survive.
                val sameWallpaper = deps.wallpaperIdentity == null ||
                    (snapshot.wallpaperIdentity != null && snapshot.wallpaperIdentity == wallpaperIdentity())
                val bitmap = if (snapshot.imageCached && sameWallpaper) store.loadCurrentImage() else null
                if (bitmap != null) {
                    try {
                        ensureCanSet(config)
                        deps.setWallpaper(bitmap, target)
                    } finally {
                        bitmap.recycle()
                    }
                    // The cached bitmap is already the current image; don't re-encode it.
                    updateSnapshot(snapshot.copy(
                        appliedTarget = target, targetPending = false, error = null,
                        wallpaperIdentity = wallpaperIdentity(),
                    ))
                    return false
                }
                updateSnapshot(snapshot.copy(imageCached = false, targetPending = false, pending = true))
            }
            val result = findImage(config, ignoreWifi = manualNext)
            currentCoroutineContext().ensureActive()
            val picked = when (result) {
                is SourceResult.Failure -> return recordError(
                    previous, result.error, result.retry,
                    keepPending = result.blockedUntil != null && config.wallpaper.enabled,
                )
                is SourceResult.Success -> result.picked
            }
            val hadImage = snapshot.imageCached
            // Invalidate before setting: a death between the platform call and the cache write
            // must not allow the old file to be reused. Restore it only if the set fails.
            if (hadImage) updateSnapshot(snapshot.copy(imageCached = false))
            var applied = false
            try {
                ensureCanSet(config)
                // WallpaperManager is synchronous; an already-started platform set cannot be withdrawn.
                deps.setWallpaper(picked.bitmap, target)
                applied = true
            } finally {
                if (!applied && hadImage) updateSnapshot(snapshot.copy(imageCached = true))
            }
            val identity = wallpaperIdentity()
            val imageCached = store.saveCurrentImage(picked.bitmap)
            picked.onApplied()
            val now = deps.clock()
            val current = snapshot
            val recent = picked.recentKey?.let { key ->
                (listOf(key) + current.recent.filterNot { it == key }).take(WallpaperLimits.MAX_RECENT)
            } ?: current.recent
            val updated = current.copy(
                credit = picked.credit, changedAt = now, error = picked.warning, recent = recent, pending = false,
                appliedTarget = target, targetPending = false, imageCached = imageCached, wallpaperIdentity = identity,
            )
            updateSnapshot(updated)
            _state.value = WallpaperState(working = true, credit = updated.credit, changedAt = now, error = updated.error)
            return false
        } catch (cancelled: CancellationException) {
            _state.value = previous.copy(working = true)
            throw cancelled
        } catch (_: Exception) {
            return recordError(previous, WallpaperError.FAILED, retry = manualNext || !snapshot.targetPending)
        } catch (_: OutOfMemoryError) {
            return recordError(previous, WallpaperError.FAILED, retry = manualNext || !snapshot.targetPending)
        }
    }

    private fun recordError(
        previous: WallpaperState, error: WallpaperError, retry: Boolean = true, keepPending: Boolean = false,
    ): Boolean {
        updateSnapshot(snapshot.copy(error = error, pending = keepPending || (snapshot.pending && retry)))
        _state.value = previous.copy(working = true, error = error)
        return retry
    }

    private fun updateSnapshot(updated: WallpaperStore.Snapshot) {
        snapshot = updated
        store.save(updated)
    }

    private fun allSourcesBlockedLong(config: LauncherConfig): Boolean {
        val now = deps.clock()
        return WallpaperRotation.order(config.wallpaper.sources, dayOf(now)).all {
            snapshot.blocks[it]?.activeUntil(now)?.let { until -> until - now > LONG_BLOCK_MS } == true
        }
    }

    private fun block(source: WallpaperSource, response: WallpaperResponse.RateLimited): SourceResult.Failure {
        val now = deps.clock()
        val retryAfter = response.retryAfterMs.coerceIn(1000L, WallpaperLimits.MAX_RETRY_AFTER_MS)
        val until = now.coerceAtMost(Long.MAX_VALUE - retryAfter) + retryAfter
        val block = WallpaperStore.SourceBlock(until, startedAt = now)
        updateSnapshot(snapshot.copy(blocks = snapshot.blocks + (source to block)))
        return SourceResult.Failure(WallpaperError.LIMIT_REACHED, blockedUntil = until)
    }

    private suspend fun findImage(config: LauncherConfig, ignoreWifi: Boolean): SourceResult {
        val now = deps.clock()
        val day = dayOf(now)
        val order = WallpaperRotation.order(config.wallpaper.sources, day)
        val errors = mutableListOf<WallpaperError>()
        var retry = false
        var earliestUnblock: Long? = null
        fun noteBlock(until: Long) {
            earliestUnblock = earliestUnblock?.let { minOf(it, until) } ?: until
        }
        // A broken folder setting should be visible even when another source succeeds first.
        val folderItems = if (WallpaperSource.FOLDER in order) listFolder(config.wallpaper) else null
        if (WallpaperSource.FOLDER in order && folderItems == null) errors += WallpaperError.NO_FOLDER
        for (source in order) {
            currentCoroutineContext().ensureActive()
            val blockedUntil = snapshot.blocks[source]?.activeUntil(deps.clock())
            if (blockedUntil != null) {
                errors += WallpaperError.LIMIT_REACHED
                noteBlock(blockedUntil)
                continue
            }
            val result = try {
                when (source) {
                    WallpaperSource.COMMONS -> commons(config, ignoreWifi)
                    WallpaperSource.OPENVERSE -> openverse(config, ignoreWifi)
                    WallpaperSource.MET -> met(config, ignoreWifi)
                    WallpaperSource.FOLDER -> folder(config, folderItems)
                    WallpaperSource.GENERATED -> generated(config, day)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                SourceResult.Failure(WallpaperError.FAILED)
            } catch (_: OutOfMemoryError) {
                SourceResult.Failure(WallpaperError.FAILED)
            }
            when (result) {
                is SourceResult.Success -> {
                    if (WallpaperError.NO_FOLDER in errors) result.picked.warning = WallpaperError.NO_FOLDER
                    return result
                }
                is SourceResult.Failure -> {
                    errors += result.error
                    retry = retry || result.retry
                    result.blockedUntil?.let(::noteBlock)
                }
            }
        }
        val error = pickError(errors)
        // A cooldown only drives pending/retry when it was the reason the whole change failed.
        val unblock = earliestUnblock.takeIf { error == WallpaperError.LIMIT_REACHED }
        val shortBlock = unblock?.let { it - deps.clock() <= LONG_BLOCK_MS } == true
        return SourceResult.Failure(error, retry = retry || shortBlock, blockedUntil = unblock)
    }

    private suspend fun openverse(
        config: LauncherConfig,
        ignoreWifi: Boolean,
    ): SourceResult {
        networkError(config.wallpaper, ignoreWifi)?.let { return SourceResult.Failure(it) }
        val wallpaper = config.wallpaper
        val style = wallpaper.style
        val source = WallpaperSource.OPENVERSE
        val query = if (style == WallpaperStyle.CUSTOM) wallpaper.query.trim() else ""
        val phrases = WallpaperQueries.forStyle(style, query)
        if (phrases.isEmpty()) return SourceResult.Failure(WallpaperError.NOTHING_FOUND)
        var pool = searchPool(source, style, query)
        val tone = resolveTone(config)
        fun eligible(candidate: WallpaperCandidate): Boolean {
            val width = candidate.width
            val height = candidate.height
            return (width == null || width >= WallpaperLimits.MIN_SHORT_SIDE) &&
                (height == null || height >= WallpaperLimits.MIN_SHORT_SIDE) &&
                (width == null || height == null || WallpaperGeometry.isUsable(width, height)) &&
                poolEligible(candidate, tone)
        }
        var available = pool.candidates.filter(::eligible)
        if (available.isEmpty()) {
            val phraseIndex = Math.floorMod(pool.cursor.nextPhrase, phrases.size)
            val phrase = phrases[phraseIndex]
            val page = (pool.cursor.positions[phrase] ?: 1).coerceIn(1, WallpaperLimits.MAX_OPENVERSE_PAGE)
            val body = when (val response = deps.transport.api(WallpaperQueries.openverseUrl(phrase, page))) {
                is WallpaperResponse.Ok -> response.value
                is WallpaperResponse.RateLimited -> return block(source, response)
                WallpaperResponse.Failure -> return SourceResult.Failure(WallpaperError.FAILED)
            }
            currentCoroutineContext().ensureActive()
            val nextPage = openverseNextPage(body, page) ?: return SourceResult.Failure(WallpaperError.FAILED)
            val fetched = WallpaperParsing.openverse(body).filter(::eligible)
            pool = pool.copy(
                cursor = WallpaperSearchCursor(
                    nextPhrase = (phraseIndex + 1) % phrases.size,
                    positions = pool.cursor.positions + (phrase to nextPage),
                ),
                candidates = (fetched + pool.candidates).distinctBy { it.imageUrl }
                    .take(WallpaperLimits.MAX_POOL_CANDIDATES),
            )
            store.savePool(source, pool)
            available = fetched
            if (available.isEmpty()) return SourceResult.Failure(WallpaperError.NOTHING_FOUND)
        }

        return usePool(source, pool, available, tone)
    }

    private suspend fun commons(config: LauncherConfig, ignoreWifi: Boolean): SourceResult {
        networkError(config.wallpaper, ignoreWifi)?.let { return SourceResult.Failure(it) }
        val source = WallpaperSource.COMMONS
        val style = config.wallpaper.style
        val custom = style == WallpaperStyle.CUSTOM
        val query = if (custom) config.wallpaper.query.trim() else ""
        val terms = if (custom) listOf(query).filter(String::isNotEmpty) else WallpaperQueries.commonsCategories(style)
        if (terms.isEmpty()) return SourceResult.Failure(WallpaperError.NOTHING_FOUND)
        val screen = deps.screen()
        val tone = resolveTone(config)
        var pool = searchPool(source, style, query)
        fun eligible(candidate: WallpaperCandidate): Boolean = poolEligible(candidate, tone) &&
            CommonsSizing.isUsableThumbnail(candidate.width ?: 0, candidate.height ?: 0, screen.height, screen.width)

        var listingsLeft = if (custom) 1 else minOf(3, terms.size)
        while (true) {
            val available = pool.candidates.filter(::eligible)
            if (available.isNotEmpty()) {
                val result = usePool(source, pool, CommonsSizing.pickOrder(available, deps.random), tone, screen)
                if (custom || result !is SourceResult.Failure || result.error != WallpaperError.NOTHING_FOUND) return result
                pool = searchPool(source, style, query)
            }
            if (listingsLeft-- == 0) return SourceResult.Failure(WallpaperError.NOTHING_FOUND)
            currentCoroutineContext().ensureActive()
            val index = Math.floorMod(pool.cursor.nextPhrase, terms.size)
            val term = terms[index]
            val token = pool.cursor.tokens[term]
            val url = if (custom) WallpaperQueries.commonsSearchUrl(term, token?.toIntOrNull() ?: 0, screen.height)
                else WallpaperQueries.commonsCategoryUrl(term, token, screen.height)
            val body = when (val response = deps.transport.api(url)) {
                is WallpaperResponse.Ok -> response.value
                is WallpaperResponse.RateLimited -> return block(source, response)
                WallpaperResponse.Failure -> return SourceResult.Failure(WallpaperError.FAILED)
            }
            currentCoroutineContext().ensureActive()
            val page = WallpaperParsing.commons(body, screen.height, screen.width)
                ?: return SourceResult.Failure(WallpaperError.FAILED)
            val next = if (custom) page.nextOffset?.toString() else page.nextCategoryToken
            val tokens = if (next != null && next != token) pool.cursor.tokens + (term to next) else pool.cursor.tokens - term
            pool = pool.copy(
                cursor = WallpaperSearchCursor(nextPhrase = (index + 1) % terms.size, tokens = tokens),
                candidates = (page.candidates.filter(::eligible) + pool.candidates)
                    .distinctBy { it.key }.take(WallpaperLimits.MAX_POOL_CANDIDATES),
            )
            store.savePool(source, pool)
        }
    }

    private fun searchPool(source: WallpaperSource, style: WallpaperStyle, query: String): WallpaperPool =
        store.loadPool(source, style)?.takeIf { it.style == style && it.query == query } ?: WallpaperPool(style, query)

    private fun poolEligible(candidate: WallpaperCandidate, tone: WallpaperTone): Boolean =
        recentKey(candidate) !in snapshot.recent &&
            candidate.imageUrl !in snapshot.rejected && toneKey(candidate, tone) !in snapshot.rejected

    private suspend fun usePool(
        source: WallpaperSource,
        initialPool: WallpaperPool,
        available: List<WallpaperCandidate>,
        tone: WallpaperTone,
        commonsScreen: WallpaperScreen? = null,
    ): SourceResult {
        var pool = initialPool
        val tried = available.take(WallpaperLimits.MAX_CANDIDATES_TRIED)
        val failed = mutableSetOf<String>()
        var best: LoadedCandidate? = null
        var hadTransportFailure = false
        var limited: SourceResult.Failure? = null
        for (candidate in tried) {
            currentCoroutineContext().ensureActive()
            val url = commonsScreen?.let { CommonsSizing.smallestRendition(candidate, it.width, it.height).imageUrl }
                ?: candidate.imageUrl
            val bytes = when (val response = deps.transport.image(url)) {
                is WallpaperResponse.Ok -> response.value
                is WallpaperResponse.RateLimited -> {
                    limited = block(source, response)
                    break
                }
                WallpaperResponse.Failure -> {
                    hadTransportFailure = true
                    failed += candidate.imageUrl
                    continue
                }
            }
            val score = try {
                imageScore(bytes, tone, commonsScreen)
            } catch (_: OutOfMemoryError) {
                hadTransportFailure = true
                failed += candidate.imageUrl
                continue
            }
            if (score == null) {
                failed += candidate.imageUrl
                reject(candidate.imageUrl)
                continue
            }
            if (score <= GOOD_TONE_SCORE) {
                best = LoadedCandidate(candidate, bytes, score)
                break
            }
            if (best == null || score < best.score) best = LoadedCandidate(candidate, bytes, score)
            reject(toneKey(candidate, tone))
        }
        if (failed.isNotEmpty()) {
            pool = pool.copy(candidates = pool.candidates.filterNot { it.imageUrl in failed })
            store.savePool(source, pool)
        }
        val winner = best ?: return limited ?: SourceResult.Failure(
            if (hadTransportFailure) WallpaperError.FAILED else WallpaperError.NOTHING_FOUND,
        )
        val bitmap = try {
            if (commonsScreen == null) WallpaperImages.render(winner.bytes, deps.screen())
            else WallpaperImages.renderCommons(winner.bytes, commonsScreen)
        } catch (_: OutOfMemoryError) {
            return limited ?: SourceResult.Failure(WallpaperError.FAILED)
        }
        if (bitmap == null) {
            reject(winner.candidate.imageUrl)
            return limited ?: SourceResult.Failure(WallpaperError.FAILED)
        }
        return SourceResult.Success(
            Picked(
                credit = creditOf(winner.candidate),
                bitmap = bitmap,
                recentKey = recentKey(winner.candidate),
                onApplied = {
                    store.savePool(source, pool.copy(candidates = pool.candidates.filterNot {
                        it.imageUrl == winner.candidate.imageUrl
                    }))
                },
            ),
        )
    }

    private fun openverseNextPage(body: String, page: Int): Int? {
        val root = try {
            JSONObject(body)
        } catch (_: JSONException) {
            return null
        }
        val results = root.optJSONArray("results") ?: return null
        val pageCount = root.optInt("page_count", -1)
        val hasMore = if (pageCount >= 0) page < pageCount else results.length() >= WallpaperLimits.OPENVERSE_PAGE_SIZE
        return if (hasMore && page < WallpaperLimits.MAX_OPENVERSE_PAGE) page + 1 else 1
    }

    private suspend fun met(config: LauncherConfig, ignoreWifi: Boolean): SourceResult {
        networkError(config.wallpaper, ignoreWifi)?.let { return SourceResult.Failure(it) }
        val source = WallpaperSource.MET
        val style = config.wallpaper.style
        val query = WallpaperQueries.forStyle(style, config.wallpaper.query).firstOrNull()
            ?: return SourceResult.Failure(WallpaperError.NOTHING_FOUND)
        var page = store.loadMetPage(style, query)
        if (page.ids.isEmpty()) {
            val offset = page.nextOffset
            val url = WallpaperQueries.metSearchUrl(query, offset, style == WallpaperStyle.CLASSIC_ART)
            val searchBody = when (val response = deps.transport.api(url)) {
                is WallpaperResponse.Ok -> response.value
                is WallpaperResponse.RateLimited -> return block(source, response)
                WallpaperResponse.Failure -> return SourceResult.Failure(WallpaperError.FAILED)
            }
            currentCoroutineContext().ensureActive()
            val ids = WallpaperParsing.metSearch(searchBody)
            val nextOffset = (offset + WallpaperLimits.MAX_MET_PAGE).takeIf {
                ids.size == WallpaperLimits.MAX_MET_PAGE && it < WallpaperLimits.MAX_MET_OFFSET
            } ?: 0
            page = WallpaperStore.MetPage(query, ids, nextOffset)
            store.saveMetPage(style, page)
        }

        val recent = snapshot.recent
        val tone = resolveTone(config)
        var best: LoadedCandidate? = null
        var fetchedObjects = 0
        var validImages = 0
        var hadTransportFailure = false
        var limited: SourceResult.Failure? = null
        fun consumeId() {
            page = page.copy(ids = page.ids.drop(1))
            store.saveMetPage(style, page)
        }
        while (page.ids.isNotEmpty() && fetchedObjects < WallpaperLimits.MAX_MET_OBJECTS &&
            validImages < WallpaperLimits.MAX_CANDIDATES_TRIED
        ) {
            currentCoroutineContext().ensureActive()
            val id = page.ids.first()
            if ("MET:$id" in recent) {
                consumeId()
                continue
            }
            fetchedObjects++
            val body = when (val response = deps.transport.api(WallpaperQueries.metObjectUrl(id))) {
                is WallpaperResponse.Ok -> response.value
                is WallpaperResponse.RateLimited -> {
                    limited = block(source, response)
                    break
                }
                WallpaperResponse.Failure -> {
                    consumeId()
                    hadTransportFailure = true
                    continue
                }
            }
            val candidate = WallpaperParsing.metObject(body)
            if (candidate == null || recentKey(candidate) in recent) {
                consumeId()
                continue
            }
            val bytes = when (val response = deps.transport.image(candidate.imageUrl)) {
                is WallpaperResponse.Ok -> response.value
                is WallpaperResponse.RateLimited -> {
                    limited = block(source, response)
                    break
                }
                WallpaperResponse.Failure -> {
                    consumeId()
                    hadTransportFailure = true
                    continue
                }
            }
            consumeId()
            val score = imageScore(bytes, tone) ?: continue
            validImages++
            if (best == null || score < best.score) best = LoadedCandidate(candidate, bytes, score)
            if (score <= GOOD_TONE_SCORE) break
        }
        val winner = best ?: return limited ?: SourceResult.Failure(
            if (hadTransportFailure) WallpaperError.FAILED else WallpaperError.NOTHING_FOUND,
            retry = hadTransportFailure || page.ids.isNotEmpty() || page.nextOffset != 0,
        )
        val bitmap = WallpaperImages.render(winner.bytes, deps.screen())
            ?: return SourceResult.Failure(WallpaperError.FAILED)
        return SourceResult.Success(
            Picked(
                credit = creditOf(winner.candidate),
                bitmap = bitmap,
                recentKey = recentKey(winner.candidate),
            ),
        )
    }

    private fun listFolder(config: WallpaperConfig): List<FolderItem>? {
        val uri = config.folder?.takeIf { it.isNotBlank() } ?: return null
        return try {
            deps.folder.list(uri)
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun folder(config: LauncherConfig, items: List<FolderItem>?): SourceResult {
        items ?: return SourceResult.Failure(WallpaperError.NO_FOLDER)
        if (items.isEmpty()) return SourceResult.Failure(WallpaperError.NOTHING_FOUND)

        val recent = snapshot.recent
        val fresh = items.filter { "FOLDER:${it.key}" !in recent }
        val ordered = (fresh.ifEmpty { items }).sortedBy { it.key }
        val tone = resolveTone(config)
        var best: LoadedFolder? = null
        var checked = 0
        for (item in ordered) {
            if (checked >= WallpaperLimits.MAX_CANDIDATES_TRIED) break
            checked++
            currentCoroutineContext().ensureActive()
            val bytes = try {
                item.open()
            } catch (_: Exception) {
                null
            } ?: continue
            if (bytes.size > WallpaperLimits.MAX_IMAGE_BYTES) continue
            val bounds = WallpaperImages.bounds(bytes) ?: continue
            if (!WallpaperGeometry.isUsable(bounds.width, bounds.height)) continue
            val sample = WallpaperImages.toneSample(bytes, bounds.width, bounds.height) ?: continue
            val score = WallpaperToneJudge.score(sample, tone)
            if (best == null || score < best.score) best = LoadedFolder(item, bytes, score)
            if (tone == WallpaperTone.ANY) break
        }
        val winner = best ?: return SourceResult.Failure(WallpaperError.NOTHING_FOUND)
        val bitmap = WallpaperImages.render(winner.bytes, deps.screen())
            ?: return SourceResult.Failure(WallpaperError.FAILED)
        val credit = WallpaperCredit(
            title = winner.item.name,
            creator = null,
            license = null,
            licenseUrl = null,
            pageUrl = null,
            source = WallpaperSource.FOLDER,
        )
        return SourceResult.Success(
            Picked(credit = credit, bitmap = bitmap, recentKey = "FOLDER:${winner.item.key}"),
        )
    }

    private fun imageScore(bytes: ByteArray, tone: WallpaperTone, commonsScreen: WallpaperScreen? = null): Float? {
        if (bytes.size > WallpaperLimits.MAX_IMAGE_BYTES) return null
        val bounds = WallpaperImages.bounds(bytes) ?: return null
        val usable = if (commonsScreen == null) WallpaperGeometry.isUsable(bounds.width, bounds.height)
            else CommonsSizing.isUsableThumbnail(bounds.width, bounds.height, commonsScreen.height, commonsScreen.width)
        if (!usable) return null
        if (tone == WallpaperTone.ANY) return 0f
        val sample = WallpaperImages.toneSample(bytes, bounds.width, bounds.height) ?: return null
        return WallpaperToneJudge.score(sample, tone)
    }

    private fun reject(key: String) {
        updateSnapshot(snapshot.copy(rejected = (listOf(key) + snapshot.rejected.filterNot { it == key })
            .take(WallpaperLimits.MAX_REJECTED)))
    }

    private fun toneKey(candidate: WallpaperCandidate, tone: WallpaperTone) = "${tone.name}:${candidate.imageUrl}"

    private fun generated(config: LauncherConfig, day: Long): SourceResult {
        val tone = resolveTone(config)
        val bitmap = WallpaperImages.generated(
            deps.screen(),
            tone,
            WallpaperArt.seed(day, config.wallpaper.style, tone) + generatedNonce++,
        )
        val credit = WallpaperCredit(
            title = "Sliver",
            creator = "Sliver",
            license = null,
            licenseUrl = null,
            pageUrl = null,
            source = WallpaperSource.GENERATED,
        )
        return SourceResult.Success(Picked(credit = credit, bitmap = bitmap))
    }

    private fun resolveTone(config: LauncherConfig): WallpaperTone =
        WallpaperToneJudge.resolve(config.wallpaper.tone, config.style.theme, deps.systemDark())

    private fun networkError(config: WallpaperConfig, ignoreWifi: Boolean): WallpaperError? =
        when (deps.connectivity.current()) {
            WallpaperConnection.OFFLINE -> WallpaperError.NO_NETWORK
            WallpaperConnection.METERED ->
                if (config.wifiOnly && !ignoreWifi) WallpaperError.WAITING_FOR_WIFI else null
            WallpaperConnection.UNMETERED -> null
        }

    private fun dayOf(millis: Long): Long =
        Instant.ofEpochMilli(millis).atZone(deps.zone).toLocalDate().toEpochDay()

    private fun recentKey(candidate: WallpaperCandidate): String =
        "${candidate.source.name}:${candidate.key}"

    private fun creditOf(candidate: WallpaperCandidate): WallpaperCredit = WallpaperCredit(
        title = candidate.title,
        creator = candidate.creator,
        license = if (candidate.source == WallpaperSource.OPENVERSE) {
            WallpaperParsing.openverseLicense(candidate.license, url = candidate.licenseUrl)
        } else candidate.license,
        licenseUrl = candidate.licenseUrl,
        pageUrl = candidate.pageUrl,
        source = candidate.source,
    )

    private fun pickError(errors: List<WallpaperError>): WallpaperError {
        val priority = listOf(
            WallpaperError.NO_FOLDER,
            WallpaperError.NO_NETWORK,
            WallpaperError.WAITING_FOR_WIFI,
            WallpaperError.FAILED,
            WallpaperError.NOTHING_FOUND,
            WallpaperError.LIMIT_REACHED,
        )
        return priority.firstOrNull { it in errors } ?: errors.firstOrNull() ?: WallpaperError.FAILED
    }

    private class Picked(
        val credit: WallpaperCredit,
        val bitmap: Bitmap,
        val recentKey: String? = null,
        val onApplied: () -> Unit = {},
        var warning: WallpaperError? = null,
    )

    private sealed interface SourceResult {
        data class Success(val picked: Picked) : SourceResult
        data class Failure(
            val error: WallpaperError,
            val retry: Boolean = error == WallpaperError.FAILED || error == WallpaperError.NO_NETWORK ||
                error == WallpaperError.WAITING_FOR_WIFI,
            val blockedUntil: Long? = null,
        ) : SourceResult
    }

    private class LoadedCandidate(
        val candidate: WallpaperCandidate,
        val bytes: ByteArray,
        val score: Float,
    )

    private class LoadedFolder(
        val item: FolderItem,
        val bytes: ByteArray,
        val score: Float,
    )

    private companion object {
        const val TARGET_INDEX = 5
        const val LONG_BLOCK_MS = 60 * 60 * 1000L
        const val GOOD_TONE_SCORE = 0.20f
        const val CONFIG_WAIT_STEPS = 40
        const val CONFIG_WAIT_MS = 25L
    }
}
