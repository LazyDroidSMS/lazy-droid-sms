package io.github.jpbaking.smsgateway.admin

import io.github.jpbaking.smsgateway.data.Ports
import io.github.jpbaking.smsgateway.data.StoredHeader
import io.github.jpbaking.smsgateway.data.WebhookEntity
import io.github.jpbaking.smsgateway.net.ListenMode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminApiTest {
    private val host = FakeAdminHost()
    private val api = AdminApi(host)
    private var connection = ConnectionJson()

    private var caller = AdminCaller("a1", "laptop")

    private fun ask(method: String, path: String, body: String = "", vararg query: Pair<String, String>) = runBlocking {
        api.handle(AdminRequest(method, path.split('/'), caller, body, connection, query.toMap()))
    }

    private fun refused(status: Int, method: String, path: String, body: String = ""): String {
        val answer = ask(method, path, body)
        assertEquals("$method $path $body: ${answer.json}", status, answer.status)
        return Json.decodeFromString<AdminErrorJson>(answer.json).error
    }

    private fun change(body: String) {
        val answer = ask("PATCH", "settings", body)
        assertEquals("$body: ${answer.json}", 200, answer.status)
    }

    @Test fun `knows its addresses and methods`() {
        listOf("", "x", "status/x", "settings/port", "keys/a/b", "keys/a/regenerate/x", "webhooks/a/b", "tunnel", "tunnel/x", "update", "update/x", "backup/x")
            .forEach { refused(404, "GET", it) }
        assertEquals("Use GET here.", refused(405, "POST", "status"))
        assertEquals("Use GET or POST here.", refused(405, "DELETE", "keys"))
        assertEquals("Use POST here.", refused(405, "GET", "update/install"))
    }

    @Test fun `tells the status, and what it can do`() {
        connection = ConnectionJson(cloudflare = true, access = true, key = "laptop")
        val status = Json.decodeFromString<AdminStatusJson>(ask("GET", "status").json)
        assertEquals("1.5.0", status.version)
        assertEquals(connection, status.connection)
        assertTrue("settings" in status.features)
    }

    @Test fun `a read-only key can look, but not change anything`() {
        ask("POST", "keys", """{"name":"billing"}""")
        ask("POST", "webhooks", """{"url":"https://example.com/sms"}""")
        host.done.clear()
        val (settings, keys, hooks) = Triple(host.settings, host.keys.toList(), host.hooks.toList())
        caller = AdminCaller("a2", "dashboard", readOnly = true)
        listOf("status", "settings", "keys", "webhooks", "stats", "tunnel/log").forEach { assertEquals(it, 200, ask("GET", it).status) }
        listOf(
            "POST start", "POST stop", "PATCH settings", "POST keys", "PATCH keys/k1", "DELETE keys/k1", "POST keys/k1/regenerate",
            "POST webhooks", "PATCH webhooks/w1", "DELETE webhooks/w1", "DELETE messages/m1", "POST backup", "POST update/check", "POST update/install",
            // Also if there is nothing there, or no such method.
            "POST x", "PUT status", "HEAD status", "get status",
        ).map { it.split(' ') }.forEach { (method, path) ->
            assertEquals("This admin key is read-only, so it can't change anything.", refused(403, method, path, """{"enabled":false}"""))
        }
        assertTrue(host.running)
        assertTrue(host.done.isEmpty())
        assertEquals(0, host.saves)
        assertEquals(Triple(settings, keys, hooks), Triple(host.settings, host.keys.toList(), host.hooks.toList()))
    }

    @Test fun `a read-only key doesn't see the secrets in a webhook`() {
        host.hooks += WebhookEntity(
            "w1", "https://hooks.example.com/T0/secret?token=hush", "sms:received", "encrypted", 1,
            headers = StoredHeader.encode(listOf(StoredHeader("X-Token", "unmarked"))),
        )
        assertTrue(ask("GET", "webhooks").json.run { contains("/T0/secret?token=hush") && contains("unmarked") })
        caller = AdminCaller("a2", "dashboard", readOnly = true)
        val seen = Json.decodeFromString<List<AdminWebhookJson>>(ask("GET", "webhooks").json).single()
        assertEquals("https://hooks.example.com/\u2026", seen.url)
        assertEquals("X-Token" to "********", seen.headers.single().run { key to value })

        mapOf(
            "https://example.com" to "https://example.com", "https://example.com/" to "https://example.com/",
            "http://192.168.1.5:8080/a" to "http://192.168.1.5:8080/\u2026", "https://example.com?key=x" to "https://example.com/\u2026",
            "https://me:pass@example.com" to "https://example.com/\u2026", "https://a@b@example.com/x" to "https://example.com/\u2026",
            "https://[fe80::1]:8/x" to "https://[fe80::1]:8/\u2026", "HTTPS://example.com/x" to "HTTPS://example.com/\u2026", "secret" to "\u2026",
        ).forEach { (url, short) -> assertEquals(short, AdminWebhookJson.onlyHost(url)) }
    }

    @Test fun `starts and stops the server`() {
        assertTrue(ask("POST", "stop").json.contains("\"state\":\"stopped\""))
        assertFalse(host.running)
        assertTrue(ask("POST", "start").json.contains("\"state\":\"running\""))
        assertTrue(host.running)
    }

    @Test fun `changes settings`() {
        change("""{"port":9000,"startOnBoot":true,"retentionDays":0,"webhookRetrySeconds":60,"webhookRetryHours":24}""")
        host.settings.run {
            assertEquals(9000, ports.http)
            assertTrue(startOnBoot)
            assertEquals(0, retentionDays)
            assertEquals(60, webhookRetrySeconds)
            assertEquals(24, webhookRetryHours)
        }
        change("""{"listenMode":"anywhere","eventStream":true,"webhooksPhoneOnly":true,"updateFrequency":"daily","updateWifiOnly":false,"backup":true,"backupFrequency":"monthly","backupKeep":3,"autoUpdate":true}""")
        assertEquals(ListenMode.ANYWHERE, host.settings.listenMode)
        assertTrue(ask("GET", "settings").json.contains("\"backupFrequency\":\"monthly\""))
    }

    @Test fun `a request with a mistake changes nothing`() {
        val before = host.settings
        listOf(
            "", "[]", "{", """{"port":80}""", """{"port":"8080"}""", """{"port":99999}""", """{"startOnBoot":"yes"}""", """{"startOnBoot":1}""",
            """{"listenMode":"wifi"}""", """{"retentionDays":-1}""", """{"webhookRetrySeconds":5}""", """{"webhookRetryHours":0}""", """{"webhookRetryHours":721}""",
            """{"tunnelToken":"short"}""", """{"nothing":1}""", """{"startOnBoot":true,"port":1}""",
            // Only on the phone.
            """{"httpsEnabled":true}""", """{"adminPort":9000}""", """{"adminOnLan":true}""", """{"adminEnabled":false}""",
        ).forEach { refused(400, "PATCH", "settings", it) }
        assertEquals(before, host.settings)
        assertEquals(0, host.saves)
    }

    @Test fun `older clients still get what they need, and an explanation`() {
        val shown = ask("GET", "settings").json
        assertTrue(shown.contains("\"allowTailscale\":true"))
        assertTrue(shown.contains("\"httpOnLan\":false"))
        assertTrue(refused(400, "PATCH", "settings", """{"allowTailscale":false}""").contains("counts as the local network"))
        assertTrue(refused(400, "PATCH", "settings", """{"httpOnLan":true}""").contains("on the phone itself"))
        assertTrue(refused(400, "PATCH", "settings", """{"tunnelHostname":"sms.example.com"}""").contains("from Cloudflare"))
    }

    @Test fun `ports can't clash, not even with the admin port`() {
        assertTrue(refused(400, "PATCH", "settings", """{"port":8088}""").contains("admin page"))
        host.settings = host.settings.copy(ports = Ports(8080, https = 8443, admin = 8088, adminHttps = 8444))
        refused(400, "PATCH", "settings", """{"port":8443}""")
        refused(400, "PATCH", "settings", """{"port":8444}""")
        change("""{"port":8081}""")
    }

    private val token = "eyJhIjoiMTIzNDU2Nzg5MCIsInQiOiJhYmMifQ=="

    @Test fun `takes the tunnel token, and never gives it back`() {
        refused(400, "PATCH", "settings", """{"tunnel":true}""")
        change("""{"tunnel":true,"tunnelToken":"cloudflared service install $token"}""")
        assertEquals(token, host.settings.newTunnelToken)
        val shown = ask("GET", "settings").json
        assertTrue(shown.contains("\"hasTunnelToken\":true"))
        assertFalse(shown.contains(token))
    }

    @Test fun `the phone learns which key changed the tunnel token or opened the server`() {
        listOf("""{"tunnelToken":"$token"}""", """{"listenMode":"anywhere"}""").forEach {
            host.savedBy = null
            change(it)
            assertEquals(it, caller, host.savedBy)
        }
        assertEquals(token, host.settings.newTunnelToken)
        assertEquals(ListenMode.ANYWHERE, host.settings.listenMode)
    }

    @Test fun `the phone learns which key changed an API key`() {
        ask("POST", "keys", """{"name":"billing","scopes":["send"]}""")
        refused(400, "PATCH", "keys/k1", """{"scopes":["x"]}""")
        assertNull(host.keyChangedBy)
        assertEquals(200, ask("PATCH", "keys/k1", """{"scopes":["send","read"]}""").status)
        assertEquals(caller, host.keyChangedBy)
        assertEquals("send,read", host.keys.single().scopes)
    }

    @Test fun `nobody makes the server unreachable by accident`() {
        refused(409, "PATCH", "settings", """{"listenMode":"tunnel"}""")
        host.settings = host.settings.copy(tunnel = true, hasTunnelToken = true)
        change("""{"listenMode":"tunnel"}""")
        refused(409, "PATCH", "settings", """{"tunnel":false}""")
        refused(409, "PATCH", "settings", """{"tunnelToken":null}""")
        change("""{"tunnel":false,"listenMode":"local"}""")
        // From a version without that rule. Everything else can still be changed.
        host.settings = host.settings.copy(listenMode = ListenMode.TUNNEL_ONLY)
        change("""{"startOnBoot":true}""")
    }

    @Test fun `nobody cuts the connection they are using`() {
        host.settings = host.settings.copy(tunnel = true, hasTunnelToken = true)
        connection = ConnectionJson(cloudflare = true)
        refused(409, "PATCH", "settings", """{"tunnel":false}""")
        refused(409, "PATCH", "settings", """{"tunnelToken":"$token"}""")
        refused(409, "PATCH", "settings", """{"tunnelToken":null}""")
        change("""{"startOnBoot":true}""")

        connection = ConnectionJson()
        change("""{"tunnel":false}""")
    }

    @Test fun `backups need a folder that somebody chose on the phone`() {
        assertEquals(202, ask("POST", "backup").status)
        assertEquals(listOf("backup"), host.done)
        host.hasBackupFolder = false
        refused(409, "POST", "backup")
        refused(409, "PATCH", "settings", """{"backup":true}""")
        refused(409, "PATCH", "settings", """{"autoUpdate":true}""")
        change("""{"backup":false}""")
        // Whoever has it on already can still change the rest.
        host.settings = host.settings.copy(backup = true)
        change("""{"backupKeep":7}""")
    }

    @Test fun `reads and changes the sending limits of API keys`() {
        fun limits(json: String) = Json.decodeFromString<ApiKeyJson>(json).let { listOf(it.countries, it.maxParts, it.ratePerMinute, it.ratePerDay) }
        // What isn't in the request is as for every new key.
        assertEquals(listOf(listOf("PH"), 6, 10, 0), limits(ask("POST", "keys", """{"name":"billing","ratePerDay":0}""").json))
        assertEquals(listOf(listOf("US", "PH"), 6, 10, 50), limits(ask("PATCH", "keys/k1", """{"countries":["us","PH"],"ratePerDay":50}""").json))
        assertEquals(listOf(null, 6, 10, 50), limits(ask("PATCH", "keys/k1", """{"countries":null}""").json))
        assertEquals(listOf(null, 6, 10, 50), limits(ask("PATCH", "keys/k1", """{"enabled":false}""").json))
        listOf(
            """{"countries":[]}""", """{"countries":["XX"]}""", """{"countries":"PH"}""", """{"countries":[63]}""",
            """{"maxParts":-1}""", """{"maxParts":256}""", """{"ratePerMinute":"5"}""", """{"ratePerDay":null}""", """{"maxParts":1,"ratePerDay":1.5}""",
        ).forEach {
            refused(400, "PATCH", "keys/k1", it)
            refused(400, "POST", "keys", it.replaceFirst("{", """{"name":"new","""))
        }
        assertEquals(6, host.keys.single().maxParts)
    }

    @Test fun `creates, changes and revokes API keys`() {
        val made = ask("POST", "keys", """{"name":"billing","scopes":["send","webhooks"]}""")
        assertEquals(201, made.status)
        assertEquals("sgw_plain", Json.decodeFromString<ApiKeyJson>(made.json).key)
        assertEquals(listOf("key billing by laptop"), host.done)

        val listed = Json.decodeFromString<List<ApiKeyJson>>(ask("GET", "keys").json).single()
        assertNull(listed.key)
        assertEquals(listOf("send", "webhooks"), listed.scopes)

        val changed = Json.decodeFromString<ApiKeyJson>(ask("PATCH", "keys/k1", """{"enabled":false,"scopes":["read"]}""").json)
        assertFalse(changed.enabled)
        assertEquals(listOf("read"), changed.scopes)
        assertTrue(ask("POST", "keys/k1/regenerate").json.contains("sgw_again"))
        assertEquals(204, ask("DELETE", "keys/k1").status)
        assertTrue(host.keys.isEmpty())
        listOf("PATCH" to "keys/k1", "DELETE" to "keys/k1", "POST" to "keys/k1/regenerate").forEach { (method, path) -> refused(404, method, path, "{}") }
    }

    @Test fun `a new API key may send and read unless told otherwise`() {
        ask("POST", "keys", """{"name":"plain"}""")
        assertEquals("send,read", host.keys.single().scopes)
        listOf("""{}""", """{"name":5}""", """{"name":"plain"}""", """{"name":"x","scopes":[]}""", """{"name":"x","scopes":["admin"]}""", """{"name":"x","scopes":["send:shortcode"]}""", """{"name":"x","enabled":true}""")
            .forEach { refused(400, "POST", "keys", it) }
        listOf("""{"name":"new"}""", """{"scopes":[]}""", """{"enabled":"no"}""", """{"enabled":false,"scopes":["x"]}""").forEach { refused(400, "PATCH", "keys/k1", it) }
        assertTrue(host.keys.single().enabled)
    }

    @Test fun `adds, pauses and deletes webhooks`() {
        val made = ask("POST", "webhooks", """{"url":"https://example.com/sms","events":["sms:received"]}""")
        assertEquals(201, made.status)
        assertTrue(made.json.contains("the-secret"))
        val listed = ask("GET", "webhooks").json
        assertFalse(listed.contains("the-secret") || listed.contains("encrypted"))
        assertEquals("laptop", Json.decodeFromString<List<AdminWebhookJson>>(listed).single().createdBy)
        assertTrue(ask("PATCH", "webhooks/w1", """{"enabled":false}""").json.contains("\"enabled\":false"))
        listOf("{}", """{"url":"https://example.com"}""").forEach { refused(400, "PATCH", "webhooks/w1", it) }
        assertEquals(204, ask("DELETE", "webhooks/w1").status)
        refused(404, "DELETE", "webhooks/w1")
        listOf("""{}""", """{"url":"ftp://x"}""", """{"url":"https://x","events":["sms:x"]}""", """{"url":"https://x","events":[]}""", """{"url":"https://x","headers":[{"key":"Host","value":"x"}]}""", """{"url":"https://x","enabled":true}""")
            .forEach { refused(400, "POST", "webhooks", it) }
    }

    @Test fun `updates, statistics and the log`() {
        assertEquals(202, ask("POST", "update/check").status)
        assertEquals(202, ask("POST", "update/install").status)
        assertEquals(listOf("check", "install"), host.done)
        host.updateProblem = "Nobody is there."
        assertEquals("Nobody is there.", refused(409, "POST", "update/install"))
        assertTrue(ask("GET", "stats").json.contains("\"range\":\"day\""))
        assertTrue(ask("GET", "stats", "", "range" to "month").json.contains("\"range\":\"month\""))
        assertEquals(400, ask("GET", "stats", "", "range" to "year").status)
        assertEquals("""{"lines":["line"]}""", ask("GET", "tunnel/log").json)
    }

    @Test
    fun deletesMessagesButDoesNotShowThem() {
        assertEquals(204, ask("DELETE", "messages/m1").status)
        assertEquals(listOf("delete m1"), host.done)
        refused(404, "DELETE", "messages/other")
        refused(409, "DELETE", "messages/sending")
        refused(405, "GET", "messages/m1")
        listOf("GET", "DELETE").forEach { refused(404, it, "messages") }
    }
}
