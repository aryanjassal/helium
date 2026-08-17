package com.elementite.helium.data.local

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

@Entity(
    tableName = "import_queue",
    indices = [Index(value = ["source_uri"], unique = true)]
)
data class ImportQueueEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "source_uri")
    val sourceUri: String,
    val stage: Int,
    @ColumnInfo(name = "book_id")
    val bookId: String?,
    @ColumnInfo(name = "error_code")
    val errorCode: String?,
    @ColumnInfo(name = "error_message")
    val errorMessage: String?,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)

enum class ImportStage(val databaseValue: Int) {
    QUEUED(0),
    READING_METADATA(1),
    READING_COVER(2),
    COMPLETE(3),
    FAILED(4)
}
