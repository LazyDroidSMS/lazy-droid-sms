package io.github.jpbaking.smsgateway.data

import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil

/**
 * How much a key with the `send` scope may send, so that a leaked one can't run up a bill. Only for texts
 * that come in through the API: whoever holds the phone can send what they like.
 */
data class SendLimits(
    /** ISO codes such as `PH`, or null for every country. Empty allows none, which only a damaged record has. */
    val countries: Set<String>? = null,
    /** SMS parts per text. Carriers charge for each part. 0 for no limit, here and below. */
    val maxParts: Int = 0,
    val ratePerMinute: Int = 0,
    /** Within 24 hours, not since midnight. */
    val ratePerDay: Int = 0,
) {
    /** Whether something gets through that [before] would have stopped. */
    fun allowsMoreThan(before: SendLimits): Boolean {
        fun more(now: Int, then: Int) = then != 0 && (now == 0 || now > then)
        return (before.countries != null && (countries == null || !before.countries.containsAll(countries))) ||
            more(maxParts, before.maxParts) || more(ratePerMinute, before.ratePerMinute) || more(ratePerDay, before.ratePerDay)
    }

    companion object {
        val PARTS = 0..255
        val PER_MINUTE = 0..1_000
        val PER_DAY = 0..100_000

        /** Plenty for reminders and codes, and little enough that a leaked key costs little. [homes] are the countries of the SIMs. */
        fun forNewKey(homes: Set<String>) =
            SendLimits(homes.takeIf { it.isNotEmpty() }, maxParts = 6, ratePerMinute = 10, ratePerDay = 200)

        fun of(key: ApiKeyEntity) = SendLimits(
            key.countries?.split(',')?.map(String::trim)?.filter(String::isNotEmpty)?.toSet(),
            key.maxParts, key.ratePerMinute, key.ratePerDay,
        )
    }
}

/** Which country a phone number belongs to. */
object Countries {
    private val phones = PhoneNumberUtil.getInstance()

    /** Only what Android and [phones] read the same way. With anything else, one could see another number than the other. */
    private val PLAIN = Regex("""\+?[0-9 ().\-/]+""")

    fun exists(code: String): Boolean = code in phones.supportedRegions

    /**
     * The ISO code, or null if it isn't clear. [home] is the country of the SIM, for numbers without a country code.
     *
     * The code in front isn't enough: +1 is the USA, but also Caribbean countries that are popular for fraud.
     */
    fun of(number: String, home: String?): String? {
        val plain = number.trim()
        if (!PLAIN.matches(plain)) return null
        val parsed = try {
            phones.parse(plain, home)
        } catch (_: NumberParseException) {
            return null
        }
        // Without a +, a number that makes no sense at home can be one from abroad, and the network may send it there.
        // With a +, it can also just be too new to be known.
        if (!plain.startsWith('+') && !phones.isValidNumber(parsed)) return null
        return phones.getRegionCodeForNumber(parsed)?.takeIf(::exists)
    }

    /** What somebody typed, such as `ph, US`. Null for nothing, which means every country. Throws [IllegalArgumentException]. */
    fun read(text: String): Set<String>? {
        val codes = text.uppercase().split(',', ' ', ';').filter(String::isNotEmpty).toSet()
        codes.firstOrNull { !exists(it) }?.let { throw IllegalArgumentException("\"$it\" isn't a country code. Use two letters, such as PH or US") }
        return codes.takeIf { it.isNotEmpty() }
    }
}
