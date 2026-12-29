package io.github.jpbaking.smsgateway.admin

import android.content.Context
import io.github.jpbaking.smsgateway.data.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AdminHttpsTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val settings = Settings(context)

    @Test fun `goes along with the server until somebody chooses`() {
        settings.adminEnabled = true
        settings.adminOnLan = true
        assertFalse(settings.adminHttps)
        assertNull(settings.ports.adminHttps)
        settings.httpsEnabled = true
        assertTrue(settings.adminHttps)
        assertEquals(Settings.DEFAULT_ADMIN_HTTPS_PORT, settings.ports.adminHttps)

        settings.adminHttps = true
        settings.httpsEnabled = false
        assertTrue(settings.adminHttps)
        assertTrue(settings.adminHttpsIf(server = false))
        settings.adminHttps = false
        settings.httpsEnabled = true
        assertFalse(settings.adminHttps)
    }

    @Test fun `a certificate of its own that can't be read isn't swapped for another one`() {
        context.getSharedPreferences("gateway", Context.MODE_PRIVATE).edit().putString("admin_tls_source", "PEM").commit()
        assertNull(settings.adminTlsMaterial())
        assertEquals("PEM", settings.adminTlsSource?.name)
        // That of the server isn't touched.
        assertNull(settings.tlsSource)
        settings.clearAdminTls()
        assertNull(settings.adminTlsSource)
    }
}
