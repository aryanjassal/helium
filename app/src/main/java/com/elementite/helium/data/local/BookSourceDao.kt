package com.elementite.helium.data.local

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert

@Dao
interface BookSourceDao {
    @Upsert
    suspend fun upsert(source: BookSourceEntity)

    @Query("SELECT * FROM book_sources WHERE content_hash = :contentHash LIMIT 1")
    suspend fun getByContentHash(contentHash: String): BookSourceEntity?

    @Query("SELECT * FROM book_sources WHERE uri = :uri LIMIT 1")
    suspend fun getByUri(uri: String): BookSourceEntity?

    @Query(
        """
        UPDATE book_sources
        SET availability = :availability, last_checked_at = :checkedAt
        WHERE uri = :uri
        """
    )
    suspend fun updateAvailability(uri: String, availability: Int, checkedAt: Long)
}
