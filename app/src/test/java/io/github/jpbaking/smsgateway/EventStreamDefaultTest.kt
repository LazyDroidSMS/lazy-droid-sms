package io.github.jpbaking.smsgateway

import android.app.Application
import android.content.Context
import io.github.jpbaking.smsgateway.data.AppDatabase
import io.github.jpbaking.smsgateway.data.Settings
import kotlinx.coroutines.runBlocking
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
class EventStreamDefaultTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    /** What the app does when it starts, and whether the stream is on then. */
    private fun start(): Boolean {
        val settings = Settings(context)
        settings.settleEventStream(existing = AppDatabase.exists(context))
        val db = AppDatabase.create(context)
        runBlocking { db.messages().all() }
        db.close()
        return Settings(context).eventStreamEnabled
    }

    /** Leaves behind what a version up to 1.6.2 does: a database, and no choice about the stream. */
    private fun olderVersion() = AppDatabase.create(context).let { db ->
        runBlocking { db.messages().all() }
        db.close()
    }

    @Test
    fun onForANewInstallation() {
        assertTrue(start())
        // With a database now, and still a new installation.
        assertTrue(start())
    }

    @Test
    fun anUpdateDoesNotTurnItOn() {
        olderVersion()
        assertFalse(start())
        assertFalse(start())
    }

    @Test
    fun aChoiceStays() {
        olderVersion()
        for (choice in listOf(true, false)) {
            Settings(context).eventStreamEnabled = choice
            assertEquals(choice, start())
        }
    }
}
