package io.github.jpbaking.smsgateway.defaultsms

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.defaultsms.ui.MessagingRoot
import io.github.jpbaking.smsgateway.defaultsms.ui.MessagingTheme

/** The messaging app of the default SMS app mode. The gateway's own screens are in MainActivity. */
class MessagingActivity : ComponentActivity() {
    /** What another app or a notification asked to open; null once it's open. */
    private var request by mutableStateOf<OpenRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) request = read(intent)
        setContent {
            MessagingTheme {
                MessagingRoot(application as GatewayApp, request, onRequestHandled = { request = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        read(intent)?.let { request = it }
    }

    private fun read(intent: Intent): OpenRequest? {
        val uri = intent.data ?: return null
        // This activity is open to other apps, for sms: links and the launcher icon. OpenThread isn't.
        if (uri.scheme == THREAD_SCHEME && intent.component?.className != OPEN_THREAD) return null
        if (uri.scheme == THREAD_SCHEME) return uri.lastPathSegment?.toLongOrNull()?.takeIf { it >= 0 }?.let(OpenRequest::Thread)
        val request = SmsLink.parse(uri.toString()) ?: return null
        if (request.recipients.size > 1) {
            Toast.makeText(this, "Pick one person: group messages can't be sent yet", Toast.LENGTH_LONG).show()
        }
        val body = request.body ?: intent.getStringExtra("sms_body") ?: intent.getStringExtra(Intent.EXTRA_TEXT)
        return OpenRequest.Compose(request.recipients.singleOrNull(), body)
    }

    companion object {
        private const val THREAD_SCHEME = "smsgateway"

        /** The alias in the manifest that isn't exported. */
        private const val OPEN_THREAD = "io.github.jpbaking.smsgateway.defaultsms.OpenThread"

        fun threadIntent(context: Context, threadId: Long): Intent =
            Intent().setClassName(context, OPEN_THREAD).setData(Uri.parse("$THREAD_SCHEME://thread/$threadId"))
    }
}

sealed interface OpenRequest {
    data class Thread(val id: Long) : OpenRequest

    /** Never sends by itself: the text only lands in the message box. */
    data class Compose(val to: String?, val body: String?) : OpenRequest
}

/** `sms:+15551234567?body=Hello`, and the same with smsto, mms and mmsto. */
data class SmsLink(val recipients: List<String>, val body: String?) {
    companion object {
        fun parse(uri: String): SmsLink? {
            val scheme = uri.substringBefore(':', "").lowercase()
            if (scheme !in setOf("sms", "smsto", "mms", "mmsto")) return null
            val rest = uri.substringAfter(':').removePrefix("//")
            val recipients = decode(rest.substringBefore('?')).split(',', ';').map(String::trim).filter(String::isNotEmpty)
            val body = rest.substringAfter('?', "").split('&')
                .firstOrNull { it.startsWith("body=", ignoreCase = true) }?.substringAfter('=')?.let(::decode)
            return SmsLink(recipients, body)
        }

        // Not URLDecoder on its own: it would turn the + of a phone number into a space.
        private fun decode(s: String) =
            runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)
    }
}
