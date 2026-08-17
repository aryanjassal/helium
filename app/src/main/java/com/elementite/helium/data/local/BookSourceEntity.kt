package com.elementite.helium.data.local

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey

@Entity(
    tableName = "book_sources",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["book_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["book_id"]),
        Index(value = ["uri"], unique = true),
        Index(value = ["content_hash"])
    ]
)
data class BookSourceEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "book_id")
    val bookId: String,
    val uri: String,
    @ColumnInfo(name = "display_name")
    val displayName: String,
    @ColumnInfo(name = "file_size")
    val fileSize: Long,
    @ColumnInfo(name = "last_modified")
    val lastModified: Long?,
    @ColumnInfo(name = "content_hash")
    val contentHash: String,
    val availability: Int,
    @ColumnInfo(name = "last_checked_at")
    val lastCheckedAt: Long
)

enum class SourceAvailability(val databaseValue: Int) {
    AVAILABLE(0),
    MISSING(1),
    PERMISSION_LOST(2)
}
