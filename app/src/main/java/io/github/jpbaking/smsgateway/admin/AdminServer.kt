package io.github.jpbaking.smsgateway.admin

import android.util.Log
import io.github.jpbaking.smsgateway.data.AdminKeyEntity
import io.github.jpbaking.smsgateway.net.AddressRanges
import io.github.jpbaking.smsgateway.server.restrictCallers
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.withCharset
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.header
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import java.net.InetAddress

/**
 * Serves the admin page and the API behind it, on a port of its own.
 *
 * Everything under `/api/` needs an admin key as `Authorization: Bearer <key>`. There are no cookies: a browser sends
 * those to every port of the same address, and lets other pages there use them here. The page itself has no secrets.
 */
class AdminServer(
    private val api: AdminApi,
    private val authenticate: suspend (String) -> AdminKeyEntity?,
    /** Whether a connection is let in at all, from where it came and the phone's own address it arrived at. */
    private val accept: (remote: InetAddress?, local: InetAddress?) -> Boolean = { _, _ -> true },
    /** Who is really behind a connection from this phone's port, if that's the HTTPS listener passing it on. */
    private val clientBehind: (Int) -> InetAddress? = { null },
    /** The content of a file of the page, or null if there is none with that name. */
    private val page: (String) -> ByteArray?,
) {
    private var server: EmbeddedServer<*, *>? = null

    /** Throws if the port can't be opened, for example because another app has it. */
    fun start(port: Int, host: String) {
        check(server == null) { "Already running" }
        server = embeddedServer(CIO, port = port, host = host) { module() }.also { it.start(wait = false) }
    }

    fun stop() {
        server?.stop(gracePeriodMillis = 200, timeoutMillis = 1_000)
        server = null
    }

    /** The port in use. Only differs from the one asked for when that was 0 (tests). */
    suspend fun port(): Int = server!!.engine.resolvedConnectors().first().port

    private fun Application.module() {
        restrictCallers(accept)
        intercept(ApplicationCallPipeline.Call) { context.answer() }
    }

    private suspend fun ApplicationCall.answer() {
        response.header("X-Content-Type-Options", "nosniff")
        response.header("X-Frame-Options", "DENY")
        response.header("Referrer-Policy", "no-referrer")
        val path = request.path()
        if (path.startsWith(API)) return answerApi(path.removePrefix(API).split('/'))

        // Only what comes with the page may run on it, and it may only talk to this server.
        response.header(
            "Content-Security-Policy",
            "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; font-src 'self'; connect-src 'self'; " +
                "base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
        )
        response.header(HttpHeaders.CacheControl, "no-cache")
        val name = path.removePrefix("/").ifEmpty { "index.html" }
        val onlyHead = request.httpMethod == HttpMethod.Head
        val asked = (onlyHead || request.httpMethod == HttpMethod.Get) && FILE.matches(name)
        val file = if (asked) withContext(Dispatchers.IO) { page(name) } else null
        when {
            file == null && onlyHead -> respond(HeadOnly(HttpStatusCode.NotFound, null, null))
            file == null -> respondText("Not found", status = HttpStatusCode.NotFound)
            // Asked by tools that check whether the page is up.
            onlyHead -> respond(HeadOnly(HttpStatusCode.OK, typeOf(name), file.size.toLong()))
            else -> respondBytes(file, typeOf(name))
        }
    }

    private suspend fun ApplicationCall.answerApi(path: List<String>) {
        response.header(HttpHeaders.CacheControl, "no-store")
        val authorization = request.header(HttpHeaders.Authorization).orEmpty()
        val key = if (authorization.startsWith("Bearer ", ignoreCase = true)) authorization.drop(7).trim() else ""
        val answer = try {
            val record = if (key.isEmpty()) null else authenticate(key)
            if (record == null) {
                response.header(HttpHeaders.WWWAuthenticate, "Bearer")
                api.failure(401, "The admin key is missing, wrong or switched off.")
            } else {
                val body = receiveChannel().readRemaining(MAX_BODY + 1L).readByteArray()
                if (body.size > MAX_BODY) {
                    api.failure(413, "The request is too big.")
                } else {
                    withContext(Dispatchers.IO) {
                        val query = request.queryParameters.entries().associate { (name, values) -> name to values.firstOrNull().orEmpty() }
                        api.handle(AdminRequest(request.httpMethod.value, path, AdminCaller(record), body.decodeToString(), connection(record.name), query))
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The detail stays on the phone: it can name tables, files or internal state.
            Log.e("AdminServer", "Request failed", e)
            api.failure(500, "Something went wrong on the phone.")
        }
        respondText(answer.json, ContentType.Application.Json.withCharset(Charsets.UTF_8), HttpStatusCode.fromValue(answer.status))
    }

    /** Only hints, for the page and against mistakes. Anyone could send these headers, so nothing is allowed because of them. */
    private fun ApplicationCall.connection(keyName: String): ConnectionJson {
        val cloudflare = request.header("Cf-Ray") != null
        val from = AddressRanges.parse(request.local.remoteAddress)
        val remote = if (from != null && AddressRanges.isLoopback(from)) clientBehind(request.local.remotePort) else from
        return ConnectionJson(
            cloudflare = cloudflare,
            access = cloudflare && request.header("Cf-Access-Jwt-Assertion") != null,
            tailscale = remote != null && AddressRanges.isCgnat(remote),
            key = keyName,
        )
    }

    private fun typeOf(name: String): ContentType = when (name.substringAfterLast('.')) {
        "html" -> ContentType.Text.Html.withCharset(Charsets.UTF_8)
        "js" -> ContentType.Text.JavaScript.withCharset(Charsets.UTF_8)
        "css" -> ContentType.Text.CSS.withCharset(Charsets.UTF_8)
        "svg" -> ContentType.Image.SVG
        "woff2" -> ContentType("font", "woff2")
        else -> ContentType.Application.OctetStream
    }

    /** An answer to HEAD: what there is, without sending it. */
    private class HeadOnly(
        override val status: HttpStatusCode,
        override val contentType: ContentType?,
        override val contentLength: Long?,
    ) : OutgoingContent.NoContent()

    private companion object {
        const val API = "/api/v1/"
        const val MAX_BODY = 256 * 1024

        /** One name without folders, so it can't lead anywhere else. */
        val FILE = Regex("[a-z]+\\.[a-z0-9]+")
    }
}
