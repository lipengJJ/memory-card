package com.example.memorycalendar

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import android.os.PowerManager
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/** At most two photos; thermal LIGHT and above deliberately keep the pipeline serial. */
internal fun topicAnalysisParallelism(cores: Int, thermalStatus: Int, availableMemoryMb: Long,
    batteryPercent: Int, charging: Boolean, lowMemory: Boolean = false): Int =
    if (cores < 4 || thermalStatus >= 1 || availableMemoryMb < 2048 || lowMemory ||
        batteryPercent < 20 && !charging) 1 else 2

internal class TopicAnalysisGate {
    private val slots = Semaphore(2)
    private val warm = Mutex()

    suspend fun <T> withSlot(parallelism: Int, work: suspend () -> T): T {
        if (parallelism >= 2) return slots.withPermit { work() }
        // Own both permits in warm mode, waiting for already-running cool-mode work.
        // The mutex prevents two warm waiters from each holding one permit.
        return warm.withLock {
            slots.acquire()
            try { slots.withPermit { work() } } finally { slots.release() }
        }
    }
}

internal class TopicRuntimeBudget(private val context: Context) {
    @Volatile private var sampledAt = 0L
    @Volatile private var last = 1

    @Synchronized fun parallelism(): Int {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - sampledAt < 1500) return last
        sampledAt = now
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
        val power = context.getSystemService(PowerManager::class.java)
        val battery = context.getSystemService(BatteryManager::class.java)
        val capacity = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } ?: 0
        val limit = topicAnalysisParallelism(Runtime.getRuntime().availableProcessors(),
            power?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_LIGHT,
            info.availMem / (1024 * 1024), capacity, battery?.isCharging == true, info.lowMemory)
        if (last != limit) android.util.Log.i("PhotoClassification", "Photo pipeline limit=$limit")
        last = limit
        return limit
    }
}
