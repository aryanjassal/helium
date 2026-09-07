package com.elementite.helium.data.importer

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import android.util.Base64
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.elementite.helium.HeliumApplication
import com.elementite.helium.data.local.ImportQueueEntity
import com.elementite.helium.data.local.ImportStage
import com.elementite.helium.data.local.SourceAvailability
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class EpubCoverImportWorker(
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
                val item = app.database.importQueueDao().nextCover() ?: break
                importCover(item, engine, app)
            }
            Result.success()
        } catch (error: EpubEngineException) {
            if (isRestartableRendererError(error)) Result.retry() else Result.failure()
        } finally {
            withContext(Dispatchers.Main) { engine.destroy() }
        }
    }

    private suspend fun importCover(
        item: ImportQueueEntity,
        engine: EpubMetadataEngine,
        app: HeliumApplication
    ) {
        val queueDao = app.database.importQueueDao()
        val bookId = requireNotNull(item.bookId)
        try {
            val encodedCover = engine.parseCover(item.sourceUri.toUri())
            if (encodedCover != null) saveCover(encodedCover, bookId, app)
            queueDao.updateStage(
                item.id,
                ImportStage.COMPLETE.databaseValue,
                bookId,
                System.currentTimeMillis()
            )
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            if (isRestartableRendererError(error) && runAttemptCount < MAX_RENDERER_RETRIES) {
                throw error
            }
            if (error is EpubEngineException && error.code == EpubErrorCode.COVER_INVALID) {
                queueDao.updateStage(
                    item.id,
                    ImportStage.COMPLETE.databaseValue,
                    bookId,
                    System.currentTimeMillis()
                )
                return
            }

            val code = importErrorCode(error)
            if (code == EpubErrorCode.SOURCE_UNAVAILABLE) {
                app.bookRepository.markSourceUnavailable(
                    item.sourceUri,
                    SourceAvailability.PERMISSION_LOST
                )
            }
            queueDao.markFailed(
                item.id,
                code.name,
                importErrorMessage(code),
                System.currentTimeMillis()
            )
        }
    }

    private suspend fun saveCover(
        encodedCover: String,
        bookId: String,
        app: HeliumApplication
    ) {
        val fileName = "$bookId.jpg"
        withContext(Dispatchers.IO) {
            val directory = applicationContext.filesDir.resolve("covers")
            directory.mkdirs()
            val destination = File(directory, fileName)
            val temporary = File(directory, "$fileName.tmp")
            temporary.writeBytes(Base64.decode(encodedCover, Base64.DEFAULT))
            Files.move(
                temporary.toPath(),
                destination.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }
        app.bookRepository.updateCover(bookId, fileName)
    }
}
