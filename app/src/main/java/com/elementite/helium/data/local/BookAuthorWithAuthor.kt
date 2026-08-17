package com.elementite.helium.data.local

import androidx.room3.Embedded
import androidx.room3.Relation

data class BookAuthorWithAuthor(
    @Embedded
    val relation: BookAuthorEntity,

    @Relation(
        parentColumns = ["author_id"],
        entityColumns = ["id"]
    )
    val author: AuthorEntity
)