package com.elementite.helium.data.local

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index

@Entity(
    tableName = "book_series",
    primaryKeys = [
        "book_id",
        "series_id"
    ],
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["book_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = SeriesEntity::class,
            parentColumns = ["id"],
            childColumns = ["series_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["series_id"])
    ]
)
data class BookSeriesEntity(
    @ColumnInfo(name = "book_id")
    val bookId: String,

    @ColumnInfo(name = "series_id")
    val seriesId: Long,

    val position: Double?,
)