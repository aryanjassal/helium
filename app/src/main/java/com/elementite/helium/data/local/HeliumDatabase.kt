package com.elementite.helium.data.local

import androidx.room3.Database
import androidx.room3.RoomDatabase

@Database(
    entities = [
        BookEntity::class,
        AuthorEntity::class,
        BookAuthorEntity::class,
        SeriesEntity::class,
        BookSeriesEntity::class,
        BookSourceEntity::class,
        UserPreferencesEntity::class,
        ImportQueueEntity::class
    ],
    version = 6,
    exportSchema = true,
)
abstract class HeliumDatabase : RoomDatabase() {
    abstract fun userPreferencesDao(): UserPreferencesDao

    abstract fun bookDao(): BookDao

    abstract fun authorDao(): AuthorDao

    abstract fun seriesDao(): SeriesDao

    abstract fun bookSourceDao(): BookSourceDao

    abstract fun importQueueDao(): ImportQueueDao
}
