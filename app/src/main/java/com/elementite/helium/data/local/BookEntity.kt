package com.elementite.helium.data.local

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey

@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey
    val id: String,

    @ColumnInfo(name = "publication_identifier")
    val publicationIdentifier: String?,

    val title: String,

    val language: String?,

    val description: String?,

    @ColumnInfo(name = "cover_file_name")
    val coverFileName: String?,

    @ColumnInfo(name = "reading_status")
    val readingStatus: Int,

    val progress: Double,

    val locator: String?,

    val rating: Int?,

    @ColumnInfo(name = "added_at")
    val addedAt: Long,

    @ColumnInfo(name = "last_opened_at")
    val lastOpenedAt: Long?,

    @ColumnInfo(name = "total_reading_time_millis")
    val totalReadingTimeMillis: Long
)
