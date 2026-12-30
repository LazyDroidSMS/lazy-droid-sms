package io.github.jpbaking.smsgateway

import android.app.Application
import android.content.Context
import androidx.room.Room
import io.github.jpbaking.smsgateway.data.AppDatabase
import io.github.jpbaking.smsgateway.data.Direction
import io.github.jpbaking.smsgateway.data.Erased
import io.github.jpbaking.smsgateway.data.MessageEntity
import io.github.jpbaking.smsgateway.data.MessageEraser
import io.github.jpbaking.smsgateway.data.MessageStatus
import io.github.jpbaking.smsgateway.data.Settings
import io.github.jpbaking.smsgateway.server.EventStream
import io.github.jpbaking.smsgateway.server.MessageDto
import io.github.jpbaking.smsgateway.server.WebhookPayload
import io.github.jpbaking.smsgateway.server.apiJson
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MessageEraserTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    private val stream = EventStream(db.events(), Settings(context).apply { eventStreamEnabled = true })
    private val eraser = MessageEraser(db, stream)

    @After
    fun close() = db.close()

    /** Stores a text with its event, as the app does. */
    private suspend fun text(id: String, number: String = "+639171234567", body: String = "hi", status: MessageStatus = MessageStatus.RECEIVED, at: Long = 0) {
        val direction = if (status == MessageStatus.RECEIVED) Direction.IN else Direction.OUT
        val message = MessageEntity(id, direction, number, body, 1, 0, status, createdAt = at, updatedAt = at)
        db.messages().insert(message)
        stream.record("sms:x", apiJson.encodeToString(WebhookPayload.serializer(), WebhookPayload("event-$id", "sms:x", at, MessageDto.from(message))))
    }

    private suspend fun messages() = db.messages().all().map { it.id }.toSet()
    private suspend fun events() = db.events().after(0, 100).map { it.payload }

    @Test
    fun aDeletedTextIsGoneFromTheEventsToo(): Unit = runBlocking {
        text("m1", body = "secret")
        // Mentions the other one the way it looks in an event.
        text("m2", body = """{"id":"m1"}""")
        assertEquals(Erased.DONE, eraser.delete("m1"))
        assertEquals(setOf("m2"), messages())
        assertTrue(events().single().contains("event-m2"))
        assertFalse(events().any { it.contains("secret") })
        assertEquals(Erased.NOT_FOUND, eraser.delete("m1"))
    }

    @Test
    fun aTextThatIsBeingSentStays(): Unit = runBlocking {
        text("queued", status = MessageStatus.QUEUED)
        text("sending", status = MessageStatus.SENDING)
        text("sent", status = MessageStatus.SENT)
        assertEquals(Erased.STILL_SENDING, eraser.delete("queued"))
        assertEquals(Erased.STILL_SENDING, eraser.delete("sending"))
        assertEquals(1, eraser.deleteConversation("+639171234567"))
        assertEquals(setOf("queued", "sending"), messages())
        assertEquals(2, events().size)
    }

    @Test
    fun aConversationIsAllThatGoesWithItsNumber(): Unit = runBlocking {
        text("in", "+639171234567")
        text("local", "0917 123 4567", status = MessageStatus.DELIVERED)
        text("other", "+639171234568")
        text("name", "GLOBE")
        assertEquals(2, eraser.deleteConversation("0917-123-4567"))
        assertEquals(setOf("other", "name"), messages())
        assertEquals(1, eraser.deleteConversation("Globe"))
        assertEquals(setOf("other"), messages())
    }

    @Test
    fun numbersAndNames() {
        assertTrue(MessageEraser.sameNumber("+63 917 123 4567", "09171234567"))
        assertFalse(MessageEraser.sameNumber("4567", "+639171234567"))
        assertFalse(MessageEraser.sameNumber("Shop123", "123"))
        assertFalse(MessageEraser.sameNumber("Shop123", "Bank123"))
    }

    @Test
    fun theCopyOfATextIsTheOneFromTheSameTime(): Unit = runBlocking {
        val hour = 3_600_000L
        text("early", body = "ok", at = 1 * hour)
        text("late", body = "ok", at = 5 * hour)
        text("mine", body = "ok", status = MessageStatus.SENT, at = 5 * hour)
        assertEquals(Erased.DONE, eraser.deleteCopyOf("09171234567", "ok", incoming = true, time = 5 * hour + 2_000))
        assertEquals(setOf("early", "mine"), messages())
        // Not another one that only says the same.
        assertEquals(Erased.NOT_FOUND, eraser.deleteCopyOf("09171234567", "ok", incoming = true, time = 5 * hour))
        assertEquals(Erased.NOT_FOUND, eraser.deleteCopyOf("09170000000", "ok", incoming = true, time = hour))
        assertEquals(setOf("early", "mine"), messages())
    }
}
