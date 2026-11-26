package com.example.data.services

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import android.os.SystemClock
import com.example.core.models.HardwareStats
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.math.roundToInt

/**
 * Moniteur matériel réel Android (RAM système, Tas JVM, charge CPU du processus et threads actifs).
 * Remplace psutil pour Android sans valeurs simulées.
 */
class HardwareMonitor(private val context: Context) {

    private var lastWallMs = SystemClock.elapsedRealtime()
    private var lastCpuMs = Process.getElapsedCpuTime()

    fun observeStats(intervalMs: Long = 1500L): Flow<HardwareStats> = flow {
        while (true) {
            emit(sampleNow())
            delay(intervalMs)
        }
    }

    fun sampleNow(): HardwareStats {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        val totalBytes = memInfo.totalMem.coerceAtLeast(1L)
        val usedBytes = (totalBytes - memInfo.availMem).coerceAtLeast(0L)
        val gbDiv = 1024f * 1024f * 1024f

        val runtime = Runtime.getRuntime()
        val jvmUsedMb = ((runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L)).toInt()
        val jvmMaxMb = (runtime.maxMemory() / (1024L * 1024L)).toInt()

        val nowWall = SystemClock.elapsedRealtime()
        val nowCpu = Process.getElapsedCpuTime()
        val wallDelta = (nowWall - lastWallMs).coerceAtLeast(1L)
        val cpuDelta = (nowCpu - lastCpuMs).coerceAtLeast(0L)
        val cores = runtime.availableProcessors().coerceAtLeast(1)
        val cpuPct = ((cpuDelta.toFloat() / (wallDelta * cores).toFloat()) * 100f)
            .roundToInt()
            .coerceIn(0, 100)

        lastWallMs = nowWall
        lastCpuMs = nowCpu

        return HardwareStats(
            cpuLoadPercent = cpuPct,
            activeThreads = Thread.activeCount(),
            ramUsedGb = ((usedBytes / gbDiv) * 10f).roundToInt() / 10f,
            ramTotalGb = ((totalBytes / gbDiv) * 10f).roundToInt() / 10f,
            jvmHeapUsedMb = jvmUsedMb,
            jvmHeapMaxMb = jvmMaxMb
        )
    }
}
