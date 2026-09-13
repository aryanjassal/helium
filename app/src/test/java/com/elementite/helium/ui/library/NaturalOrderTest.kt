package com.elementite.helium.ui.library

import org.junit.Assert.assertEquals
import org.junit.Test

class NaturalOrderTest {
    @Test
    fun digitRunsSortByNumericValue() {
        val values = listOf("1", "10", "11", "2", "3")

        assertEquals(
            listOf("1", "2", "3", "10", "11"),
            values.sortedWith(Comparator(::naturalCompare))
        )
    }

    @Test
    fun numbersWithinTitlesUseNaturalOrder() {
        val values = listOf("Volume 10", "volume 2", "Volume 1", "Volume 02")
        val comparator = Comparator(::naturalCompare)

        assertEquals(
            listOf("Volume 1", "volume 2", "Volume 02", "Volume 10"),
            values.sortedWith(comparator)
        )
        assertEquals(
            listOf("Volume 10", "Volume 02", "volume 2", "Volume 1"),
            values.sortedWith(comparator.reversed())
        )
    }
}
