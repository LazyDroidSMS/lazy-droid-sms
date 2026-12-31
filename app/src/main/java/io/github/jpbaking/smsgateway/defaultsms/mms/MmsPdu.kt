package io.github.jpbaking.smsgateway.defaultsms.mms

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset

/**
 * Reads the binary MMS messages a phone receives (OMA MMS Encapsulation, on top of WAP-230 WSP), and
 * writes the short answer that tells the network it arrived. Android has this too, but not for apps.
 *
 * The bytes come from the network, so nothing in them is trusted: every length is checked, and
 * anything malformed makes [parse] return null.
 */
object MmsPdu {
    /** Values of the phone store's `m_type` column. */
    const val TYPE_NOTIFICATION = 0x82
    const val TYPE_RETRIEVED = 0x84

    /** Values of the phone store's address `type` column. */
    const val FROM = 0x89
    const val TO = 0x97
    const val CC = 0x82

    /** Far more than a real message needs. Without a limit, a crafted one overflows the stack. */
    private const val MAX_MULTIPART_DEPTH = 8

    /** For the whole message, nested parts included. */
    private const val MAX_PARTS = 128

    sealed interface Message

    /** "There's an MMS for you at [contentLocation]." */
    data class Notification(
        val transactionId: String,
        val contentLocation: String,
        val from: String?,
        val subject: String?,
    ) : Message

    class Retrieved(
        val messageId: String?,
        val from: String?,
        val to: List<String>,
        val cc: List<String>,
        val subject: String?,
        /** Milliseconds, or null if missing. */
        val date: Long?,
        val parts: List<Part>,
    ) : Message

    class Part(
        val contentType: String,
        val charset: Int?,
        val name: String?,
        val contentId: String?,
        val data: ByteArray,
    ) {
        fun text(): String = decode(data, charset)
    }

    fun parse(bytes: ByteArray): Message? = try {
        Reader(bytes, 0, bytes.size).message()
    } catch (e: MalformedPdu) {
        null
    }

    /** M-NotifyResp.ind with status "retrieved". Without it, the network keeps announcing the message. */
    fun retrievedResponse(transactionId: String): ByteArray = ByteArrayOutputStream().apply {
        write(byteArrayOf(0x8C.toByte(), 0x83.toByte())) // message type
        write(0x98)
        write(transactionId.toByteArray(Charsets.ISO_8859_1))
        write(0)
        write(byteArrayOf(0x8D.toByte(), 0x92.toByte())) // version 1.2
        write(byteArrayOf(0x95.toByte(), 0x81.toByte())) // status: retrieved
    }.toByteArray()

    /**
     * Who a received MMS is a conversation with: the sender, and for a group everyone else except
     * this phone. Many SIMs don't know their own number. With a single recipient that doesn't matter,
     * because it can only be this phone.
     */
    fun participants(from: String, recipients: List<String>, ownNumbers: Set<String>): Set<String> {
        if (recipients.size <= 1) return setOf(from)
        val others = recipients.filter { r -> ownNumbers.none { sameNumber(it, r) } }
        return (listOf(from) + others).distinctBy(::comparable).toSet()
    }

    private fun comparable(number: String) = number.filter(Char::isDigit).takeLast(9).ifEmpty { number }
    private fun sameNumber(a: String, b: String) = comparable(a) == comparable(b)

    private class MalformedPdu(message: String) : Exception(message)

    private class ContentType(val mime: String, val charset: Int?, val name: String?)

    private class Reader(private val b: ByteArray, private var p: Int, private val end: Int) {

        fun message(): Message? {
            var type = -1
            var transactionId: String? = null
            var location: String? = null
            var messageId: String? = null
            var from: String? = null
            var subject: String? = null
            var date: Long? = null
            val to = ArrayList<String>()
            val cc = ArrayList<String>()
            var parts: List<Part> = emptyList()

            while (p < end) {
                val field = peek()
                if (field < 0x80) { // a header with a spelled-out name
                    text(); skipValue()
                    continue
                }
                p++
                when (field) {
                    0x8C -> type = octet()
                    0x98 -> transactionId = text()
                    0x83 -> location = text()
                    0x8B -> messageId = text()
                    0x85 -> date = longInteger() * 1000
                    0x96 -> subject = encodedString().takeIf { it.isNotBlank() }
                    0x97 -> to += address(encodedString())
                    0x82 -> cc += address(encodedString())
                    0x89 -> from = from()
                    0x84 -> { // always the last header; the body follows
                        val contentType = contentType()
                        parts = if ("multipart" in contentType.mime) {
                            multipart()
                        } else {
                            listOf(Part(contentType.mime, contentType.charset, contentType.name, null, rest()))
                        }
                        p = end
                    }
                    else -> skipValue()
                }
            }
            return when (type) {
                TYPE_NOTIFICATION -> Notification(
                    transactionId ?: malformed("no transaction id"),
                    location ?: malformed("no location"),
                    from, subject,
                )
                TYPE_RETRIEVED -> Retrieved(messageId, from, to, cc, subject, date, parts)
                else -> null // delivery and read reports, which this app never asks for
            }
        }

