package io.github.jpbaking.smsgateway.data

import androidx.room.withTransaction
import io.github.jpbaking.smsgateway.server.EventStream
import kotlin.math.abs

enum class Erased { DONE, NOT_FOUND, STILL_SENDING }

/**
 * Deletes texts from the gateway for good: the message, and the events with its text that wait for clients of the event stream.
 * What has already left the phone can't be taken back, and neither can a webhook delivery that waits for another try.
 *
 * A text that is still being sent stays, because its status couldn't be reported to whoever sent it.
 */
class MessageEraser(private val db: AppDatabase, private val events: EventStream) {

    suspend fun delete(id: String): Erased = when {
        deleteAll(listOf(id)) == 1 -> Erased.DONE
        db.messages().get(id) == null -> Erased.NOT_FOUND
        else -> Erased.STILL_SENDING
    }

    /** All texts from and to [number], however it's written. Says how many. */
    suspend fun deleteConversation(number: String): Int {
        val numbers = db.messages().numbers().filter { sameNumber(it, number) }
        return deleteAll(numbers.flatMap { db.messages().idsOf(it) })
    }

    /**
     * The gateway's copy of a text in the phone's own messages. The two don't know about each other, so this looks for the same
     * text, from or to the same number, at about the same time.
     */
    suspend fun deleteCopyOf(number: String, body: String, incoming: Boolean, time: Long): Erased {
        val copy = db.messages().withBody(body, if (incoming) Direction.IN else Direction.OUT)
            .filter { sameNumber(it.phoneNumber, number) }
            .associateWith { abs((if (incoming) it.updatedAt else it.createdAt) - time) }
            .filterValues { it <= ABOUT_MS }
            .minByOrNull { it.value }?.key ?: return Erased.NOT_FOUND
        return delete(copy.id)
    }

    private suspend fun deleteAll(ids: List<String>): Int {
        val deleted = db.withTransaction { ids.filter { db.messages().delete(it) > 0 } }
        if (deleted.isNotEmpty()) events.forget(deleted)
        return deleted.size
    }

    companion object {
        /** Receiving and saving on the phone are a moment apart, and sending can have to wait for its turn. */
        private const val ABOUT_MS = 10 * 60_000L

        /** `+63 917 123 4567` and `0917 123 4567` are the same. Senders with a name have to match as a whole. */
        fun sameNumber(a: String, b: String): Boolean =
            if (a.any(Char::isLetter) || b.any(Char::isLetter)) a.trim().equals(b.trim(), ignoreCase = true) else comparable(a) == comparable(b)

        private fun comparable(number: String) = number.filter(Char::isDigit).takeLast(9)
    }
}
