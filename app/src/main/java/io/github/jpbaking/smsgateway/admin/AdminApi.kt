package io.github.jpbaking.smsgateway.admin

import io.github.jpbaking.smsgateway.backup.BackupFrequency
import io.github.jpbaking.smsgateway.data.ApiKeyEntity
import io.github.jpbaking.smsgateway.data.ApiKeys
import io.github.jpbaking.smsgateway.data.Countries
import io.github.jpbaking.smsgateway.data.Erased
import io.github.jpbaking.smsgateway.data.Ports
import io.github.jpbaking.smsgateway.data.Scope
import io.github.jpbaking.smsgateway.data.SendLimits
import io.github.jpbaking.smsgateway.data.Settings
import io.github.jpbaking.smsgateway.data.WebhookEntity
import io.github.jpbaking.smsgateway.design.Range
import io.github.jpbaking.smsgateway.net.ListenMode
import io.github.jpbaking.smsgateway.server.CreateWebhookRequest
import io.github.jpbaking.smsgateway.server.problem
import io.github.jpbaking.smsgateway.updater.UpdateFrequency
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull

/** The parts of the app that the API works with. Apart from it, so the API can be tested without a phone. */
interface AdminHost {
    /** Without anything about the request. */
    suspend fun status(): AdminStatusJson

    /** Starts or stops the server. Comes back when that's done, or takes too long. The admin port stays open. */
    suspend fun switch(on: Boolean)

    val settings: AdminSettings

    /** Applies what is different in [after]. */
    suspend fun save(after: AdminSettings, by: AdminCaller)

    /** Whether there is a folder for backups that the app may write to. */
    val hasBackupFolder: Boolean

    suspend fun apiKeys(): List<ApiKeyEntity>

    /** Throws [IllegalArgumentException] if the name can't be used. [limits] changes those that a new key has otherwise. */
    suspend fun createApiKey(name: String, scopes: Set<Scope>, by: AdminCaller, limits: (SendLimits) -> SendLimits): ApiKeys.Issued
    suspend fun changeApiKey(id: String, enabled: Boolean?, scopes: Set<Scope>?, by: AdminCaller, limits: ((SendLimits) -> SendLimits)? = null)
    suspend fun regenerateApiKey(id: String): ApiKeys.Issued?
    suspend fun revokeApiKey(id: String)

    suspend fun webhooks(): List<WebhookEntity>

    /** The new webhook and its secret. */
    suspend fun addWebhook(request: CreateWebhookRequest, by: AdminCaller): Pair<WebhookEntity, String>
    suspend fun switchWebhook(id: String, on: Boolean)
    suspend fun deleteWebhook(id: String)

    suspend fun deleteMessage(id: String): Erased

    suspend fun stats(range: Range): StatsJson
    fun tunnelLog(): List<String>

    fun checkForUpdate()

    /** Downloads the newer version if needed, and installs it. Says what stands in the way, or null if it has begun. */
    fun installUpdate(): String?
    fun backUp()
}

/** A request with a valid key. [path] is what follows `/api/v1/`, in its parts. */
class AdminRequest(
    val method: String,
    val path: List<String>,
    val caller: AdminCaller,
    val body: String = "",
    val connection: ConnectionJson = ConnectionJson(),
    /** What follows a "?". */
    val query: Map<String, String> = emptyMap(),
)

class AdminResponse(val status: Int, val json: String)

/** The request can't be done. The [message] is for the person who sent it. */
class AdminException(val status: Int, message: String) : Exception(message)

/**
 * What the admin page and other clients can do. Documented in docs/admin-api.md.
 *
 * The admin port's own settings and keys are missing on purpose: whoever finds a key can't use it to make more admin keys,
 * and nobody locks themselves out from far away. That's also why "stop" leaves the admin port open.
 *
 * A key still opens other doors. It can replace the token of the Cloudflare Tunnel, and whoever owns the new tunnel can lead
 * it into the phone's local network. It can also open the server to "Anywhere". The phone shows a notification for both,
 * as it does for new API keys, API keys that get more scopes, and new webhooks.
 *
 * A read-only key can only send a GET. So a GET must never change anything, and has to leave out what is secret for such a key.
 */
