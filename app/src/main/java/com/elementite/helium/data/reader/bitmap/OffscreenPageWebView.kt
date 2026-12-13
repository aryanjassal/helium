package com.elementite.helium.data.reader.bitmap

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.MotionEvent
import android.webkit.WebView

/** A layout worker which paints only through [paintPage], never through normal View display. */
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
class OffscreenPageWebView(context: Context) : WebView(context) {
    // Intentional controlled WebView paint entry point. Calling draw() here would
    // recurse through this class's no-op onDraw and produce an empty snapshot.
    @SuppressLint("WrongCall")
    fun paintPage(canvas: Canvas) = super.onDraw(canvas)

    override fun onDraw(canvas: Canvas) = Unit

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = false
}
