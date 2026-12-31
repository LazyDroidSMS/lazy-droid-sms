package io.github.jpbaking.smsgateway

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.work.Data
import androidx.work.workDataOf
import io.github.jpbaking.smsgateway.data.ApiKeys
import io.github.jpbaking.smsgateway.data.AppDatabase
import io.github.jpbaking.smsgateway.data.Direction
import io.github.jpbaking.smsgateway.data.MessageEntity
import io.github.jpbaking.smsgateway.data.MessageStatus
import io.github.jpbaking.smsgateway.data.Scope
import io.github.jpbaking.smsgateway.data.Settings
import io.github.jpbaking.smsgateway.data.WebhookEntity
import io.github.jpbaking.smsgateway.server.EventStream
import io.github.jpbaking.smsgateway.server.WebhookPayload
import io.github.jpbaking.smsgateway.server.apiJson
import io.github.jpbaking.smsgateway.webhook.WebhookDispatcher
import io.github.jpbaking.smsgateway.webhook.WebhookEvent
import io.github.jpbaking.smsgateway.webhook.WebhookWorker
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** What is queued for a webhook, who still gets deliveries, and how one is sent. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WebhookDeliveryTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    private val settings = Settings(context)
    private val keys = ApiKeys(db.apiKeys(), settings, db.webhooks())
    private val stream = EventStream(db.events(), settings)

    private val queued = mutableListOf<Data>()
    private val dispatcher = WebhookDispatcher(context, db.webhooks(), stream, keys, enqueue = { queued += it })

    @After
    fun close() = db.close()

    private fun webhook(id: String, keyId: String? = null) = WebhookEntity(
        id = id,
        url = "https://example.com/$id",
        events = "sms:received",
        secret = "secret",
        createdAt = 1,
        createdByKeyId = keyId,
    )

    /** More than WorkManager takes, whatever else is in the job. */
    private val longMessage = MessageEntity(
        id = "m1",
        direction = Direction.IN,
        phoneNumber = "+15551234567",
        body = "0123456789".repeat(2_100),
        subscriptionId = 1,
        simSlot = 0,
        status = MessageStatus.RECEIVED,
        partCount = 138,
        createdAt = 1,
        updatedAt = 1,
    )

    @Test
    fun aJobStaysSmallHoweverLongTheMessageIs(): Unit = runBlocking {
        // What used to be queued. If this stops throwing, the limit is gone and so is the reason for the test.
        assertThrows(IllegalStateException::class.java) { workDataOf("body" to longMessage.body) }

        db.webhooks().insert(webhook("w1"))
        db.messages().insert(longMessage)
        dispatcher.dispatch(WebhookEvent.RECEIVED, longMessage)

        val data = queued.single()
        assertTrue(data.toByteArray().size < Data.MAX_DATA_BYTES / 10)
        assertFalse(data.keyValueMap.values.any { it.toString().contains("0123456789") })
        assertEquals(
            setOf("webhook_id", "event", "message_id", "event_id", "event_timestamp", "attempt", "first_attempt_at"),
            data.keyValueMap.keys,
        )
    }

    @Test
    fun theWholeMessageIsReadBackWhenItIsSent(): Unit = runBlocking {
        db.webhooks().insert(webhook("w1"))
        db.messages().insert(longMessage)
        dispatcher.dispatch(WebhookEvent.RECEIVED, longMessage)
        val data = queued.single()

        val body = WebhookWorker.bodyOf(data, db.messages())!!
        // A retry sends the very same event.
        assertEquals(body, WebhookWorker.bodyOf(data, db.messages()))
        val payload = apiJson.decodeFromString(WebhookPayload.serializer(), body)
        assertEquals("sms:received", payload.event)
        assertEquals(data.getString("event_id"), payload.id)
        assertEquals(data.getLong("event_timestamp", 0), payload.timestamp)
        assertEquals(longMessage.body, payload.message.body)
    }

    @Test
    fun aDeletedMessageHasNothingToSendAndAnOldJobStillHasItsBody(): Unit = runBlocking {
        db.webhooks().insert(webhook("w1"))
        db.messages().insert(longMessage)
        dispatcher.dispatch(WebhookEvent.RECEIVED, longMessage)
        db.messages().delete(longMessage.id)
        assertNull(WebhookWorker.bodyOf(queued.single(), db.messages()))

        val fromBeforeTheUpdate = workDataOf("webhook_id" to "w1", "event" to "sms:received", "body" to "{}")
        assertEquals("{}", WebhookWorker.bodyOf(fromBeforeTheUpdate, db.messages()))
    }

    @Test
    fun aWebhookThatCannotBeQueuedDoesNotStopTheOthers(): Unit = runBlocking {
        listOf("w1", "w2", "w3").forEach { db.webhooks().insert(webhook(it)) }
        db.messages().insert(longMessage)
        val reached = mutableListOf<String?>()
        val failing = WebhookDispatcher(context, db.webhooks(), stream, keys, enqueue = {
            val id = it.getString("webhook_id")
            if (id == "w2") error("The queue is broken")
            reached += id
        })
        failing.dispatch(WebhookEvent.RECEIVED, longMessage)
        assertEquals(listOf("w1", "w3"), reached.sortedBy { it })
    }

    @Test
    fun aKeyWithoutTheWebhooksScopeGetsNoMoreDeliveries(): Unit = runBlocking {
        val id = keys.create("billing", setOf(Scope.READ, Scope.WEBHOOKS)).record.id
        val hook = webhook("w1", keyId = id)
        db.webhooks().insert(hook)
        assertTrue(keys.allowsDelivery(id))
        assertTrue(dispatcher.isActive(hook))

        keys.setScopes(id, setOf(Scope.READ))
        assertFalse(keys.allowsDelivery(id))
        assertFalse(dispatcher.isActive(hook))
        dispatcher.dispatch(WebhookEvent.RECEIVED, longMessage)
        assertTrue(queued.isEmpty())

        keys.setScopes(id, setOf(Scope.READ, Scope.WEBHOOKS))
        assertTrue(dispatcher.isActive(hook))
        // One that was added on the phone follows no key.
        assertTrue(dispatcher.isActive(webhook("w2")))
    }

    /** Answers every request with [status], and remembers the request lines and headers it got. */
    private class Server(private val status: String, private val headers: String = "") : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val requests = CopyOnWriteArrayList<String>()
        val url = "http://127.0.0.1:${socket.localPort}/"

        init {
            thread(isDaemon = true) {
                while (true) {
                    val client = try { socket.accept() } catch (_: Exception) { break }
                    client.use(::answer)
                }
            }
        }

        private fun answer(client: Socket) {
            val reader = client.getInputStream().bufferedReader()
            val head = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
            requests += head.joinToString("\n")
            val length = head.firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                ?.substringAfter(':')?.trim()?.toInt() ?: 0
            repeat(length) { reader.read() }
            client.getOutputStream().write("HTTP/1.1 $status\r\n${headers}Content-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        }

        override fun close() = socket.close()
    }

    private fun post(url: String) =
        WebhookWorker.post(url, false, "secret", listOf("Authorization" to "Bearer abc"), "sms:received", "{}")

    @Test
    fun aRedirectIsNotFollowed() {
        Server("200 OK").use { target ->
            for (status in listOf("301 Moved Permanently", "302 Found", "303 See Other", "307 Temporary Redirect")) {
                Server(status, "Location: ${target.url}\r\n").use { origin ->
                    assertEquals(status.take(3).toInt(), post(origin.url))
                    assertTrue(origin.requests.single().startsWith("POST / "))
                }
            }
            assertEquals(emptyList<String>(), target.requests.toList())
            // It does listen, so the empty list above means something.
            assertEquals(200, post(target.url))
            assertEquals(1, target.requests.size)
        }
    }
}
