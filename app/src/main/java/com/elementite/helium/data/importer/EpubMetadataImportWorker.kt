package com.elementite.helium.data.importer

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.elementite.helium.HeliumApplication
import com.elementite.helium.data.local.ImportQueueEntity
import com.elementite.helium.data.local.ImportStage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class EpubMetadataImportWorker(
    appContext: Context,
    parameters: WorkerParameters
) : CoroutineWorker(appContext, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext as HeliumApplication
        val engine = withContext(Dispatchers.Main) {
            EpubMetadataEngine(applicationContext)
        }

        return try {
            while (true) {
                val item = app.database.importQueueDao().nextMetadata() ?: break
                importMetadata(item, engine, app)
            }
            Result.success()
        } catch (error: EpubEngineException) {
            if (isRestartableRendererError(error)) Result.retry() else Result.failure()
        } finally {
            withContext(Dispatchers.Main) { engine.destroy() }
        }
    }

    private suspend fun importMetadata(
        item: ImportQueueEntity,
        engine: EpubMetadataEngine,
        app: HeliumApplication
    ) {
        val queueDao = app.database.importQueueDao()
        try {
            queueDao.updateStage(
                item.id,
                ImportStage.READING_METADATA.databaseValue,
                null,
                System.currentTimeMillis()
            )
            val uri = item.sourceUri.toUri()
            val source = EpubSourceInspector(applicationContext.contentResolver).inspect(uri)
            val metadata = engine.parseMetadata(uri)
            val bookId = app.bookRepository.importMetadata(source, metadata)
            queueDao.updateStage(
                item.id,
                ImportStage.READING_COVER.databaseValue,
                bookId,
                System.currentTimeMillis()
            )
            EpubImportQueue.scheduleCovers(applicationContext)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            if (isRestartableRendererError(error) && runAttemptCount < MAX_RENDERER_RETRIES) {
                queueDao.updateStage(
                    item.id,
                    ImportStage.QUEUED.databaseValue,
                    null,
                    System.currentTimeMillis()
                )
                throw error
            }

            val code = importErrorCode(error)
            queueDao.markFailed(
                item.id,
                code.name,
                importErrorMessage(code),
                System.currentTimeMillis()
            )
        }
    }
}
