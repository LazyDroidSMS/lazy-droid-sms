package io.github.jpbaking.smsgateway.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HostnameTest {
    @Test fun `a hostname, also from a whole address`() {
        assertEquals("phone-admin.example.com", bareHostname("phone-admin.example.com"))
        assertEquals("phone-admin.example.com", bareHostname(" https://Phone-Admin.example.com/ "))
        assertEquals("", bareHostname(""))
    }

    @Test fun `what can't be one`() {
        listOf("phone", "http://localhost:8088", "a b.example.com", "-a.example.com", "a..example.com", "user@example.com", "example.com:8088")
            .forEach { assertNull(it, bareHostname(it)) }
    }
}
