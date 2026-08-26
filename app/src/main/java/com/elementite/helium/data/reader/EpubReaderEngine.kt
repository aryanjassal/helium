package com.elementite.helium.data.reader

import android.content.Context
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebChromeClient
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import com.elementite.helium.data.importer.EpubPathHandler
import org.json.JSONObject
import android.util.Log

class EpubReaderEngine(
    context: Context,
    sourceUri: Uri,
    private val locator: String?,
    private val backgroundColor: String,
    private val foregroundColor: String,
    private val accentColor: String,
    private val listener: Listener
) {
    private var rendererStarted = false

    interface Listener {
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
        setBackgroundColor(android.graphics.Color.parseColor(backgroundColor))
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
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                assetLoader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                request.url.host != WebViewAssetLoader.DEFAULT_DOMAIN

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
                        "${JSONObject.quote(accentColor)});",
                    null
                )
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                listener.onError("The EPUB renderer stopped unexpectedly")
                return true
            }
        }
        loadUrl(RENDERER_URL)
    }

    fun next() = evaluate("nextPage")

    fun previous() = evaluate("previousPage")

    fun resize() = evaluate("resizeReader")

    private fun evaluate(function: String) {
        webView.evaluateJavascript("window.HeliumEpub?.$function();", null)
    }

    fun destroy() {
        webView.evaluateJavascript("window.HeliumEpub.closeBook();", null)
        webView.removeJavascriptInterface("HeliumReader")
        pathHandler.unregister(token)
        webView.destroy()
    }

    private inner class ReaderBridge {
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
