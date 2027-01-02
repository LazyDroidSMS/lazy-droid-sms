package io.github.jpbaking.smsgateway.admin

import android.app.Application
import androidx.room.Room
import io.github.jpbaking.smsgateway.data.AdminKeys
import io.github.jpbaking.smsgateway.data.ApiKeys
import io.github.jpbaking.smsgateway.data.AppDatabase
import io.github.jpbaking.smsgateway.data.Settings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AdminKeysTest {
    private val context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    private var now = 1_000_000L
    private val keys = AdminKeys(db.adminKeys()) { now }

    @After fun close() = db.close()

    @Test fun `only its hash is stored`(): Unit = runBlocking {
        val issued = keys.create(" laptop ")
        assertTrue(issued.plaintext, Regex("sga(-[0-9a-hjkmnp-tv-z]{4}){6}").matches(issued.plaintext))
        val saved = keys.observe().first().single()
        assertEquals("laptop", saved.name)
        assertEquals(issued.plaintext.take(8), saved.keyPrefix)
        assertFalse(saved.toString().contains(issued.plaintext))
        assertEquals(saved.id, keys.authenticate(issued.plaintext)?.id)
    }

    @Test fun `forgives what goes wrong when typing`(): Unit = runBlocking {
        val key = keys.create("laptop").plaintext
        listOf(key.uppercase(), key.replace("-", ""), key.removePrefix("sga-"), key.replace("-", " "), key.replace('0', 'O').replace('1', 'l'))
            .forEach { assertNotNull(it, keys.authenticate(it)) }
        listOf("", "sga", "sga-", key.dropLast(1), key + "0").forEach { assertNull(it, keys.authenticate(it)) }
    }

    @Test fun `off and revoked keys are refused`(): Unit = runBlocking {
        val issued = keys.create("laptop")
        keys.setEnabled(issued.record.id, false)
        assertNull(keys.authenticate(issued.plaintext))
        keys.setEnabled(issued.record.id, true)
        assertNotNull(keys.authenticate(issued.plaintext))
        keys.revoke(issued.record.id)
        assertNull(keys.authenticate(issued.plaintext))
    }

    @Test fun `only reads if it was made that way`(): Unit = runBlocking {
        assertFalse(keys.authenticate(keys.create("laptop").plaintext)!!.readOnly)
        assertTrue(keys.authenticate(keys.create("dashboard", readOnly = true).plaintext)!!.readOnly)
    }

    @Test fun `names are needed, and only used once`(): Unit = runBlocking {
        keys.create("laptop")
        listOf("", "  ", "Laptop", "x".repeat(65)).forEach { name ->
            assertThrows(IllegalArgumentException::class.java) { runBlocking { keys.create(name) } }
        }
    }

    @Test fun `remembers when it was used, but not with every request`(): Unit = runBlocking {
        val key = keys.create("laptop").plaintext
        suspend fun lastUsed() = keys.observe().first().single().lastUsedAt
        assertNull(lastUsed())
        keys.authenticate(key)
        assertEquals(1_000_000L, lastUsed())
        now += 5_000
        keys.authenticate(key)
        assertEquals(1_000_000L, lastUsed())
        now += 60_000
        keys.authenticate(key)
        assertEquals(now, lastUsed())
    }

    @Test fun `neither kind of key works in place of the other`(): Unit = runBlocking {
        val apiKeys = ApiKeys(db.apiKeys(), Settings(context), db.webhooks())
        val admin = keys.create("laptop").plaintext
        val api = apiKeys.create("laptop").plaintext
        assertNull(apiKeys.authenticate(admin))
        assertNull(keys.authenticate(api))
    }
}
