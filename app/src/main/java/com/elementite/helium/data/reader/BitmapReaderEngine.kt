package com.elementite.helium.data.reader

import android.content.Context
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.util.Log
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.core.graphics.toColorInt
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import com.elementite.helium.data.importer.EpubPathHandler
import com.elementite.helium.data.reader.bitmap.BitmapPageView
import com.elementite.helium.data.reader.bitmap.BitmapOverviewView
import com.elementite.helium.data.reader.bitmap.BitmapPool
import com.elementite.helium.data.reader.bitmap.BookLocation
import com.elementite.helium.data.reader.bitmap.LayoutKey
import com.elementite.helium.data.reader.bitmap.OffscreenPageWebView
import com.elementite.helium.data.reader.bitmap.PageId
import com.elementite.helium.data.reader.bitmap.PageAction
import com.elementite.helium.data.reader.bitmap.PageActionRegion
import com.elementite.helium.data.reader.bitmap.PageSemantics
import com.elementite.helium.data.reader.bitmap.ReaderState
import com.elementite.helium.data.reader.bitmap.RenderQuality
import com.elementite.helium.data.reader.bitmap.ReaderDiagnostics
import com.elementite.helium.data.reader.bitmap.RenderedPage
import com.elementite.helium.data.reader.bitmap.ThreePageRepository
import com.elementite.helium.data.reader.bitmap.TurnDirection
import com.elementite.helium.data.reader.curl.PageCurlView
import org.json.JSONObject
import java.io.ByteArrayInputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/** Bitmap reader: WebViews produce pixels and a persistent native compositor owns page turns. */
class BitmapReaderEngine(
    context: Context,
    sourceUri: Uri,
    private val contentHash: String,
    private val locator: String?,
    private val initialProgress: Double,
    private val backgroundColor: String,
    private val foregroundColor: String,
    private val accentColor: String,
    private val overviewBackgroundColor: Int,
    initialStyle: String,
    private val listener: ReaderEngineListener
) : ReaderEngine {
    private var style = initialStyle
    private var styleRevision = 0L
    private var generation = 0
    private var requestSequence = 0
    private var state: ReaderState = ReaderState.Opening
    private var destroyed = false
    private var openingStarted = false
    private var currentPageNumber = 0
    private var totalPages = 0
    private var paginationExact = false
    private var paginationCompleteAvailable = false
    private var pageColor = backgroundColor.toColorInt()
    private var heldDirection: TurnDirection? = null
    private var pageAnimation = "slide"
    private var curlDirection: TurnDirection? = null
    private var loadingCurl = false
    private var enteringLoadingPage = false
    private var pendingTurn: TurnDirection? = null
    private var pendingTurnCount = 0
    private var knownBoundary: Pair<PageId, TurnDirection>? = null
    private var curlOverlayBitmap: Bitmap? = null
    private var layoutKey: LayoutKey? = null
    private var pendingTrimLevel = 0
    private var overviewVisible = false
    private var overviewRequested = false
    private var overviewMoving = false
    private val diagnostics = ReaderDiagnostics()
    private val bitmapPool = BitmapPool()
    private val repository = ThreePageRepository<RenderedPage>(::releaseAfterDisplayHandoff)
    private val overviewCache = linkedMapOf<Int, RenderedPage>()
    private var overviewFocusPage = 1
    private var pendingSeekPage: Int? = null
    private var replacementLoading = false
    private var promotedOverviewPage: RenderedPage? = null
    private var promotionStartedAtNanos = 0L
    private var promotionTargetPage: Int? = null
    private val compositor = BitmapPageView(context).apply {
        setBackgroundColor(pageColor)
        onNavigate = ::turn
        onTurnBegin = ::beginInteractiveTurn
        onTurnProgress = { progress -> curlView.setTurnProgress(progress) }
        onTurnRelease = ::releaseInteractiveTurn
        onToggleControls = listener::onToggleControls
        onPageAction = { action ->
            if (action is PageAction.InternalLink && state == ReaderState.Idle) {
                beginHrefReplacement(action.sourceSection, action.href)
            }
        }
    }
    private val curlView = PageCurlView(context) { frameNanos, missedFrames ->
        diagnostics.record(
            "curl_missed_frames",
            "frameMs=${frameNanos / 1_000_000.0} missed=$missedFrames",
        )
    }
    private val overviewView = BitmapOverviewView(context).apply {
        onSelectPage = { page ->
            overviewFocusPage = page
            requestOverviewNeighborhood(page)
        }
        onActivatePage = { page ->
            overviewFocusPage = page
            if (page != currentPageNumber) requestReplacement(page)
        }
        onRequestPages = { range ->
            overviewFocusPage = (range.first + range.last) / 2
            requestOverviewNeighborhood(overviewFocusPage)
        }
        onMotionChanged = { moving ->
            overviewMoving = moving
            if (moving) {
                // WebView.draw() and bitmap publication both touch the UI thread.
                // Let already-cached cards move freely and defer that work until
                // the strip has spring-snapped to rest.
                prefetch.cancelRequests()
                diagnostics.record("overview_motion", "moving=true rendering=deferred")
            } else {
                diagnostics.record("overview_motion", "moving=false rendering=resumed")
                requestOverviewNeighborhood(overviewFocusPage)
            }
        }
        onCenteredPageChanged = { page ->
            listener.onPagination(page, totalPages)
        }
        onExit = listener::onToggleControls
    }

    private val pathHandler = EpubPathHandler(context.contentResolver)
    private val bookToken = pathHandler.register(sourceUri)
    private val assetLoader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        .addPathHandler("/books/", pathHandler)
        .build()

    private val primary = Worker(context, "primary")
    private val prefetch = Worker(context, "prefetch")
    private val applicationContext = context.applicationContext
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    private val memoryCallbacks = object : ComponentCallbacks2 {
        override fun onConfigurationChanged(newConfig: Configuration) = Unit
        override fun onLowMemory() = handleMemoryPressure(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        override fun onTrimMemory(level: Int) = handleMemoryPressure(level)
    }

    init {
        applicationContext.registerComponentCallbacks(memoryCallbacks)
    }

    override val view: FrameLayout = object : FrameLayout(context) {
        override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
            super.onSizeChanged(width, height, oldWidth, oldHeight)
            if (width > 0 && height > 0) post { resize() }
        }
    }.apply {
        setBackgroundColor(pageColor)
        addView(primary.webView, FrameLayout.LayoutParams(-1, -1))
        addView(prefetch.webView, FrameLayout.LayoutParams(-1, -1))
        addView(compositor, FrameLayout.LayoutParams(-1, -1))
        addView(curlView, FrameLayout.LayoutParams(-1, -1))
        addView(overviewView, FrameLayout.LayoutParams(-1, -1))
    }

    override fun setVolumeDirection(forward: Boolean?) {
        heldDirection = when (forward) {
            true -> TurnDirection.FORWARD
            false -> TurnDirection.BACKWARD
            null -> null
        }
        heldDirection?.let(::turn)
    }

    override fun setOverview(visible: Boolean) {
        if (destroyed || overviewRequested == visible) return
        overviewRequested = visible
        cancelTurnImmediately()
        heldDirection = null
        if (visible) {
            overviewVisible = true
            val snapshot = repository.snapshot()
            overviewView.show(
                currentPageNumber,
                totalPages,
                overviewCache.values + listOfNotNull(snapshot.previous, snapshot.current, snapshot.next),
                overviewBackgroundColor,
                pageColor,
            )
        } else {
            // A tapped overview page has already published its target from
            // beginReplacement(). Do not briefly replace that with the old
            // fully-rendered page while the selected page is being prepared.
            if (!replacementLoading) listener.onPagination(currentPageNumber, totalPages)
            overviewView.hide {
                // Keep repository/cache publications flowing into the overlay until
                // its last full-page handoff frame can no longer reference them.
                if (!overviewRequested) overviewVisible = false
            }
        }
    }

    override fun setPageAnimation(animation: String) {
        pageAnimation = if (animation == "curl") "curl" else "slide"
        if (pageAnimation != "curl" && state == ReaderState.Turning) cancelTurnImmediately()
    }

    override fun setReadingStyle(json: String) {
        if (destroyed || style == json) return
        cancelTurnImmediately()
        cancelReplacementForLayoutReflow()
        val previousStyle = JSONObject(style)
        val nextStyle = JSONObject(json)
        val typographyChanged = previousStyle.optString("fontFamily") != nextStyle.optString("fontFamily") ||
            previousStyle.optDouble("fontSize") != nextStyle.optDouble("fontSize") ||
            previousStyle.optDouble("lineHeight") != nextStyle.optDouble("lineHeight") ||
            previousStyle.optString("alignment") != nextStyle.optString("alignment")
        style = json
        styleRevision += 1
        clearOverviewCache()
        generation += 1
        if (typographyChanged) {
            paginationExact = false
            paginationCompleteAvailable = false
            totalPages = 0
        }
        layoutKey = createLayoutKey()
        state = ReaderState.Reflowing
        pageColor = runCatching {
            JSONObject(json).optString("background", backgroundColor).toColorInt()
        }.getOrDefault(backgroundColor.toColorInt())
        view.setBackgroundColor(pageColor)
        compositor.setBackgroundColor(pageColor)
        primary.cancelRequests()
        prefetch.cancelRequests()
        primary.evaluate("setReadingStyle($json)")
        prefetch.evaluate("setReadingStyle($json)")
    }

    override fun scrubPage(page: Float, finished: Boolean) {
        if (!page.isFinite()) return
        if (overviewRequested) overviewView.scrubTo(page, finished)
        else if (finished) seekPage(page.toInt())
    }

    override fun seekPage(page: Int) {
        if (destroyed || page < 1) return
        val target = page.coerceAtMost(totalPages.coerceAtLeast(page))
        if (overviewRequested) overviewView.animateToPage(target) else requestReplacement(target)
    }

    private fun requestReplacement(page: Int) {
        if (state == ReaderState.Reflowing) {
            if (replacementLoading) {
                pendingSeekPage = null
                beginReplacement(page)
            } else {
                pendingSeekPage = page
            }
            return
        }
        if (state != ReaderState.Idle) {
            pendingSeekPage = page
            return
        }
        pendingSeekPage = null
        beginReplacement(page)
    }

    override fun next() = turn(TurnDirection.FORWARD)

    override fun previous() = turn(TurnDirection.BACKWARD)

    override fun resize() {
        if (destroyed || view.width <= 0 || view.height <= 0) return
        val newKey = createLayoutKey()
        if (newKey == layoutKey) return
        cancelTurnImmediately()
        cancelReplacementForLayoutReflow()
        layoutKey = newKey
        if (!openingStarted) {
            openingStarted = true
            // Loading only after the authoritative compositor measurement prevents the renderer
            // from opening against WebView's transient 1x1 pre-layout viewport.
            primary.load()
            prefetch.load()
            Log.d(LOG_TAG, "Opening workers at ${view.width}x${view.height}")
            return
        }
        generation += 1
        clearOverviewCache()
        paginationExact = false
        paginationCompleteAvailable = false
        totalPages = 0
        state = ReaderState.Reflowing
        primary.cancelRequests()
        prefetch.cancelRequests()
        primary.evaluate("resizeReader()")
        prefetch.evaluate("resizeReader()")
    }

    private fun startIfReady() {
        if (destroyed || !openingStarted || !primary.ready || state != ReaderState.Opening ||
            primary.active != null || primary.requests.isNotEmpty()) return
        Log.d(LOG_TAG, "Primary worker ready; requesting the saved page")
        requestCurrent(primary, Slot.CURRENT)
    }

    private fun beginReplacement(page: Int) {
        cancelTurnImmediately()
        generation += 1
        state = ReaderState.Reflowing
        replacementLoading = true
        val cachedPreview = overviewCache.remove(page)
        val preview = cachedPreview?.takeIf {
            !it.bitmap.isRecycled && it.layoutKey == layoutKey
        }
        if (cachedPreview != null && preview == null && !cachedPreview.bitmap.isRecycled) {
            bitmapPool.release(cachedPreview.bitmap)
        }
        val previousPromotion = promotedOverviewPage
        promotedOverviewPage = preview
        if (preview != null) compositor.showPreviewDuringPromotion(preview)
        else compositor.showBlankLoading(pageColor)
        promotionStartedAtNanos = if (preview != null) System.nanoTime() else 0L
        promotionTargetPage = if (preview != null) page else null
        diagnostics.record(
            "replacement_started",
            "page=$page preview=${preview != null} generation=$generation",
        )
        previousPromotion?.takeIf { it !== preview }?.let(::releaseAfterDisplayHandoff)
        listener.onPagination(page, totalPages)
        primary.cancelRequests()
        prefetch.cancelRequests()
        primary.request(page, generation, Slot.CURRENT)
    }

    private fun beginHrefReplacement(sourceSection: Int, href: String) {
        cancelTurnImmediately()
        generation += 1
        state = ReaderState.Reflowing
        replacementLoading = true
        promotedOverviewPage?.let(::releaseAfterDisplayHandoff)
        promotedOverviewPage = null
        promotionStartedAtNanos = 0L
        promotionTargetPage = null
        compositor.showBlankLoading(pageColor)
        primary.cancelRequests()
        prefetch.cancelRequests()
        primary.requestHref(sourceSection, href, generation, Slot.CURRENT)
    }

    private fun requestOverviewNeighborhood(center: Int) {
        if (!overviewRequested || overviewMoving || totalPages < 1) return
        val wanted = (center - OVERVIEW_CACHE_RADIUS).coerceAtLeast(1)..
            (center + OVERVIEW_CACHE_RADIUS).coerceAtMost(totalPages)
        val snapshot = repository.snapshot()
        val resident = listOfNotNull(snapshot.previous, snapshot.current, snapshot.next)
            .mapTo(mutableSetOf(), RenderedPage::pageNumber)
        promotedOverviewPage?.let { resident += it.pageNumber }
        prefetch.retainOverviewRequests(wanted)
        val prioritized = wanted.sortedBy { page -> abs(page - center) }
        var availableRequests = (MAX_OVERVIEW_REQUESTS - prefetch.overviewRequestCount()).coerceAtLeast(0)
        for (page in prioritized) {
            if (availableRequests == 0) break
            if (page !in overviewCache && page !in resident && !prefetch.hasPageRequest(page)) {
                prefetch.request(page, generation, Slot.OVERVIEW)
                availableRequests -= 1
            }
        }
        overviewCache.keys.filter { it !in wanted }.forEach { number ->
            overviewCache.remove(number)?.let(::releaseAfterDisplayHandoff)
        }
        updateOverviewCards()
    }

    private fun clearOverviewCache() {
        overviewCache.values.forEach(::releaseAfterDisplayHandoff)
        overviewCache.clear()
        updateOverviewCards()
    }

    private fun updateOverviewCards() {
        val snapshot = repository.snapshot()
        overviewView.replacePages(
            overviewCache.values + listOfNotNull(snapshot.previous, snapshot.current, snapshot.next),
        )
    }

    private fun requestCurrent(worker: Worker, slot: Slot) {
        worker.requestCurrent(generation, slot)
    }

    private fun turn(direction: TurnDirection) {
        if (destroyed || state != ReaderState.Idle) return
        pendingTurn?.let { pendingDirection ->
            if (pageAnimation == "curl" && beginInteractiveTurn(direction)) {
                curlView.setTurnProgress(0f)
                releaseInteractiveTurn(true, 0f)
            } else {
                adjustPendingTurn(pendingDirection, direction)
            }
            return
        }
        val snapshot = repository.snapshot()
        val destination = when (direction) {
            TurnDirection.FORWARD -> snapshot.next
            TurnDirection.BACKWARD -> snapshot.previous
        }
        if (overviewVisible && destination != null) {
            commitTurn(direction)
            return
        }
        if (destination == null) {
            val currentId = snapshot.current?.id ?: return
            if (knownBoundary == currentId to direction) return
            pendingTurnCount = 1
            pendingTurn = direction
            publishPendingPagination(direction)
            requestMissingEdge(direction)
            if (pageAnimation == "curl" && beginLoadingDestinationTurn(direction)) {
                releaseInteractiveTurn(true, 0f)
            } else {
                compositor.setTargetLoading(true)
            }
            return
        }
        if (pageAnimation == "curl") {
            if (!beginInteractiveTurn(direction)) return
            curlView.setTurnProgress(0f)
            releaseInteractiveTurn(true, 0f)
            return
        }
        commitTurn(direction)
    }

    private fun beginInteractiveTurn(direction: TurnDirection): Boolean {
        if (destroyed || pageAnimation != "curl" || state != ReaderState.Idle) return false
        if (pendingTurn != null) {
            curlView.hide()
            recycleCurlOverlay()
            val loadingPage = compositor.snapshotWithLoader()?.also { curlOverlayBitmap = it } ?: return false
            if (!curlView.begin(
                    loadingPage,
                    loadingPage,
                    direction == TurnDirection.FORWARD,
                    sourceLoading = true,
                    destinationLoading = true,
                )) {
                recycleCurlOverlay()
                return false
            }
            loadingCurl = true
            curlDirection = direction
            state = ReaderState.Turning
            return true
        }
        val snapshot = repository.snapshot()
        val source = snapshot.current ?: return false
        val destination = when (direction) {
            TurnDirection.FORWARD -> snapshot.next
            TurnDirection.BACKWARD -> snapshot.previous
        } ?: return false
        recycleCurlOverlay()
        val curlSource = compositor.snapshotWithLoader()?.also { curlOverlayBitmap = it } ?: source.bitmap
        if (!curlView.begin(curlSource, destination.bitmap, direction == TurnDirection.FORWARD)) {
            recycleCurlOverlay()
            return false
        }
        loadingCurl = false
        curlDirection = direction
        state = ReaderState.Turning
        return true
    }

    private fun beginLoadingDestinationTurn(direction: TurnDirection): Boolean {
        val source = repository.snapshot().current ?: return false
        recycleCurlOverlay()
        val loadingPage = compositor.createLoadingBitmap()?.also { curlOverlayBitmap = it } ?: return false
        if (!curlView.begin(
                source.bitmap,
                loadingPage,
                direction == TurnDirection.FORWARD,
                destinationLoading = true,
            )) {
            recycleCurlOverlay()
            return false
        }
        enteringLoadingPage = true
        loadingCurl = false
        curlDirection = direction
        state = ReaderState.Turning
        return true
    }

    private fun releaseInteractiveTurn(commit: Boolean, velocityX: Float) {
        val direction = curlDirection ?: return
        curlView.settle(commit, velocityX) { completed ->
            if (curlDirection != direction || destroyed) return@settle
            curlDirection = null
            state = ReaderState.Idle
            if (completed) {
                if (enteringLoadingPage) {
                    compositor.setTargetLoading(true)
                } else if (loadingCurl) pendingTurn?.let { adjustPendingTurn(it, direction) }
                else commitTurn(direction)
            }
            enteringLoadingPage = false
            loadingCurl = false
            if (pendingTurn == null) {
                curlView.hide()
                recycleCurlOverlay()
            }
            pendingSeekPage?.let(::requestReplacement)
            resumePendingIfReady()
            retryExactPagination()
            applyPendingMemoryPressure()
        }
    }

    private fun cancelTurnImmediately() {
        curlDirection = null
        enteringLoadingPage = false
        loadingCurl = false
        pendingTurn = null
        pendingTurnCount = 0
        curlView.hide()
        recycleCurlOverlay()
        if (!replacementLoading) compositor.setTargetLoading(false)
        if (state == ReaderState.Turning) state = ReaderState.Idle
    }

    private fun commitTurn(direction: TurnDirection) {
        val page = repository.advance(direction) ?: return
        pendingTurn = null
        knownBoundary = null
        currentPageNumber = page.pageNumber
        compositor.show(page)
        if (overviewVisible) updateOverviewWindow()
        publishLocation(page)
        requestMissingEdge(direction)
        heldDirection?.takeIf { it == direction }?.let {
            compositor.post { turn(it) }
        }
    }

    private fun completePendingTurn(direction: TurnDirection) {
        val page = repository.advance(direction) ?: return
        pendingTurnCount = (pendingTurnCount - 1).coerceAtLeast(0)
        currentPageNumber = page.pageNumber
        publishLocation(page)
        knownBoundary = null
        requestMissingEdge(direction)
        if (pendingTurnCount > 0) {
            compositor.setTargetLoading(true)
            publishPendingPagination(direction)
        } else {
            pendingTurn = null
            curlView.hide()
            recycleCurlOverlay()
            compositor.show(page)
            heldDirection?.takeIf { it == direction }?.let { compositor.post { turn(it) } }
            retryExactPagination()
        }
    }

    private fun adjustPendingTurn(pendingDirection: TurnDirection, requestedDirection: TurnDirection) {
        if (pendingDirection == requestedDirection) {
            pendingTurnCount += 1
            publishPendingPagination(requestedDirection)
            return
        }
        pendingTurnCount = (pendingTurnCount - 1).coerceAtLeast(0)
        if (pendingTurnCount == 0) {
            pendingTurn = null
            curlView.hide()
            recycleCurlOverlay()
            repository.snapshot().current?.let { page ->
                compositor.show(page)
                publishLocation(page)
            }
            retryExactPagination()
        } else {
            publishPendingPagination(pendingDirection)
        }
    }

    private fun publishPendingPagination(direction: TurnDirection) {
        val delta = if (direction == TurnDirection.FORWARD) pendingTurnCount else -pendingTurnCount
        val target = (currentPageNumber + delta).coerceAtLeast(1)
        listener.onPagination(
            if (totalPages > 0) target.coerceAtMost(totalPages) else target,
            totalPages,
        )
    }

    private fun recycleCurlOverlay() {
        curlOverlayBitmap?.takeUnless(Bitmap::isRecycled)?.recycle()
        curlOverlayBitmap = null
    }

    private fun requestMissingEdge(direction: TurnDirection) {
        val current = repository.snapshot().current ?: return
        val worker = if (current.producer == primary.name) primary else prefetch
        if (worker.hasAdjacent(current.id, direction)) return
        when (direction) {
            TurnDirection.FORWARD -> {
                worker.requestAdjacent(TurnDirection.FORWARD, generation, Slot.NEXT, current.id)
            }
            TurnDirection.BACKWARD -> {
                worker.requestAdjacent(TurnDirection.BACKWARD, generation, Slot.PREVIOUS, current.id)
            }
        }
    }

    private fun accept(worker: Worker, request: Request, json: String) {
        if (destroyed || request.generation != generation || request !== worker.active) {
            diagnostics.record("capture_rejected", "worker=${worker.name} request=${request.id}")
            return
        }
        if (request.preparedAtNanos == 0L) {
            request.preparedAtNanos = System.nanoTime()
            diagnostics.record(
                "renderer_prepare_complete",
                "worker=${worker.name} request=${request.id} slot=${request.slot} " +
                    "durationMs=${(request.preparedAtNanos - request.startedAtNanos) / 1_000_000.0}",
            )
        }
        val metadata = try {
            JSONObject(json).also {
                require(it.getInt("pageNumber") > 0) { "Invalid page number" }
                require(it.getInt("totalPages") >= it.getInt("pageNumber")) { "Invalid page total" }
                require(it.getDouble("progress").isFinite()) { "Invalid reading progress" }
                require(it.getString("locator").isNotBlank()) { "Missing page location" }
            }
        } catch (error: Exception) {
            worker.reject(request, "Invalid EPUB page metadata: ${error.message}")
            return
        }
        if (request.kind == RequestKind.PAGE && metadata.getInt("pageNumber") != request.page) {
            diagnostics.record(
                "capture_rejected_page_identity",
                "request=${request.id} expected=${request.page} actual=${metadata.getInt("pageNumber")}",
            )
            worker.reject(request, "The EPUB renderer returned the wrong page")
            return
        }
        val key = layoutKey ?: createLayoutKey().also { layoutKey = it }
        val width = worker.webView.width
        val height = worker.webView.height
        if (width != compositor.width || height != compositor.height || width <= 0 || height <= 0) {
            worker.reject(request, "EPUB page dimensions do not match the reader viewport")
            return
        }
        request.visualStateStartedAtNanos = System.nanoTime()
        worker.webView.postVisualStateCallback(request.id.toLong(), object : WebView.VisualStateCallback() {
            override fun onComplete(requestId: Long) {
                worker.webView.postOnAnimation {
                    if (destroyed || request.generation != generation || request !== worker.active) return@postOnAnimation
                    diagnostics.record(
                        "visual_state_complete",
                        "worker=${worker.name} request=${request.id} " +
                            "durationMs=${(System.nanoTime() - request.visualStateStartedAtNanos) / 1_000_000.0}",
                    )
                    val quality = if (request.slot == Slot.OVERVIEW) {
                        RenderQuality.OVERVIEW
                    } else RenderQuality.READING
                    val outputScale = if (quality == RenderQuality.OVERVIEW) {
                        minOf(
                            OVERVIEW_LINEAR_SCALE,
                            OVERVIEW_MAX_DIMENSION_PX.toFloat() / maxOf(width, height),
                        )
                    } else 1f
                    val outputWidth = (width * outputScale).roundToInt().coerceAtLeast(1)
                    val outputHeight = (height * outputScale).roundToInt().coerceAtLeast(1)
                    val bitmapConfig = if (quality == RenderQuality.OVERVIEW) {
                        Bitmap.Config.RGB_565
                    } else Bitmap.Config.ARGB_8888
                    val buffer = acquireBitmapBuffer(outputWidth, outputHeight, bitmapConfig)
                    if (buffer == null) {
                        worker.reject(request, "Not enough memory to render this EPUB page")
                        return@postOnAnimation
                    }
                    val canvas = buffer.canvas
                    val captureStart = System.nanoTime()
                    val saveCount = canvas.save()
                    try {
                        canvas.drawColor(pageColor)
                        canvas.scale(
                            outputWidth.toFloat() / width,
                            outputHeight.toFloat() / height,
                        )
                        canvas.clipRect(0, 0, width, height)
                        worker.webView.paintPage(canvas)
                    } catch (error: RuntimeException) {
                        bitmapPool.release(buffer.bitmap)
                        worker.reject(request, "Unable to capture EPUB page: ${error.message}")
                        return@postOnAnimation
                    } finally {
                        canvas.restoreToCount(saveCount)
                    }
                    diagnostics.record(
                        "capture_complete",
                        "worker=${worker.name} request=${request.id} quality=$quality " +
                            "output=${outputWidth}x$outputHeight durationMs=" +
                            ((System.nanoTime() - captureStart) / 1_000_000.0),
                    )
                    val location = BookLocation(metadata.getString("locator"))
                    val stablePageNumber = when (request.slot) {
                        Slot.PREVIOUS -> currentPageNumber - 1
                        Slot.NEXT -> currentPageNumber + 1
                        Slot.CURRENT, Slot.OVERVIEW -> metadata.getInt("pageNumber")
                    }
                    val stableTotal = if (request.slot == Slot.CURRENT && paginationExact) {
                        metadata.getInt("totalPages")
                    } else {
                        totalPages
                    }
                    val page = RenderedPage(
                        id = PageId(key, location),
                        start = location,
                        bitmap = buffer.bitmap,
                        contentRect = Rect(0, 0, outputWidth, outputHeight),
                        backgroundColor = pageColor,
                        pageNumber = stablePageNumber,
                        totalPages = stableTotal,
                        progress = metadata.getDouble("progress").coerceIn(0.0, 1.0),
                        producer = worker.name,
                        quality = quality,
                        semantics = if (quality == RenderQuality.READING) {
                            parsePageSemantics(metadata, outputWidth, outputHeight)
                        } else PageSemantics.EMPTY,
                    )
                    publish(request, page)
                    worker.complete(request)
                }
            }
        })
    }

    private fun publish(request: Request, page: RenderedPage) {
        if (page.layoutKey != layoutKey) {
            diagnostics.record("publish_rejected_layout", "request=${request.id}")
            bitmapPool.release(page.bitmap)
            return
        }
        if (request.anchor != null && repository.snapshot().current?.id != request.anchor) {
            diagnostics.record("publish_rejected_anchor", "request=${request.id}")
            bitmapPool.release(page.bitmap)
            return
        }
        when (request.slot) {
            Slot.CURRENT -> {
                replacementLoading = false
                pendingTurn = null
                knownBoundary = null
                val firstReady = repository.snapshot().current == null
                val retainedPages = transferRepositoryPagesToOverview(page)
                repository.reset(page) { outgoing ->
                    retainedPages.any { retained -> retained === outgoing }
                }
                currentPageNumber = page.pageNumber
                if (paginationExact) totalPages = page.totalPages
                compositor.show(page)
                if (promotionTargetPage == page.pageNumber && promotionStartedAtNanos != 0L) {
                    diagnostics.record(
                        "quality_promotion_complete",
                        "page=${page.pageNumber} request=${request.id} durationMs=" +
                            ((System.nanoTime() - promotionStartedAtNanos) / 1_000_000.0),
                    )
                }
                promotionStartedAtNanos = 0L
                promotionTargetPage = null
                promotedOverviewPage?.let(::releaseAfterDisplayHandoff)
                promotedOverviewPage = null
                publishLocation(page)
                state = ReaderState.Idle
                Log.d(LOG_TAG, "Published current page ${page.pageNumber}/${page.totalPages}")
                if (firstReady) listener.onReady()
                val pendingSeek = pendingSeekPage
                if (pendingSeek != null) {
                    requestReplacement(pendingSeek)
                } else {
                    if (reconcileExactPagination()) return
                    val forwardWorker = if (firstReady) prefetch else primary
                    forwardWorker.requestAdjacent(TurnDirection.FORWARD, generation, Slot.NEXT, page.id)
                    primary.requestAdjacent(TurnDirection.BACKWARD, generation, Slot.PREVIOUS, page.id)
                    heldDirection?.let { direction -> compositor.post { turn(direction) } }
                }
            }
            Slot.PREVIOUS -> {
                repository.putPrevious(page)
                if (pendingTurn == TurnDirection.BACKWARD && pendingTurnCount == 1) {
                    curlView.replaceDestination(page.bitmap)
                }
                resumePendingTurn(TurnDirection.BACKWARD)
            }
            Slot.NEXT -> {
                repository.putNext(page)
                if (pendingTurn == TurnDirection.FORWARD && pendingTurnCount == 1) {
                    curlView.replaceDestination(page.bitmap)
                }
                resumePendingTurn(TurnDirection.FORWARD)
            }
            Slot.OVERVIEW -> {
                overviewCache.put(page.pageNumber, page)?.let { old ->
                    if (old !== page) releaseAfterDisplayHandoff(old)
                }
                overviewView.updatePage(page)
                // Maintain a three-request rolling window, nearest pages first.
                requestOverviewNeighborhood(overviewFocusPage)
            }
        }
        diagnostics.record(
            "page_published",
            "request=${request.id} slot=${request.slot} page=${page.pageNumber} " +
                "quality=${page.quality} producer=${page.producer} totalMs=" +
                ((System.nanoTime() - request.startedAtNanos) / 1_000_000.0),
        )
        if (overviewVisible && request.slot != Slot.OVERVIEW) {
            if (request.slot == Slot.CURRENT) updateOverviewWindow() else overviewView.updatePage(page)
        }
    }

    private fun updateOverviewWindow() {
        val snapshot = repository.snapshot()
        overviewView.updateWindow(
            currentPageNumber,
            totalPages,
            overviewCache.values + listOfNotNull(snapshot.previous, snapshot.current, snapshot.next),
        )
    }

    private fun parsePageSemantics(
        metadata: JSONObject,
        bitmapWidth: Int,
        bitmapHeight: Int,
    ): PageSemantics {
        val encoded = metadata.optJSONObject("semantics")?.optJSONArray("actions")
            ?: return PageSemantics.EMPTY
        // DOM geometry is expressed in WebView CSS pixels, while Android captures
        // and displays the bitmap in physical pixels. Scale through the viewport
        // dimensions reported alongside the semantic snapshot.
        val viewportWidth = metadata.optDouble("width", bitmapWidth.toDouble())
            .takeIf { it.isFinite() && it > 0.0 } ?: bitmapWidth.toDouble()
        val viewportHeight = metadata.optDouble("height", bitmapHeight.toDouble())
            .takeIf { it.isFinite() && it > 0.0 } ?: bitmapHeight.toDouble()
        val scaleX = bitmapWidth / viewportWidth.toFloat()
        val scaleY = bitmapHeight / viewportHeight.toFloat()
        val actions = buildList {
            for (index in 0 until encoded.length()) {
                val action = encoded.optJSONObject(index) ?: continue
                val left = action.optDouble("left", Double.NaN).toFloat() * scaleX
                val top = action.optDouble("top", Double.NaN).toFloat() * scaleY
                val right = action.optDouble("right", Double.NaN).toFloat() * scaleX
                val bottom = action.optDouble("bottom", Double.NaN).toFloat() * scaleY
                if (!left.isFinite() || !top.isFinite() || !right.isFinite() ||
                    !bottom.isFinite() || right <= left || bottom <= top) continue
                val target = action.optString("target")
                if (target.isBlank()) continue
                val pageAction = when (action.optString("type")) {
                    "internal-link" -> PageAction.InternalLink(
                        action.optInt("sourceSection"),
                        target,
                    )
                    // External navigation has no policy yet, so it must not
                    // consume the reader's ordinary tap zones.
                    "external-link" -> continue
                    else -> continue
                }
                add(PageActionRegion(RectF(left, top, right, bottom), pageAction))
            }
        }
        return PageSemantics(actions)
    }

    /** Move still-nearby bitmap ownership out of the three-slot reading set before reset. */
    private fun transferRepositoryPagesToOverview(incoming: RenderedPage): List<RenderedPage> {
        if (!overviewVisible) return emptyList()
        val wanted = (overviewFocusPage - OVERVIEW_CACHE_RADIUS).coerceAtLeast(1)..
            (overviewFocusPage + OVERVIEW_CACHE_RADIUS).coerceAtMost(totalPages.coerceAtLeast(1))
        val retained = mutableListOf<RenderedPage>()
        val snapshot = repository.snapshot()
        for (outgoing in listOfNotNull(snapshot.previous, snapshot.current, snapshot.next)) {
            if (outgoing.pageNumber !in wanted || outgoing.pageNumber == incoming.pageNumber ||
                outgoing.layoutKey != incoming.layoutKey || outgoing.bitmap.isRecycled ||
                outgoing.pageNumber in overviewCache) continue
            overviewCache[outgoing.pageNumber] = outgoing
            retained += outgoing
            diagnostics.record(
                "overview_page_transferred",
                "page=${outgoing.pageNumber} from=repository",
            )
        }
        return retained
    }

    /** Continue a held volume-key turn once asynchronous edge preparation catches up. */
    private fun resumePendingTurn(direction: TurnDirection) {
        if (pendingTurn == direction) {
            compositor.post {
                if (pendingTurn == direction && state == ReaderState.Idle) completePendingTurn(direction)
            }
        } else if (heldDirection == direction) {
            compositor.post {
                if (heldDirection == direction && state == ReaderState.Idle) turn(direction)
            }
        }
    }

    private fun resumePendingIfReady() {
        val direction = pendingTurn ?: return
        val snapshot = repository.snapshot()
        val ready = when (direction) {
            TurnDirection.FORWARD -> snapshot.next != null
            TurnDirection.BACKWARD -> snapshot.previous != null
        }
        if (ready && state == ReaderState.Idle) completePendingTurn(direction)
    }

    private fun publishLocation(page: RenderedPage) {
        listener.onPagination(page.pageNumber, page.totalPages)
        listener.onRelocated(page.start.value, page.progress)
    }

    private fun reconcileExactPagination(): Boolean {
        if (!paginationCompleteAvailable || paginationExact || state != ReaderState.Idle ||
            pendingTurn != null) return false
        val location = repository.snapshot().current?.start ?: return false
        paginationExact = true
        generation += 1
        state = ReaderState.Reflowing
        primary.cancelRequests()
        prefetch.cancelRequests()
        primary.requestLocation(location, generation, Slot.CURRENT)
        return true
    }

    private fun retryExactPagination() {
        if (state == ReaderState.Idle && pendingTurn == null) reconcileExactPagination()
    }

    private fun createLayoutKey() = LayoutKey(
        bookRevision = contentHash,
        viewportWidthPx = compositor.width.coerceAtLeast(1),
        viewportHeightPx = compositor.height.coerceAtLeast(1),
        densityDpi = view.resources.displayMetrics.densityDpi,
        fontScale = view.resources.configuration.fontScale,
        styleRevision = styleRevision
    )

    private fun acquireBitmapBuffer(
        width: Int,
        height: Int,
        config: Bitmap.Config,
    ): BitmapPool.Buffer? = try {
        bitmapPool.acquire(width, height, config).also { buffer ->
            diagnostics.record(
                "bitmap_acquired",
                "size=${width}x$height config=$config reused=${buffer.reused} " +
                    "poolRemaining=${bitmapPool.retainedCount}",
            )
        }
    } catch (_: OutOfMemoryError) {
        diagnostics.record("bitmap_allocation_retry", "size=${width}x$height")
        bitmapPool.clear()
        if (state != ReaderState.Turning) repository.trimToCurrent()
        try {
            bitmapPool.acquire(width, height, config).also { buffer ->
                diagnostics.record(
                    "bitmap_acquired",
                    "size=${width}x$height reused=${buffer.reused} afterRetry=true",
                )
            }
        } catch (_: OutOfMemoryError) {
            diagnostics.record("bitmap_allocation_failed", "size=${width}x$height")
            null
        }
    }

    /**
     * A View display list may retain the preceding bitmap for the current frame.
     * Delay returning it to the mutable pool until two traversal boundaries have passed.
     */
    private fun releaseAfterDisplayHandoff(page: RenderedPage) {
        compositor.postOnAnimation {
            compositor.postOnAnimation {
                if (!destroyed) bitmapPool.release(page.bitmap)
            }
        }
    }

    private fun cancelReplacementForLayoutReflow() {
        if (!replacementLoading) return
        replacementLoading = false
        val promoted = promotedOverviewPage
        promotedOverviewPage = null
        promotionStartedAtNanos = 0L
        promotionTargetPage = null
        repository.snapshot().current?.let(compositor::show)
        promoted?.let(::releaseAfterDisplayHandoff)
    }

    /** Restore the repository-backed page and release any preview owned by a failed replacement. */
    private fun failCurrentRender(message: String) {
        heldDirection = null
        val wasReplacement = replacementLoading || promotedOverviewPage != null
        replacementLoading = false
        compositor.setTargetLoading(false)
        if (wasReplacement) {
            val promoted = promotedOverviewPage
            promotedOverviewPage = null
            promotionStartedAtNanos = 0L
            promotionTargetPage = null
            repository.snapshot().current?.let { current ->
                compositor.show(current)
                publishLocation(current)
            }
            promoted?.let(::releaseAfterDisplayHandoff)
        }
        state = ReaderState.Idle
        listener.onError(message)
        pendingSeekPage?.let(::requestReplacement)
    }

    @Suppress("DEPRECATION")
    private fun handleMemoryPressure(level: Int) {
        if (destroyed) return
        diagnostics.record(
            "memory_trim",
            "level=$level poolCount=${bitmapPool.retainedCount} poolBytes=${bitmapPool.retainedBytes}",
        )
        bitmapPool.clear()
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) return
        if (state == ReaderState.Turning) {
            pendingTrimLevel = maxOf(pendingTrimLevel, level)
            return
        }
        // A memory trim must not cancel the only request capable of leaving Opening/Reflowing.
        if (primary.active?.slot != Slot.CURRENT) primary.cancelRequests()
        if (prefetch.active?.slot != Slot.CURRENT) prefetch.cancelRequests()
        repository.trimToCurrent()
        clearOverviewCache()
        knownBoundary = null
    }

    private fun applyPendingMemoryPressure() {
        val level = pendingTrimLevel
        if (level == 0 || state == ReaderState.Turning) return
        pendingTrimLevel = 0
        handleMemoryPressure(level)
    }

    private fun handleRendererDeath(worker: Worker, crashed: Boolean) {
        diagnostics.record(
            "renderer_fatal",
            "worker=${worker.name} crashed=$crashed policy=close_reader",
        )
        Log.e(LOG_TAG, "[${worker.name}] WebView renderer process died; closing reader")
        destroy()
        listener.onError("The EPUB renderer stopped unexpectedly. Close and reopen the book to retry.")
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        applicationContext.unregisterComponentCallbacks(memoryCallbacks)
        state = ReaderState.Closed
        curlView.dispose()
        promotedOverviewPage?.bitmap?.takeUnless(Bitmap::isRecycled)?.recycle()
        promotedOverviewPage = null
        repository.clear()
        clearOverviewCache()
        bitmapPool.clear()
        primary.destroy()
        prefetch.destroy()
        pathHandler.unregister(bookToken)
    }

    private inner class Worker(private val workerContext: Context, val name: String) {
        private var epoch = 0
        val webView = createWebView()
        val requests = ArrayDeque<Request>()
        var active: Request? = null
        var ready = false
        private val requestTimeout = Runnable {
            active?.let { reject(it, "Timed out preparing the EPUB page") }
        }
        private var rendererStarted = false
        private var gone = false

        private fun createWebView(): OffscreenPageWebView {
            epoch += 1
            val viewEpoch = epoch
            return OffscreenPageWebView(workerContext).apply {
                setBackgroundColor(pageColor)
                settings.javaScriptEnabled = true
                // Pagination charts and stable EPUB locations are persisted by
                // reader-cache.ts in this fixed asset origin's localStorage.
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                isFocusable = false
                isClickable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                addJavascriptInterface(Bridge(this@Worker, viewEpoch), "HeliumReader")
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                        Log.d(LOG_TAG, "[$name] ${message.message()}")
                        return true
                    }
                }
                webViewClient = object : WebViewClientCompat() {
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                        if (request.url.isTrustedBitmapRendererUrl()) assetLoader.shouldInterceptRequest(request.url)
                        else WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))

                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                        !request.url.isTrustedBitmapRendererUrl()

                    override fun onPageFinished(view: WebView, url: String) {
                        if (view !== webView || url != RENDERER_URL || rendererStarted || destroyed) return
                        rendererStarted = true
                        openBook(this@Worker)
                    }

                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        if (view !== webView || gone || destroyed) return true
                        gone = true
                        cancelRequests()
                        handleRendererDeath(this@Worker, detail.didCrash())
                        return true
                    }
                }
            }
        }

        fun isCurrentEpoch(candidate: Int) = !gone && candidate == epoch

        fun load() = webView.loadUrl(RENDERER_URL)

        fun evaluate(call: String) {
            if (!gone) webView.evaluateJavascript("window.HeliumEpub?.$call;", null)
        }

        fun request(page: Int, generation: Int, slot: Slot) {
            requests.addLast(Request(++requestSequence, generation, page, slot, RequestKind.PAGE))
            drain()
        }

        fun requestCurrent(generation: Int, slot: Slot) {
            requests.addLast(Request(++requestSequence, generation, 0, slot, RequestKind.CURRENT))
            drain()
        }

        fun requestAdjacent(
            direction: TurnDirection,
            generation: Int,
            slot: Slot,
            anchor: PageId
        ) {
            requests.addLast(
                Request(++requestSequence, generation, 0, slot, RequestKind.ADJACENT, direction, anchor)
            )
            drain()
        }

        fun hasAdjacent(anchor: PageId, direction: TurnDirection): Boolean =
            active?.let {
                it.kind == RequestKind.ADJACENT && it.anchor == anchor && it.direction == direction
            } == true || requests.any {
                it.kind == RequestKind.ADJACENT && it.anchor == anchor && it.direction == direction
            }

        fun hasPageRequest(page: Int): Boolean =
            active?.let { it.kind == RequestKind.PAGE && it.page == page } == true ||
                requests.any { it.kind == RequestKind.PAGE && it.page == page }

        fun overviewRequestCount(): Int =
            (if (active?.slot == Slot.OVERVIEW) 1 else 0) + requests.count { it.slot == Slot.OVERVIEW }

        fun retainOverviewRequests(range: IntRange) {
            requests.removeAll { it.slot == Slot.OVERVIEW && it.page !in range }
        }

        fun requestLocation(locator: BookLocation, generation: Int, slot: Slot) {
            requests.addLast(
                Request(
                    ++requestSequence,
                    generation,
                    0,
                    slot,
                    RequestKind.LOCATION,
                    locator = locator
                )
            )
            drain()
        }

        fun requestHref(sourceSection: Int, href: String, generation: Int, slot: Slot) {
            requests.addLast(
                Request(
                    ++requestSequence,
                    generation,
                    0,
                    slot,
                    RequestKind.HREF,
                    sourceSection = sourceSection,
                    href = href,
                )
            )
            drain()
        }

        fun drain() {
            if (!ready || active != null || destroyed) return
            val request = requests.removeFirstOrNull() ?: return
            active = request
            webView.postDelayed(requestTimeout, PAGE_REQUEST_TIMEOUT_MS)
            request.startedAtNanos = System.nanoTime()
            diagnostics.record(
                "request_started",
                "worker=$name request=${request.id} kind=${request.kind} slot=${request.slot} " +
                    "queueMs=${(System.nanoTime() - request.queuedAtNanos) / 1_000_000.0}",
            )
            val call = when (request.kind) {
                RequestKind.CURRENT -> "prepareCurrentBitmapPage(${request.id}, ${request.generation})"
                RequestKind.PAGE -> "prepareBitmapPage(${request.page}, ${request.id}, ${request.generation})"
                RequestKind.ADJACENT -> {
                    val direction = request.direction!!.name.lowercase()
                    "prepareAdjacentBitmapPage(${JSONObject.quote(request.anchor!!.location.value)}, " +
                        "\"$direction\", ${request.id}, ${request.generation})"
                }
                RequestKind.LOCATION -> "prepareBitmapLocation(" +
                    "${JSONObject.quote(request.locator!!.value)}, ${request.id}, ${request.generation})"
                RequestKind.HREF -> "prepareBitmapHref(${request.sourceSection}, " +
                    "${JSONObject.quote(request.href)}, ${request.id}, ${request.generation})"
            }
            evaluate(call)
        }

        fun complete(request: Request) {
            if (active !== request) return
            webView.removeCallbacks(requestTimeout)
            active = null
            drain()
        }

        fun reject(request: Request, message: String) {
            if (active !== request) return
            complete(request)
            if (request.generation != generation) return
            if (request.slot == Slot.CURRENT) {
                failCurrentRender(message)
            } else {
                // A failed chapter is retryable; only an explicit boundary marks the end of a book.
                if (pendingTurn == request.direction && request.anchor == repository.snapshot().current?.id) {
                    heldDirection = null
                    cancelTurnImmediately()
                    repository.snapshot().current?.let { compositor.show(it); publishLocation(it) }
                    listener.onError(message)
                }
                Log.w(LOG_TAG, "Unable to prepare bitmap: $message")
            }
        }

        fun cancelRequests() {
            webView.removeCallbacks(requestTimeout)
            requests.clear()
            active = null
        }

        fun destroy() {
            cancelRequests()
            (webView.parent as? android.view.ViewGroup)?.removeView(webView)
            if (!gone) {
                webView.removeJavascriptInterface("HeliumReader")
                webView.stopLoading()
                webView.loadUrl("about:blank")
            }
            webView.destroy()
        }
    }

    private inner class Bridge(private val worker: Worker, private val epoch: Int) {
        private fun dispatch(block: () -> Unit) {
            if (!worker.isCurrentEpoch(epoch) || destroyed) return
            worker.webView.post {
                if (worker.isCurrentEpoch(epoch) && !destroyed) block()
            }
        }

        @JavascriptInterface
        fun onBookReady() = dispatch {
            worker.ready = true
            worker.drain()
            startIfReady()
        }

        @JavascriptInterface
        fun onReaderSettled() = dispatch {
            if (state == ReaderState.Reflowing && worker === primary && worker.active == null &&
                worker.requests.isEmpty()) {
                val pending = pendingSeekPage
                if (pending != null) {
                    pendingSeekPage = null
                    beginReplacement(pending)
                } else {
                    val location = repository.snapshot().current?.start
                    if (location == null) requestCurrent(worker, Slot.CURRENT)
                    else worker.requestLocation(location, generation, Slot.CURRENT)
                }
            }
        }

        @JavascriptInterface
        fun onBitmapPaginationComplete() = dispatch {
            if (worker !== primary) return@dispatch
            paginationCompleteAvailable = true
            reconcileExactPagination()
        }

        @JavascriptInterface
        fun onBitmapPageReady(requestId: Int, resultGeneration: Int, json: String) = dispatch {
            val request = worker.active
            if (request == null || request.id != requestId || request.generation != resultGeneration) return@dispatch
            diagnostics.record("renderer_ready", "worker=${worker.name} request=$requestId")
            accept(worker, request, json)
        }

        @JavascriptInterface
        fun onBitmapPageError(requestId: Int, resultGeneration: Int, message: String) = dispatch {
            val request = worker.active
            if (request == null || request.id != requestId || request.generation != resultGeneration) return@dispatch
            worker.reject(request, message)
        }

        @JavascriptInterface
        fun onBitmapBoundary(requestId: Int, resultGeneration: Int) = dispatch {
            val request = worker.active ?: return@dispatch
            if (request.id != requestId || request.generation != resultGeneration ||
                request.generation != generation) return@dispatch
            val direction = request.direction ?: return@dispatch
            val anchor = request.anchor ?: return@dispatch
            worker.complete(request)
            if (repository.snapshot().current?.id != anchor) return@dispatch
            knownBoundary = anchor to direction
            if (pendingTurn == direction) {
                cancelTurnImmediately()
                repository.snapshot().current?.let { compositor.show(it); publishLocation(it) }
            }
        }

        @JavascriptInterface
        fun onReaderError(code: String, message: String) = dispatch {
            listener.onError("$code: $message")
        }
    }

    private fun openBook(worker: Worker) {
        val bookUrl = "https://${WebViewAssetLoader.DEFAULT_DOMAIN}/books/$bookToken"
        worker.webView.evaluateJavascript(
            "window.HeliumEpub.openBook(" +
                "${JSONObject.quote(bookUrl)}, ${locator?.let(JSONObject::quote) ?: "null"}, " +
                "${JSONObject.quote(backgroundColor)}, ${JSONObject.quote(foregroundColor)}, " +
                "${JSONObject.quote(accentColor)}, $style, ${JSONObject.quote(contentHash)}, " +
                "$initialProgress, ${worker === primary});",
            null
        )
    }

    private data class Request(
        val id: Int,
        val generation: Int,
        val page: Int,
        val slot: Slot,
        val kind: RequestKind,
        val direction: TurnDirection? = null,
        val anchor: PageId? = null,
        val locator: BookLocation? = null,
        val sourceSection: Int? = null,
        val href: String? = null,
        val queuedAtNanos: Long = System.nanoTime(),
        var startedAtNanos: Long = 0L,
        var preparedAtNanos: Long = 0L,
        var visualStateStartedAtNanos: Long = 0L,
    )

    private enum class Slot { PREVIOUS, CURRENT, NEXT, OVERVIEW }
    private enum class RequestKind { CURRENT, PAGE, ADJACENT, LOCATION, HREF }

    private companion object {
        const val PAGE_REQUEST_TIMEOUT_MS = 30_000L
        const val MAX_OVERVIEW_REQUESTS = 3
        const val OVERVIEW_CACHE_RADIUS = 5
        const val OVERVIEW_LINEAR_SCALE = .5f
        const val OVERVIEW_MAX_DIMENSION_PX = 1024
        const val LOG_TAG = "BitmapReader"
        const val RENDERER_URL =
            "https://${WebViewAssetLoader.DEFAULT_DOMAIN}/assets/epub-renderer/index.html"
    }
}

private fun Uri.isTrustedBitmapRendererUrl(): Boolean =
    scheme == "https" && host == WebViewAssetLoader.DEFAULT_DOMAIN
