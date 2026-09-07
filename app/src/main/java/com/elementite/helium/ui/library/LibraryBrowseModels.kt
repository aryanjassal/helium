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
            }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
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
    }.sortedWith(compareBy<Pair<Book, Int>> { it.second }.thenBy { it.first.title.lowercase() })
        .take(10)
        .map { it.first }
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
