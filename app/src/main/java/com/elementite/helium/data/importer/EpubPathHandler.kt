package com.elementite.helium.data.importer

import android.content.ContentResolver
import android.net.Uri
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class EpubPathHandler(
    private val contentResolver: ContentResolver
) : WebViewAssetLoader.PathHandler {
    private val sources = ConcurrentHashMap<String, Uri>()

    fun register(uri: Uri): String {
        val token = UUID.randomUUID().toString()
        sources[token] = uri
        return token
    }

    fun unregister(token: String) {
        sources.remove(token)
    }

    override fun handle(path: String): WebResourceResponse? {
        val token = path.substringBefore('/')
        val uri = sources[token] ?: return null
        val input = contentResolver.openInputStream(uri) ?: return null

        return WebResourceResponse(
            "application/epub+zip",
            null,
            200,
            "OK",
            mapOf(
                "Access-Control-Allow-Origin" to "https://appassets.androidplatform.net",
                "Cache-Control" to "no-store"
            ),
            input
        )
    }
}
