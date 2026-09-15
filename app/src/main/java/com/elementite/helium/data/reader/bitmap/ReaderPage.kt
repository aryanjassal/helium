package com.elementite.helium.data.reader.bitmap

import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF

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

enum class RenderQuality { OVERVIEW, READING }

sealed interface PageAction {
    data class InternalLink(val sourceSection: Int, val href: String) : PageAction
    data class ExternalLink(val uri: String) : PageAction
}

data class PageActionRegion(val bounds: RectF, val action: PageAction)

data class PageSemantics(
    val actions: List<PageActionRegion> = emptyList(),
) {
    companion object { val EMPTY = PageSemantics() }
}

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
    val createdAtNanos: Long,
    val quality: RenderQuality = RenderQuality.READING,
    val semantics: PageSemantics = PageSemantics.EMPTY,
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
