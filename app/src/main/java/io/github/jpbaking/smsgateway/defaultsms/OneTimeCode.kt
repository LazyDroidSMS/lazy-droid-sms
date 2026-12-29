package io.github.jpbaking.smsgateway.defaultsms

/** Finds the one-time code in a text, for the "Copy code" button. */
object OneTimeCode {
    private val webOtp = Regex("""^@\S+\s+#(\w{4,10})\b""", RegexOption.MULTILINE)
    private val keyword = Regex(
        """\b(code|codes|otp|pin|passcode|one[- ]time|verification|verify|2fa|código|codigo|kode|código de|tan)\b""",
        RegexOption.IGNORE_CASE,
    )
    // 4 to 8 digits, also written "123-456" or "G-123456". Not part of a longer number, an amount or a date.
    private val digits = Regex("""(?<![\d.,/+*$€£₱#-])(?:[A-Z]-)?(\d{3}[- ]\d{3}|\d{4,8})(?![\d/]|[.,-]\d)""")

    fun find(text: String): String? {
        webOtp.find(text)?.let { return it.groupValues[1] }
        val hint = keyword.find(text) ?: return null
        // With several numbers, the code is most likely the one closest to the word that announces it.
        return digits.findAll(text)
            .minByOrNull { minOf(kotlin.math.abs(it.range.first - hint.range.last), kotlin.math.abs(hint.range.first - it.range.last)) }
            ?.groupValues?.get(1)?.filter(Char::isDigit)
    }
}
