package io.github.jpbaking.smsgateway.admin

import io.github.jpbaking.smsgateway.data.AdminKeyEntity
import io.github.jpbaking.smsgateway.data.Scope
import io.github.jpbaking.smsgateway.webhook.WebhookEvent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.URI

/** Real requests against the real server and page, on a free port. */
class AdminServerTest {
    private val host = FakeAdminHost()
    private var key: AdminKeyEntity? = AdminKeyEntity("a1", "laptop", "hash", "sga-good", 1)
    private var letIn = true
    private val page = File("src/main/assets/admin")
    private val server = AdminServer(
        AdminApi(host), { given -> key.takeIf { given == "sga-good" } }, { _, _ -> letIn },
    ) { File(page, it).takeIf(File::isFile)?.readBytes() }
    private var port = 0

    @Before fun start() {
        server.start(0, "127.0.0.1")
        port = runBlocking { server.port() }
    }

    @After fun stop() = server.stop()

    private fun request(path: String, method: String = "GET", body: String? = null, vararg headers: Pair<String, String>) =
        (URI("http://127.0.0.1:$port$path").toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
            requestMethod = method
            headers.forEach { (name, value) -> setRequestProperty(name, value) }
            if (body != null) {
                doOutput = true
                outputStream.use { it.write(body.toByteArray()) }
            }
        }

    private val good = "Authorization" to "Bearer sga-good"
    private val HttpURLConnection.body get() = (errorStream ?: inputStream).bufferedReader().readText()

    @Test fun `opens the page without a key`() {
        val home = request("/")
        assertEquals(200, home.responseCode)
        assertEquals("text/html; charset=UTF-8", home.contentType)
        assertTrue(home.getHeaderField("Content-Security-Policy").startsWith("default-src 'none'; script-src 'self'"))
        assertEquals("DENY", home.getHeaderField("X-Frame-Options"))
        val types = mapOf("html" to "text/html; charset=UTF-8", "js" to "text/javascript; charset=UTF-8", "css" to "text/css; charset=UTF-8", "svg" to "image/svg+xml", "woff2" to "font/woff2")
        page.listFiles()!!.forEach {
            val file = request("/${it.name}")
            assertEquals(it.name, 200, file.responseCode)
            assertEquals(types[it.extension], file.contentType)
        }
    }

