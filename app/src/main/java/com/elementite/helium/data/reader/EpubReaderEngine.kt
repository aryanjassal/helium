package com.elementite.helium.data.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.util.Log
import android.view.View
import android.view.ViewGroup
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
import com.elementite.helium.data.reader.curl.PageCurlView
import com.elementite.helium.data.reader.curl.PageSnapshotCache
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.concurrent.Executors
import kotlin.math.abs

/** Hosts a semantic WebView and a stationary, non-interactive page-staging WebView. */
class EpubReaderEngine(
    context: Context,
    sourceUri: Uri,
    private val contentHash: String,
    private val locator: String?,
    private val initialProgress: Double,
    private val backgroundColor: String,
    private val foregroundColor: String,
    private val accentColor: String,
    initialStyle: String,
    private val listener: ReaderEngineListener
) : ReaderEngine {
    private var activeRendererStarted = false
    private var stagingRendererStarted = false
    private var activeReady = false
    private var activeRendererGone = false
    private var stagingRendererGone = false
    private var stagingReady = false
    private var destroyed = false
    private var pageAnimation = "slide"
    private var readingStyle = initialStyle
    private var pageColor = backgroundColor.toColorInt()
    private var currentPage = 0
    private var totalPages = 0
    private var snapshotRequest = 0
    private var snapshotGeneration = 0
    private var snapshotInProgress = false
    private var pendingSnapshotOffset: Int? = null
    private val pendingSnapshotOffsets = ArrayDeque<Int>()
    private var curlDirection: String? = null
    private var overviewVisible = false
    private var commitHandoff = false
    private var handoffForward = true
    private var handoffToken = 0
    private val snapshots = PageSnapshotCache()
    private val snapshotExecutor = Executors.newSingleThreadExecutor()
    private val curlView = PageCurlView(context)

    private val pathHandler = EpubPathHandler(context.contentResolver)
    private val token = pathHandler.register(sourceUri)
    private val assetLoader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        .addPathHandler("/books/", pathHandler)
        .build()

    val webView: WebView = createWebView(context, staging = false)

    /** Kept full-size behind the active reader while it prepares a requested page. */
    private lateinit var stagingWebView: WebView

    /** Both WebViews share the exact viewport; the persistent GL surface stays above them. */
    override val view: FrameLayout = FrameLayout(context).apply {
        setBackgroundColor(pageColor)
        addView(webView, FrameLayout.LayoutParams(-1, -1))
        addView(curlView, FrameLayout.LayoutParams(-1, -1))
    }

    private fun startStagingRenderer() {
        if (destroyed || !activeReady || pageAnimation != "curl" || stagingRendererGone ||
            this::stagingWebView.isInitialized) return
        stagingWebView = createWebView(view.context, staging = true).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            isFocusable = false
            isFocusableInTouchMode = false
            isClickable = false
        }
        view.addView(stagingWebView, 0, FrameLayout.LayoutParams(-1, -1))
    }

    private fun createWebView(context: Context, staging: Boolean): WebView = WebView(context).apply {
        setBackgroundColor(pageColor)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        addJavascriptInterface(ReaderBridge(staging), "HeliumReader")
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                val label = if (staging) "staging" else "active"
                val text = "[$label] ${message.message()} [${message.sourceId()}:${message.lineNumber()}]"
                when (message.messageLevel()) {
                    ConsoleMessage.MessageLevel.ERROR -> Log.e(LOG_TAG, text)
                    ConsoleMessage.MessageLevel.WARNING -> Log.w(LOG_TAG, text)
                    else -> Log.d(LOG_TAG, text)
                }
                return true
            }
        }
        webViewClient = object : WebViewClientCompat() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? = if (request.url.isTrustedRendererUrl()) {
                assetLoader.shouldInterceptRequest(request.url)
            } else {
                WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                !request.url.isTrustedRendererUrl()

            override fun onPageFinished(view: WebView, url: String) {
                if (url != RENDERER_URL || destroyed) return
                if (staging) {
                    if (stagingRendererStarted) return
                    stagingRendererStarted = true
                } else {
                    if (activeRendererStarted) return
                    activeRendererStarted = true
                }
                openBook(view, staging)
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                (view.parent as? ViewGroup)?.removeView(view)
                view.removeJavascriptInterface("HeliumReader")
                view.destroy()
                if (staging) {
                    stagingRendererGone = true
                    stagingReady = false
                    cancelSnapshotWork(clearCache = true)
                    Log.w(LOG_TAG, "Staging renderer stopped; curl will fall back to slide")
                } else {
                    activeRendererGone = true
                    listener.onError("The EPUB renderer stopped unexpectedly")
                }
                return true
            }
        }
        loadUrl(RENDERER_URL)
    }

    private fun openBook(target: WebView, staging: Boolean) {
        val bookUrl = "https://${WebViewAssetLoader.DEFAULT_DOMAIN}/books/$token"
        target.evaluateJavascript(
            "window.HeliumEpub.openBook(" +
                "${JSONObject.quote(bookUrl)}, " +
                "${locator?.let(JSONObject::quote) ?: "null"}, " +
                "${JSONObject.quote(backgroundColor)}, " +
                "${JSONObject.quote(foregroundColor)}, " +
                "${JSONObject.quote(accentColor)}, $readingStyle, " +
                "${JSONObject.quote(contentHash)}, $initialProgress, ${!staging});",
            null
        )
    }

    override fun setVolumeDirection(forward: Boolean?) {
        if (activeRendererGone) return
        val direction = when (forward) {
            true -> "\"forward\""
            false -> "\"backward\""
            null -> "null"
        }
        webView.evaluateJavascript("window.HeliumEpub?.setVolumeDirection($direction);", null)
    }

    override fun setOverview(visible: Boolean) {
        overviewVisible = visible
        if (visible) cancelSnapshotWork(clearCache = false)
        if (!activeRendererGone) webView.evaluateJavascript("window.HeliumEpub?.setOverview($visible);", null)
        if (!visible && pageAnimation == "curl") refreshSnapshots()
    }

    override fun setPageAnimation(animation: String) {
        pageAnimation = if (animation == "curl") "curl" else "slide"
        if (!activeRendererGone) {
            webView.evaluateJavascript(
                "window.HeliumEpub?.setPageAnimation(${JSONObject.quote(pageAnimation)});",
                null
            )
        }
        if (pageAnimation == "curl") refreshSnapshots() else {
            cancelSnapshotWork(clearCache = true)
            curlView.hide()
        }
        if (pageAnimation == "curl" && !hasStagingRenderer()) {
            webView.postDelayed({ startStagingRenderer() }, STAGING_START_DELAY_MS)
        }
    }

    override fun setReadingStyle(json: String) {
        readingStyle = json
        pageColor = runCatching {
            JSONObject(json).optString("background", backgroundColor).toColorInt()
        }.getOrDefault(backgroundColor.toColorInt())
        view.setBackgroundColor(pageColor)
        webView.setBackgroundColor(pageColor)
        if (hasStagingRenderer()) stagingWebView.setBackgroundColor(pageColor)
        cancelSnapshotWork(clearCache = true)
        if (!activeRendererGone) webView.evaluateJavascript("window.HeliumEpub?.setReadingStyle($json);", null)
        if (hasStagingRenderer()) {
            stagingWebView.evaluateJavascript("window.HeliumEpub?.setReadingStyle($json);", null)
        }
    }

    override fun scrubPage(page: Float, finished: Boolean) {
        if (!activeRendererGone && page.isFinite()) {
            webView.evaluateJavascript("window.HeliumEpub?.scrubPage($page, $finished);", null)
        }
    }

    override fun seekPage(page: Int) {
        if (!activeRendererGone) webView.evaluateJavascript("window.HeliumEpub?.seekPage($page);", null)
    }

    override fun next() = evaluate("nextPage")

    override fun previous() = evaluate("previousPage")

    override fun resize() {
        cancelSnapshotWork(clearCache = true)
        if (!activeRendererGone) webView.evaluateJavascript("window.HeliumEpub?.resizeReader();", null)
        if (hasStagingRenderer()) stagingWebView.evaluateJavascript("window.HeliumEpub?.resizeReader();", null)
    }

    /** Capture the stable active page, then render both neighbors in the staging WebView. */
    private fun refreshSnapshots() {
        if (!canPrepareSnapshots() || snapshotInProgress) return
        snapshotInProgress = true
        val request = ++snapshotRequest
        val generation = ++snapshotGeneration
        afterVisualState(webView, visualStateId(request, generation, 0)) {
            afterAnimationFrames(webView, CAPTURE_SETTLE_FRAMES) {
                if (!isCurrentSnapshotRequest(request, generation)) return@afterAnimationFrames
                val bitmap = drawWebView(webView)
                validateBitmap(bitmap, request, generation) { valid ->
                    if (!valid) {
                        finishSnapshotRefresh(request, generation)
                        return@validateBitmap
                    }
                    snapshots.clear()
                    snapshots.put(0, bitmap)
                    pendingSnapshotOffsets.clear()
                    pendingSnapshotOffsets.addLast(1)
                    pendingSnapshotOffsets.addLast(-1)
                    prepareNextSnapshot(request, generation)
                }
            }
        }
    }

    /** Keep the rotated cache and render only the newly exposed edge. */
    private fun warmSnapshot(offset: Int) {
        if (!canPrepareSnapshots() || snapshotInProgress || snapshots[0] == null) return
        snapshotInProgress = true
        val request = ++snapshotRequest
        val generation = ++snapshotGeneration
        pendingSnapshotOffsets.clear()
        pendingSnapshotOffsets.addLast(offset)
        prepareNextSnapshot(request, generation)
    }

    private fun prepareNextSnapshot(request: Int, generation: Int) {
        if (!isCurrentSnapshotRequest(request, generation)) return
        val offset = pendingSnapshotOffsets.removeFirstOrNull()
        pendingSnapshotOffset = offset
        if (offset == null) {
            finishSnapshotRefresh(request, generation)
            return
        }
        val page = currentPage + offset
        if (page !in 1..totalPages) {
            snapshots.remove(offset)
            prepareNextSnapshot(request, generation)
            return
        }
        stagingWebView.visibility = View.VISIBLE
        stagingWebView.evaluateJavascript(
            "window.HeliumEpub?.prepareStagingPage($page, $request, $generation);",
            null
        )
    }

    private fun handleStagingPageReady(request: Int, generation: Int, page: Int) {
        val offset = pendingSnapshotOffset ?: return
        if (!isCurrentSnapshotRequest(request, generation)) return
        if (page != currentPage + offset) {
            Log.w(LOG_TAG, "Staging page $page did not match requested page ${currentPage + offset}")
            snapshots.remove(offset)
            prepareNextSnapshot(request, generation)
            return
        }
        afterVisualState(stagingWebView, visualStateId(request, generation, offset)) {
            stagingWebView.invalidate()
            afterAnimationFrames(stagingWebView, CAPTURE_SETTLE_FRAMES) {
                if (!isCurrentSnapshotRequest(request, generation)) return@afterAnimationFrames
                val bitmap = drawWebView(stagingWebView)
                validateBitmap(bitmap, request, generation) { valid ->
                    if (valid) snapshots.put(offset, bitmap) else snapshots.remove(offset)
                    prepareNextSnapshot(request, generation)
                }
            }
        }
    }

    private fun validateBitmap(
        bitmap: Bitmap,
        request: Int,
        generation: Int,
        completed: (Boolean) -> Unit
    ) {
        snapshotExecutor.execute {
            val valid = !isProbablyClipped(bitmap)
            webView.post {
                if (!isCurrentSnapshotRequest(request, generation)) {
                    bitmap.recycle()
                    return@post
                }
                if (!valid) bitmap.recycle()
                completed(valid)
            }
        }
    }

    private fun finishSnapshotRefresh(request: Int, generation: Int) {
        if (!isCurrentSnapshotRequest(request, generation)) return
        pendingSnapshotOffset = null
        pendingSnapshotOffsets.clear()
        snapshotInProgress = false
        if (hasStagingRenderer()) stagingWebView.visibility = View.INVISIBLE
    }

    private fun cancelSnapshotWork(clearCache: Boolean) {
        snapshotRequest += 1
        snapshotGeneration += 1
        snapshotInProgress = false
        pendingSnapshotOffset = null
        pendingSnapshotOffsets.clear()
        if (hasStagingRenderer()) stagingWebView.visibility = View.INVISIBLE
        if (clearCache) snapshots.clear()
    }

    private fun canPrepareSnapshots(): Boolean =
        !destroyed && !activeRendererGone && !stagingRendererGone && stagingReady &&
            pageAnimation == "curl" && curlDirection == null && !commitHandoff &&
            !overviewVisible && currentPage in 1..totalPages && webView.width > 0 && webView.height > 0 &&
            hasStagingRenderer() && stagingWebView.width == webView.width &&
            stagingWebView.height == webView.height

    private fun isCurrentSnapshotRequest(request: Int, generation: Int): Boolean =
        !destroyed && snapshotInProgress && request == snapshotRequest && generation == snapshotGeneration

    private fun drawWebView(target: WebView): Bitmap = Bitmap.createBitmap(
        target.width.coerceAtLeast(1),
        target.height.coerceAtLeast(1),
        Bitmap.Config.ARGB_8888
    ).also { bitmap ->
        val canvas = Canvas(bitmap)
        canvas.drawColor(pageColor)
        target.draw(canvas)
    }

    private fun afterVisualState(target: WebView, requestId: Long, action: () -> Unit) {
        target.postVisualStateCallback(requestId, object : WebView.VisualStateCallback() {
            override fun onComplete(requestId: Long) = action()
        })
    }

    private fun afterAnimationFrames(target: View, frames: Int, action: () -> Unit) {
        if (frames <= 0) action() else target.postOnAnimation {
            afterAnimationFrames(target, frames - 1, action)
        }
    }

    /** Reject the characteristic compositor failure where only one narrow tile is drawn. */
    private fun isProbablyClipped(bitmap: Bitmap): Boolean {
        val background = bitmap.getPixel(bitmap.width - 1, bitmap.height - 1)
        val backgroundR = android.graphics.Color.red(background)
        val backgroundG = android.graphics.Color.green(background)
        val backgroundB = android.graphics.Color.blue(background)
        var changedSamples = 0
        var furthestChangedX = 0
        for (y in 0 until bitmap.height step SAMPLE_STEP) {
            for (x in 0 until bitmap.width step SAMPLE_STEP) {
                val pixel = bitmap.getPixel(x, y)
                val difference = abs(android.graphics.Color.red(pixel) - backgroundR) +
                    abs(android.graphics.Color.green(pixel) - backgroundG) +
                    abs(android.graphics.Color.blue(pixel) - backgroundB)
                if (difference > 36) {
                    changedSamples += 1
                    furthestChangedX = maxOf(furthestChangedX, x)
                }
            }
        }
        return changedSamples >= MIN_CONTENT_SAMPLES && furthestChangedX < bitmap.width / 4
    }

    private fun beginCurl(direction: String) {
        if (pageAnimation != "curl" || curlDirection != null || commitHandoff) {
            webView.evaluateJavascript("window.HeliumEpub?.cancelCurl();", null)
            return
        }
        val offset = if (direction == "forward") 1 else -1
        val source = snapshots[0]
        val destination = snapshots[offset]
        if (source != null && destination != null &&
            curlView.begin(source, destination, direction == "forward")
        ) {
            if (snapshotInProgress) cancelSnapshotWork(clearCache = false)
            if (hasStagingRenderer()) stagingWebView.visibility = View.INVISIBLE
            curlDirection = direction
        } else {
            fallBackToSlide(direction)
        }
    }

    private fun fallBackToSlide(direction: String) {
        val turn = if (direction == "forward") "nextPage" else "previousPage"
        webView.evaluateJavascript(
            "window.HeliumEpub?.cancelCurl(); window.HeliumEpub?.$turn();",
            null
        )
    }

    private fun releaseCurl(commit: Boolean, velocityX: Float) {
        val direction = curlDirection ?: return
        curlView.settle(commit, velocityX) { completed ->
            if (curlDirection != direction) return@settle
            curlDirection = null
            if (!completed) return@settle
            handoffForward = direction == "forward"
            snapshots.advance(handoffForward)
            currentPage = (currentPage + if (handoffForward) 1 else -1)
                .coerceIn(1, totalPages.coerceAtLeast(1))
            commitHandoff = true
            val token = ++handoffToken
            webView.evaluateJavascript(
                "window.HeliumEpub?.commitCurl(${JSONObject.quote(direction)});",
                null
            )
            webView.postDelayed({ finishCommitHandoff(token) }, HANDOFF_TIMEOUT_MS)
        }
    }

    /** Keep the destination texture visible until Chromium has committed its matching frame. */
    private fun finishCommitHandoff(token: Int) {
        if (!commitHandoff || token != handoffToken || destroyed) return
        afterVisualState(webView, visualStateId(++snapshotRequest, ++snapshotGeneration, 0)) {
            afterAnimationFrames(webView, HANDOFF_SETTLE_FRAMES) {
                if (!commitHandoff || token != handoffToken || destroyed) return@afterAnimationFrames
                curlView.hide()
                commitHandoff = false
                warmSnapshot(if (handoffForward) 1 else -1)
            }
        }
    }

    private fun evaluate(function: String) {
        if (!activeRendererGone) webView.evaluateJavascript("window.HeliumEpub?.$function();", null)
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        handoffToken += 1
        cancelSnapshotWork(clearCache = true)
        curlView.dispose()
        snapshotExecutor.shutdownNow()
        val renderers = buildList {
            add(webView)
            if (this@EpubReaderEngine::stagingWebView.isInitialized) add(stagingWebView)
        }
        renderers.forEach { target ->
            target.removeJavascriptInterface("HeliumReader")
            target.stopLoading()
            target.loadUrl("about:blank")
            target.destroy()
        }
        pathHandler.unregister(token)
    }

    private inner class ReaderBridge(private val staging: Boolean) {
        private val target: WebView get() = if (staging) stagingWebView else webView

        @JavascriptInterface
        fun onPagination(current: Int, total: Int) {
            if (!staging) webView.post {
                val pageChanged = currentPage != current
                currentPage = current
                totalPages = total
                listener.onPagination(current, total)
                if (pageChanged && pageAnimation == "curl" && !commitHandoff) {
                    cancelSnapshotWork(clearCache = true)
                    refreshSnapshots()
                }
            }
        }

        @JavascriptInterface
        fun onBookReady() = target.post {
            if (staging) {
                stagingReady = true
                if (pageAnimation == "curl") refreshSnapshots()
            } else {
                activeReady = true
                resize()
                listener.onReady()
                if (pageAnimation == "curl") {
                    webView.postDelayed({ startStagingRenderer() }, STAGING_START_DELAY_MS)
                }
            }
        }

        @JavascriptInterface
        fun onRelocated(locator: String, progress: Double) {
            if (!staging) webView.post {
                listener.onRelocated(locator, progress.coerceIn(0.0, 1.0))
            }
        }

        @JavascriptInterface
        fun onToggleControls() {
            if (!staging) webView.post { listener.onToggleControls() }
        }

        @JavascriptInterface
        fun onReaderError(code: String, message: String) = target.post {
            if (staging) {
                Log.w(LOG_TAG, "Staging renderer error $code: $message")
                finishSnapshotRefresh(snapshotRequest, snapshotGeneration)
            } else listener.onError(message)
        }

        @JavascriptInterface
        fun onStagingPageReady(requestId: Int, generation: Int, pageNumber: Int) {
            if (staging) stagingWebView.post {
                handleStagingPageReady(requestId, generation, pageNumber)
            }
        }

        @JavascriptInterface
        fun onStagingPageError(requestId: Int, generation: Int, message: String) {
            if (staging) stagingWebView.post {
                if (isCurrentSnapshotRequest(requestId, generation)) {
                    Log.w(LOG_TAG, "Unable to prepare staging page: $message")
                    pendingSnapshotOffset?.let(snapshots::remove)
                    prepareNextSnapshot(requestId, generation)
                }
            }
        }

        @JavascriptInterface
        fun onCurlBegin(direction: String) {
            if (!staging) webView.post { beginCurl(direction) }
        }

        @JavascriptInterface
        fun onCurlProgress(progress: Double) {
            if (!staging) webView.post {
                if (curlDirection != null) curlView.setTurnProgress(progress.toFloat())
            }
        }

        @JavascriptInterface
        fun onCurlRelease(commit: Boolean, velocityX: Double) {
            if (!staging) webView.post { releaseCurl(commit, velocityX.toFloat()) }
        }

        @JavascriptInterface
        fun onReaderSettled() = target.post {
            if (staging) {
                if (pageAnimation == "curl" && !snapshotInProgress) refreshSnapshots()
            } else if (commitHandoff) {
                finishCommitHandoff(handoffToken)
            } else if (pageAnimation == "curl") {
                refreshSnapshots()
            }
        }
    }

    private companion object {
        const val CAPTURE_SETTLE_FRAMES = 2
        const val HANDOFF_SETTLE_FRAMES = 1
        const val HANDOFF_TIMEOUT_MS = 800L
        const val STAGING_START_DELAY_MS = 350L
        const val SAMPLE_STEP = 8
        const val MIN_CONTENT_SAMPLES = 20
        const val LOG_TAG = "HeliumReader"
        const val RENDERER_URL =
            "https://${WebViewAssetLoader.DEFAULT_DOMAIN}/assets/epub-renderer/index.html"

        fun visualStateId(request: Int, generation: Int, offset: Int): Long =
            (generation.toLong() shl 32) xor (request.toLong() shl 3) xor (offset + 2).toLong()
    }

    private fun hasStagingRenderer(): Boolean =
        this::stagingWebView.isInitialized && !stagingRendererGone
}

private fun Uri.isTrustedRendererUrl(): Boolean =
    scheme == "https" && host == WebViewAssetLoader.DEFAULT_DOMAIN
