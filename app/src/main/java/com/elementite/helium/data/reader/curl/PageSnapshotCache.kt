package com.elementite.helium.data.reader.curl

import android.graphics.Bitmap

/** Owns exactly the previous, current, and next page captures. */
class PageSnapshotCache {
    private val pages = mutableMapOf<Int, Bitmap>()

    operator fun get(offset: Int): Bitmap? = pages[offset]?.takeUnless(Bitmap::isRecycled)

    fun put(offset: Int, bitmap: Bitmap) {
        pages.remove(offset)?.takeUnless { it === bitmap || it.isRecycled }?.recycle()
        pages[offset] = bitmap
    }

    fun remove(offset: Int) {
        pages.remove(offset)?.takeUnless(Bitmap::isRecycled)?.recycle()
    }

    /** Reuse both pages involved in a completed turn; only one new edge is missing. */
    fun advance(forward: Boolean) {
        val previous = pages.remove(-1)
        val current = pages.remove(0)
        val next = pages.remove(1)
        if (forward) {
            previous?.takeUnless(Bitmap::isRecycled)?.recycle()
            if (current != null) pages[-1] = current
            if (next != null) pages[0] = next
        } else {
            next?.takeUnless(Bitmap::isRecycled)?.recycle()
            if (previous != null) pages[0] = previous
            if (current != null) pages[1] = current
        }
    }

    fun clear() {
        pages.values.distinct().forEach { if (!it.isRecycled) it.recycle() }
        pages.clear()
    }
}
