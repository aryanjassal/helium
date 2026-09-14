package com.elementite.helium.data.reader.bitmap

import android.graphics.Bitmap
import android.graphics.Rect

@JvmInline
value class BookLocation(val value: String)

data class LayoutKey(
    val bookRevision: String,
    val viewportWidthPx: Int,
    val viewportHeightPx: Int,
    val densityDpi: Int,
    val fontScale: Float,
    val styleRevision: Long
)

data class PageId(val layoutKey: LayoutKey, val location: BookLocation)

data class RenderedPage(
    val id: PageId,
    val start: BookLocation,
    val end: BookLocation,
    val bitmap: Bitmap,
    val contentRect: Rect,
    val backgroundColor: Int,
    val pageNumber: Int,
    val totalPages: Int,
    val progress: Double,
    val producer: String,
    val createdAtNanos: Long
) {
    val layoutKey: LayoutKey get() = id.layoutKey
}

enum class TurnDirection { BACKWARD, FORWARD }

sealed interface ReaderState {
    data object Opening : ReaderState
    data object Idle : ReaderState
    data object Turning : ReaderState
    data object Reflowing : ReaderState
    data object Closed : ReaderState
}
