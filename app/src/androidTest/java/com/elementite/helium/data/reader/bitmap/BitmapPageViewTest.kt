package com.elementite.helium.data.reader.bitmap

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BitmapPageViewTest {
    @Test
    fun linkTapPreservesPagePixelsAndOpensTarget() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val view = BitmapPageView(instrumentation.targetContext)
            view.layout(0, 0, 100, 100)
            val source = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
            val rendered = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
            try {
                source.eraseColor(Color.WHITE)
                val link = PageAction.InternalLink(0, "chapter.xhtml#start")
                val region = PageActionRegion(RectF(10f, 10f, 30f, 30f), link)
                val location = BookLocation("contents")
                view.show(RenderedPage(
                    id = PageId(LayoutKey("book", 100, 100, 160, 1f, 0), location),
                    start = location,
                    bitmap = source,
                    contentRect = Rect(0, 0, 100, 100),
                    backgroundColor = Color.WHITE,
                    pageNumber = 1,
                    totalPages = 2,
                    progress = 0.0,
                    producer = "test",
                    semantics = PageSemantics(listOf(region)),
                ))
                view.draw(Canvas(rendered))
                assertTrue(source.sameAs(rendered))

                val actions = mutableListOf<PageAction>()
                view.onPageAction = { actions.add(it) }
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val event = MotionEvent.obtain(0, 0, action, 20f, 20f, 0)
                    try {
                        view.dispatchTouchEvent(event)
                    } finally {
                        event.recycle()
                    }
                }
                assertEquals(listOf(link), actions)
            } finally {
                source.recycle()
                rendered.recycle()
            }
        }
    }
}
