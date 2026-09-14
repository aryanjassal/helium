package com.elementite.helium.data.reader

import android.content.Context
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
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
import com.elementite.helium.data.reader.bitmap.ReaderState
import com.elementite.helium.data.reader.bitmap.ReaderDiagnostics
import com.elementite.helium.data.reader.bitmap.RenderedPage
import com.elementite.helium.data.reader.bitmap.ThreePageRepository
import com.elementite.helium.data.reader.bitmap.TurnDirection
import com.elementite.helium.data.reader.curl.PageCurlView
import org.json.JSONObject
import java.io.ByteArrayInputStream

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
    private val diagnostics = ReaderDiagnostics()
    private val bitmapPool = BitmapPool()
    private val repository = ThreePageRepository<RenderedPage> { bitmapPool.release(it.bitmap) }
    private val overviewCache = linkedMapOf<Int, RenderedPage>()
    private var overviewFocusPage = 1
    private val compositor = BitmapPageView(context).apply {
        setBackgroundColor(pageColor)
        onNavigate = ::turn
        onTurnBegin = ::beginInteractiveTurn
        onTurnProgress = { progress -> curlView.setTurnProgress(progress) }
        onTurnRelease = ::releaseInteractiveTurn
        onToggleControls = listener::onToggleControls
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
            if (state == ReaderState.Idle && page != currentPageNumber) beginReplacement(page)
        }
        onRequestPages = { range ->
            overviewFocusPage = (range.first + range.last) / 2
            requestOverviewNeighborhood(overviewFocusPage)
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
        if (destroyed || overviewVisible == visible) return
        overviewVisible = visible
        cancelTurnImmediately()
        heldDirection = null
        if (visible) {
            val snapshot = repository.snapshot()
            overviewView.show(
                currentPageNumber,
                totalPages,
                overviewCache.values + listOfNotNull(snapshot.previous, snapshot.current, snapshot.next),
                overviewBackgroundColor,
                pageColor,
            )
        } else overviewView.hide()
    }

    override fun setPageAnimation(animation: String) {
        pageAnimation = if (animation == "curl") "curl" else "slide"
        if (pageAnimation != "curl" && state == ReaderState.Turning) cancelTurnImmediately()
    }

    override fun setReadingStyle(json: String) {
        if (destroyed || style == json) return
        cancelTurnImmediately()
        style = json
        styleRevision += 1
        clearOverviewCache()
        generation += 1
        paginationExact = false
        paginationCompleteAvailable = false
        totalPages = 0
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
        if (finished && page.isFinite()) seekPage(page.toInt())
    }

    override fun seekPage(page: Int) {
        if (destroyed || state != ReaderState.Idle || page < 1) return
        beginReplacement(page.coerceAtMost(totalPages.coerceAtLeast(page)))
    }

    override fun next() = turn(TurnDirection.FORWARD)

    override fun previous() = turn(TurnDirection.BACKWARD)

    override fun resize() {
        if (destroyed || view.width <= 0 || view.height <= 0) return
        val newKey = createLayoutKey()
        if (newKey == layoutKey) return
        cancelTurnImmediately()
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
        compositor.setTargetLoading(true)
        listener.onPagination(page, totalPages)
        primary.cancelRequests()
        prefetch.cancelRequests()
        primary.request(page, generation, Slot.CURRENT)
    }

    private fun requestOverviewNeighborhood(center: Int) {
        if (!overviewVisible || totalPages < 1) return
        val wanted = (center - OVERVIEW_CACHE_RADIUS).coerceAtLeast(1)..
            (center + OVERVIEW_CACHE_RADIUS).coerceAtMost(totalPages)
        val snapshot = repository.snapshot()
        val resident = listOfNotNull(snapshot.previous, snapshot.current, snapshot.next)
            .mapTo(mutableSetOf(), RenderedPage::pageNumber)
        prefetch.retainOverviewRequests(wanted)
        for (page in wanted) {
            if (page !in overviewCache && page !in resident && !prefetch.hasPageRequest(page)) {
                prefetch.request(page, generation, Slot.OVERVIEW)
            }
        }
        overviewCache.keys.filter { it !in wanted }.forEach { number ->
            overviewCache.remove(number)?.let { bitmapPool.release(it.bitmap) }
        }
        updateOverviewCards()
    }

    private fun clearOverviewCache() {
        overviewCache.values.forEach { bitmapPool.release(it.bitmap) }
        overviewCache.clear()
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
        compositor.setTargetLoading(false)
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
        val metadata = JSONObject(json)
        if (request.kind == RequestKind.PAGE && metadata.getInt("pageNumber") != request.page) {
            diagnostics.record(
                "capture_rejected_page_identity",
                "request=${request.id} expected=${request.page} actual=${metadata.getInt("pageNumber")}",
            )
            worker.complete(request)
            if (request.slot == Slot.CURRENT) {
                compositor.setTargetLoading(false)
                listener.onError("The EPUB renderer returned the wrong page")
            }
            return
        }
        val key = layoutKey ?: createLayoutKey().also { layoutKey = it }
        val width = worker.webView.width
        val height = worker.webView.height
        if (width != compositor.width || height != compositor.height || width <= 0 || height <= 0) {
            worker.complete(request)
            if (request.slot == Slot.CURRENT) listener.onError("EPUB page dimensions do not match the reader viewport")
            return
        }
        val invalidation = worker.webView.invalidationVersion
        worker.webView.postVisualStateCallback(request.id.toLong(), object : WebView.VisualStateCallback() {
            override fun onComplete(requestId: Long) {
                worker.webView.postOnAnimation {
                    if (destroyed || request.generation != generation || request !== worker.active) return@postOnAnimation
                    if (worker.webView.invalidationVersion != invalidation && request.paintAttempts++ < MAX_PAINT_RETRIES) {
                        accept(worker, request, json)
                        return@postOnAnimation
                    }
                    val buffer = acquireBitmapBuffer(width, height)
                    if (buffer == null) {
                        worker.complete(request)
                        if (request.slot == Slot.CURRENT) {
                            listener.onError("Not enough memory to render this EPUB page")
                        }
                        return@postOnAnimation
                    }
                    val canvas = buffer.canvas
                    val captureStart = System.nanoTime()
                    canvas.save()
                    canvas.drawColor(pageColor)
                    canvas.clipRect(0, 0, width, height)
                    worker.webView.paintPage(canvas)
                    canvas.restore()
                    diagnostics.record(
                        "capture_complete",
                        "worker=${worker.name} request=${request.id} durationMs=" +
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
                        end = location,
                        bitmap = buffer.bitmap,
                        contentRect = Rect(0, 0, width, height),
                        backgroundColor = pageColor,
                        pageNumber = stablePageNumber,
                        totalPages = stableTotal,
                        progress = metadata.getDouble("progress").coerceIn(0.0, 1.0),
                        producer = worker.name,
                        createdAtNanos = System.nanoTime()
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
                pendingTurn = null
                knownBoundary = null
                repository.reset(page)
                currentPageNumber = page.pageNumber
                if (paginationExact) totalPages = page.totalPages
                compositor.show(page)
                publishLocation(page)
                val firstReady = state == ReaderState.Opening
                state = ReaderState.Idle
                Log.d(LOG_TAG, "Published current page ${page.pageNumber}/${page.totalPages}")
                if (firstReady) listener.onReady()
                if (reconcileExactPagination()) return
                val forwardWorker = if (firstReady) prefetch else primary
                forwardWorker.requestAdjacent(TurnDirection.FORWARD, generation, Slot.NEXT, page.id)
                primary.requestAdjacent(TurnDirection.BACKWARD, generation, Slot.PREVIOUS, page.id)
                heldDirection?.let { direction -> compositor.post { turn(direction) } }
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
                    if (old !== page) bitmapPool.release(old.bitmap)
                }
                overviewView.updatePage(page)
            }
        }
        diagnostics.record(
            "page_published",
            "request=${request.id} slot=${request.slot} page=${page.pageNumber} producer=${page.producer}",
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

    private fun acquireBitmapBuffer(width: Int, height: Int): BitmapPool.Buffer? = try {
        bitmapPool.acquire(width, height).also { buffer ->
            diagnostics.record(
                "bitmap_acquired",
                "size=${width}x$height reused=${buffer.reused} poolRemaining=${bitmapPool.retainedCount}",
            )
        }
    } catch (_: OutOfMemoryError) {
        diagnostics.record("bitmap_allocation_retry", "size=${width}x$height")
        bitmapPool.clear()
        if (state != ReaderState.Turning) repository.trimToCurrent()
        try {
            bitmapPool.acquire(width, height).also { buffer ->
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
        primary.cancelRequests()
        prefetch.cancelRequests()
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

    private fun terminateForRendererDeath(worker: Worker, crashed: Boolean): Nothing {
        diagnostics.record(
            "renderer_fatal",
            "worker=${worker.name} crashed=$crashed policy=terminate_process",
        )
        Log.e(LOG_TAG, "[${worker.name}] WebView renderer process died; terminating app")
        android.os.Process.killProcess(android.os.Process.myPid())
        kotlin.system.exitProcess(RENDERER_FATAL_EXIT_CODE)
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        applicationContext.unregisterComponentCallbacks(memoryCallbacks)
        state = ReaderState.Closed
        curlView.dispose()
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
        private var rendererStarted = false
        private var gone = false

        private fun createWebView(): OffscreenPageWebView {
            epoch += 1
            val viewEpoch = epoch
            return OffscreenPageWebView(workerContext).apply {
                setBackgroundColor(pageColor)
                settings.javaScriptEnabled = true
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
                    terminateForRendererDeath(this@Worker, detail.didCrash())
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

        fun drain() {
            if (!ready || active != null || destroyed) return
            val request = requests.removeFirstOrNull() ?: return
            active = request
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
            }
            evaluate(call)
        }

        fun complete(request: Request) {
            if (active === request) active = null
            drain()
        }

        fun cancelRequests() {
            requests.clear()
            active = null
        }

        fun destroy() {
            cancelRequests()
            if (gone) return
            webView.removeJavascriptInterface("HeliumReader")
            webView.stopLoading()
            webView.loadUrl("about:blank")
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

        @JavascriptInterface fun onPagination(current: Int, total: Int) = Unit
        @JavascriptInterface fun onRelocated(locator: String, progress: Double) = Unit
        @JavascriptInterface fun onToggleControls() = Unit

        @JavascriptInterface
        fun onReaderSettled() = dispatch {
            if (state == ReaderState.Reflowing && worker === primary && worker.active == null &&
                worker.requests.isEmpty()) {
                val location = repository.snapshot().current?.start
                if (location == null) requestCurrent(worker, Slot.CURRENT)
                else worker.requestLocation(location, generation, Slot.CURRENT)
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
            worker.complete(request)
            if (request.slot == Slot.CURRENT) {
                compositor.setTargetLoading(false)
                listener.onError(message)
            }
            else {
                val direction = request.direction
                val anchor = request.anchor
                if (direction != null && anchor != null && repository.snapshot().current?.id == anchor) {
                    knownBoundary = anchor to direction
                    if (pendingTurn == direction) {
                        pendingTurn = null
                        pendingTurnCount = 0
                        compositor.setTargetLoading(false)
                        repository.snapshot().current?.let(::publishLocation)
                    }
                }
                Log.w(LOG_TAG, "Unable to prepare adjacent bitmap: $message")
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
        var paintAttempts: Int = 0,
        val queuedAtNanos: Long = System.nanoTime(),
    )

    private enum class Slot { PREVIOUS, CURRENT, NEXT, OVERVIEW }
    private enum class RequestKind { CURRENT, PAGE, ADJACENT, LOCATION }

    private companion object {
        const val MAX_PAINT_RETRIES = 3
        const val OVERVIEW_CACHE_RADIUS = 5
        const val RENDERER_FATAL_EXIT_CODE = 10
        const val LOG_TAG = "BitmapReader"
        const val RENDERER_URL =
            "https://${WebViewAssetLoader.DEFAULT_DOMAIN}/assets/epub-renderer/index.html"
    }
}

private fun Uri.isTrustedBitmapRendererUrl(): Boolean =
    scheme == "https" && host == WebViewAssetLoader.DEFAULT_DOMAIN
