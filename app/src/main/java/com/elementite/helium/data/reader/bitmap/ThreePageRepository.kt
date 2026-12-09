package com.elementite.helium.data.reader.bitmap

/** Owns an immutable previous/current/next working set and rotates it atomically. */
class ThreePageRepository<T : Any>(private val release: (T) -> Unit = {}) {
    data class Snapshot<T>(val previous: T?, val current: T?, val next: T?)

    private var previous: T? = null
    private var current: T? = null
    private var next: T? = null

    fun snapshot(): Snapshot<T> = Snapshot(previous, current, next)

    fun reset(page: T, retain: (T) -> Boolean = { false }) {
        releaseDistinct(previous, current, next, except = page, retain = retain)
        previous = null
        current = page
        next = null
    }

    fun putPrevious(page: T?) = replace(previous, page) { previous = it }
    fun putNext(page: T?) = replace(next, page) { next = it }

    fun advance(direction: TurnDirection): T? = when (direction) {
        TurnDirection.FORWARD -> {
            val destination = next ?: return null
            previous?.let(release)
            previous = current
            current = destination
            next = null
            destination
        }
        TurnDirection.BACKWARD -> {
            val destination = previous ?: return null
            next?.let(release)
            next = current
            current = destination
            previous = null
            destination
        }
    }

    fun clear() {
        releaseDistinct(previous, current, next)
        previous = null
        current = null
        next = null
    }

    /** Release speculative pages while preserving the currently displayed bitmap. */
    fun trimToCurrent() {
        releaseDistinct(previous, next, except = current)
        previous = null
        next = null
    }

    private fun replace(old: T?, replacement: T?, assign: (T?) -> Unit) {
        if (old !== replacement) old?.let(release)
        assign(replacement)
    }

    private fun releaseDistinct(
        vararg values: T?,
        except: T? = null,
        retain: (T) -> Boolean = { false },
    ) {
        values.filterNotNull().distinctBy(System::identityHashCode).forEach {
            if (it !== except && !retain(it)) release(it)
        }
    }
}
