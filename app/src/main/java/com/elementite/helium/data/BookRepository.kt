package com.elementite.helium.data

import androidx.room3.withWriteTransaction
import com.elementite.helium.data.importer.ParsedEpubMetadata
import com.elementite.helium.data.importer.SelectedEpubSource
import com.elementite.helium.data.local.AuthorDao
import com.elementite.helium.data.local.AuthorEntity
import com.elementite.helium.data.local.BookAuthorEntity
import com.elementite.helium.data.local.BookDao
import com.elementite.helium.data.local.BookEntity
import com.elementite.helium.data.local.BookSeriesEntity
import com.elementite.helium.data.local.BookSourceDao
import com.elementite.helium.data.local.BookSourceEntity
import com.elementite.helium.data.local.HeliumDatabase
import com.elementite.helium.data.local.SourceAvailability
import com.elementite.helium.data.local.SeriesDao
import com.elementite.helium.data.local.SeriesEntity
import com.elementite.helium.model.Book
import com.elementite.helium.model.ReadingStatus
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class BookRepository(
    private val database: HeliumDatabase,
    private val bookDao: BookDao,
    private val authorDao: AuthorDao,
    private val seriesDao: SeriesDao,
    private val sourceDao: BookSourceDao
) {
    val books: Flow<List<Book>> = bookDao.observeAll().map { records ->
        records.map { it.toModel() }
    }

    val continueReading: Flow<List<Book>> = bookDao.observeContinueReading().map { records ->
        records.map { it.toModel() }
    }

    val newBooks: Flow<List<Book>> = bookDao.observeNewBooks().map { records ->
        records.map { it.toModel() }
    }

    suspend fun getBook(id: String): Book? = bookDao.getById(id)?.toModel()

    suspend fun importMetadata(
        source: SelectedEpubSource,
        metadata: ParsedEpubMetadata
    ): String = database.withWriteTransaction {
        val matchingSource = sourceDao.getByUri(source.uri.toString())
            ?: sourceDao.getByContentHash(source.contentHash)
        val bookId = matchingSource?.bookId ?: UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val title = metadata.title ?: source.displayName.substringBeforeLast('.')

        if (matchingSource == null) {
            bookDao.upsert(
                BookEntity(
                    id = bookId,
                    publicationIdentifier = metadata.identifier,
                    title = title,
                    language = metadata.language,
                    description = metadata.description,
                    coverFileName = null,
                    readingStatus = ReadingStatus.PLANNING.databaseValue,
                    progress = 0.0,
                    locator = null,
                    rating = null,
                    addedAt = now,
                    lastOpenedAt = null,
                    totalReadingTimeMillis = 0L
                )
            )
        } else {
            bookDao.updateImportedMetadata(
                bookId = bookId,
                title = title,
                publicationIdentifier = metadata.identifier,
                language = metadata.language,
                description = metadata.description,
                coverFileName = null
            )
            authorDao.deleteBookAuthors(bookId)
            seriesDao.deleteBookSeries(bookId)
        }

        sourceDao.upsert(
            BookSourceEntity(
                id = matchingSource?.id ?: UUID.randomUUID().toString(),
                bookId = bookId,
                uri = source.uri.toString(),
                displayName = source.displayName,
                fileSize = source.exactFileSize,
                lastModified = source.lastModified,
                contentHash = source.contentHash,
                availability = SourceAvailability.AVAILABLE.databaseValue,
                lastCheckedAt = now
            )
        )

        metadata.authors.forEachIndexed { position, importedAuthor ->
            val name = importedAuthor.name.trim()
            val normalizedName = name.lowercase()
            val authorId = authorDao.getByNormalizedName(normalizedName)?.id
                ?: authorDao.insert(
                    AuthorEntity(
                        name = name,
                        normalizedName = normalizedName,
                        sortName = null
                    )
                )

            authorDao.upsertBookAuthor(
                BookAuthorEntity(
                    bookId = bookId,
                    authorId = authorId,
                    role = null,
                    position = position
                )
            )
        }

        metadata.series.forEach { importedSeries ->
            val normalizedName = importedSeries.name.trim().lowercase()
            val seriesId = seriesDao.getByNormalizedName(normalizedName)?.id
                ?: seriesDao.insert(SeriesEntity(name = importedSeries.name.trim(), normalizedName = normalizedName))
            seriesDao.upsertBookSeries(BookSeriesEntity(bookId, seriesId, importedSeries.position))
        }

        bookId
    }

    suspend fun updateCover(bookId: String, coverFileName: String) {
        bookDao.updateCover(bookId, coverFileName)
    }

    suspend fun updateReadingProgress(bookId: String, locator: String, progress: Double) {
        bookDao.updateReadingProgress(
            bookId = bookId,
            locator = locator,
            progress = progress.coerceIn(0.0, 1.0),
            openedAt = System.currentTimeMillis()
        )
    }

    suspend fun markSourceUnavailable(uri: String, availability: SourceAvailability) {
        sourceDao.updateAvailability(
            uri = uri,
            availability = availability.databaseValue,
            checkedAt = System.currentTimeMillis()
        )
    }

    suspend fun deleteBook(id: String) {
        bookDao.deleteById(id)
    }
}
