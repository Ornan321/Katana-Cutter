package com.example.workers

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.KatanaCutterApp
import com.example.core.models.ProjectChapterItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class CuttingJobManifest(
    val items: List<ProjectChapterItem>,
    val destinationTreeUri: String?,
    val destinationLocalDir: String? = null,
    val manualCutsByPageKey: Map<String, List<Int>> = emptyMap()
)

/**
 * Worker d'arrière-plan WorkManager déléguant l'orchestration complète du découpage
 * et de l'exportation à [KatanaBatchExporter].
 */
class KatanaCuttingWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        const val KEY_MANIFEST_PATH = "manifest_path"
        const val KEY_PROGRESS_PERCENT = "progress_percent"
        const val KEY_TOTAL_SLICES = "total_slices"
        const val CHANNEL_ID = "katana_cutter_processing"
        const val NOTIFICATION_ID = 2801
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as? KatanaCutterApp
            ?: return@withContext Result.failure()
        val repository = app.container.repository
        val logger = repository.logger

        val manifestPath = inputData.getString(KEY_MANIFEST_PATH)
            ?: return@withContext Result.failure()
        val manifestFile = File(manifestPath)
        if (!manifestFile.exists()) {
            return@withContext Result.failure()
        }

        val manifest = try {
            json.decodeFromString<CuttingJobManifest>(manifestFile.readText())
        } catch (e: Exception) {
            logger.error("Manifeste de traitement invalide : ${e.message}")
            return@withContext Result.failure()
        } finally {
            manifestFile.delete()
        }

        if (manifest.items.isNotEmpty()) {
            try {
                setForeground(createForegroundInfo("Préparation de ${manifest.items.size} fichier(s)…", 0))
            } catch (_: Exception) {
                // Repli sûr si notification foreground refusée par l'OS ou en test
            }
        }

        val outcome = try {
            KatanaBatchExporter.runJob(
                context = applicationContext,
                repository = repository,
                items = manifest.items,
                destinationTreeUri = manifest.destinationTreeUri,
                destinationLocalDir = manifest.destinationLocalDir,
                manualCutsByPageKey = manifest.manualCutsByPageKey,
                isCancelled = { isStopped },
                onMilestone = { label, pct, slicesNow ->
                    try {
                        setForeground(createForegroundInfo(label, pct))
                    } catch (_: Exception) {
                    }
                    setProgress(workDataOf(KEY_PROGRESS_PERCENT to pct, KEY_TOTAL_SLICES to slicesNow))
                }
            )
        } catch (ce: CancellationException) {
            throw ce
        }

        when (outcome) {
            is KatanaBatchExporter.BatchOutcome.Success ->
                Result.success(
                    workDataOf(
                        KEY_PROGRESS_PERCENT to 100,
                        KEY_TOTAL_SLICES to outcome.totalSlices
                    )
                )
            is KatanaBatchExporter.BatchOutcome.Cancelled,
            is KatanaBatchExporter.BatchOutcome.Failure ->
                Result.failure()
        }
    }

    private fun createForegroundInfo(text: String, progress: Int): ForegroundInfo {
        ensureChannel()
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Katana Cutter")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress, progress == 0)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Traitement Katana Cutter",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Progression du découpage et de l'exportation"
            }
            nm.createNotificationChannel(channel)
        }
    }
}
