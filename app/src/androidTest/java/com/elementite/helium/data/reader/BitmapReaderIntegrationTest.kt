package com.elementite.helium.data.reader

import android.content.ComponentCallbacks2
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elementite.helium.MainActivity
import com.elementite.helium.data.reader.bitmap.BitmapPageView
import com.elementite.helium.data.reader.bitmap.BitmapOverviewView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Real EPUB -> asset loader -> WebView bridge -> native bitmap -> navigation. */
@RunWith(AndroidJUnit4::class)
class BitmapReaderIntegrationTest {
    private val events = LinkedBlockingQueue<Event>()
    private val unknownTotalEvents = AtomicInteger()
    private val latestTotal = AtomicInteger()
    private lateinit var engine: BitmapReaderEngine
    private val listener = object : ReaderEngineListener {
        override fun onPagination(current: Int, total: Int) {
            latestTotal.set(total)
            if (total == 0) unknownTotalEvents.incrementAndGet()
            events.offer(Event("page", current, total))
        }
        override fun onReady() { events.offer(Event("ready")) }
        override fun onRelocated(locator: String, progress: Double) {
            events.offer(Event("location", message = locator))
        }
        override fun onToggleControls() { events.offer(Event("controls")) }
        override fun onError(message: String) { events.offer(Event("error", message = message)) }
    }

