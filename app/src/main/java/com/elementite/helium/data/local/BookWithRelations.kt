package com.elementite.helium.data.local

import androidx.room3.Embedded
import androidx.room3.Relation

data class BookWithRelations(
    @Embedded
    val book: BookEntity,

    @Relation(
        entity = BookAuthorEntity::class,
        parentColumns = ["id"],
        entityColumns = ["book_id"],
    )
    val authorRelations: List<BookAuthorWithAuthor>,

    @Relation(
        entity = BookSeriesEntity::class,
        parentColumns = ["id"],
        entityColumns = ["book_id"]
    )
    val seriesRelations: List<BookSeriesWithSeries>,

    @Relation(
        parentColumns = ["id"],
        entityColumns = ["book_id"]
    )
    val sources: List<BookSourceEntity>
)
