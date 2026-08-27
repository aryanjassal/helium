package com.elementite.helium.data.importer

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.elementite.helium.data.local.ImportQueueDao
import com.elementite.helium.data.local.ImportQueueEntity
import com.elementite.helium.data.local.ImportStage
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class EpubImportQueue(
    private val context: Context,
    private val contentResolver: ContentResolver,
    private val queueDao: ImportQueueDao
) {
    val pendingCount: Flow<Int> = queueDao.observePendingCount()
    val metadataPendingCount: Flow<Int> = queueDao.observeMetadataPendingCount()
    val coverBookIds: Flow<Set<String>> = queueDao.observeCoverBookIds().map { it.toSet() }
    val latestFailure: Flow<ImportQueueEntity?> = queueDao.observeLatestFailure()

    suspend fun enqueue(uris: List<Uri>) {
        val now = System.currentTimeMillis()
        uris.forEach { uri ->
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            val existing = queueDao.getBySourceUri(uri.toString())
            queueDao.upsert(
                ImportQueueEntity(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    sourceUri = uri.toString(),
                    stage = ImportStage.QUEUED.databaseValue,
                    bookId = null,
                    errorCode = null,
                    errorMessage = null,
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now
                )
            )
        }
        scheduleMetadata(context)
    }

    suspend fun acknowledgeFailure(id: String) {
        queueDao.deleteFailure(id)
    }

    fun resumePending() {
        scheduleMetadata(context)
        scheduleCovers(context)
    }

    companion object {
        internal fun scheduleMetadata(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "epub-metadata-queue",
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<EpubMetadataImportWorker>().build()
            )
        }

        internal fun scheduleCovers(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "epub-cover-queue",
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<EpubCoverImportWorker>().build()
            )
        }
    }
}
