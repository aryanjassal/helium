package com.elementite.helium.data.reader.bitmap

import android.os.SystemClock
import android.util.Log
import java.util.ArrayDeque

/** Small bounded event history for diagnosing the bitmap pipeline without retaining page objects. */
class ReaderDiagnostics(
    private val tag: String = "BitmapReaderTrace",
    private val capacity: Int = 96,
    private val clockNanos: () -> Long = SystemClock::elapsedRealtimeNanos,
    private val sink: (String, String) -> Unit = Log::d,
) {
    data class Event(val timeNanos: Long, val name: String, val details: String)

    private val events = ArrayDeque<Event>()

    @Synchronized
    fun record(name: String, details: String = "") {
        if (events.size == capacity) events.removeFirst()
        val event = Event(clockNanos(), name, details)
        events.addLast(event)
        sink(tag, if (details.isEmpty()) name else "$name $details")
    }

    @Synchronized fun snapshot(): List<Event> = events.toList()
}
