package io.github.jpbaking.smsgateway

import io.github.jpbaking.smsgateway.defaultsms.mms.MmsPdu
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class MmsPduTest {
    private class Pdu {
        val out = ByteArrayOutputStream()
        fun b(vararg v: Int) = apply { v.forEach(out::write) }
        fun raw(bytes: ByteArray) = apply { out.write(bytes) }
        fun t(s: String) = apply { out.write(s.toByteArray()); out.write(0) }
        fun bytes(): ByteArray = out.toByteArray()
    }

    private fun from(address: String): ByteArray {
        val value = Pdu().b(0x80).t(address).bytes()
        return Pdu().b(0x89, value.size).raw(value).bytes()
    }

    private fun part(headers: ByteArray, data: ByteArray): ByteArray {
        // Lengths above 127 take more than one byte (uintvar).
        val length = if (data.size < 128) intArrayOf(data.size) else intArrayOf(0x80 or (data.size shr 7), data.size and 0x7F)
        return Pdu().b(headers.size).b(*length).raw(headers).raw(data).bytes()
    }

    private val picture = ByteArray(300) { it.toByte() }

    private fun retrieved(): ByteArray {
        val textHeaders = Pdu().b(0x03, 0x83, 0x81, 0xEA).b(0x8E).t("text0.txt").bytes() // text/plain; charset=utf-8
        val pictureHeaders = Pdu().b(0x9E).b(0xC0).t("\"<img>").b(0x8E).t("photo.jpg").bytes()
        return Pdu()
            .b(0x8C, 0x84).b(0x98).t("T1").b(0x8D, 0x92).b(0x8B).t("msg-1")
            .b(0x85, 4, 0x69, 0x00, 0x00, 0x00)
            .raw(from("+15551230000/TYPE=PLMN"))
            .b(0x97).t("+15551230001/TYPE=PLMN").b(0x97).t("+15551230002/TYPE=PLMN")
            .b(0x96, 7, 0xEA).raw("Héllo".toByteArray().copyOf(6)) // subject, sized, UTF-8
            .b(0x84, 0xB3) // multipart.related, short form
            .b(2).raw(part(textHeaders, "Look, a café".toByteArray())).raw(part(pictureHeaders, picture))
            .bytes()
    }

    @Test
    fun readsAnAnnouncement() {
        val pdu = Pdu().b(0x8C, 0x82).b(0x98).t("tx42").b(0x8D, 0x92).raw(from("+15551234567/TYPE=PLMN"))
            .b(0x8A, 0x80).b(0x8E, 2, 0x10, 0x00).b(0x88, 5, 0x81, 3, 1, 2, 3)
            .b(0x83).t("http://mmsc.example/abc").bytes()
        val n = MmsPdu.parse(pdu) as MmsPdu.Notification
        assertEquals("tx42", n.transactionId)
        assertEquals("http://mmsc.example/abc", n.contentLocation)
        assertEquals("+15551234567", n.from)
        assertNull(n.subject)
    }

    @Test
    fun readsAMessageWithTextAndPicture() {
        val m = MmsPdu.parse(retrieved()) as MmsPdu.Retrieved
        assertEquals("msg-1", m.messageId)
        assertEquals("+15551230000", m.from)
        assertEquals(listOf("+15551230001", "+15551230002"), m.to)
        assertEquals("Héllo", m.subject)
        assertEquals(0x69000000L * 1000, m.date)
        assertEquals(listOf("text/plain", "image/jpeg"), m.parts.map { it.contentType })
        assertEquals("Look, a café", m.parts[0].text())
        assertEquals("photo.jpg", m.parts[1].name)
        assertArrayEquals(picture, m.parts[1].data)
    }

    @Test
    fun readsUtf16Text() {
        val part = MmsPdu.Part("text/plain", 1015, null, null, "Kumusta 👋".toByteArray(Charsets.UTF_16))
        assertEquals("Kumusta 👋", part.text())
    }

    @Test
    fun survivesDamagedMessages() {
        val good = retrieved()
        // Cut anywhere, or with any one byte changed, it may be refused but must never throw.
        for (n in good.indices) MmsPdu.parse(good.copyOf(n))
        for (i in good.indices) for (v in listOf(0x00, 0x1F, 0x7F, 0x80, 0xFF)) {
            MmsPdu.parse(good.copyOf().also { it[i] = v.toByte() })
        }
        assertNull(MmsPdu.parse(ByteArray(0)))
    }

    @Test
    fun answersThatTheMessageArrived() {
        val expected = Pdu().b(0x8C, 0x83, 0x98).t("tx42").b(0x8D, 0x92, 0x95, 0x81).bytes()
        assertArrayEquals(expected, MmsPdu.retrievedResponse("tx42"))
    }

    @Test
    fun groupLeavesOutThisPhone() {
        val own = setOf("0917 123 4567")
        assertEquals(setOf("+15550001"), MmsPdu.participants("+15550001", listOf("+639171234567"), emptySet()))
        assertEquals(
            setOf("+15550001", "+15550002"),
            MmsPdu.participants("+15550001", listOf("+639171234567", "+15550002"), own),
        )
        assertTrue(MmsPdu.participants("+15550001", listOf("+15550002", "+15550003"), emptySet()).size == 3)
    }
}
