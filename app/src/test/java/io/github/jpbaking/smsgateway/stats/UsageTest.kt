package io.github.jpbaking.smsgateway.stats

import io.github.jpbaking.smsgateway.data.UsageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsageTest {
    private fun reading(at: Long, vararg cpu: Pair<Int, Long>) = UsageReading(at, mapOf(*cpu), 100, 20)

    @Test
    fun theProcessorsShareIsOfAllCoresAndOfTheTimeInBetween() {
        val before = reading(1_000, 1 to 500, 2 to 4_000)
        assertEquals(10.0, reading(2_000, 1 to 700, 2 to 4_200).cpuPercentSince(before, cores = 4), 0.001)
        // cloudflared was started again: the old process is gone, and the new one counts in full.
        assertEquals(5.0, reading(2_000, 1 to 600, 9 to 100).cpuPercentSince(before, cores = 4), 0.001)
        assertEquals(0.0, reading(1_000, 1 to 900).cpuPercentSince(before, cores = 4), 0.001)
        assertEquals(100.0, reading(1_010, 1 to 900).cpuPercentSince(before, cores = 1), 0.001)
        assertEquals(120, before.memory)
    }

    @Test
    fun readsTheTimeOfAProcessWithSpacesInItsName() {
        assertEquals(46, UsageMeter.cpuTicks("42 (lib (x) y) S 1 42 42 0 -1 4194304 10 0 0 0 12 34 0 0 20 0 9 0 100"))
    }

    @Test
    fun averagesByColumnAndLeavesGapsEmpty() {
        val columns = usageColumns(
            listOf(UsageEntity(100, 1.0, 10, 1_000), UsageEntity(199, 3.0, 30, null), UsageEntity(300, 5.0, 50, null)),
            listOf(100, 200, 300),
        )
        assertEquals(UsageColumn(100, 2.0, 20.0, 1_000.0), columns[0])
        assertNull(columns[1].cpuPercent)
        assertEquals(UsageColumn(300, 5.0, 50.0, null), columns[2])
    }
}
