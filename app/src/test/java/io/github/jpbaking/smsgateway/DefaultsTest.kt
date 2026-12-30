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
class DefaultsTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    /** What the app does when it starts, and whether the event stream is on then. */
    private fun start(): Boolean {
        val settings = Settings(context)
        settings.settleDefaults(existing = AppDatabase.exists(context))
        val db = AppDatabase.create(context)
        runBlocking { db.messages().all() }
        db.close()
        return Settings(context).eventStreamEnabled
    }

    /** Leaves behind what a version up to 1.6.2 does: a database, and no choices. */
    private fun olderVersion() = AppDatabase.create(context).let { db ->
        runBlocking { db.messages().all() }
        db.close()
    }

    private fun ports() = Settings(context).run { listOf(port, httpsPort, adminPort, adminHttpsPort) }

    @Test
    fun aNewInstallationGetsTheNewOnes() {
        // The second time there is a database, and it's still a new installation.
        repeat(2) {
            assertTrue(start())
            assertEquals(listOf(9000, 9443, 9001, 9444), ports())
        }
    }

    @Test
    fun anUpdateChangesNothing() {
        olderVersion()
        repeat(2) {
            assertFalse(start())
            assertEquals(listOf(8080, 8443, 8088, 8444), ports())
        }
    }

    @Test
    fun aChoiceStays() {
        olderVersion()
        for (choice in listOf(true, false)) {
            Settings(context).eventStreamEnabled = choice
            assertEquals(choice, start())
        }
        Settings(context).port = 8123
        start()
        assertEquals(listOf(8123, 8443, 8088, 8444), ports())
    }
}
