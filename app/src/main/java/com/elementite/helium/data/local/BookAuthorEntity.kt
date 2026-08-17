package com.elementite.helium.data.local

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index

@Entity(
    tableName = "book_authors",
    primaryKeys = ["book_id", "author_id"],
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["book_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = AuthorEntity::class,
            parentColumns = ["id"],
            childColumns = ["author_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["author_id"])]
)
data class BookAuthorEntity(
    @ColumnInfo(name = "book_id")
    val bookId: String,

    @ColumnInfo(name = "author_id")
    val authorId: Long,

    val role: String?,

    val position: Int,
)
