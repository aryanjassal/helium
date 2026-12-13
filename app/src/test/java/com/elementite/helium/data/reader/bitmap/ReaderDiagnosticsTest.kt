package com.elementite.helium.data.reader.bitmap

import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderDiagnosticsTest {
    @Test
    fun `event history is ordered and bounded without retaining old entries`() {
        var now = 0L
        val logged = mutableListOf<String>()
        val diagnostics = ReaderDiagnostics(
            capacity = 2,
            clockNanos = { ++now },
            sink = { _, message -> logged += message },
        )

        diagnostics.record("queued", "request=1")
        diagnostics.record("captured", "request=1")
        diagnostics.record("published", "request=1")

        assertEquals(listOf("captured", "published"), diagnostics.snapshot().map { it.name })
        assertEquals(3L, diagnostics.snapshot().last().timeNanos)
        assertEquals("published request=1", logged.last())
    }
}
