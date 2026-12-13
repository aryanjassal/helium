package com.elementite.helium.data.reader.bitmap

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.graphics.createBitmap
import java.util.ArrayDeque

class BitmapPool(private val maxRetained: Int = 2) {
    class Buffer internal constructor(
        val bitmap: Bitmap,
        val canvas: Canvas,
        val reused: Boolean,
    )

    private val available = ArrayDeque<Buffer>()

    fun acquire(
        width: Int,
        height: Int,
        config: Bitmap.Config = Bitmap.Config.ARGB_8888,
    ): Buffer {
        val reusable = available.firstOrNull {
            !it.bitmap.isRecycled && it.bitmap.width == width && it.bitmap.height == height &&
                it.bitmap.config == config
        }
        if (reusable != null) {
            available.remove(reusable)
            return Buffer(reusable.bitmap, reusable.canvas, reused = true)
        }
        return createBitmap(width, height, config).let {
            Buffer(it, Canvas(it), reused = false)
        }
    }

    fun release(bitmap: Bitmap) {
        if (bitmap.isRecycled || available.any { it.bitmap === bitmap }) return
        if (available.size >= maxRetained) bitmap.recycle()
        else available.addLast(Buffer(bitmap, Canvas(bitmap), reused = false))
    }

    fun clear() {
        available.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
        available.clear()
    }

    val retainedCount: Int get() = available.size

    val retainedBytes: Long
        get() = available.sumOf { buffer ->
            if (buffer.bitmap.isRecycled) 0L else buffer.bitmap.allocationByteCount.toLong()
        }
}
