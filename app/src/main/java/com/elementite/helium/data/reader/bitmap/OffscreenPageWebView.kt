package com.elementite.helium.data.reader.bitmap

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.view.MotionEvent
import android.webkit.WebView

/** A layout worker which paints only through [paintPage], never through normal View display. */
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
class OffscreenPageWebView(context: Context) : WebView(context) {
    var invalidationVersion: Long = 0
        private set

    // Intentional controlled WebView paint entry point. Calling draw() here would
    // recurse through this class's no-op onDraw and produce an empty snapshot.
    @SuppressLint("WrongCall")
    fun paintPage(canvas: Canvas) = super.onDraw(canvas)

    override fun onDraw(canvas: Canvas) = Unit

    override fun onTouchEvent(event: MotionEvent): Boolean = false

    override fun invalidate() {
        super.invalidate()
        invalidationVersion += 1
    }

    override fun invalidate(dirty: Rect) {
        super.invalidate(dirty)
        if (!dirty.isEmpty) invalidationVersion += 1
    }

    override fun invalidate(left: Int, top: Int, right: Int, bottom: Int) {
        super.invalidate(left, top, right, bottom)
        if (right > left && bottom > top) invalidationVersion += 1
    }
}
