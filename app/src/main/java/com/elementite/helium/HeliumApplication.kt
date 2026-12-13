package com.elementite.helium

import android.app.Application
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.elementite.helium.data.UserPreferencesRepository
import com.elementite.helium.data.local.MIGRATION_4_5
import com.elementite.helium.data.local.MIGRATION_5_6
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import com.elementite.helium.data.BookRepository
import com.elementite.helium.data.local.HeliumDatabase
import com.elementite.helium.data.local.MIGRATION_2_3
import com.elementite.helium.data.local.MIGRATION_3_4
import com.elementite.helium.data.importer.EpubImportQueue

class HeliumApplication : Application() {
    val database: HeliumDatabase by lazy {
        Room.databaseBuilder<HeliumDatabase>(
            context = applicationContext,
            name = "helium.db"
        )
            .setDriver(AndroidSQLiteDriver())
            .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
            // Version 1 contained only temporary sample data and is incompatible
            // with the normalized library schema introduced in version 2.
            .fallbackToDestructiveMigrationFrom(true, 1)
            .build()
    }

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val userPreferencesRepository by lazy { UserPreferencesRepository(database.userPreferencesDao(), applicationScope) }

    val bookRepository: BookRepository by lazy {
        BookRepository(
            database = database,
            bookDao = database.bookDao(),
            authorDao = database.authorDao(),
            seriesDao = database.seriesDao(),
            sourceDao = database.bookSourceDao()
        )
    }

    val importQueue: EpubImportQueue by lazy {
        EpubImportQueue(
            context = applicationContext,
            contentResolver = contentResolver,
            queueDao = database.importQueueDao()
        )
    }

    override fun onCreate() {
        super.onCreate()
        importQueue.resumePending()
    }
}
