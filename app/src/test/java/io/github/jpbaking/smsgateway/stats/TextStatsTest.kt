package io.github.jpbaking.smsgateway.stats

import io.github.jpbaking.smsgateway.data.Direction
import io.github.jpbaking.smsgateway.data.MessageFacts
import io.github.jpbaking.smsgateway.data.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class TextStatsTest {
    private fun sent(at: Long, status: MessageStatus, parts: Int = 1, key: String? = "billing", sim: Int = 0, error: String? = null) =
        MessageFacts(Direction.OUT, status, sim, parts, key, error, at)

    private fun received(at: Long, sim: Int = 0) =
        MessageFacts(Direction.IN, MessageStatus.RECEIVED, sim, 1, null, null, at)

    private val stats = TextStats.of(
        listOf(
            received(99), // before the first column
            received(100), received(250, sim = 1), received(999),
            sent(150, MessageStatus.DELIVERED, parts = 3),
            sent(199, MessageStatus.SENT, key = "alerts"),
            sent(200, MessageStatus.FAILED, parts = 5, error = "Send failed (no service)"),
            sent(300, MessageStatus.FAILED, error = "Send failed (no service)", sim = 1),
            sent(310, MessageStatus.FAILED, key = null, error = "SIM not found"),
            sent(320, MessageStatus.SENDING),
            sent(330, MessageStatus.QUEUED, sim = -1),
        ),
        starts = listOf(100, 200, 300),
    )

    @Test
    fun everyTextIsInOneColumn() {
        assertEquals(
            listOf(
                TextColumn(100, received = 1, sent = 2, failed = 0, parts = 4),
                TextColumn(200, received = 1, sent = 0, failed = 1, parts = 0),
                // The one from the future, after a clock was set back, counts as now.
                TextColumn(300, received = 1, sent = 0, failed = 2, parts = 0),
            ),
            stats.columns,
        )
    }

    @Test
    fun theOutcomesAddUpToEverythingThatShouldGoOut() {
        assertEquals(listOf(3, 2, 1, 3, 2, 4), listOf(stats.received, stats.sent, stats.delivered, stats.failed, stats.onTheWay, stats.parts))
        assertEquals(7, stats.outgoing)
        assertEquals(7, stats.byKey.sumOf { it.count })
    }

    @Test
    fun listsAreSortedAndNamed() {
        assertEquals(listOf(Tally("billing", 5), Tally("alerts", 1), Tally(null, 1)), stats.byKey)
        assertEquals(listOf(Tally("No service", 2), Tally("SIM not found", 1)), stats.failures)
        assertEquals(listOf(SimTexts(-1, 0, 0), SimTexts(0, 2, 2), SimTexts(1, 1, 0)), stats.bySim)
    }

    @Test
    fun nothingIsNothing() {
        val empty = TextStats.of(emptyList(), listOf(0, 10))
        assertEquals(listOf(TextColumn(0), TextColumn(10)), empty.columns)
        assertEquals(0, empty.outgoing)
    }
}
