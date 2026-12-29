package io.github.jpbaking.smsgateway.stats

import android.util.Log
import io.github.jpbaking.smsgateway.data.UsageDao
import io.github.jpbaking.smsgateway.data.UsageEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Writes down what the app needs every few minutes while the server or the admin port runs, for the chart. The
 * processor's share is that of the whole time in between, so short work isn't missed.
 */
class UsageRecorder(private val meter: UsageMeter, private val dao: UsageDao, private val scope: CoroutineScope) {
    private var job: Job? = null

    @Synchronized
    fun setRunning(running: Boolean) {
        if (running == (job != null)) return
        job?.cancel()
        job = if (running) scope.launch { record() } else null
    }

    private suspend fun record() {
        var before = meter.read()
        while (true) {
            delay(INTERVAL_MILLIS)
            try {
                val now = meter.read()
                val time = System.currentTimeMillis()
                dao.insert(UsageEntity(time, now.cpuPercentSince(before, meter.cores), now.memory, meter.disk()?.total))
                dao.deleteOlderThan(time - KEEP_MILLIS)
                before = now
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("UsageRecorder", "Couldn't write down what the app needs", e)
            }
        }
    }

    private companion object {
        val INTERVAL_MILLIS = TimeUnit.MINUTES.toMillis(5)

        /** One day more than the longest chart shows. */
        val KEEP_MILLIS = TimeUnit.DAYS.toMillis(31)
    }
}

/** What the app needed in one hour or day, on average. All null while the app did nothing. */
data class UsageColumn(val start: Long, val cpuPercent: Double?, val memory: Double?, val disk: Double?)

fun usageColumns(samples: List<UsageEntity>, starts: List<Long>): List<UsageColumn> = starts.mapIndexed { i, start ->
    val end = starts.getOrNull(i + 1) ?: Long.MAX_VALUE
    val here = samples.filter { it.time in start..<end }
    fun average(values: List<Double>) = if (values.isEmpty()) null else values.average()
    UsageColumn(
        start,
        average(here.map { it.cpuPercent }),
        average(here.map { it.memoryBytes.toDouble() }),
        average(here.mapNotNull { it.diskBytes?.toDouble() }),
    )
}
