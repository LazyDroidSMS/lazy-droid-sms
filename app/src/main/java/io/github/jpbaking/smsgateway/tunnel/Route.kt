package io.github.jpbaking.smsgateway.tunnel

import io.github.jpbaking.smsgateway.data.Settings
import kotlinx.serialization.Serializable
import java.net.URI

/** Where Cloudflare sends the visitors of a hostname: a published application, set up in the Cloudflare dashboard. */
@Serializable
data class Route(val hostname: String = "", val path: String = "", val service: String = "") {
    /** The port on this phone that it leads to. Null if it leads anywhere else. */
    val port: Int? get() {
        val uri = runCatching { URI(service) }.getOrNull() ?: return null
        val usual = when (uri.scheme) {
            "http" -> 80
            "https" -> 443
            else -> return null
        }
        return if (uri.host in LOCAL) (if (uri.port == -1) usual else uri.port) else null
    }

    private companion object {
        val LOCAL = setOf("localhost", "127.0.0.1", "[::1]")
    }
}

/** The hostname that leads to one of the [ports], if there is one. */
fun List<Route>.hostnameOf(vararg ports: Int?): String? {
    val ours = filter { it.port != null && it.port in ports && "*" !in it.hostname }
    // One for the whole hostname is a better address to show than one for a part of it.
    return (ours.firstOrNull { it.path.isEmpty() } ?: ours.firstOrNull())?.hostname
}

/** The public hostname of the API. */
fun List<Route>.ofApi(settings: Settings): String? = hostnameOf(settings.port, settings.httpsPort.takeIf { settings.httpsEnabled })

/** The public hostname of the admin page. */
fun List<Route>.ofAdmin(settings: Settings): String? =
    hostnameOf(settings.adminPort, settings.adminHttpsPort.takeIf { settings.adminHttps })
