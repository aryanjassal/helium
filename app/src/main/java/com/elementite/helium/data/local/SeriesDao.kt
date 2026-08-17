package com.elementite.helium.data.local

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Upsert

@Dao
interface SeriesDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(series: SeriesEntity): Long

    @Query(
        """
            SELECT *
            FROM series
            WHERE normalized_name = :normalizedName
            LIMIT 1
        """
    )
    suspend fun getByNormalizedName(
        normalizedName: String
    ): SeriesEntity?

    @Upsert
    suspend fun upsertBookSeries(
        relation: BookSeriesEntity
    )

    @Query(
        """
            DELETE FROM book_series
            WHERE book_id = :bookId
        """
    )
    suspend fun deleteBookSeries(bookId: String)
}
