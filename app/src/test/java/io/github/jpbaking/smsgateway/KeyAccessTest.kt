package io.github.jpbaking.smsgateway

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.room.Room
import io.github.jpbaking.smsgateway.data.ApiKeys
import io.github.jpbaking.smsgateway.data.AppDatabase
import io.github.jpbaking.smsgateway.data.Scope
import io.github.jpbaking.smsgateway.data.Settings
import io.github.jpbaking.smsgateway.data.WebhookEntity
import io.github.jpbaking.smsgateway.data.WebhookOrigin
import io.github.jpbaking.smsgateway.server.EventStream
import io.github.jpbaking.smsgateway.server.GatewayServer
import io.github.jpbaking.smsgateway.service.BootReceiver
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
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.ServerSocket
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
    private fun appWith(field: String, value: Any) = GatewayApp().also { app ->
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
