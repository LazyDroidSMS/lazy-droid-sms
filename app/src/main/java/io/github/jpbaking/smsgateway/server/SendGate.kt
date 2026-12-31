package io.github.jpbaking.smsgateway.server

import io.github.jpbaking.smsgateway.data.ApiKeyEntity
import io.github.jpbaking.smsgateway.data.Countries
import io.github.jpbaking.smsgateway.data.MessageDao
import io.github.jpbaking.smsgateway.data.MessageEntity
import io.github.jpbaking.smsgateway.data.SendLimits
import io.github.jpbaking.smsgateway.data.ShortCodes
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Why a text isn't sent. [limit] is the field of the key, and [waitMillis] is there if it's only for now. */
class Refusal(val limit: String, val message: String, val waitMillis: Long? = null)

/** Holds the texts of an API key to its [SendLimits]. */
class SendGate(
    private val messages: MessageDao,
    private val lastMinute: RateWindow = RateWindow(MINUTE),
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val oneAtATime = Mutex()

    /**
     * Saves [message] for sending if [key] may still send it, or says why not. The daily count comes from the saved
     * messages, so it survives a restart. Failed texts count too, because a carrier may have charged for some of their parts.
     */
    suspend fun admit(key: ApiKeyEntity, message: MessageEntity): Refusal? = oneAtATime.withLock {
        // Two requests at the same time must not both take the last place.
        val limits = SendLimits.of(key)
        tooFast("ratePerMinute", limits.ratePerMinute, "a minute", lastMinute.wait(key.id, limits.ratePerMinute))?.let { return it }
        if (limits.ratePerDay > 0) {
            val oldest = messages.sentAt(key.id, now() - DAY, limits.ratePerDay - 1)
            // At most a day, also if somebody has set the clock back.
            val wait = oldest?.let { (it + DAY - now()).coerceIn(1, DAY) } ?: 0
            tooFast("ratePerDay", limits.ratePerDay, "in 24 hours", wait)?.let { return it }
        }
        messages.insert(message)
        if (limits.ratePerMinute > 0) lastMinute.add(key.id)
        null
    }

    private fun tooFast(field: String, limit: Int, per: String, wait: Long): Refusal? =
        if (wait <= 0) null else Refusal(field, "This API key may send ${texts(limit)} $per. Try again in ${duration(wait)}.", wait)

    companion object {
        private const val MINUTE = 60_000L
        private const val DAY = 24 * 60 * MINUTE

        /** What is wrong with a text whenever it is sent. [parts] is only asked if it matters. */
        fun problem(limits: SendLimits, to: String, home: String?, parts: () -> Int): Refusal? {
            // Short codes belong to no country, and have a permission of their own.
            if (limits.countries != null && !ShortCodes.isShortCode(to)) {
                val country = Countries.of(to, home)
                if (country == null || country !in limits.countries) {
                    val allowed = limits.countries.sorted().joinToString().ifEmpty { "no country" }
                    val why = if (country != null) "This number belongs to $country." else "It isn't clear which country this number belongs to. Write it with + and the country code."
                    return Refusal("countries", "This API key may only send to $allowed. $why")
                }
            }
            if (limits.maxParts > 0) {
                val needed = parts()
                if (needed > limits.maxParts) return Refusal("maxParts", "This text needs $needed SMS parts. This API key may send up to ${limits.maxParts} per text.")
            }
            return null
        }

        private fun texts(count: Int) = if (count == 1) "1 text" else "$count texts"

        /** Rounded up, so that nobody comes back too early. */
        fun seconds(millis: Long): Long = (millis + 999) / 1_000

        private fun duration(millis: Long): String = when (val s = seconds(millis)) {
            1L -> "1 second"
            in 2..119 -> "$s seconds"
            in 120..7_199 -> "${(s + 59) / 60} minutes"
            else -> "${(s + 3_599) / 3_600} hours"
        }
    }
}
