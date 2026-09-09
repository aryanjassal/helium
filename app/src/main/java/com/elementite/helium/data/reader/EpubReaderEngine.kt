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
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import com.elementite.helium.data.importer.EpubPathHandler
import org.json.JSONObject
import android.util.Log
import androidx.core.graphics.toColorInt
import java.io.ByteArrayInputStream

class EpubReaderEngine(
    context: Context,
    sourceUri: Uri,
    private val locator: String?,
    private val backgroundColor: String,
    private val foregroundColor: String,
    private val accentColor: String,
    private val initialStyle: String,
    private val listener: Listener
) {
    private var rendererStarted = false
    private var rendererGone = false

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
                        "${JSONObject.quote(accentColor)}, $initialStyle);",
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
        if (!rendererGone) webView.evaluateJavascript("window.HeliumEpub?.setOverview($visible);", null)
    }

    fun setReadingStyle(json: String) {
        if (!rendererGone) webView.evaluateJavascript("window.HeliumEpub?.setReadingStyle($json);", null)
    }

    fun scrubPage(page: Float, finished: Boolean) {
        if (!rendererGone && page.isFinite()) webView.evaluateJavascript("window.HeliumEpub?.scrubPage($page, $finished);", null)
    }

    fun seekPage(page: Int) {
        if (!rendererGone) webView.evaluateJavascript("window.HeliumEpub?.seekPage($page);", null)
    }

    fun next() = evaluate("nextPage")

    fun previous() = evaluate("previousPage")

    fun resize() = evaluate("resizeReader")

    private fun evaluate(function: String) {
        if (rendererGone) return
        webView.evaluateJavascript("window.HeliumEpub?.$function();", null)
    }

    fun destroy() {
        if (!rendererGone) webView.evaluateJavascript("window.HeliumEpub.closeBook();", null)
        webView.removeJavascriptInterface("HeliumReader")
        pathHandler.unregister(token)
        if (!rendererGone) webView.destroy()
    }

    private inner class ReaderBridge {
        @JavascriptInterface
        fun onPagination(current: Int, total: Int) = webView.post {
            listener.onPagination(current, total)
        }

        @JavascriptInterface
        fun onBookReady() = webView.post {
            resize()
            listener.onReady()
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
    }

    private companion object {
        const val LOG_TAG = "HeliumEpubTS"
        const val RENDERER_URL = "https://${WebViewAssetLoader.DEFAULT_DOMAIN}/assets/epub-renderer/index.html"
    }
}

private fun Uri.isTrustedRendererUrl(): Boolean =
    scheme == "https" && host == WebViewAssetLoader.DEFAULT_DOMAIN
