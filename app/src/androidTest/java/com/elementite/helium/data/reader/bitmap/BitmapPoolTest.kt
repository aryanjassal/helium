package com.elementite.helium.data.reader.bitmap

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BitmapPoolTest {
    @Test
    fun matchingBuffersAreReusedAndDuplicateReleaseDoesNotAliasBorrowers() {
        val pool = BitmapPool()
        val original = pool.acquire(20, 30)
        pool.release(original.bitmap)
        pool.release(original.bitmap)
        assertEquals(1, pool.retainedCount)
        val reused = pool.acquire(20, 30)
        val independent = pool.acquire(20, 30)
        assertTrue(reused.reused)
        assertSame(original.bitmap, reused.bitmap)
        assertNotSame(reused.bitmap, independent.bitmap)
        pool.release(reused.bitmap)
        pool.release(independent.bitmap)
        pool.clear()
        assertTrue(reused.bitmap.isRecycled)
        assertTrue(independent.bitmap.isRecycled)
        assertEquals(0L, pool.retainedBytes)
    }

    @Test
    fun incompatibleBuffersAreNotReusedAndOverflowIsRecycled() {
        val pool = BitmapPool(maxRetained = 1)
        val reading = pool.acquire(20, 30)
        pool.release(reading.bitmap)
        val overview = pool.acquire(20, 30, Bitmap.Config.RGB_565)
        assertFalse(overview.reused)
        pool.release(overview.bitmap)
        assertTrue(overview.bitmap.isRecycled)
        assertEquals(1, pool.retainedCount)
        pool.clear()
        assertTrue(reading.bitmap.isRecycled)
    }
}
