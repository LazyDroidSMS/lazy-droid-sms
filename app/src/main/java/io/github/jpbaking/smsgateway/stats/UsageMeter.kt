package io.github.jpbaking.smsgateway.stats

import android.app.ActivityManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Debug
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.os.storage.StorageManager
import android.system.Os
import android.system.OsConstants
import android.util.Log
import io.github.jpbaking.smsgateway.data.AppDatabase
import java.io.File

/** What the app has used up to one moment. [cpuMillis] is by process: the app itself, and cloudflared while the tunnel is on. */
data class UsageReading(val atMillis: Long, val cpuMillis: Map<Int, Long>, val appMemory: Long, val tunnelMemory: Long) {
    val memory: Long get() = appMemory + tunnelMemory

    /** The share of the whole processor, all [cores] of it, since [before]. */
    fun cpuPercentSince(before: UsageReading, cores: Int): Double {
        val elapsed = atMillis - before.atMillis
        if (elapsed <= 0) return 0.0
        // A process that is new since then did all of its work since then.
        val worked = cpuMillis.entries.sumOf { (pid, millis) -> (millis - (before.cpuMillis[pid] ?: 0)).coerceAtLeast(0) }
        return (worked * 100.0 / elapsed / cores).coerceIn(0.0, 100.0)
    }
}

/** [app] is the installed app, [data] everything it stores. The [database] is a part of that. */
data class DiskUsage(val app: Long, val data: Long, val database: Long) {
    val total: Long get() = app + data
}

/** What the whole phone has, to compare with. */
data class PhoneCapacity(val memory: Long, val freeMemory: Long, val disk: Long, val freeDisk: Long)

/** Measures what LazyDroidSMS itself needs, with the cloudflared it runs. */
class UsageMeter(private val context: Context) {
    val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
    private val cloudflared = File(context.applicationInfo.nativeLibraryDir, "libcloudflared.so").path
    private val ticksPerSecond = Os.sysconf(OsConstants._SC_CLK_TCK).coerceAtLeast(1)
    private val pageSize = Os.sysconf(OsConstants._SC_PAGESIZE)

    fun read(): UsageReading {
        val cpu = mutableMapOf(Process.myPid() to Process.getElapsedCpuTime())
        var tunnelMemory = 0L
        for (name in File("/proc").list().orEmpty()) {
            val pid = name.toIntOrNull()?.takeIf { it != Process.myPid() } ?: continue
            // Fails for the processes of other apps, and for one that has just ended.
            runCatching {
                val dir = File("/proc", name)
                if (File(dir, "cmdline").readText().substringBefore('\u0000') == cloudflared) {
                    cpu[pid] = cpuTicks(File(dir, "stat").readText()) * 1000 / ticksPerSecond
                    tunnelMemory += memoryOf(dir)
                }
            }
        }
        return UsageReading(SystemClock.elapsedRealtime(), cpu, Debug.getPss() * 1024, tunnelMemory)
    }

    /** Its own memory and its share of what it has together with others. Older phones only tell both in full. */
    private fun memoryOf(process: File): Long = runCatching {
        File(process, "smaps_rollup").readLines().first { it.startsWith("Pss:") }.filter(Char::isDigit).toLong() * 1024
    }.getOrElse { File(process, "statm").readText().split(' ')[1].toLong() * pageSize }

    /** Android counts this itself. Null if it doesn't want to say. */
    fun disk(): DiskUsage? = runCatching {
        val stats = context.getSystemService(StorageStatsManager::class.java)
            .queryStatsForUid(StorageManager.UUID_DEFAULT, Process.myUid())
        DiskUsage(stats.appBytes, stats.dataBytes, AppDatabase.sizeOnDisk(context))
    }.onFailure { Log.w("UsageMeter", "Android doesn't say how much storage the app needs", it) }.getOrNull()

    fun phone(): PhoneCapacity {
        val memory = ActivityManager.MemoryInfo()
            .also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val disk = StatFs(Environment.getDataDirectory().path)
        return PhoneCapacity(memory.totalMem, memory.availMem, disk.totalBytes, disk.availableBytes)
    }

    companion object {
        /** From /proc/<pid>/stat: time in the program, and in Android on its behalf. The name before it can have spaces. */
        internal fun cpuTicks(stat: String): Long =
            stat.substringAfterLast(") ").split(' ').let { it[11].toLong() + it[12].toLong() }
    }
}
