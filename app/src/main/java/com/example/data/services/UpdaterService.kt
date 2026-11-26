package com.example.data.services

import com.example.core.engine.FileValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class ReleaseUpdateInfo(
    val version: String,
    val url: String,
    val description: String
)

/**
 * Vérification de mise à jour via API GitHub Releases (services/updater.py).
 */
class UpdaterService {
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun checkForUpdates(): Result<ReleaseUpdateInfo?> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("https://api.github.com/repos/KatanaCutter/KatanaCutter/releases/latest")
                .header("User-Agent", "KatanaCutter-Android-Updater")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.success(null)
                }
                val body = response.body?.string() ?: return@withContext Result.success(null)
                val obj = json.parseToJsonElement(body).jsonObject
                val latestVersion = obj["tag_name"]?.jsonPrimitive?.content?.removePrefix("v") ?: "0.0.0"
                if (isNewer(latestVersion, FileValidator.APP_VERSION)) {
                    Result.success(
                        ReleaseUpdateInfo(
                            version = latestVersion,
                            url = obj["html_url"]?.jsonPrimitive?.content ?: "",
                            description = obj["body"]?.jsonPrimitive?.content ?: ""
                        )
                    )
                } else {
                    Result.success(null)
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal fun isNewer(latest: String, current: String): Boolean {
        return try {
            val lParts = latest.split(".").map { it.toInt() }
            val cParts = current.split(".").map { it.toInt() }
            val maxLen = maxOf(lParts.size, cParts.size)
            for (i in 0 until maxLen) {
                val l = lParts.getOrElse(i) { 0 }
                val c = cParts.getOrElse(i) { 0 }
                if (l > c) return true
                if (l < c) return false
            }
            false
        } catch (_: Exception) {
            false
        }
    }
}
