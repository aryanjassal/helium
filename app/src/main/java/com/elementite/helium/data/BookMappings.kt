package com.elementite.helium.data

import com.elementite.helium.data.local.BookWithRelations
import com.elementite.helium.model.Book
import com.elementite.helium.model.BookAuthor
import com.elementite.helium.model.ReadingStatus
import com.elementite.helium.model.SeriesMembership

fun BookWithRelations.toModel(): Book {
    val source = sources.minByOrNull { it.availability }

    return Book(
        id = book.id,
        contentHash = source?.contentHash.orEmpty(),
        sourceUri = source?.uri.orEmpty(),
        sourceDisplayName = source?.displayName.orEmpty(),
        sourceFileSize = source?.fileSize ?: 0L,
        sourceLastModified = source?.lastModified,
        isAvailable = source?.availability == 0,
        publicationIdentifier =
            book.publicationIdentifier,
        title = book.title,

        authors = authorRelations
            .sortedBy { it.relation.position }
            .map { item ->
                BookAuthor(
                    id = item.author.id,
                    name = item.author.name,
                    sortName = item.author.sortName,
                    role = item.relation.role,
                    position = item.relation.position
                )
            },

        series = seriesRelations
            .sortedWith(
                compareBy(
                    nullsLast()
                ) { item ->
                    item.relation.position
                }
            )
            .map { item ->
                SeriesMembership(
                    id = item.series.id,
                    name = item.series.name,
                    position = item.relation.position
                )
            },

        language = book.language,
        description = book.description,
        coverFileName = book.coverFileName,
        progress = book.progress.coerceIn(0.0, 1.0),
        locator = book.locator,
        status = ReadingStatus.fromDatabaseValue(
            book.readingStatus
        ),
        rating = book.rating,
        addedAt = book.addedAt,
        lastOpenedAt = book.lastOpenedAt,
        totalReadingTimeMillis =
            book.totalReadingTimeMillis
    )
}