    @Test fun `HEAD says the same as GET, without the page itself`() {
        val whole = request("/").inputStream.use { it.readBytes() }.size
        // By hand and over one connection: what is sent too much would look like the start of the next answer.
        java.net.Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5_000
            val reader = socket.getInputStream().bufferedReader()
            fun head(path: String): List<String> {
                socket.getOutputStream().write("HEAD $path HTTP/1.1\r\nHost: phone\r\n\r\n".toByteArray())
                return generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
            }
            repeat(2) {
                val answer = head("/")
                assertEquals("HTTP/1.1 200 OK", answer.first())
                assertTrue(answer.toString(), answer.any { it.equals("Content-Length: $whole", ignoreCase = true) })
                assertTrue(answer.toString(), answer.any { it.startsWith("Content-Type: text/html", ignoreCase = true) })
            }
            assertEquals("HTTP/1.1 404 Not Found", head("/nothing.html").first())
            assertEquals("HTTP/1.1 200 OK", head("/").first())
        }
    }

    @Test fun `the page uses only its own files, so the browser's rules don't break it`() {
        val html = File(page, "index.html").readText()
        assertNull(Regex("""(src|href)="(https?:)?//|<style|\sstyle=|\son[a-z]+=|<script(?! src)""").find(html)?.value)
        val scripts = page.listFiles { file -> file.extension == "js" }!!
        assertNull(Regex("""innerHTML|outerHTML|insertAdjacentHTML|document\.write|eval\(""").find(scripts.joinToString("\n") { it.readText() })?.value)
        // Every script is there, and nothing else is asked for.
        assertEquals(scripts.map { it.name }.toSet(), Regex("""<script src="(.+?)"""").findAll(html).map { it.groupValues[1] }.toSet())
        assertEquals(listOf("titles.woff2"), Regex("""url\((.+?)\)""").findAll(File(page, "style.css").readText()).map { it.groupValues[1] }.toList())
    }

    @Test fun `the page has the symbols and colors of the app`() {
        val design = File("../design/src/main/java/io/github/jpbaking/smsgateway/design")
        val symbols = Regex("""^    ([A-Z]+)\("(.+)"\),""", RegexOption.MULTILINE).findAll(File(design, "Symbol.kt").readText()).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
        val here = Regex("""^  ([a-z]+): '(.+)',""", RegexOption.MULTILINE).findAll(File(page, "symbols.js").readText()).associate { it.groupValues[1] to it.groupValues[2] }
        assertTrue(here.size > 30)
        assertEquals(symbols, here)

        val colors = Regex("0xFF([0-9A-F]{6})").findAll(File(design, "Theme.kt").readText()).map { it.groupValues[1].lowercase() }.toSet()
        val used = Regex("--[a-z0-9-]+: #([0-9a-f]{6});").findAll(File(page, "style.css").readText()).map { it.groupValues[1] }.toSet()
        assertTrue(used.size > 40)
        assertEquals(emptySet<String>(), used - colors)
    }

    @Test fun `the page knows every permission and event`() {
        val connect = File(page, "connect.js").readText()
        val scopes = connect.substringAfter("const SCOPES = {").substringBefore("};")
        Scope.entries.forEach {
            assertTrue(it.wire, scopes.contains("${if (':' in it.wire) "'${it.wire}'" else it.wire}: ['${it.label}', '${it.detail}']"))
        }
        assertTrue(connect.contains("const EVENTS = [${WebhookEvent.entries.joinToString { "'${it.wireName}'" }}];"))
    }

    @Test fun `leads nowhere else`() {
        listOf("/x.js", "/../admin/app.js", "/%2e%2e/GatewayApp.kt", "/a/app.js", "/api", "/api/v2/status", "/app.js/").forEach { assertEquals(it, 404, request(it).responseCode) }
    }

    @Test fun `needs the key for everything in the API`() {
        listOf(null, "Bearer ", "Bearer sga-bad", "Basic sga-good", "sga-good").forEach { value ->
            val headers = listOfNotNull(value?.let { "Authorization" to it }).toTypedArray()
            listOf("GET" to "status", "GET" to "nothing", "POST" to "stop", "POST" to "backup", "DELETE" to "keys/k1").forEach { (method, path) ->
                val answer = request("/api/v1/$path", method, null, *headers)
                assertEquals("$value $path", 401, answer.responseCode)
                assertEquals("""{"error":"The admin key is missing, wrong or switched off."}""", answer.body)
            }
        }
        // An API key is sent like this too. It isn't even looked at.
        assertEquals(401, request("/api/v1/status", "GET", null, "X-API-Key" to "sga-good").responseCode)
        assertTrue(host.running)
        assertTrue(host.done.isEmpty())
    }

    @Test fun `a revoked key is out at once`() {
        assertEquals(200, request("/api/v1/status", "GET", null, good).responseCode)
        key = null
        assertEquals(401, request("/api/v1/status", "GET", null, good).responseCode)
    }

    @Test fun `whoever may not connect doesn't even get the page`() {
        letIn = false
        assertEquals(403, request("/").responseCode)
        assertEquals(403, request("/api/v1/status", "GET", null, good).responseCode)
    }

    @Test fun `answers other websites' scripts with nothing they may read`() {
        val asked = request("/api/v1/status", "GET", null, good, "Origin" to "http://127.0.0.1:8080")
        assertNull(asked.getHeaderField("Access-Control-Allow-Origin"))
        assertEquals("no-store", asked.getHeaderField("Cache-Control"))
    }

    @Test fun `takes changes, but not endless ones`() {
        assertEquals(201, request("/api/v1/keys", "POST", """{"name":"billing"}""", good).responseCode)
        assertEquals(204, request("/api/v1/keys/k1", "DELETE", null, good).responseCode)
        assertEquals(413, request("/api/v1/webhooks", "POST", "x".repeat(256 * 1024 + 1), good).responseCode)
    }

    @Test fun `sees how a request got here`() {
        fun connection(vararg headers: Pair<String, String>) =
            Json.decodeFromString<AdminStatusJson>(request("/api/v1/status", "GET", null, good, *headers).body).connection
        assertEquals(ConnectionJson(key = "laptop"), connection())
        assertEquals(ConnectionJson(cloudflare = true, key = "laptop"), connection("Cf-Ray" to "1"))
        assertEquals(ConnectionJson(cloudflare = true, access = true, key = "laptop"), connection("Cf-Ray" to "1", "Cf-Access-Jwt-Assertion" to "x"))
    }

    @Test fun `a read-only key sees everything and changes nothing`() {
        key = AdminKeyEntity("a2", "dashboard", "hash", "sga-good", 1, readOnly = true)
        val status = request("/api/v1/status", "GET", null, good)
        assertEquals(200, status.responseCode)
        assertEquals(ConnectionJson(key = "dashboard", readOnly = true), Json.decodeFromString<AdminStatusJson>(status.body).connection)
        listOf("POST" to "stop", "POST" to "keys", "DELETE" to "messages/m1").forEach { (method, path) ->
            val answer = request("/api/v1/$path", method, null, good)
            assertEquals(path, 403, answer.responseCode)
            assertEquals("""{"error":"This admin key is read-only, so it can't change anything."}""", answer.body)
        }
        assertTrue(host.running)
        assertTrue(host.done.isEmpty())
    }

    @Test fun `a taken port is an error that can be shown`() {
        val second = AdminServer(AdminApi(host), { null }) { null }
        assertThrows(Exception::class.java) { second.start(port, "127.0.0.1") }
        second.stop()
    }
}
