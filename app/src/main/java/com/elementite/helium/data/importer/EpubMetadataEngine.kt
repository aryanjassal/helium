package com.elementite.helium.data.importer

import android.content.Context
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.RenderProcessGoneDetail
import android.view.ViewGroup
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.ByteArrayInputStream
import android.webkit.WebResourceResponse

enum class EpubErrorCode {
    INVALID_EPUB,
    SOURCE_UNAVAILABLE,
    COVER_INVALID,
    PAGE_LOAD_FAILED,
    RENDERER_CRASHED,
    RENDERER_ERROR
}

class EpubEngineException(
    val code: EpubErrorCode,
    message: String
) : Exception(message)

class EpubMetadataEngine(context: Context) {
    private var rendererGone = false
    private val pathHandler = EpubPathHandler(context.contentResolver)
    private val requests = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val ready = CompletableDeferred<Unit>()
    private val assetLoader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        .addPathHandler("/books/", pathHandler)
        .build()

    val webView = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        addJavascriptInterface(AndroidBridge(), "HeliumAndroid")

        webViewClient = object : WebViewClientCompat() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                if (request.url.isTrustedRendererUrl()) assetLoader.shouldInterceptRequest(request.url)
                else WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean = !request.url.isTrustedRendererUrl()

            override fun onRenderProcessGone(
                view: WebView,
                detail: RenderProcessGoneDetail
            ): Boolean {
                rendererGone = true
                (view.parent as? ViewGroup)?.removeView(view)
                view.removeJavascriptInterface("HeliumAndroid")
                view.destroy()
                failAll(EpubErrorCode.RENDERER_CRASHED, "The EPUB renderer stopped unexpectedly")
                return true
            }
        }

        loadUrl(
            "https://${WebViewAssetLoader.DEFAULT_DOMAIN}/assets/epub-renderer/index.html"
        )
    }

    suspend fun parseMetadata(uri: Uri): ParsedEpubMetadata =
        ParsedEpubMetadata.fromJson(evaluate(uri, "parseMetadataForAndroid"))

    suspend fun parseCover(uri: Uri): String? =
        evaluate(uri, "parseCoverForAndroid").ifBlank { null }

    private suspend fun evaluate(uri: Uri, function: String): String {
        try {
            withTimeout(30_000) { ready.await() }
        } catch (_: TimeoutCancellationException) {
            throw EpubEngineException(
                EpubErrorCode.PAGE_LOAD_FAILED,
                "The EPUB parser did not finish loading"
            )
        }
        val token = pathHandler.register(uri)
        val requestId = UUID.randomUUID().toString()
        val response = CompletableDeferred<String>()
        requests[requestId] = response

        try {
            withContext(Dispatchers.Main.immediate) {
                val url = "https://${WebViewAssetLoader.DEFAULT_DOMAIN}/books/$token"
                webView.evaluateJavascript(
                    "window.HeliumEpub.$function(" +
                        "${JSONObject.quote(requestId)}, ${JSONObject.quote(url)});",
                    null
                )
            }
            return try {
                withTimeout(60_000) { response.await() }
            } catch (_: TimeoutCancellationException) {
                throw EpubEngineException(
                    EpubErrorCode.RENDERER_ERROR,
                    "The EPUB parser did not respond"
                )
            }
        } finally {
            requests.remove(requestId)
            pathHandler.unregister(token)
        }
    }

    fun destroy() {
        failAll(EpubErrorCode.RENDERER_CRASHED, "The EPUB renderer was closed")
        webView.removeJavascriptInterface("HeliumAndroid")
        if (!rendererGone) webView.destroy()
    }

    private fun failAll(code: EpubErrorCode, message: String) {
        val error = EpubEngineException(code, message)
        if (!ready.isCompleted) ready.completeExceptionally(error)
        requests.values.forEach { it.completeExceptionally(error) }
        requests.clear()
    }

    private inner class AndroidBridge {
        @JavascriptInterface
        fun onReady() {
            ready.complete(Unit)
        }

        @JavascriptInterface
        fun onMetadataSuccess(requestId: String, payload: String) {
            requests.remove(requestId)?.complete(payload)
        }

        @JavascriptInterface
        fun onMetadataError(requestId: String, code: String, message: String) {
            val errorCode = EpubErrorCode.entries.firstOrNull { it.name == code }
                ?: EpubErrorCode.RENDERER_ERROR
            requests.remove(requestId)?.completeExceptionally(
                EpubEngineException(errorCode, message)
            )
        }
    }
}

private fun Uri.isTrustedRendererUrl(): Boolean =
    scheme == "https" && host == WebViewAssetLoader.DEFAULT_DOMAIN
