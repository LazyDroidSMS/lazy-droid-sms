package io.github.jpbaking.smsgateway.tunnel

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/** What a stranger finds at the public hostname of the admin page. */
enum class AccessCheck {
    /** Cloudflare Access asks who they are first. */
    PROTECTED,

    /** The login page itself. */
    OPEN,

    /** Cloudflare takes this phone for a robot and stops it, which says nothing about Access. */
    UNCLEAR,

    /** Something else, or nothing. */
    ELSEWHERE,

    /** Cloudflare is there, but doesn't get through to the phone. */
    TUNNEL_DOWN,

    /** No answer, for example because the name doesn't exist or this phone has no network. */
    UNREACHABLE;

    companion object {
        private const val TIMEOUT_MS = 10_000

        /** Enough for the start of the page, which has its title. */
        private const val START_BYTES = 4_096
        internal const val TITLE = "<title>LazyDroidSMS admin</title>"

        /** Opens [hostname] like a stranger would: without a key, and without following Cloudflare to its login. */
        suspend fun of(hostname: String): AccessCheck = withContext(Dispatchers.IO) {
            try {
                val connection = URI("https://$hostname/").toURL().openConnection() as HttpURLConnection
                try {
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = TIMEOUT_MS
                    connection.readTimeout = TIMEOUT_MS
                    connection.useCaches = false
                    val status = connection.responseCode
                    val start = if (status == 200) connection.inputStream.use { it.readStart() } else ""
                    judge(
                        status, connection.getHeaderField("Location"), start,
                        cloudflare = connection.getHeaderField("Cf-Ray") != null,
                        stopped = connection.getHeaderField("Cf-Mitigated") != null,
                    )
                } finally {
                    connection.disconnect()
                }
            } catch (_: IOException) {
                UNREACHABLE
            } catch (_: IllegalArgumentException) {
                UNREACHABLE
            } catch (_: java.net.URISyntaxException) {
                UNREACHABLE
            }
        }

        private fun java.io.InputStream.readStart(): String {
            val buffer = ByteArray(START_BYTES)
            var size = 0
            while (size < buffer.size) {
                val read = read(buffer, size, buffer.size - size)
                if (read < 0) break
                size += read
            }
            return String(buffer, 0, size, Charsets.UTF_8)
        }

        internal fun judge(status: Int, location: String?, start: String, cloudflare: Boolean, stopped: Boolean = false): AccessCheck = when {
            location != null && ("cloudflareaccess.com" in location || "/cdn-cgi/access/" in location) -> PROTECTED
            stopped -> UNCLEAR
            // Without a login, if only service tokens are allowed. The phone never answers a tunnel like this.
            cloudflare && (status == 401 || status == 403) -> PROTECTED
            TITLE in start -> OPEN
            cloudflare && status >= 500 -> TUNNEL_DOWN
            else -> ELSEWHERE
        }
    }
}
