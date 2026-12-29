package io.github.jpbaking.smsgateway

import io.github.jpbaking.smsgateway.data.Ports
import io.github.jpbaking.smsgateway.service.AdminState
import io.github.jpbaking.smsgateway.service.ServerState
import io.github.jpbaking.smsgateway.service.notificationText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortsTest {
    @Test fun `each port that is in use has to be another one`() {
        assertNull(Ports(8080).problem())
        assertNull(Ports(8080, 8443, 8088, 8444).problem())
        assertEquals("The HTTP port and the HTTPS port can't both be 8080.", Ports(8080, https = 8080).problem())
        assertEquals("The HTTPS port and the port of the admin page can't both be 8443.", Ports(8080, 8443, 8443).problem())
        assertTrue(Ports(8080, 8443, 8088, 8088).problem()!!.contains("the HTTPS port of the admin page"))
    }

    @Test fun `ports that Android doesn't give to apps`() {
        listOf(0, 80, 1023, 65536).forEach { assertTrue(Ports(8080, admin = it).problem()!!.contains("between 1024 and 65535")) }
    }

    @Test fun `the notification says what is open`() {
        val address = "192.0.2.4"
        assertEquals("SMS gateway running" to "http://192.0.2.4:8080", notificationText(ServerState.Running(8080), AdminState.Off, address))
        assertEquals("SMS gateway stopped" to "The admin page is open", notificationText(ServerState.Stopped, AdminState.Running(8088), address))
        assertEquals("SMS gateway couldn't start", notificationText(ServerState.Error("x"), AdminState.Running(8088), address).first)
        // Shown for a moment, before anything runs.
        assertEquals("SMS gateway" to "Starting", notificationText(ServerState.Stopped, AdminState.Off, address))
    }
}
