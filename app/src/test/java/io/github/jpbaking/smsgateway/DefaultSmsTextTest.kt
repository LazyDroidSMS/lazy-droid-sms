package io.github.jpbaking.smsgateway

import io.github.jpbaking.smsgateway.defaultsms.OneTimeCode
import io.github.jpbaking.smsgateway.defaultsms.SmsLink
import io.github.jpbaking.smsgateway.defaultsms.canTakeDraft
import io.github.jpbaking.smsgateway.defaultsms.ui.isSafeAttachmentMime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultSmsTextTest {
    @Test
    fun findsCodes() {
        assertEquals("482913", OneTimeCode.find("Your verification code is 482913"))
        assertEquals("771204", OneTimeCode.find("Your Example code is 771204\n\n@example.com #771204"))
        assertEquals("123456", OneTimeCode.find("G-123456 is your Google verification code."))
        assertEquals("482913", OneTimeCode.find("Use 482-913 as your one-time password"))
        assertEquals("9931", OneTimeCode.find("PIN: 9931. Valid until 2026. Call 18005551234 for help."))
        assertEquals("556677", OneTimeCode.find("Never share your OTP. 556677 is for your payment of PHP 12500.00"))
    }

    @Test
    fun findsNoCodeInOrdinaryTexts() {
        assertNull(OneTimeCode.find("Lunch at 1230?"))
        assertNull(OneTimeCode.find("Your balance is 12500.00"))
        assertNull(OneTimeCode.find("What's the code for the door?"))
        assertNull(OneTimeCode.find("Your code expires on 12/31/2026"))
    }

    @Test
    fun opensOnlyAttachmentsThatCannotRunAnything() {
        listOf(
            "image/jpeg", "image/png", "video/mp4", "audio/amr", "text/plain", "application/pdf",
            "text/x-vcard", "text/vcard", "text/x-vcalendar", "text/calendar", "TEXT/X-vCard", "text/plain; charset=utf-8",
        ).forEach { assertTrue(it, isSafeAttachmentMime(it)) }
        listOf(
            "application/vnd.android.package-archive", "APPLICATION/VND.ANDROID.PACKAGE-ARCHIVE", "text/html", "application/xhtml+xml",
            "application/javascript", "text/javascript", "text/xml", "application/zip", "application/octet-stream",
            "text/html; x=image/png", "text/plainx", "image/", "image", "*/*", "",
        ).forEach { assertFalse(it, isSafeAttachmentMime(it)) }
    }

    @Test
    fun neverLosesADraftToAnotherApp() {
        assertTrue(canTakeDraft(null, "Hello"))
        assertTrue(canTakeDraft("Hello", "Hello"))
        assertTrue(canTakeDraft("See you at 8", "")) // nothing to save, so nothing is lost
        assertFalse(canTakeDraft("See you at 8", "Hello"))
    }

    @Test
    fun readsSmsLinks() {
        assertEquals(SmsLink(listOf("+15551234567"), null), SmsLink.parse("smsto:+15551234567"))
        assertEquals(SmsLink(listOf("+15551234567"), "Hi & bye 1+1"), SmsLink.parse("sms:%2B15551234567?body=Hi%20%26%20bye%201+1"))
        assertEquals(SmsLink(listOf("111", "222"), "x"), SmsLink.parse("SMS:111,222?a=b&body=x"))
        assertEquals(SmsLink(emptyList(), "x"), SmsLink.parse("sms:?body=x"))
        assertNull(SmsLink.parse("https://example.com"))
        assertNull(SmsLink.parse("tel:111"))
    }
}
