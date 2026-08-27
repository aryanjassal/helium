package com.elementite.helium.data.local

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ImportQueueDao {
    @Upsert
    suspend fun upsert(item: ImportQueueEntity)

    @Query("SELECT * FROM import_queue WHERE source_uri = :sourceUri LIMIT 1")
    suspend fun getBySourceUri(sourceUri: String): ImportQueueEntity?

    @Query(
        """
        SELECT * FROM import_queue
        WHERE stage IN (0, 1)
        ORDER BY created_at
        LIMIT 1
        """
    )
    suspend fun nextMetadata(): ImportQueueEntity?

    @Query(
        """
        SELECT * FROM import_queue
        WHERE stage = 2 AND book_id IS NOT NULL
        ORDER BY updated_at
        LIMIT 1
        """
    )
    suspend fun nextCover(): ImportQueueEntity?

    @Query(
        """
        UPDATE import_queue
        SET stage = :stage, book_id = :bookId, error_code = NULL,
            error_message = NULL, updated_at = :updatedAt
        WHERE id = :id
        """
    )
    suspend fun updateStage(id: String, stage: Int, bookId: String?, updatedAt: Long)

    @Query(
        """
        UPDATE import_queue
        SET stage = 4, error_code = :errorCode, error_message = :errorMessage,
            updated_at = :updatedAt
        WHERE id = :id
        """
    )
    suspend fun markFailed(
        id: String,
        errorCode: String,
        errorMessage: String,
        updatedAt: Long
    )

    @Query("SELECT COUNT(*) FROM import_queue WHERE stage IN (0, 1, 2)")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM import_queue WHERE stage IN (0, 1)")
    fun observeMetadataPendingCount(): Flow<Int>

    @Query("SELECT book_id FROM import_queue WHERE stage = 2 AND book_id IS NOT NULL")
    fun observeCoverBookIds(): Flow<List<String>>

    @Query("SELECT * FROM import_queue WHERE stage = 4 ORDER BY updated_at DESC LIMIT 1")
    fun observeLatestFailure(): Flow<ImportQueueEntity?>

    @Query("DELETE FROM import_queue WHERE id = :id AND stage = 4")
    suspend fun deleteFailure(id: String)
}
