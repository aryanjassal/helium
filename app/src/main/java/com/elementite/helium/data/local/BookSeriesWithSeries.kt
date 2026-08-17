package com.elementite.helium.data.local

import androidx.room3.Embedded
import androidx.room3.Relation

data class BookSeriesWithSeries(
    @Embedded
    val relation: BookSeriesEntity,

    @Relation(
        parentColumns = ["series_id"],
        entityColumns = ["id"]
    )
    val series: SeriesEntity
)
