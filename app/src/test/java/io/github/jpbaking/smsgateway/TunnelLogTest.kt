package io.github.jpbaking.smsgateway

import io.github.jpbaking.smsgateway.tunnel.LogEvent
import io.github.jpbaking.smsgateway.tunnel.Route
import io.github.jpbaking.smsgateway.tunnel.TunnelLog
import io.github.jpbaking.smsgateway.tunnel.hostnameOf
import io.github.jpbaking.smsgateway.tunnel.restartDelayMillis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TunnelLogTest {
    @Test
    fun registeredConnection() {
        val line = "2026-11-10T03:00:00Z INF Registered tunnel connection connIndex=2 " +
            "connection=0a1b event=0 ip=198.41.200.13 location=sin01 protocol=quic"
        assertEquals(LogEvent.Registered(2), TunnelLog.parse(line))
    }

    @Test
    fun droppedConnections() {
        assertEquals(
            LogEvent.Dropped(1),
            TunnelLog.parse("2026-11-10T03:00:00Z ERR Connection terminated error=\"timeout\" connIndex=1"),
        )
        assertEquals(
            LogEvent.Dropped(0),
            TunnelLog.parse("2026-11-10T03:00:00Z INF Unregistered tunnel connection connIndex=0 event=0 ip=1.2.3.4"),
        )
        assertEquals(
            LogEvent.Dropped(3),
            TunnelLog.parse("2026-11-10T03:00:00Z INF Retrying connection in up to 4s connIndex=3 event=0"),
        )
    }

    @Test
    fun quickTunnelUrlInsideTheBox() {
        val line = "2026-11-10T03:00:00Z INF |  https://blue-river-test-1234.trycloudflare.com                    |"
        assertEquals(LogEvent.QuickTunnelUrl("https://blue-river-test-1234.trycloudflare.com"), TunnelLog.parse(line))
    }

    @Test
    fun apiHostIsNotTheQuickTunnelUrl() {
        assertNull(TunnelLog.parse("2026-11-10T03:00:00Z INF Requesting new quick Tunnel on https://api.trycloudflare.com..."))
    }

    private val configured = """2026-11-10T03:00:00Z INF Updated to new configuration config="{\"ingress\":[""" +
        """{\"hostname\":\"sms.example.com\",\"originRequest\":{},\"service\":\"http://localhost:8080\"},""" +
        """{\"hostname\":\"phone-admin.example.com\",\"path\":\"^/x\\\\.y\",\"service\":\"http://localhost:8088\"},""" +
        """{\"service\":\"http_status:404\"}],\"warp-routing\":{\"enabled\":false}}" version=3"""

    @Test
    fun hostnamesComeFromCloudflare() {
        assertEquals(
            LogEvent.Routes(
                listOf(
                    Route("sms.example.com", "", "http://localhost:8080"),
                    Route("phone-admin.example.com", "^/x\\.y", "http://localhost:8088"),
                ),
            ),
            TunnelLog.parse(configured),
        )
        assertNull(TunnelLog.parse("2026-11-10T03:00:00Z INF Updated to new configuration config=\"{broken\" version=3"))
    }

    @Test
    fun aHostnameBelongsToThePortItLeadsTo() {
        assertEquals(8080, Route("a", "", "http://localhost:8080").port)
        assertEquals(8443, Route("a", "", "https://127.0.0.1:8443").port)
        assertEquals(80, Route("a", "", "http://localhost").port)
        listOf("http://192.168.1.50:8080", "http_status:404", "ssh://localhost:22", "tcp://localhost:8080", "", "http://a b")
            .forEach { assertNull(it, Route("a", "", it).port) }

        val routes = listOf(
            Route("*.example.com", "", "http://localhost:8080"),
            Route("part.example.com", "/api", "http://localhost:8080"),
            Route("sms.example.com", "", "http://localhost:8080"),
            Route("only-part.example.com", "/x", "http://localhost:8088"),
        )
        assertEquals("sms.example.com", routes.hostnameOf(8080, null))
        assertEquals("only-part.example.com", routes.hostnameOf(8088, 8444))
        assertNull(routes.hostnameOf(9000, null))
    }

    @Test
    fun errorsAreReported() {
        assertEquals(
            LogEvent.Error("Provided Tunnel token is not valid."),
            TunnelLog.parse("2026-11-10T03:00:00Z ERR Provided Tunnel token is not valid."),
        )
        assertNull(TunnelLog.parse("2026-11-10T03:00:00Z INF Starting tunnel tunnelID=abc"))
    }

    @Test
    fun restartBackoffDoublesUpToAMinute() {
        assertEquals(listOf(2L, 2L, 4L, 8L, 16L, 32L, 60L, 60L), (0..7).map { restartDelayMillis(it) / 1000 })
    }
}

class EdgeAddressesTest {
    private fun ip(s: String) = java.net.InetAddress.getByName(s)

    @Test
    fun alternatesRegionsAndPutsIpv4First() {
        val r1 = listOf(ip("2606:4700:a0::1"), ip("198.41.192.7"), ip("198.41.192.27"))
        val r2 = listOf(ip("198.41.200.13"))
        assertEquals(
            listOf("198.41.192.7:7844", "198.41.200.13:7844", "198.41.192.27:7844", "[2606:4700:a0:0:0:0:0:1]:7844"),
            io.github.jpbaking.smsgateway.tunnel.EdgeAddresses.interleave(r1, r2),
        )
    }
}
