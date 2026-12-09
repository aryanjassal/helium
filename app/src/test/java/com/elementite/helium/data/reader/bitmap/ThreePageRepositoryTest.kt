package com.elementite.helium.data.reader.bitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ThreePageRepositoryTest {
    @Test
    fun `memory trim releases only adjacent slots`() {
        val released = mutableListOf<String>()
        val repository = ThreePageRepository<String>(released::add)
        repository.reset("current")
        repository.putPrevious("previous")
        repository.putNext("next")

        repository.trimToCurrent()

        assertEquals(ThreePageRepository.Snapshot(null, "current", null), repository.snapshot())
        assertEquals(listOf("previous", "next"), released)
    }

    @Test
    fun `reset can transfer selected outgoing page without releasing it`() {
        val page9 = Any()
        val page10 = Any()
        val released = mutableListOf<Any>()
        val repository = ThreePageRepository<Any>(released::add)
        repository.reset(page9)
        repository.putNext(page10)

        repository.reset(page10) { it === page9 }

        assertEquals(ThreePageRepository.Snapshot(null, page10, null), repository.snapshot())
        assertEquals(emptyList<Any>(), released)
    }

    @Test
    fun `forward advance rotates existing objects and releases old previous`() {
        val released = mutableListOf<String>()
        val pages = ThreePageRepository<String>(released::add)
        pages.reset("current")
        pages.putPrevious("previous")
        pages.putNext("next")

        assertEquals("next", pages.advance(TurnDirection.FORWARD))

        assertEquals(
            ThreePageRepository.Snapshot("current", "next", null),
            pages.snapshot()
        )
        assertEquals(listOf("previous"), released)
    }

    @Test
    fun `backward advance rotates existing objects and releases old next`() {
        val released = mutableListOf<String>()
        val pages = ThreePageRepository<String>(released::add)
        pages.reset("current")
        pages.putPrevious("previous")
        pages.putNext("next")

        assertEquals("previous", pages.advance(TurnDirection.BACKWARD))

        assertEquals(
            ThreePageRepository.Snapshot(null, "previous", "current"),
            pages.snapshot()
        )
        assertEquals(listOf("next"), released)
    }

    @Test
    fun `missing destination leaves all slots unchanged`() {
        val pages = ThreePageRepository<String>()
        pages.reset("current")

        assertNull(pages.advance(TurnDirection.FORWARD))
        assertEquals(
            ThreePageRepository.Snapshot(null, "current", null),
            pages.snapshot()
        )
    }

    @Test
    fun `forward then backward traversal preserves page identity`() {
        val pages = ThreePageRepository<String>()
        pages.reset("4")
        pages.putNext("5")
        assertEquals("5", pages.advance(TurnDirection.FORWARD))
        pages.putNext("6")
        assertEquals("6", pages.advance(TurnDirection.FORWARD))
        assertEquals("5", pages.advance(TurnDirection.BACKWARD))
        pages.putPrevious("4")
        assertEquals("4", pages.advance(TurnDirection.BACKWARD))
    }
}
