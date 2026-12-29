package io.github.jpbaking.smsgateway.stats

import io.github.jpbaking.smsgateway.data.Direction
import io.github.jpbaking.smsgateway.data.MessageFacts
import io.github.jpbaking.smsgateway.data.MessageStatus

/** The texts of one hour or day. [parts] is what the carrier charges for: a long text is several SMS. */
data class TextColumn(val start: Long, val received: Int = 0, val sent: Int = 0, val failed: Int = 0, val parts: Int = 0)

/** Something and how often it happened. A null [name] means that nobody knows. */
data class Tally(val name: String?, val count: Int)

data class SimTexts(val slot: Int, val received: Int, val sent: Int)

/** What the gateway did with texts in some time. Counted from the messages it keeps, so it stores nothing extra. */
data class TextStats(
    val columns: List<TextColumn>,
    val received: Int,
    /** Went out, with or without a delivery report. */
    val sent: Int,
    val delivered: Int,
    val failed: Int,
    /** Queued, or handed to the phone's radio and not confirmed yet. */
    val onTheWay: Int,
    val parts: Int,
    val byKey: List<Tally>,
    val bySim: List<SimTexts>,
    val failures: List<Tally>,
) {
    /** Everything that somebody wanted to send. */
    val outgoing: Int get() = sent + failed + onTheWay

    companion object {
        /** [starts] says when each column begins, oldest first. Older messages aren't counted. */
        fun of(messages: List<MessageFacts>, starts: List<Long>): TextStats {
            val counted = messages.filter { it.createdAt >= starts.first() }
            val perColumn = counted.groupBy { message ->
                // A clock that was set back can leave a message in the future. It belongs to now.
                starts.binarySearch(message.createdAt).let { if (it >= 0) it else -it - 2 }
            }
            val out = counted.filter { it.direction == Direction.OUT }
            return TextStats(
                columns = starts.mapIndexed { i, start ->
                    val here = perColumn[i].orEmpty()
                    TextColumn(
                        start,
                        received = here.count { it.direction == Direction.IN },
                        sent = here.count { it.wentOut },
                        failed = here.count { it.status == MessageStatus.FAILED },
                        parts = here.sumOf { if (it.wentOut) it.partCount else 0 },
                    )
                },
                received = counted.count { it.direction == Direction.IN },
                sent = out.count { it.wentOut },
                delivered = out.count { it.status == MessageStatus.DELIVERED },
                failed = out.count { it.status == MessageStatus.FAILED },
                onTheWay = out.count { it.status == MessageStatus.QUEUED || it.status == MessageStatus.SENDING },
                parts = out.sumOf { if (it.wentOut) it.partCount else 0 },
                byKey = tally(out) { it.apiKeyName },
                bySim = counted.groupBy { it.simSlot }.toSortedMap().map { (slot, here) ->
                    SimTexts(slot, here.count { it.direction == Direction.IN }, here.count { it.wentOut })
                },
                failures = tally(out.filter { it.status == MessageStatus.FAILED }) { it.error?.let(::reason) },
            )
        }

        private val MessageFacts.wentOut
            get() = direction == Direction.OUT && (status == MessageStatus.SENT || status == MessageStatus.DELIVERED)

        /** Most frequent first. */
        private fun tally(messages: List<MessageFacts>, name: (MessageFacts) -> String?): List<Tally> =
            messages.groupingBy(name).eachCount().map { Tally(it.key, it.value) }.sortedByDescending { it.count }

        /** "Send failed (no service)" is only "No service" in a list of failures. */
        internal fun reason(error: String): String =
            (Regex("""Send failed \((.+)\)""").matchEntire(error)?.groupValues?.get(1) ?: error).replaceFirstChar(Char::uppercase)
    }
}
