package com.example.data.services

import android.content.Context
import com.example.core.models.LogEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Journalisation centralisée temps réel (console UI + fichier rotatif sur disque).
 * Portage fidèle de services/logger.py.
 */
class KatanaLogger(context: Context) {

    private val logsDir = File(context.filesDir, "logs").apply { mkdirs() }
    private val logFile = File(logsDir, "katana_cutter.log")
    private val maxLogBytes = 5L * 1024L * 1024L
    private val idGenerator = AtomicLong(1L)
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val fileTimeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    private val _logs = MutableStateFlow(
        listOf(
            LogEntry(
                id = 0L,
                timestamp = timeFormat.format(Date()),
                level = "SYSTEM",
                message = "[SYSTEM] Prêt pour l'importation."
            )
        )
    )
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    fun log(level: String, message: String) {
        val now = Date()
        val uiTime = timeFormat.format(now)
        val formattedLine = if (message.startsWith("[")) message else "[$level] $message"
        val entry = LogEntry(
            id = idGenerator.getAndIncrement(),
            timestamp = uiTime,
            level = level.uppercase(Locale.ROOT),
            message = formattedLine
        )
        _logs.update { current ->
            (current + entry).takeLast(300)
        }
        appendToFile("${fileTimeFormat.format(now)} [$level] $message")
    }

    fun info(message: String) = log("INFO", message)
    fun config(message: String) = log("CONFIG", message)
    fun import(message: String) = log("IMPORT", message)
    fun analysis(message: String) = log("ANALYSE", message)
    fun process(message: String) = log("TRAITEMENT", message)
    fun warning(message: String) = log("ATTENTION", message)
    fun error(message: String) = log("ERREUR", message)

    fun clearLogs() {
        _logs.value = listOf(
            LogEntry(
                id = idGenerator.getAndIncrement(),
                timestamp = timeFormat.format(Date()),
                level = "SYSTEM",
                message = "[SYSTEM] Console réinitialisée."
            )
        )
    }

    fun getLogFile(): File = logFile

    @Synchronized
    private fun appendToFile(line: String) {
        try {
            if (logFile.exists() && logFile.length() >= maxLogBytes) {
                val backup = File(logsDir, "katana_cutter.log.1")
                if (backup.exists()) backup.delete()
                logFile.renameTo(backup)
            }
            logFile.appendText("$line\n")
        } catch (_: Exception) {
        }
    }
}
