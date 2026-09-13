package com.elementite.helium.data.reader

import android.content.Context
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.ConsoleMessage
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebChromeClient
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import com.elementite.helium.data.importer.EpubPathHandler
import org.json.JSONObject
import android.util.Log
import androidx.core.graphics.toColorInt
import com.elementite.helium.data.reader.curl.PageCurlView
import com.elementite.helium.data.reader.curl.PageSnapshotCache
import java.io.ByteArrayInputStream
import java.util.concurrent.Executors

class EpubReaderEngine(
    context: Context,
    sourceUri: Uri,
    private val contentHash: String,
    private val locator: String?,
    private val initialProgress: Double,
    private val backgroundColor: String,
    private val foregroundColor: String,
    private val accentColor: String,
    private val initialStyle: String,
    private val listener: Listener
) {
    private var rendererStarted = false
    private var rendererGone = false
    private var pageAnimation = "slide"
    private var currentPage = 0
    private var totalPages = 0
    private var snapshotRequest = 0
    private var snapshotOffset = 0
    private var snapshotInProgress = false
    private var curlDirection: String? = null
    private var overviewVisible = false
    private var snapshotNotBefore = 0L
    private var commitHandoff = false
    private val pendingSnapshotOffsets = ArrayDeque<Int>()
    private val snapshots = PageSnapshotCache()
    private val snapshotExecutor = Executors.newSingleThreadExecutor()
    private val curlView = PageCurlView(context)
    private val snapshotCover = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_XY
        visibility = android.view.View.GONE
        isClickable = true
        setOnTouchListener { view, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                // Stop the hidden-page capture immediately; retain this view as the
                // touch target until UP so the user's tap is delivered deliberately.
                abortSnapshotRefresh(keepCoverUntilUp = true)
                true
            } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                view.visibility = android.view.View.GONE
                setImageDrawable(null)
                when {
                    event.x < view.width / 3f -> previous()
                    event.x > view.width * 2f / 3f -> next()
                    else -> listener.onToggleControls()
                }
                true
            } else true
        }
    }

    interface Listener {
        fun onPagination(current: Int, total: Int)
        fun onReady()
        fun onRelocated(locator: String, progress: Double)
        fun onToggleControls()
        fun onError(message: String)
    }

    private val pathHandler = EpubPathHandler(context.contentResolver)
    private val token = pathHandler.register(sourceUri)
    private val assetLoader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        .addPathHandler("/books/", pathHandler)
        .build()

    val webView = WebView(context).apply {
        setBackgroundColor(backgroundColor.toColorInt())
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        addJavascriptInterface(ReaderBridge(), "HeliumReader")
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                val location = "${consoleMessage.sourceId()}:${consoleMessage.lineNumber()}"
                val message = "${consoleMessage.message()} [$location]"
                when (consoleMessage.messageLevel()) {
                    ConsoleMessage.MessageLevel.ERROR -> Log.e(LOG_TAG, message)
                    ConsoleMessage.MessageLevel.WARNING -> Log.w(LOG_TAG, message)
                    else -> Log.d(LOG_TAG, message)
                }
                return true
            }
        }
        webViewClient = object : WebViewClientCompat() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                if (request.url.isTrustedRendererUrl()) assetLoader.shouldInterceptRequest(request.url)
                else WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                !request.url.isTrustedRendererUrl()

            override fun onPageFinished(view: WebView, url: String) {
                if (rendererStarted || url != RENDERER_URL) return
                rendererStarted = true
                val bookUrl = "https://${WebViewAssetLoader.DEFAULT_DOMAIN}/books/$token"
                view.evaluateJavascript(
                    "window.HeliumEpub.openBook(" +
                        "${JSONObject.quote(bookUrl)}, " +
                        "${locator?.let(JSONObject::quote) ?: "null"}, " +
                        "${JSONObject.quote(backgroundColor)}, " +
                        "${JSONObject.quote(foregroundColor)}, " +
                        "${JSONObject.quote(accentColor)}, $initialStyle, " +
                        "${JSONObject.quote(contentHash)}, $initialProgress);",
                    null
                )
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                rendererGone = true
                (view.parent as? ViewGroup)?.removeView(view)
                view.removeJavascriptInterface("HeliumReader")
                view.destroy()
                listener.onError("The EPUB renderer stopped unexpectedly")
                return true
            }
        }
        loadUrl(RENDERER_URL)
    }

    /** Native layers are siblings so snapshots and GL never alter semantic WebView content. */
    val view: FrameLayout = FrameLayout(context).apply {
        addView(webView, FrameLayout.LayoutParams(-1, -1))
        addView(snapshotCover, FrameLayout.LayoutParams(-1, -1))
        addView(curlView, FrameLayout.LayoutParams(-1, -1))
    }

    fun setVolumeDirection(forward: Boolean?) {
        if (rendererGone) return
        val direction = when (forward) {
            true -> "\"forward\""
            false -> "\"backward\""
            null -> "null"
        }
        webView.evaluateJavascript("window.HeliumEpub?.setVolumeDirection($direction);", null)
    }

    fun setOverview(visible: Boolean) {
        overviewVisible = visible
        if (visible) abortSnapshotRefresh()
        else {
            snapshotNotBefore = SystemClock.uptimeMillis() + SNAPSHOT_AFTER_OVERVIEW_DELAY_MS
            webView.postDelayed({ refreshSnapshots() }, SNAPSHOT_AFTER_OVERVIEW_DELAY_MS)
        }
        if (!rendererGone) webView.evaluateJavascript("window.HeliumEpub?.setOverview($visible);", null)
    }

    fun setPageAnimation(animation: String) {
        pageAnimation = if (animation == "curl") "curl" else "slide"
        if (!rendererGone) webView.evaluateJavascript(
            "window.HeliumEpub?.setPageAnimation(${JSONObject.quote(if (pageAnimation == "curl") "slide" else pageAnimation)});",
            null
        )
        if (pageAnimation == "curl") refreshSnapshots() else {
            snapshotRequest += 1
            snapshotInProgress = false
            snapshotCover.visibility = android.view.View.GONE
            snapshots.clear()
            curlView.hide()
        }
    }

    fun setReadingStyle(json: String) {
        if (!rendererGone) {
            snapshots.clear()
            webView.evaluateJavascript("window.HeliumEpub?.setReadingStyle($json);", null)
        }
    }

    fun scrubPage(page: Float, finished: Boolean) {
        if (!rendererGone && page.isFinite()) webView.evaluateJavascript("window.HeliumEpub?.scrubPage($page, $finished);", null)
    }

    fun seekPage(page: Int) {
        if (!rendererGone) webView.evaluateJavascript("window.HeliumEpub?.seekPage($page);", null)
    }

    fun next() = evaluate("nextPage")

    fun previous() = evaluate("previousPage")

    fun resize() {
        snapshots.clear()
        evaluate("resizeReader")
    }

    /** Capture current first, then adjacent pages behind a static current-page cover. */
    private fun refreshSnapshots() {
        if (rendererGone || pageAnimation != "curl" || snapshotInProgress || curlDirection != null || commitHandoff ||
            overviewVisible || webView.width <= 0 || webView.height <= 0) return
        val delay = snapshotNotBefore - SystemClock.uptimeMillis()
        if (delay > 0) {
            webView.postDelayed({ refreshSnapshots() }, delay)
            return
        }
        snapshotInProgress = true
        webView.evaluateJavascript("window.HeliumEpub?.setPageAnimation('slide');", null)
        val request = ++snapshotRequest
        afterVisualState(request.toLong()) {
            if (request != snapshotRequest || rendererGone) return@afterVisualState
            webView.postOnAnimation {
                if (request != snapshotRequest) return@postOnAnimation
                val current = drawWebView()
                snapshots.clear()
                snapshots.put(0, current)
                snapshotCover.setImageBitmap(current)
                snapshotCover.visibility = android.view.View.VISIBLE
                pendingSnapshotOffsets.clear()
                pendingSnapshotOffsets.addLast(-1)
                pendingSnapshotOffsets.addLast(1)
                captureNextOffset(request)
            }
        }
    }

    /** Warm only the newly exposed cache edge after rotating through a page turn. */
    private fun warmSnapshot(offset: Int) {
        if (rendererGone || pageAnimation != "curl" || snapshotInProgress || overviewVisible ||
            snapshots[0] == null || webView.width <= 0 || webView.height <= 0) return
        snapshotInProgress = true
        webView.evaluateJavascript("window.HeliumEpub?.setPageAnimation('slide');", null)
        val request = ++snapshotRequest
        pendingSnapshotOffsets.clear()
        pendingSnapshotOffsets.addLast(offset)
        snapshotCover.setImageBitmap(snapshots[0])
        snapshotCover.visibility = android.view.View.VISIBLE
        captureNextOffset(request)
    }

    private fun captureNextOffset(request: Int) {
        if (request != snapshotRequest) return
        val offset = pendingSnapshotOffsets.removeFirstOrNull()
        if (offset == null) {
            finishSnapshotRefresh(request)
            return
        }
        if (currentPage + offset !in 1..totalPages) {
            snapshots.remove(offset)
            captureNextOffset(request)
            return
        }
        snapshotOffset = offset
        webView.evaluateJavascript("window.HeliumEpub?.showSnapshotPage($offset, $request);", null)
    }

    private fun onSnapshotReady(request: Int, offset: Int) {
        if (request != snapshotRequest || offset != snapshotOffset || !snapshotInProgress) return
        afterVisualState((request.toLong() shl 2) + offset + 1) {
            if (request != snapshotRequest) return@afterVisualState
            webView.invalidate()
            afterAnimationFrames(COMPOSITOR_SETTLE_FRAMES) {
                if (request != snapshotRequest) return@afterAnimationFrames
                val bitmap = drawWebView()
                snapshotExecutor.execute {
                    val clipped = isProbablyClipped(bitmap)
                    webView.post {
                        if (request != snapshotRequest || rendererGone) {
                            bitmap.recycle()
                            return@post
                        }
                        if (clipped) {
                            bitmap.recycle()
                            snapshots.remove(offset)
                        } else snapshots.put(offset, bitmap)
                        captureNextOffset(request)
                    }
                }
            }
        }
    }

    private fun finishSnapshotRefresh(request: Int) {
        if (request != snapshotRequest) return
        webView.evaluateJavascript("window.HeliumEpub?.restoreSnapshotPage();", null)
        afterVisualState((request.toLong() shl 2) + 3) {
            if (request != snapshotRequest) return@afterVisualState
            snapshotCover.visibility = android.view.View.GONE
            snapshotCover.setImageDrawable(null)
            snapshotInProgress = false
            webView.evaluateJavascript("window.HeliumEpub?.setPageAnimation('curl');", null)
        }
    }

    private fun abortSnapshotRefresh(keepCoverUntilUp: Boolean = false) {
        snapshotRequest += 1
        pendingSnapshotOffsets.clear()
        if (!snapshotInProgress) return
        snapshotInProgress = false
        webView.evaluateJavascript("window.HeliumEpub?.restoreSnapshotPage();", null)
        if (!keepCoverUntilUp) {
            snapshotCover.visibility = android.view.View.GONE
            snapshotCover.setImageDrawable(null)
        }
        if (pageAnimation == "curl") {
            webView.evaluateJavascript("window.HeliumEpub?.setPageAnimation('curl');", null)
        }
    }

    private fun drawWebView(): Bitmap = Bitmap.createBitmap(
        webView.width.coerceAtLeast(1), webView.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888
    ).also { bitmap ->
        val canvas = Canvas(bitmap)
        canvas.drawColor(backgroundColor.toColorInt())
        webView.draw(canvas)
    }

    private fun afterVisualState(requestId: Long, action: () -> Unit) {
        webView.postVisualStateCallback(requestId, object : WebView.VisualStateCallback() {
            override fun onComplete(requestId: Long) = action()
        })
    }

    private fun afterAnimationFrames(frames: Int, action: () -> Unit) {
        if (frames <= 0) action()
        else webView.postOnAnimation { afterAnimationFrames(frames - 1, action) }
    }

    /** Reject the characteristic WebView failure where only a narrow tile is drawn. */
    private fun isProbablyClipped(bitmap: Bitmap): Boolean {
        val background = bitmap.getPixel(bitmap.width - 1, bitmap.height - 1)
        val backgroundR = android.graphics.Color.red(background)
        val backgroundG = android.graphics.Color.green(background)
        val backgroundB = android.graphics.Color.blue(background)
        var changedSamples = 0
        var furthestChangedX = 0
        val step = 8
        for (y in 0 until bitmap.height step step) {
            for (x in 0 until bitmap.width step step) {
                val pixel = bitmap.getPixel(x, y)
                val difference = kotlin.math.abs(android.graphics.Color.red(pixel) - backgroundR) +
                    kotlin.math.abs(android.graphics.Color.green(pixel) - backgroundG) +
                    kotlin.math.abs(android.graphics.Color.blue(pixel) - backgroundB)
                if (difference > 36) {
                    changedSamples += 1
                    furthestChangedX = maxOf(furthestChangedX, x)
                }
            }
        }
        return changedSamples >= MIN_CONTENT_SAMPLES && furthestChangedX < bitmap.width / 4
    }

    private fun beginCurl(direction: String) {
        if (pageAnimation != "curl" || snapshotInProgress || curlDirection != null) {
            webView.evaluateJavascript("window.HeliumEpub?.cancelCurl();", null)
            return
        }
        val offset = if (direction == "forward") 1 else -1
        val source = snapshots[0]
        val destination = snapshots[offset]
        if (source != null && destination != null &&
            curlView.begin(source, destination, direction == "forward")) {
            curlDirection = direction
        } else webView.evaluateJavascript("window.HeliumEpub?.cancelCurl();", null)
    }

    private fun releaseCurl(commit: Boolean, velocityX: Float) {
        val direction = curlDirection ?: return
        curlView.settle(commit, velocityX) { completed ->
            if (curlDirection != direction) return@settle
            curlDirection = null
            if (!completed) return@settle
            val forward = direction == "forward"
            snapshots.advance(forward)
            currentPage = (currentPage + if (forward) 1 else -1).coerceIn(1, totalPages.coerceAtLeast(1))
            commitHandoff = true
            webView.evaluateJavascript(
                "window.HeliumEpub?.commitCurl(${JSONObject.quote(direction)});",
                null
            )
            afterVisualState((++snapshotRequest).toLong()) {
                curlView.hide()
                commitHandoff = false
                snapshotNotBefore = SystemClock.uptimeMillis() + SNAPSHOT_AFTER_TURN_DELAY_MS
                webView.postDelayed(
                    { warmSnapshot(if (forward) 1 else -1) },
                    SNAPSHOT_AFTER_TURN_DELAY_MS
                )
            }
        }
    }

    private fun evaluate(function: String) {
        if (rendererGone) return
        webView.evaluateJavascript("window.HeliumEpub?.$function();", null)
    }

    fun destroy() {
        snapshotRequest += 1
        snapshots.clear()
        curlView.dispose()
        snapshotExecutor.shutdownNow()
        if (!rendererGone) webView.evaluateJavascript("window.HeliumEpub.closeBook();", null)
        webView.removeJavascriptInterface("HeliumReader")
        pathHandler.unregister(token)
        if (!rendererGone) webView.destroy()
    }

    private inner class ReaderBridge {
        @JavascriptInterface
        fun onPagination(current: Int, total: Int) = webView.post {
            currentPage = current
            totalPages = total
            listener.onPagination(current, total)
        }

        @JavascriptInterface
        fun onBookReady() = webView.post {
            resize()
            listener.onReady()
            if (pageAnimation == "curl") refreshSnapshots()
        }

        @JavascriptInterface
        fun onRelocated(locator: String, progress: Double) = webView.post {
            listener.onRelocated(locator, progress.coerceIn(0.0, 1.0))
        }

        @JavascriptInterface
        fun onToggleControls() = webView.post {
            listener.onToggleControls()
        }

        @JavascriptInterface
        fun onReaderError(code: String, message: String) = webView.post {
            listener.onError(message)
        }

        @JavascriptInterface
        fun onSnapshotPageReady(requestId: Int, offset: Int) = webView.post {
            onSnapshotReady(requestId, offset)
        }

        @JavascriptInterface
        fun onCurlBegin(direction: String) = webView.post { beginCurl(direction) }

        @JavascriptInterface
        fun onCurlProgress(progress: Double) = webView.post {
            if (curlDirection != null) curlView.setTurnProgress(progress.toFloat())
        }

        @JavascriptInterface
        fun onCurlRelease(commit: Boolean, velocityX: Double) = webView.post {
            releaseCurl(commit, velocityX.toFloat())
        }

        @JavascriptInterface
        fun onReaderSettled() = webView.post { refreshSnapshots() }
    }

    private companion object {
        const val SNAPSHOT_AFTER_OVERVIEW_DELAY_MS = 450L
        const val SNAPSHOT_AFTER_TURN_DELAY_MS = 650L
        const val COMPOSITOR_SETTLE_FRAMES = 3
        const val MIN_CONTENT_SAMPLES = 20
        const val LOG_TAG = "HeliumEpubTS"
        const val RENDERER_URL = "https://${WebViewAssetLoader.DEFAULT_DOMAIN}/assets/epub-renderer/index.html"
    }
}

private fun Uri.isTrustedRendererUrl(): Boolean =
    scheme == "https" && host == WebViewAssetLoader.DEFAULT_DOMAIN
