package io.github.jpbaking.smsgateway

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.room.Room
import io.github.jpbaking.smsgateway.admin.AdminCaller
import io.github.jpbaking.smsgateway.admin.AppAdminHost
import io.github.jpbaking.smsgateway.data.ApiKeys
import io.github.jpbaking.smsgateway.data.AppDatabase
import io.github.jpbaking.smsgateway.data.Scope
import io.github.jpbaking.smsgateway.data.SendLimits
import io.github.jpbaking.smsgateway.data.Settings
import io.github.jpbaking.smsgateway.data.WebhookEntity
import io.github.jpbaking.smsgateway.data.WebhookOrigin
import io.github.jpbaking.smsgateway.server.EventStream
import io.github.jpbaking.smsgateway.server.GatewayServer
import io.github.jpbaking.smsgateway.service.BootReceiver
import io.github.jpbaking.smsgateway.service.Notifier
import io.github.jpbaking.smsgateway.webhook.WebhookWorker
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.availableForRead
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URI

/**
 * What follows a key when it is switched off, narrowed, regenerated or revoked, and what neither a key
 * nor another app gets to do.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class KeyAccessTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    private val settings = Settings(context)

    /** The keys whose event streams were asked to close, in order. */
    private val closed = mutableListOf<String>()
    private val keys = ApiKeys(db.apiKeys(), settings, db.webhooks(), onAccessReduced = { closed += it })

    @After
    fun close() = db.close()

    private fun webhook(id: String, keyId: String?) = WebhookEntity(
        id = id,
        url = "https://example.com/$id",
        events = "sms:received",
        secret = "secret",
        createdAt = 1,
        createdByKeyId = keyId,
        createdVia = if (keyId == null) WebhookOrigin.PHONE else WebhookOrigin.API,
    )

    /** The app without its start-up work, and with only [field] set. */
    private fun appWith(field: String, value: Any) = GatewayApp().with(field, value)

    private fun GatewayApp.with(field: String, value: Any) = also { app ->
        GatewayApp::class.java.getDeclaredField(field).apply { isAccessible = true }.set(app, value)
    }

    @Test
    fun aNewKeyGetsTheScopesItWasCreatedWith(): Unit = runBlocking {
        val plain = keys.create("plain")
        assertEquals(setOf(Scope.SEND, Scope.READ), keys.authenticate(plain.plaintext)?.scopeSet())
        assertFalse(plain.record.needsReview)

        val listener = keys.create("listener", setOf(Scope.EVENTS))
        assertEquals(setOf(Scope.EVENTS), keys.authenticate(listener.plaintext)?.scopeSet())

        assertThrows(IllegalArgumentException::class.java) { runBlocking { keys.create("nothing", emptySet()) } }
        assertNull(keys.authenticate("sgw_not-a-key"))
    }

    @Test
    fun aDisabledKeyIsRefusedUntilItIsEnabledAgain(): Unit = runBlocking {
        val issued = keys.create("billing", setOf(Scope.SEND, Scope.WEBHOOKS))
        val id = issued.record.id

        keys.setEnabled(id, false)
        assertNull(keys.authenticate(issued.plaintext))
        assertFalse(keys.allowsDelivery(id))
        assertEquals(listOf(id), closed)

        keys.setEnabled(id, true)
        assertNotNull(keys.authenticate(issued.plaintext))
        assertTrue(keys.allowsDelivery(id))
        // Turning a key on takes nothing away, so nothing is closed.
        assertEquals(listOf(id), closed)
    }

    @Test
    fun takingAScopeAwayClosesStreamsAndAddingOneDoesNot(): Unit = runBlocking {
        val issued = keys.create("billing")
        val id = issued.record.id
        val asOpened = keys.authenticate(issued.plaintext)!!

        keys.setScopes(id, Scope.ALL)
        assertTrue(closed.isEmpty())
        assertTrue(keys.stillAllows(asOpened, Scope.EVENTS))

        keys.setScopes(id, setOf(Scope.SEND))
        assertEquals(listOf(id), closed)
        assertFalse(keys.stillAllows(asOpened, Scope.EVENTS))
        assertTrue(keys.stillAllows(asOpened, Scope.SEND))

        assertThrows(IllegalArgumentException::class.java) { runBlocking { keys.setScopes(id, emptySet()) } }
    }

    @Test
    fun aRegeneratedKeyLeavesTheOldValueWithNothing(): Unit = runBlocking {
        val issued = keys.create("billing")
        val asOpened = keys.authenticate(issued.plaintext)!!

        val again = keys.regenerate(issued.record.id)!!
        assertNull(keys.authenticate(issued.plaintext))
        assertNotNull(keys.authenticate(again.plaintext))
        // A connection opened with the old value must not carry on under the new one.
        assertFalse(keys.stillAllows(asOpened, Scope.SEND))
        assertEquals(listOf(issued.record.id), closed)
    }

    @Test
    fun regeneratingAKeyRemovesItsWebhooksOnlyWhenAsked(): Unit = runBlocking {
        val mine = keys.create("mine").record.id
        val other = keys.create("other").record.id
        db.webhooks().insert(webhook("w-mine", mine))
        db.webhooks().insert(webhook("w-other", other))
        db.webhooks().insert(webhook("w-phone", null))
        suspend fun left() = db.webhooks().all().map { it.id }.sorted()

        assertNotNull(keys.regenerate(mine))
        assertNotNull(keys.regenerate(mine, deleteWebhooks = false))
        assertEquals(listOf("w-mine", "w-other", "w-phone"), left())

        val again = keys.regenerate(mine, deleteWebhooks = true)!!
        assertEquals(listOf("w-other", "w-phone"), left())
        assertNotNull(keys.authenticate(again.plaintext))
    }

    @Test
    fun revokingAKeyRemovesItsWebhooksAndNobodyElses(): Unit = runBlocking {
        val mine = keys.create("mine")
        val other = keys.create("other")
        db.webhooks().insert(webhook("w-mine", mine.record.id))
        db.webhooks().insert(webhook("w-other", other.record.id))
        db.webhooks().insert(webhook("w-phone", null))

        assertTrue(keys.revoke(mine.record.id))
        assertEquals(listOf("w-other", "w-phone"), db.webhooks().all().map { it.id }.sorted())
        assertNull(keys.authenticate(mine.plaintext))
        assertFalse(keys.allowsDelivery(mine.record.id))
        assertEquals(listOf(mine.record.id), closed)
        assertNotNull(keys.authenticate(other.plaintext))
    }

    @Test
    fun keysFromBeforeScopesAreMarkedReviewedOnceTheirScopesAreSaved(): Unit = runBlocking {
        val issued = keys.create("old")
        val id = issued.record.id
        db.openHelper.writableDatabase.execSQL("UPDATE api_keys SET needsReview = 1 WHERE id = ?", arrayOf(id))
        assertTrue(db.apiKeys().get(id)!!.needsReview)

        keys.setScopes(id, setOf(Scope.SEND, Scope.READ))
        assertFalse(db.apiKeys().get(id)!!.needsReview)
    }

    @Test
    fun anEventStreamEndsWhenItsKeysStreamsAreClosed(): Unit = runBlocking {
        settings.eventStreamEnabled = true
        val stream = EventStream(db.events(), settings)
        val job = launch(Dispatchers.Default) { stream.serve(ByteChannel(autoFlush = true), null, null, keyId = "k1") }
        withTimeout(5_000) { stream.clients.first { it == 1 } }

        // Another key's streams closing leaves this one alone.
        stream.closeStreamsOf("k2")
        delay(300)
        assertTrue(job.isActive)

        stream.closeStreamsOf("k1")
        withTimeout(5_000) { job.join() }
        assertEquals(0, stream.clients.value)
    }

    @Test
    fun anEventStreamDoesNotStartForAKeyThatJustLostAccess(): Unit = runBlocking {
        settings.eventStreamEnabled = true
        val stream = EventStream(db.events(), settings)
        val out = ByteChannel(autoFlush = true)
        stream.serve(out, null, null, keyId = "k1") { false }
        assertEquals(0, stream.clients.value)
        assertEquals(0, out.availableForRead)
    }

    @Test
    fun aShortCodeCannotBeReachedWithoutItsScope(): Unit = runBlocking {
        val plain = keys.create("plain").plaintext
        val shortCodes = keys.create("short codes", setOf(Scope.SEND, Scope.SEND_SHORTCODE)).plaintext
        // Only the keys are set up: a request that gets past the checks fails with a 500, and sends nothing.
        val app = appWith("apiKeys", keys)
        val port = ServerSocket(0).use { it.localPort }
        val server = GatewayServer(app)
        server.start(port, "127.0.0.1")
        try {
            fun send(key: String, to: String): Pair<Int, String> {
                val url = URI("http://127.0.0.1:$port/api/v1/messages").toURL()
                val conn = url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Authorization", "Bearer $key")
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write("""{"to":"$to","body":"hi"}""".toByteArray()) }
                return conn.responseCode to conn.errorStream.bufferedReader().readText()
            }
            listOf("12345", "+12345").forEach { to ->
                val (status, answer) = send(plain, to)
                assertEquals(to, 403, status)
                assertTrue(answer, "send:shortcode" in answer)
            }
            // Refused for every key, and for ordinary numbers too.
            listOf("12345,00", "12345;00", "+12345;00", "+639171234567,1", "+639171234567;1").forEach { to ->
                listOf(plain, shortCodes).forEach { key ->
                    val (status, answer) = send(key, to)
                    assertEquals(to, 400, status)
                    assertTrue(answer, "'to' cannot contain ',' or ';'" in answer)
                }
            }
        } finally {
            server.stop()
        }
    }

    /** Runs [block] with the port of a server that only has [app]'s fields to work with. */
    private fun withServer(app: GatewayApp, block: (port: Int) -> Unit) {
        val port = ServerSocket(0).use { it.localPort }
        val server = GatewayServer(app)
        server.start(port, "127.0.0.1")
        try {
            block(port)
        } finally {
            server.stop()
        }
    }

    private fun open(port: Int, path: String, key: String, base: String = "api/v1/") =
        (URI("http://127.0.0.1:$port/$base$path").toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
            connectTimeout = 5_000
            readTimeout = 5_000
            setRequestProperty("Authorization", "Bearer $key")
        }

    @Test
    fun aKeyThatAsksTooOftenHasToWait(): Unit = runBlocking {
        val busy = keys.create("busy").plaintext
        val calm = keys.create("calm").plaintext
        withServer(appWith("apiKeys", keys)) { port ->
            repeat(1_200) { assertEquals(200, open(port, "health", busy, base = "").run { responseCode.also { inputStream.close() } }) }
            open(port, "health", busy, base = "").run {
                assertEquals(429, responseCode)
                assertTrue(getHeaderField("Retry-After").toInt() in 1..60)
                val answer = errorStream.bufferedReader().readText()
                assertTrue(answer, "\"limit\":\"requests\"" in answer)
            }
            assertEquals(200, open(port, "health", calm, base = "").responseCode)
        }
    }

    @Test
    fun refusedEventStreamsSayWhy(): Unit = runBlocking {
        val reader = keys.create("reader", setOf(Scope.READ)).plaintext
        val stream = EventStream(db.events(), settings)
        settings.eventStreamEnabled = true
        withServer(appWith("apiKeys", keys).with("events", stream)) { port ->
            listOf(reader to 403, "sgw_wrong" to 401).forEach { (key, status) ->
                open(port, "events", key).apply { setRequestProperty("Accept", "text/event-stream") }.run {
                    assertEquals(status, responseCode)
                    assertTrue("\"error\":" in errorStream.bufferedReader().readText())
                }
            }
        }
    }

    @Test
    fun aNewKeyStartsWithLimitsAndCanGetOthers(): Unit = runBlocking {
        val limited = ApiKeys(db.apiKeys(), settings, db.webhooks()) { SendLimits.forNewKey(setOf("PH")) }
        val id = limited.create("billing").record.id
        assertEquals(SendLimits(setOf("PH"), 6, 10, 200), SendLimits.of(db.apiKeys().get(id)!!))
        assertEquals(SendLimits(setOf("PH"), 6, 10, 0), SendLimits.of(limited.create("busy") { it.copy(ratePerDay = 0) }.record))
        limited.setLimits(id, SendLimits(setOf("US", "PH"), 1, 2, 3))
        assertEquals("PH,US", db.apiKeys().get(id)!!.countries)
        limited.setLimits(id, SendLimits())
        assertEquals(SendLimits(), SendLimits.of(db.apiKeys().get(id)!!))
    }

    @Test
    fun thePhoneTellsWhenAnAdminKeyRaisesTheLimits(): Unit = runBlocking {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val host = AppAdminHost(appWith("apiKeys", keys).with("db", db).with("notifier", Notifier(context)))
        val by = AdminCaller("a1", "laptop")
        val id = keys.create("billing") { SendLimits(setOf("PH"), 6, 10, 200) }.record.id
        val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))

        host.changeApiKey(id, null, null, by) { it.copy(ratePerDay = 100) }
        assertEquals(0, notifications.size())
        host.changeApiKey(id, null, null, by) { it.copy(countries = null) }
        val text = notifications.allNotifications.single().extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        listOf("laptop", "billing", "sending limits").forEach { assertTrue(text, it in text) }
        assertEquals(SendLimits(null, 6, 10, 100), SendLimits.of(db.apiKeys().get(id)!!))
    }

    @Test
    fun aBodyOverTheLimitIsRefused(): Unit = runBlocking {
        val key = keys.create("app", setOf(Scope.SEND, Scope.WEBHOOKS)).plaintext
        val app = appWith("apiKeys", keys).with("settings", settings)
        val limit = 256 * 1024
        withServer(app) { port ->
            fun post(path: String, body: String, chunked: Boolean = false): Pair<Int, String> {
                val conn = open(port, path, key)
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                if (chunked) conn.setChunkedStreamingMode(8 * 1024)
                conn.outputStream.use { it.write(body.toByteArray()) }
                return conn.responseCode to conn.errorStream.bufferedReader().readText()
            }
            // Requests that are refused for what they say, so nothing is sent or stored.
            fun ofSize(start: String, size: Int) = start + "x".repeat(size - start.length - 2) + "\"}"
            val bodies = mapOf(
                "messages" to """{"to":"","body":"""" to "'to' is required",
                "webhooks" to """{"url":"ftp://""" to "http",
            )
            bodies.forEach { (request, reason) ->
                val (path, start) = request
                listOf(false, true).forEach { chunked ->
                    val (status, answer) = post(path, ofSize(start, limit + 1), chunked)
                    assertEquals("$path, chunked: $chunked", 413, status)
                    assertTrue(answer, "Request body is too large" in answer)
                }
                // Exactly at the limit is still read.
                val (status, answer) = post(path, ofSize(start, limit))
                assertEquals(path, 400, status)
                assertTrue(answer, reason in answer)
                listOf("", "{", "[]", "{}").forEach { assertEquals("$path $it", 400, post(path, it).first) }
            }
        }
    }

    @Test
    fun pastEventsNeedTheReadScope(): Unit = runBlocking {
        settings.eventStreamEnabled = true
        val stream = EventStream(db.events(), settings)
        stream.record("sms:received", "{\"past\":true}")
        val live = keys.create("live", setOf(Scope.EVENTS)).plaintext
        val reader = keys.create("reader", setOf(Scope.EVENTS, Scope.READ)).plaintext
        withServer(appWith("apiKeys", keys).with("events", stream)) { port ->
            fun refused(conn: HttpURLConnection) {
                assertEquals(403, conn.responseCode)
                val answer = conn.errorStream.bufferedReader().readText()
                assertTrue(answer, "\"scope\":\"read\"" in answer)
            }
            refused(open(port, "events?lastEventId=0", live))
            refused(open(port, "events", live).apply { setRequestProperty("Last-Event-ID", "0") })

            // Without an id, the same key gets the stream.
            open(port, "events", live).run {
                assertEquals(200, responseCode)
                disconnect()
            }
            open(port, "events?lastEventId=0", reader).run {
                assertEquals(200, responseCode)
                val lines = inputStream.bufferedReader().lineSequence()
                assertEquals("data: {\"past\":true}", lines.first { it.startsWith("data:") })
                disconnect()
            }
        }
    }

    @Test
    fun aStreamEndsAsSoonAsItsClientIsGone(): Unit = runBlocking {
        settings.eventStreamEnabled = true
        val stream = EventStream(db.events(), settings)
        val key = keys.create("live", setOf(Scope.EVENTS)).plaintext
        withServer(appWith("apiKeys", keys).with("events", stream)) { port ->
            runBlocking {
                repeat(3) {
                    Socket("127.0.0.1", port).use { socket ->
                        socket.getOutputStream().write("GET /api/v1/events HTTP/1.1\r\nHost: phone\r\nX-API-Key: $key\r\n\r\n".toByteArray())
                        assertEquals("HTTP/1.1 200 OK", socket.getInputStream().bufferedReader().readLine())
                        withTimeout(5_000) { stream.clients.first { it == 1 } }
                    }
                    // Long before the next ping, which would be the first to notice.
                    withTimeout(5_000) { stream.clients.first { it == 0 } }
                }
            }
        }
    }

    @Test
    fun thePhoneTellsWhenAnAdminKeyGivesAnApiKeyMoreScopes(): Unit = runBlocking {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val app = appWith("apiKeys", keys).with("db", db).with("notifier", Notifier(context))
        val host = AppAdminHost(app)
        val by = AdminCaller("a1", "laptop")
        val id = keys.create("billing", setOf(Scope.SEND, Scope.READ)).record.id
        val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))

        // The same, fewer, or only switched off and on: nothing to tell.
        host.changeApiKey(id, null, setOf(Scope.SEND, Scope.READ), by)
        host.changeApiKey(id, null, setOf(Scope.SEND), by)
        host.changeApiKey(id, false, null, by)
        host.changeApiKey(id, true, null, by)
        assertEquals(0, notifications.size())

        // One goes and another comes.
        host.changeApiKey(id, null, setOf(Scope.READ), by)
        assertEquals(setOf(Scope.READ), db.apiKeys().get(id)!!.scopeSet())
        val text = notifications.allNotifications.single().extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        listOf("laptop", "billing", Scope.READ.label).forEach { assertTrue(text, it in text) }
        assertFalse(text, Scope.SEND.label in text)
    }

    @Test
    fun aWebhooksUrlStaysOutOfTheLog() {
        assertEquals("example.com", WebhookWorker.hostOf("https://user:pass@example.com:8443/hook/tok3n?key=tok3n"))
        assertEquals("webhook", WebhookWorker.hostOf("https://exa mple.com/tok3n"))

        val port = ServerSocket(0).use { it.localPort }
        // Nobody listens there, and the second isn't an address at all, which the error quotes.
        listOf("http://127.0.0.1:$port/tok3n?key=tok3n", "nothing/tok3n").forEach {
            assertEquals(-1, WebhookWorker.post(it, false, "secret", emptyList(), "sms:received", "{}"))
        }
        val logged = ShadowLog.getLogsForTag("WebhookWorker").map { it.msg }
        assertEquals(2, logged.size)
        assertTrue("$logged", "127.0.0.1" in logged.first())
        assertFalse("$logged", logged.any { "tok3n" in it })
    }

    @Test
    fun onlyTheSystemCanSetOffTheBootReceiver() {
        val receiver = ComponentName(context, BootReceiver::class.java)
        assertFalse(context.packageManager.getReceiverInfo(receiver, 0).exported)

        val app = appWith("settings", settings)
        val asApp = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = app
        }
        fun started(action: String?): Boolean {
            settings.autoStart = true
            settings.restartAfterUpdate = true
            BootReceiver().onReceive(asApp, Intent(action))
            val service = shadowOf(context as Application).nextStartedService
            // The mark left by an update is used up exactly when the receiver acts.
            assertEquals(service == null, settings.restartAfterUpdate)
            return service != null
        }
        listOf(null, "com.example.SPOOFED", Intent.ACTION_USER_PRESENT).forEach { assertFalse("$it", started(it)) }
        listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED).forEach { assertTrue(it, started(it)) }
    }
}