class AdminApi(private val host: AdminHost) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = false }

    suspend fun handle(request: AdminRequest): AdminResponse = try {
        answer(request)
    } catch (e: AdminException) {
        failure(e.status, e.message.orEmpty())
    }

    fun failure(status: Int, message: String) = AdminResponse(status, encode(AdminErrorJson(message)))

    private suspend fun answer(request: AdminRequest): AdminResponse {
        if (request.caller.readOnly && request.method != "GET") throw AdminException(403, "This admin key is read-only, so it can't change anything.")
        val path = request.path
        val id = path.getOrNull(1).orEmpty()
        return when (path.firstOrNull()) {
            "status" -> request.only(path.size == 1, "GET" to { ok(status(request)) })
            "start", "stop" -> request.only(path.size == 1, "POST" to { host.switch(on = path[0] == "start"); ok(status(request)) })
            "settings" -> request.only(
                path.size == 1,
                "GET" to { ok(host.settings.toJson()) },
                "PATCH" to { host.save(changed(host.settings, request), request.caller); ok(host.settings.toJson()) },
            )
            "keys" -> when (path.size) {
                1 -> request.only(
                    true,
                    "GET" to { ok(host.apiKeys().map { ApiKeyJson.from(it) }) },
                    "POST" to { AdminResponse(201, encode(createKey(request))) },
                )
                2 -> request.only(
                    true,
                    "PATCH" to { changeKey(id, request); ok(ApiKeyJson.from(key(id))) },
                    "DELETE" to { key(id); host.revokeApiKey(id); NOTHING },
                )
                else -> request.only(
                    path.size == 3 && path[2] == "regenerate",
                    "POST" to { ok((host.regenerateApiKey(id) ?: throw noKey(id)).let { ApiKeyJson.from(it.record, it.plaintext) }) },
                )
            }
            "webhooks" -> when (path.size) {
                1 -> request.only(
                    true,
                    "GET" to { ok(host.webhooks().map { if (request.caller.readOnly) AdminWebhookJson.withoutSecrets(it) else AdminWebhookJson.from(it) }) },
                    "POST" to { AdminResponse(201, encode(addWebhook(request))) },
                )
                else -> request.only(
                    path.size == 2,
                    "PATCH" to {
                        webhook(id)
                        val on = one(fields(request), "enabled", "a webhook", ::yesNo)
                        host.switchWebhook(id, on)
                        ok(AdminWebhookJson.from(webhook(id)))
                    },
                    "DELETE" to { webhook(id); host.deleteWebhook(id); NOTHING },
                )
            }
            // Reading them takes an API key.
            "messages" -> request.only(
                path.size == 2,
                "DELETE" to {
                    when (host.deleteMessage(id)) {
                        Erased.DONE -> NOTHING
                        Erased.NOT_FOUND -> throw AdminException(404, "There is no message with the ID $id.")
                        Erased.STILL_SENDING -> throw AdminException(409, "This message is still being sent. Try again when that's done.")
                    }
                },
            )
            "stats" -> request.only(path.size == 1, "GET" to { ok(host.stats(range(request))) })
            "tunnel" -> request.only(path.size == 2 && id == "log", "GET" to { ok(LogJson(host.tunnelLog())) })
            "update" -> request.only(
                path.size == 2 && id in setOf("check", "install"),
                "POST" to {
                    if (id == "check") host.checkForUpdate() else host.installUpdate()?.let { throw AdminException(409, it) }
                    accepted(status(request))
                },
            )
            "backup" -> request.only(
                path.size == 1,
                "POST" to { needsFolder(); host.backUp(); accepted(status(request)) },
            )
            else -> throw notFound()
        }
    }

    private suspend fun status(request: AdminRequest) = host.status().copy(connection = request.connection)

    private suspend fun AdminRequest.only(exists: Boolean, vararg methods: Pair<String, suspend () -> AdminResponse>): AdminResponse {
        if (!exists) throw notFound()
        val answer = methods.toMap()[method] ?: throw AdminException(405, "Use ${methods.joinToString(" or ") { it.first }} here.")
        return answer()
    }

    private fun notFound() = AdminException(404, "There is nothing at this address.")

    private inline fun <reified T> encode(value: T) = json.encodeToString(value)
    private inline fun <reified T> ok(value: T) = AdminResponse(200, encode(value))

    /** It has started, but goes on for a while. */
    private inline fun <reified T> accepted(value: T) = AdminResponse(202, encode(value))

    // Settings

    /** Checks everything first, so a request with a mistake changes nothing. */
    private fun changed(before: AdminSettings, request: AdminRequest): AdminSettings {
        val after = fields(request).entries.fold(before) { all, (name, value) ->
            when (name) {
                "startOnBoot" -> all.copy(startOnBoot = yesNo(name, value))
                "port" -> all.copy(ports = all.ports.copy(http = number(name, value, Ports.RANGE)))
                "listenMode" -> all.copy(listenMode = choice(name, value, ListenMode.entries, AdminSettings::nameOf))
                "eventStream" -> all.copy(eventStream = yesNo(name, value))
                "webhooksPhoneOnly" -> all.copy(webhooksPhoneOnly = yesNo(name, value))
                "webhookRetrySeconds" -> all.copy(webhookRetrySeconds = number(name, value, RETRY_SECONDS))
                "webhookRetryHours" -> all.copy(webhookRetryHours = number(name, value, 1..Settings.MAX_RETRY_MAX_HOURS))
                "retentionDays" -> all.copy(retentionDays = number(name, value, RETENTION_DAYS))
                "tunnel" -> all.copy(tunnel = yesNo(name, value))
                "tunnelToken" -> if (value is JsonNull) all.copy(hasTunnelToken = false, newTunnelToken = null) else {
                    val token = AdminSettings.findToken(text(name, value)) ?: throw AdminException(400, "This isn't a complete tunnel token.")
                    all.copy(hasTunnelToken = true, newTunnelToken = token)
                }
                "tunnelHostname" -> throw AdminException(400, "The phone learns its hostname from Cloudflare now, so this isn't a setting any more.")
                "autoUpdate" -> all.copy(autoUpdate = yesNo(name, value))
                "updateFrequency" -> all.copy(updateFrequency = choice(name, value, UpdateFrequency.entries) { it.name.lowercase() })
                "updateWifiOnly" -> all.copy(updateWifiOnly = yesNo(name, value))
                "backup" -> all.copy(backup = yesNo(name, value))
                "backupFrequency" -> all.copy(backupFrequency = choice(name, value, BackupFrequency.entries) { it.name.lowercase() })
                "backupKeep" -> all.copy(backupKeep = number(name, value, 1..MAX_BACKUPS))
                "httpsEnabled", "httpsPort" -> throw AdminException(400, "\"$name\" can only be changed on the phone.")
                "allowTailscale" -> throw AdminException(400, "Tailscale counts as the local network now, so this isn't a setting any more.")
                "httpOnLan" -> throw AdminException(400, "With HTTPS on, plain HTTP only answers on the phone itself now, so this isn't a setting any more.")
                else -> throw AdminException(400, "\"$name\" isn't a setting.")
            }
        }

        after.ports.problem()?.takeIf { before.ports != after.ports }?.let { throw AdminException(400, it) }
        val tunnelWorked = before.tunnel && before.hasTunnelToken
        val tunnelWorks = after.tunnel && after.hasTunnelToken
        if (after.tunnel && !before.tunnel && !tunnelWorks) throw AdminException(400, "The tunnel needs its token first.")
        if (after.listenMode == ListenMode.TUNNEL_ONLY && !tunnelWorks && (tunnelWorked || before.listenMode != after.listenMode)) {
            throw AdminException(409, "\"${ListenMode.TUNNEL_ONLY.label}\" needs the tunnel. Without it, nothing could reach the server.")
        }
        // Whoever comes through it would cut themselves off, with no way back but the phone.
        val cutsTunnel = tunnelWorked && (!tunnelWorks || after.newTunnelToken != null)
        if (request.connection.cloudflare && cutsTunnel) {
            throw AdminException(409, "This would cut the connection you're using. Do it on the phone, or from its local network.")
        }
        if ((after.backup && !before.backup) || (after.autoUpdate && !before.autoUpdate)) needsFolder()
        return after
    }

    /** The phone's owner has to choose it, because Android only lets people at the phone do that. */
    private fun needsFolder() {
        if (!host.hasBackupFolder) {
            throw AdminException(409, "Somebody has to choose a folder for backups on the phone first, under Settings > Backup & restore.")
        }
    }

    // API keys

    private suspend fun key(id: String) = host.apiKeys().firstOrNull { it.id == id } ?: throw noKey(id)
    private fun noKey(id: String) = AdminException(404, "There is no API key with the ID $id.")

    private suspend fun createKey(request: AdminRequest): ApiKeyJson {
        val fields = fields(request)
        fields.keys.firstOrNull { it !in setOf("name", "scopes") + LIMITS }?.let { throw AdminException(400, "\"$it\" isn't part of a new API key.") }
        val name = text("name", fields["name"] ?: throw AdminException(400, "\"name\" is missing."))
        val scopes = fields["scopes"]?.let { scopes("scopes", it) } ?: Scope.NEW_KEY
        return try {
            host.createApiKey(name, scopes, request.caller, limits(fields)).let { ApiKeyJson.from(it.record, it.plaintext) }
        } catch (e: IllegalArgumentException) {
            throw AdminException(400, e.message.orEmpty() + ".")
        }
    }

    private suspend fun changeKey(id: String, request: AdminRequest) {
        key(id)
        var enabled: Boolean? = null
        var scopes: Set<Scope>? = null
        val fields = fields(request)
        for ((name, value) in fields) when (name) {
            "enabled" -> enabled = yesNo(name, value)
            "scopes" -> scopes = scopes(name, value)
            in LIMITS -> Unit
            else -> throw AdminException(400, "\"$name\" isn't something you can change about an API key.")
        }
        host.changeApiKey(id, enabled, scopes, request.caller, if (fields.keys.any { it in LIMITS }) limits(fields) else null)
    }

    /** What the request wants to be different about the limits. Fields that aren't there stay as they are. */
    private fun limits(fields: JsonObject): (SendLimits) -> SendLimits {
        val countries = fields["countries"]?.let { countries("countries", it) }
        val parts = fields["maxParts"]?.let { number("maxParts", it, SendLimits.PARTS) }
        val perMinute = fields["ratePerMinute"]?.let { number("ratePerMinute", it, SendLimits.PER_MINUTE) }
        val perDay = fields["ratePerDay"]?.let { number("ratePerDay", it, SendLimits.PER_DAY) }
        return { old ->
            SendLimits(
                if ("countries" in fields) countries else old.countries,
                parts ?: old.maxParts, perMinute ?: old.ratePerMinute, perDay ?: old.ratePerDay,
            )
        }
    }

    /** Null means every country. An empty list could be meant as all or as none, so it's neither. */
    private fun countries(name: String, value: JsonElement): Set<String>? {
        if (value is JsonNull) return null
        val codes = (value as? JsonArray)?.map { text(name, it).uppercase() }?.takeIf { it.isNotEmpty() }
            ?: throw AdminException(400, "\"$name\" has to be a list of country codes, or null for every country.")
        codes.firstOrNull { !Countries.exists(it) }?.let { throw AdminException(400, "\"$it\" isn't a country code. Use two letters, such as PH or US.") }
        return codes.toSet()
    }

    private fun scopes(name: String, value: JsonElement): Set<Scope> {
        val names = (value as? JsonArray)?.map { text(name, it) } ?: throw AdminException(400, "\"$name\" has to be a list.")
        names.firstOrNull { Scope.fromWire(it) == null }?.let {
            throw AdminException(400, "\"$it\" isn't a scope. There are ${Scope.entries.joinToString { s -> s.wire }}.")
        }
        val scopes = names.mapNotNull(Scope::fromWire).toSet()
        if (scopes.isEmpty()) throw AdminException(400, "An API key needs at least one scope.")
        if (Scope.SEND_SHORTCODE in scopes && Scope.SEND !in scopes) {
            throw AdminException(400, "\"${Scope.SEND_SHORTCODE.wire}\" needs \"${Scope.SEND.wire}\" too.")
        }
        return scopes
    }

    // Webhooks

    private suspend fun webhook(id: String) =
        host.webhooks().firstOrNull { it.id == id } ?: throw AdminException(404, "There is no webhook with the ID $id.")

    private suspend fun addWebhook(request: AdminRequest): AdminWebhookJson {
        val wanted = try {
            json.decodeFromJsonElement<CreateWebhookRequest>(fields(request))
        } catch (_: IllegalArgumentException) {
            throw AdminException(400, "A webhook needs a \"url\", and can have \"events\", \"secret\", \"headers\" and \"insecure\".")
        }
        wanted.problem()?.let { throw AdminException(400, it) }
        val (hook, secret) = host.addWebhook(wanted, request.caller)
        return AdminWebhookJson.from(hook, secret)
    }

    // Reading requests

    private fun range(request: AdminRequest): Range {
        val given = request.query["range"] ?: return Range.DAY
        return Range.entries.firstOrNull { it.name.lowercase() == given }
            ?: throw AdminException(400, "\"range\" has to be ${Range.entries.joinToString(" or ") { it.name.lowercase() }}.")
    }

    private fun fields(request: AdminRequest): JsonObject = try {
        json.parseToJsonElement(request.body) as? JsonObject
    } catch (_: SerializationException) {
        null
    } ?: throw AdminException(400, "The request needs a JSON object.")

    /** The only field there may be. */
    private fun <T> one(fields: JsonObject, name: String, what: String, read: (String, JsonElement) -> T): T {
        fields.keys.firstOrNull { it != name }?.let { throw AdminException(400, "\"$it\" isn't something you can change about $what.") }
        return read(name, fields[name] ?: throw AdminException(400, "\"$name\" is missing."))
    }

    private fun text(name: String, value: JsonElement) =
        (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw AdminException(400, "\"$name\" has to be text.")

    private fun yesNo(name: String, value: JsonElement) =
        (value as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: throw AdminException(400, "\"$name\" has to be true or false.")

    private fun number(name: String, value: JsonElement, range: IntRange) =
        (value as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull?.takeIf { it in range }
            ?: throw AdminException(400, "\"$name\" has to be a number from ${range.first} to ${range.last}.")

    private fun <T> choice(name: String, value: JsonElement, all: List<T>, nameOf: (T) -> String): T =
        text(name, value).let { given -> all.firstOrNull { nameOf(it) == given } }
            ?: throw AdminException(400, "\"$name\" has to be ${all.joinToString(" or ", transform = nameOf)}.")

    /** Without `https://` and what follows the name, which people copy with it. */
    private companion object {
        val NOTHING = AdminResponse(204, "")

        /** The fields of an API key that are its [SendLimits]. */
        val LIMITS = setOf("countries", "maxParts", "ratePerMinute", "ratePerDay")
        val RETRY_SECONDS = 10..99_999
        val RETENTION_DAYS = 0..99_999
        const val MAX_BACKUPS = 100
    }
}
