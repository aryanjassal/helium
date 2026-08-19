package com.elementite.helium.data.local

import androidx.room3.Dao
import androidx.room3.Upsert
import androidx.room3.Query
import androidx.room3.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface BookDao {
    @Transaction
    @Query(
        """
        SELECT *
        FROM books
        ORDER BY added_at DESC
        """
    )
    fun observeAll(): Flow<List<BookWithRelations>>

    @Transaction
    @Query(
        """
        SELECT *
        FROM books
        WHERE reading_status = 1
        ORDER BY last_opened_at DESC
        LIMIT 10
        """
    )
    fun observeContinueReading(): Flow<List<BookWithRelations>>

    @Transaction
    @Query(
        """
        SELECT *
        FROM books
        WHERE reading_status = 0
        ORDER BY last_opened_at DESC
        LIMIT 10
        """
    )
    fun observeNewBooks(): Flow<List<BookWithRelations>>

    @Transaction
    @Query(
        """
        SELECT *
        FROM books
        WHERE id = :id
        LIMIT 1
        """
    )
    suspend fun getById(id: String): BookWithRelations?

    @Query("SELECT COUNT(*) FROM books")
    suspend fun count(): Int

    @Upsert
    suspend fun upsert(book: BookEntity)

    @Upsert
    suspend fun upsertAll(books: List<BookEntity>)

    @Query(
        """
        UPDATE books
        SET title = :title,
            publication_identifier = :publicationIdentifier,
            language = :language,
            description = :description,
            cover_file_name = COALESCE(:coverFileName, cover_file_name)
        WHERE id = :bookId
        """
    )
    suspend fun updateImportedMetadata(
        bookId: String,
        title: String,
        publicationIdentifier: String?,
        language: String?,
        description: String?,
        coverFileName: String?
    )

    @Query("UPDATE books SET cover_file_name = :coverFileName WHERE id = :bookId")
    suspend fun updateCover(bookId: String, coverFileName: String)

    @Query(
        """
        UPDATE books
        SET locator = :locator,
            progress = :progress,
            reading_status = 1,
            last_opened_at = :openedAt
        WHERE id = :bookId
        """
    )
    suspend fun updateReadingProgress(
        bookId: String,
        locator: String,
        progress: Double,
        openedAt: Long
    )

    @Query("DELETE FROM books WHERE id = :id")
    suspend fun deleteById(id: String)
}