    @Test
    fun bitmapReaderOpensTurnsSeeksReflowsAndRecoversFromMalformedMetadata() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val book = File(instrumentation.targetContext.cacheDir, "integration-alice.epub")
        instrumentation.context.assets.open("epubs/alice-valid.epub").use { input ->
            book.outputStream().use(input::copyTo)
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { activity ->
                    engine = BitmapReaderEngine(
                        activity, Uri.fromFile(book), "integration-alice", null, 0.0,
                        "#ffffff", "#111111", "#3367d6", Color.LTGRAY, STYLE, listener,
                    )
                    activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    val group = engine.view as ViewGroup
                    val overview = (0 until group.childCount).map(group::getChildAt)
                        .filterIsInstance<BitmapOverviewView>().single()
                    val onMotionChanged = overview.onMotionChanged
                    overview.onMotionChanged = { moving ->
                        onMotionChanged?.invoke(moving)
                        if (!moving) events.offer(Event("overviewSettled"))
                    }
                    activity.setContentView(engine.view)
                    // A preference update can arrive before the first layout and page.
                    engine.setReadingStyle(STYLE.replace("#111111", "#222222"))
                }
                await { it.kind == "ready" }
                val pagination = await { it.kind == "page" && it.total > 1 }
                assertTrue(pagination.page >= 1)
                await { it.kind == "location" }
                scenario.onActivity { engine.seekPage(5) }
                await { it.kind == "page" && it.page == 5 }
                await { it.kind == "location" }
                scenario.onActivity { engine.next() }
                await { it.kind == "page" && it.page == 6 }
                await { it.kind == "location" }
                scenario.onActivity {
                    engine.setPageAnimation("curl")
                    engine.previous()
                }
                await { it.kind == "page" && it.page == 5 }
                await { it.kind == "location" }
                scenario.onActivity { engine.setOverview(true); engine.seekPage(8) }
                await { it.kind == "page" && it.page == 8 }
                await { it.kind == "overviewSettled" }
                captureScreenshot("overview")
                scenario.onActivity {
                    engine.setOverview(false)
                    engine.seekPage(8)
                    trimMemory(it.application)
                }
                await { it.kind == "location" }
                val countsBeforeTheme = unknownTotalEvents.get()
                val totalBeforeTheme = latestTotal.get()
                scenario.onActivity { engine.setReadingStyle(STYLE.replace("#ffffff", "#f2e6ce")) }
                await { it.kind == "location" }
                assertEquals("Theme changes must preserve the exact total", totalBeforeTheme, latestTotal.get())
                assertEquals("Theme changes must not return to Counting", countsBeforeTheme, unknownTotalEvents.get())
                scenario.onActivity { engine.setReadingStyle(STYLE.replace("18", "24")) }
                await { it.kind == "location" }
                scenario.onActivity {
                    val worker = (engine.view as ViewGroup).getChildAt(0) as WebView
                    worker.evaluateJavascript(
                        "window.originalPrepare = window.HeliumEpub.prepareBitmapPage;" +
                            "window.HeliumEpub.prepareBitmapPage = (page, id, generation) => " +
                            "HeliumReader.onBitmapPageReady(id, generation, '{}');",
                        null,
                    )
                    engine.seekPage(3)
                }
                val error = await(allowError = true) { it.kind == "error" }
                assertTrue(error.message.contains("metadata"))
                scenario.onActivity {
                    val worker = (engine.view as ViewGroup).getChildAt(0) as WebView
                    worker.evaluateJavascript("window.HeliumEpub.prepareBitmapPage = window.originalPrepare;", null)
                    engine.seekPage(3)
                }
                await { it.kind == "page" && it.page == 3 }
                await { it.kind == "location" }
                scenario.onActivity {
                    val group = engine.view as ViewGroup
                    val pageView = (0 until group.childCount).map(group::getChildAt)
                        .filterIsInstance<BitmapPageView>().single()
                    val pixels = Bitmap.createBitmap(pageView.width, pageView.height, Bitmap.Config.ARGB_8888)
                    try {
                        pageView.draw(Canvas(pixels))
                        var ink = 0
                        for (y in 0 until pixels.height step 8) {
                            for (x in 0 until pixels.width step 8) {
                                if (pixels.getPixel(x, y) != Color.WHITE) ink += 1
                            }
                        }
                        assertTrue("A real page must contain captured text or images", ink > 100)
                    } finally { pixels.recycle() }
                }
                captureScreenshot("reading")
                scenario.onActivity { engine.destroy(); engine.destroy() }
            } finally {
                scenario.onActivity { if (::engine.isInitialized) engine.destroy() }
                book.delete()
            }
        }
    }

    @Test
    fun seekingDuringOverviewActivationKeepsTheNewPageSelected() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val actions = LinkedBlockingQueue<String>()
        instrumentation.runOnMainSync {
            val overview = BitmapOverviewView(instrumentation.targetContext)
            overview.updateWindow(2, 10, emptyList())
            overview.onActivatePage = { actions.offer("activate $it") }
            overview.onSelectPage = { actions.offer("select $it") }
            overview.onExit = { actions.offer("exit") }
            assertTrue(overview.performClick())
            overview.animateToPage(7)
        }
        assertEquals("select 7", actions.poll(5, TimeUnit.SECONDS))
        instrumentation.waitForIdleSync()
        assertTrue(actions.isEmpty())
    }

    @Test
    fun blankLoadingUsesTheSelectedTheme() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val view = BitmapPageView(context)
            view.layout(0, 0, 200, 200)
            val bitmap = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
            try {
                view.showBlankLoading(Color.WHITE)
                view.draw(Canvas(bitmap))
                assertEquals(Color.WHITE, bitmap.getPixel(0, 0))
                view.showBlankLoading(0xfff4ecd8.toInt())
                view.draw(Canvas(bitmap))
                assertEquals(0xfff4ecd8.toInt(), bitmap.getPixel(0, 0))
            } finally {
                view.setTargetLoading(false)
                bitmap.recycle()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun trimMemory(application: android.app.Application) {
        application.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
    }

    private fun captureScreenshot(name: String) {
        if (InstrumentationRegistry.getArguments().getString("captureScreenshots") != "true") return
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        var screenshot: Bitmap
        while (true) {
            val drawn = CountDownLatch(1)
            instrumentation.runOnMainSync {
                engine.view.postOnAnimation { engine.view.postOnAnimation { drawn.countDown() } }
            }
            assertTrue("Reader did not draw", drawn.await(5, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            screenshot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            var ink = 0
            for (y in screenshot.height / 5 until screenshot.height * 4 / 5 step 8) {
                for (x in screenshot.width / 5 until screenshot.width * 4 / 5 step 8) {
                    val color = screenshot.getPixel(x, y)
                    if (Color.red(color) < 128 && Color.green(color) < 128 && Color.blue(color) < 128) ink += 1
                }
            }
            if (ink > 100) break
            screenshot.recycle()
            assertTrue("$name never displayed page content", System.nanoTime() < deadline)
        }
        try {
            // Public test artifacts survive Gradle uninstalling the instrumented app.
            if (Build.VERSION.SDK_INT >= 29) {
                val resolver = instrumentation.targetContext.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "bitmap-reader-$name-${System.currentTimeMillis()}.png")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/HeliumTests")
                }
                val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
                checkNotNull(resolver.openOutputStream(uri)).use {
                    assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
        } finally { screenshot.recycle() }
    }

    private fun await(allowError: Boolean = false, predicate: (Event) -> Boolean): Event {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45)
        val observed = ArrayDeque<Event>()
        while (System.nanoTime() < deadline) {
            val event = events.poll(1, TimeUnit.SECONDS) ?: continue
            observed.addLast(event)
            if (observed.size > 15) observed.removeFirst()
            if (!allowError && event.kind == "error") fail(event.message)
            if (predicate(event)) return event
        }
        throw AssertionError("Timed out waiting for reader event; observed: $observed")
    }

    private data class Event(val kind: String, val page: Int = 0, val total: Int = 0, val message: String = "")

    private companion object {
        const val STYLE = """{"fontFamily":"serif","fontSize":18,"lineHeight":1.6,"alignment":"left","background":"#ffffff","foreground":"#111111"}"""
    }
}