        /** Adds to [parts], which nested multiparts share so that [MAX_PARTS] covers all of them. */
        private fun multipart(depth: Int = 1, parts: MutableList<Part> = ArrayList()): List<Part> {
            if (depth > MAX_MULTIPART_DEPTH) malformed("multiparts nested more than $MAX_MULTIPART_DEPTH deep")
            val count = uintvar()
            repeat(count) {
                if (p >= end) return parts
                val headerLength = uintvar()
                val dataLength = uintvar()
                val headers = slice(headerLength)
                val data = slice(dataLength)
                val type = headers.contentType()
                var name = type.name
                var contentId: String? = null
                while (headers.p < headers.end) {
                    val field = headers.peek()
                    if (field < 0x80) { headers.text(); headers.skipValue(); continue }
                    headers.p++
                    when (field) {
                        0x8E -> name = name ?: headers.text()
                        0xC0 -> contentId = headers.text()
                        else -> headers.skipValue()
                    }
                }
                if ("multipart" in type.mime) {
                    data.multipart(depth + 1, parts)
                } else {
                    if (parts.size >= MAX_PARTS) malformed("more than $MAX_PARTS parts")
                    parts += Part(type.mime, type.charset, name, contentId, data.rest())
                }
            }
            return parts
        }

        private fun contentType(): ContentType {
            val first = peek()
            if (first > 31) return ContentType(mediaType(), null, null)
            val r = slice(valueLength())
            val mime = r.mediaType()
            var charset: Int? = null
            var name: String? = null
            while (r.p < r.end) {
                val key = r.peek()
                if (key < 0x80) { r.text(); r.skipValue(); continue }
                r.p++
                when (key) {
                    0x81 -> charset = r.integer()
                    0x85, 0x86, 0x97, 0x98 -> name = r.text()
                    else -> r.skipValue()
                }
            }
            return ContentType(mime, charset, name)
        }

        private fun mediaType(): String {
            val first = peek()
            if (first in 0x20..0x7F) return text().lowercase().substringBefore(';').trim()
            return when (integer()) {
                0x02 -> "text/html"
                0x03 -> "text/plain"
                0x06 -> "text/x-vcalendar"
                0x07 -> "text/x-vcard"
                0x0C, 0x0F, 0x23, 0x26, 0x33 -> "application/vnd.wap.multipart"
                0x1D -> "image/gif"
                0x1E -> "image/jpeg"
                0x1F -> "image/tiff"
                0x20 -> "image/png"
                0x21 -> "image/vnd.wap.wbmp"
                else -> "application/octet-stream"
            }
        }

        private fun from(): String? {
            val r = slice(valueLength())
            return if (r.octet() == 0x80) address(r.encodedString()) else null // 0x81: sender hidden
        }

        /** `+15551234567/TYPE=PLMN` is how MMS writes a phone number. */
        private fun address(s: String) = s.substringBefore("/TYPE=")

        private fun encodedString(): String {
            if (peek() > 31) return String(textBytes(), Charsets.UTF_8)
            val r = slice(valueLength())
            val charset = r.integer()
            // UTF-16 text is full of zero bytes, so it can't be read up to the first one.
            if (charset == 1000 || charset == 1015) return decode(r.rest(), charset).trimEnd('\u0000')
            return decode(r.textBytes(), charset)
        }

        private fun integer(): Int =
            if (peek() >= 0x80) octet() and 0x7F
            else longInteger().let { if (it in 0..Int.MAX_VALUE) it.toInt() else malformed("integer") }

        private fun longInteger(): Long {
            val length = octet()
            if (length !in 1..8) malformed("long integer of $length bytes")
            var v = 0L
            repeat(length) { v = (v shl 8) or octet().toLong() }
            return v
        }

        private fun uintvar(): Int {
            var v = 0L
            repeat(5) {
                val o = octet()
                v = (v shl 7) or (o and 0x7F).toLong()
                if (o and 0x80 == 0) {
                    if (v > Int.MAX_VALUE) malformed("length")
                    return v.toInt()
                }
            }
            malformed("length")
        }

        private fun valueLength(): Int {
            val o = octet()
            return if (o < 31) o else if (o == 31) uintvar() else malformed("value length")
        }

        private fun text(): String = String(textBytes(), Charsets.UTF_8)

        /** Up to the next zero byte, without the quote that may come before it. */
        private fun textBytes(): ByteArray {
            var start = p
            while (p < end && b[p] != 0.toByte()) p++
            val stop = p
            if (p < end) p++ // the zero
            if (start < stop && (b[start].toInt() == 0x7F || b[start].toInt() == '"'.code)) start++
            return b.copyOfRange(start, stop)
        }

        private fun skipValue() {
            when (peek()) {
                in 0..31 -> slice(valueLength())
                in 32..127 -> textBytes()
                else -> p++
            }
        }

        private fun slice(length: Int): Reader {
            if (length > end - p) malformed("$length bytes, ${end - p} left")
            return Reader(b, p, p + length).also { p += length }
        }

        private fun rest(): ByteArray = b.copyOfRange(p, end)
        private fun peek(): Int = if (p < end) b[p].toInt() and 0xFF else malformed("ended early")
        private fun octet(): Int = peek().also { p++ }
        private fun malformed(what: String): Nothing = throw MalformedPdu(what)
    }

    /** [charset] is an IANA number. */
    private fun decode(data: ByteArray, charset: Int?): String = when (charset) {
        3, 4 -> String(data, Charsets.ISO_8859_1)
        1000, 1015 -> String(data, Charsets.UTF_16)
        17 -> String(data, runCatching { Charset.forName("Shift_JIS") }.getOrDefault(Charsets.UTF_8))
        else -> String(data, Charsets.UTF_8)
    }
}
