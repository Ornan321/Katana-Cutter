package com.example.data.services

import android.content.Context
import java.io.File
import java.util.UUID

/**
 * Gestionnaire centralisé des dossiers temporaires d'extraction et d'aperçu.
 * Portage fidèle de services/temp_manager.py.
 */
class TempManager(context: Context) {

    val baseDir: File = File(context.cacheDir, "katana_cutter").apply { mkdirs() }
    val previewsDir: File = File(context.cacheDir, "katana_previews").apply { mkdirs() }
    val workspaceDir: File = File(context.cacheDir, "katana_workspace").apply { mkdirs() }

    fun getOrCreateItemWorkspaceDir(itemId: String): File {
        val safeId = itemId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(workspaceDir, "item_$safeId").apply { mkdirs() }
    }

    fun cleanupItemWorkspace(itemId: String) {
        val safeId = itemId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        cleanupDir(File(workspaceDir, "item_$safeId"))
    }

    fun cleanupAllWorkspaces() {
        try {
            workspaceDir.listFiles()?.forEach { it.deleteRecursively() }
        } catch (_: Exception) {
        }
    }

    fun createSessionDir(prefix: String = "session_"): File {
        val dir = File(baseDir, "${prefix}${UUID.randomUUID().toString().take(8)}")
        dir.mkdirs()
        return dir
    }

    fun createChapterPreviewDir(chapterIndex: Int): File {
        val dir = File(previewsDir, "chapter_${chapterIndex}_${UUID.randomUUID().toString().take(6)}")
        dir.mkdirs()
        return dir
    }

    fun createPagePreviewDir(itemId: String, pageIndex: Int): File {
        val safeId = itemId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val dir = File(previewsDir, "page_${safeId}_${pageIndex}").apply { mkdirs() }
        dir.listFiles()?.forEach { it.deleteRecursively() }
        return dir
    }

    fun cleanupDir(dir: File?) {
        if (dir != null && dir.exists()) {
            try {
                dir.deleteRecursively()
            } catch (_: Exception) {
            }
        }
    }

    fun cleanupExtractionWorkDirs() {
        try {
            baseDir.listFiles()?.forEach { it.deleteRecursively() }
        } catch (_: Exception) {
        }
    }

    fun cleanupChapterPreviews() {
        try {
            previewsDir.listFiles()?.forEach { child ->
                if (child.name.startsWith("chapter_") || child.name.startsWith("page_")) {
                    child.deleteRecursively()
                }
            }
        } catch (_: Exception) {
        }
    }

    fun cleanupAll() {
        cleanupExtractionWorkDirs()
        cleanupAllWorkspaces()
        try {
            previewsDir.listFiles()?.forEach { it.deleteRecursively() }
        } catch (_: Exception) {
        }
    }
}
