package com.elementite.helium.data.local

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Upsert

@Dao
interface AuthorDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(author: AuthorEntity): Long

    @Query(
        """
            SELECT *
            FROM authors
            WHERE normalized_name = :normalizedName
            LIMIT 1
        """
    )
    suspend fun getByNormalizedName(
        normalizedName: String,
    ): AuthorEntity?

    @Upsert
    suspend fun upsertBookAuthor(
        relation: BookAuthorEntity
    )

    @Query(
        """
            DELETE FROM book_authors
            WHERE book_id = :bookId
        """
    )
    suspend fun deleteBookAuthors(bookId: String)
}
