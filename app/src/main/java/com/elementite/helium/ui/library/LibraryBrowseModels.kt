package com.elementite.helium.ui.library

import com.elementite.helium.model.Book

enum class LibrarySort { TITLE_ASCENDING, TITLE_DESCENDING }
enum class LibraryDisplayMode { TILES, LIST }
enum class LibraryGrouping { ALL_BOOKS, SERIES }

data class LibrarySeriesGroup(val name: String, val books: List<Book>) {
    val coverBook: Book?
        get() = books.minWithOrNull(
            compareBy<Book> { book ->
                book.series.firstOrNull { it.name.equals(name, ignoreCase = true) }?.position
                    ?: Double.MAX_VALUE
            }.thenComparator { left, right -> naturalCompare(left.title, right.title) }
        )
}

sealed interface LibraryEntry {
    val key: String

    data class BookEntry(val book: Book) : LibraryEntry {
        override val key = book.id
    }

    data class SeriesEntry(val series: LibrarySeriesGroup) : LibraryEntry {
        override val key = "series:${series.name.lowercase()}"
    }
}

internal fun searchBooks(books: List<Book>, query: String): List<Book> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return emptyList()
    return books.map { book ->
        val candidates = buildList {
            add(book.title)
            addAll(book.authors.map { it.name })
            addAll(book.series.map { it.name })
        }.map(String::lowercase)
        book to candidates.minOf { fuzzyScore(it, needle) }
    }.sortedWith(
        compareBy<Pair<Book, Int>> { it.second }
            .thenComparator { left, right -> naturalCompare(left.first.title, right.first.title) }
    )
        .take(10)
        .map { it.first }
}

/** Compare digit runs as numbers so Volume 2 is ordered before Volume 10. */
internal fun naturalCompare(left: String, right: String): Int {
    var leftIndex = 0
    var rightIndex = 0
    while (leftIndex < left.length && rightIndex < right.length) {
        val leftDigit = left[leftIndex] in '0'..'9'
        val rightDigit = right[rightIndex] in '0'..'9'
        if (leftDigit && rightDigit) {
            val leftEnd = left.runEnd(leftIndex)
            val rightEnd = right.runEnd(rightIndex)
            val leftNumber = left.significantDigitStart(leftIndex, leftEnd)
            val rightNumber = right.significantDigitStart(rightIndex, rightEnd)
            val lengthComparison = (leftEnd - leftNumber).compareTo(rightEnd - rightNumber)
            if (lengthComparison != 0) return lengthComparison
            for (offset in 0 until leftEnd - leftNumber) {
                val digitComparison = left[leftNumber + offset].compareTo(right[rightNumber + offset])
                if (digitComparison != 0) return digitComparison
            }
            val runLengthComparison = (leftEnd - leftIndex).compareTo(rightEnd - rightIndex)
            if (runLengthComparison != 0) return runLengthComparison
            leftIndex = leftEnd
            rightIndex = rightEnd
            continue
        }

        val characterComparison = left[leftIndex].lowercaseChar()
            .compareTo(right[rightIndex].lowercaseChar())
        if (characterComparison != 0) return characterComparison
        leftIndex += 1
        rightIndex += 1
    }
    val lengthComparison = (left.length - leftIndex).compareTo(right.length - rightIndex)
    return if (lengthComparison != 0) lengthComparison else left.compareTo(right)
}

internal fun <T> naturalComparator(selector: (T) -> String): Comparator<T> =
    Comparator { left, right -> naturalCompare(selector(left), selector(right)) }

private fun String.runEnd(start: Int): Int {
    var end = start
    while (end < length && this[end] in '0'..'9') end += 1
    return end
}

private fun String.significantDigitStart(start: Int, end: Int): Int {
    var significant = start
    while (significant < end - 1 && this[significant] == '0') significant += 1
    return significant
}

private fun fuzzyScore(value: String, query: String): Int = when {
    value == query -> 0
    value.startsWith(query) -> 1 + value.length - query.length
    value.contains(query) -> 10 + value.indexOf(query)
    else -> 100 + levenshtein(value.take(80), query)
}

private fun levenshtein(left: String, right: String): Int {
    var previous = IntArray(right.length + 1) { it }
    left.forEachIndexed { leftIndex, leftChar ->
        val current = IntArray(right.length + 1)
        current[0] = leftIndex + 1
        right.forEachIndexed { rightIndex, rightChar ->
            current[rightIndex + 1] = minOf(
                current[rightIndex] + 1,
                previous[rightIndex + 1] + 1,
                previous[rightIndex] + if (leftChar == rightChar) 0 else 1
            )
        }
        previous = current
    }
    return previous[right.length]
}
