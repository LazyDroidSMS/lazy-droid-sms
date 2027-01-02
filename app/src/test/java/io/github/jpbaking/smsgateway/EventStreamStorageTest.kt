package io.github.jpbaking.smsgateway

import android.app.Application
import android.content.Context
import androidx.room.Room
import io.github.jpbaking.smsgateway.data.AppDatabase
import io.github.jpbaking.smsgateway.data.Settings
import io.github.jpbaking.smsgateway.server.EventStream
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.readLine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/** What clients of the event stream hear about events that are no longer there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EventStreamStorageTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val lookups = AtomicInteger()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries()
        .setQueryCallback({ sql, _ -> if ("FROM events WHERE seq >" in sql) lookups.incrementAndGet() }, Runnable::run)
        .build()
    private val settings = Settings(context).apply { eventStreamEnabled = true }
    private var stream = EventStream(db.events(), settings)

    @After
    fun close() = db.close()

    /** A client that says what it gets as "id event", without comments and the rest. */
    private inner class Client(scope: CoroutineScope, lastEventId: Long?) {
        private val channel = ByteChannel(autoFlush = true)
        val job: Job = scope.launch(Dispatchers.Default) { stream.serve(channel, lastEventId, null, keyId = "k") }

        suspend fun next(): String? = withTimeoutOrNull(1_000) {
            var id = "-"
            while (true) {
                val line = channel.readLine() ?: return@withTimeoutOrNull null
                if (line.startsWith("id: ")) id = line.removePrefix("id: ")
                if (line.startsWith("event: ")) return@withTimeoutOrNull "$id ${line.removePrefix("event: ")}"
            }
            @Suppress("UNREACHABLE_CODE") null
        }
    }

    private fun <T> withClient(lastEventId: Long?, block: suspend CoroutineScope.(Client) -> T) = runBlocking {
        val client = Client(this, lastEventId)
        try { block(client) } finally { client.job.cancel() }
    }

    private suspend fun events(count: Int) = repeat(count) { stream.record("sms:received", """{"n":$it}""") }

    @Test
    fun turningItOffDeletesTheEventsAndEndsTheStreams(): Unit = runBlocking {
        events(3)
        val client = Client(this, null)
        withTimeout(5_000) { stream.clients.first { it == 1 } }
        stream.setEnabled(false)
        withTimeout(5_000) { client.job.join() }
        assertNull(db.events().maxSeq())
        events(1)
        assertNull(db.events().maxSeq())
    }

    @Test
    fun whoeverWasThereBeforeItWasOffHasToLoadEverythingAgain() {
        runBlocking { events(3); stream.setEnabled(false); stream.setEnabled(true) }
        // It had heard everything, but not what happened while the stream was off.
        withClient(lastEventId = 3) { client ->
            assertEquals("4 resync", client.next())
            events(1)
            assertEquals("5 sms:received", client.next())
        }
        // Once is enough.
        withClient(lastEventId = 4) { client -> assertEquals("5 sms:received", client.next()) }
        withClient(lastEventId = 5) { client -> assertNull(client.next()) }
    }

    @Test
    fun aNewClientHasNothingToLoadAgain() {
        runBlocking { events(3); stream.setEnabled(false); stream.setEnabled(true) }
        withClient(lastEventId = null) { client ->
            assertNull(client.next())
            events(1)
            assertEquals("5 sms:received", client.next())
        }
    }

    @Test
    fun anOpenStreamHearsOfItAfterTheEventsFromBefore() = withClient(lastEventId = 0) { client ->
        withTimeout(5_000) { stream.clients.first { it == 1 } }
        events(1)
        assertEquals("1 sms:received", client.next())
        stream.clear()
        assertEquals("2 resync", client.next())
        events(1)
        assertEquals("3 sms:received", client.next())
        assertNull(client.next())
    }

    @Test
    fun aRestartOfTheAppForgetsNothing() {
        runBlocking { events(3); stream.clear() }
        stream = EventStream(db.events(), settings)
        withClient(lastEventId = 3) { client -> assertEquals("4 resync", client.next()) }
        withClient(lastEventId = 4) { client -> assertNull(client.next()) }
    }

    /** All events are older than what is kept, so the cleanup deletes even the newest. */
    private fun everythingExpires() = runBlocking {
        db.openHelper.writableDatabase.execSQL("UPDATE events SET createdAt = 1")
        stream.cleanup(retentionDays = 1)
        assertNull(db.events().maxSeq())
    }

    /** A stream with nothing to send waits. It doesn't look again and again. */
    private suspend fun staysCalm() {
        val before = lookups.get()
        delay(500)
        // The last look before it waits can still come. Without a wait, there are thousands.
        val more = lookups.get() - before
        assertTrue("$more lookups", more <= 2)
    }

    @Test
    fun clientsWaitCalmlyAfterTheCleanupDeletedEverything() {
        runBlocking { events(3) }
        everythingExpires()
        for (upToDate in listOf(null, 3L)) withClient(upToDate) { client ->
            assertNull(client.next())
            staysCalm()
        }
        // This one has missed some, and can't get them any more.
        withClient(lastEventId = 1) { client ->
            assertEquals("- resync", client.next())
            staysCalm()
            events(1)
            assertEquals("4 sms:received", client.next())
        }
    }

    @Test
    fun anOpenStreamStaysCalmWhenTheCleanupDeletesEverything() = withClient(lastEventId = 0) { client ->
        withTimeout(5_000) { stream.clients.first { it == 1 } }
        events(1)
        assertEquals("1 sms:received", client.next())
        everythingExpires()
        staysCalm()
        events(1)
        assertEquals("2 sms:received", client.next())
    }

    @Test
    fun theCleanupDeletesWhatOlderVersionsLeftBehind(): Unit = runBlocking {
        events(3)
        settings.eventStreamEnabled = false
        stream = EventStream(db.events(), settings)
        assertEquals(3, stream.cleanup(retentionDays = 0))
        assertNull(db.events().maxSeq())
        assertEquals(0, stream.cleanup(retentionDays = 0))
        assertEquals(4, settings.eventStreamGap)
    }
}
