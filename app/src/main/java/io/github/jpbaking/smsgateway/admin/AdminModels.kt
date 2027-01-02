package io.github.jpbaking.smsgateway.admin

import io.github.jpbaking.smsgateway.data.AdminKeyEntity
import io.github.jpbaking.smsgateway.data.ApiKeyEntity
import io.github.jpbaking.smsgateway.data.SendLimits
import io.github.jpbaking.smsgateway.data.WebhookEntity
import io.github.jpbaking.smsgateway.server.HeaderDto
import io.github.jpbaking.smsgateway.server.WebhookDto
import io.github.jpbaking.smsgateway.sms.SimInfo
import kotlinx.serialization.Serializable

// What the admin port sends, as documented in docs/admin-api.md. Times are milliseconds since 1970.

/**
 * What this version can do, for clients that are newer than the phone. Add a name with every new part of the API, and
 * never take one away.
 */
val ADMIN_FEATURES = listOf("settings", "keys", "webhooks", "stats", "tunnel-log", "update", "backup", "delete-messages", "tunnel-routes", "send-limits", "read-only-keys")

@Serializable
data class AdminErrorJson(val error: String)

@Serializable
data class AdminStatusJson(
    /** The phone's clock. */
    val time: Long,
    val version: String,
    val features: List<String>,
    val connection: ConnectionJson,
    val server: ServerJson,
    val phone: PhoneJson,
    val sims: List<SimInfo>,
    val tunnel: TunnelJson,
    val today: TodayJson,
    val usage: UsageJson,
    val apiKeys: Int,
    val webhooks: Int,
    /** Apps that follow the event stream right now. */
    val listeners: Int,
    val backup: BackupJson,
    val update: UpdateJson,
    val problems: List<ProblemJson>,
)

/** How this request got here. */
@Serializable
data class ConnectionJson(
    val cloudflare: Boolean = false,
    /** Whether Cloudflare Access let it through. */
    val access: Boolean = false,
    /** The name of the admin key. */
    val key: String = "",
    /** Whether that key can only read. */
    val readOnly: Boolean = false,
)

@Serializable
data class ServerJson(
    /** `running`, `stopped` or `failed`. */
    val state: String,
    val problem: String?,
    val port: Int,
    /** Null while the server doesn't serve HTTPS. */
    val httpsPort: Int?,
    val addresses: List<AddressJson>,
)

/** [from] is `internet` or `local`. */
@Serializable
data class AddressJson(val from: String, val url: String)

@Serializable
data class PhoneJson(
    val model: String,
    val android: String,
    val batteryPercent: Int?,
    val charging: Boolean?,
    val batteryCelsius: Double?,
)

@Serializable
data class TunnelJson(
    /** `off`, `connecting`, `connected` or `problem`. */
    val state: String,
    val problem: String?,
    val connections: Int,
    /** The public hostnames of the API and of the admin page, as Cloudflare has told the tunnel. Null without one. */
    val apiHostname: String? = null,
    val adminHostname: String? = null,
)

/** Texts since midnight on the phone. */
@Serializable
data class TodayJson(val received: Int, val sent: Int, val failed: Int, val onTheWay: Int, val bySim: List<SimTextsJson>)

@Serializable
data class SimTextsJson(val slot: Int?, val received: Int, val sent: Int)

/** What the app itself needs right now, with the tunnel. */
@Serializable
data class UsageJson(
    /** Of all cores together, since the last time somebody asked. Null the first time. */
    val cpuPercent: Double?,
    val memoryBytes: Long,
    val phoneMemoryBytes: Long,
    val phoneFreeMemoryBytes: Long,
    /** Null if Android doesn't say. */
    val diskBytes: Long?,
    val phoneDiskBytes: Long,
    val phoneFreeDiskBytes: Long,
)

@Serializable
data class BackupJson(
    /** Whether somebody has chosen a folder on the phone, and the app may still write to it. */
    val folder: Boolean,
    val folderName: String?,
    val running: Boolean,
    val lastAt: Long?,
    val lastFile: String?,
    val problem: String?,
)

@Serializable
data class UpdateJson(
    /** `idle`, `checking`, `downloading` or `installing`. */
    val activity: String,
    val percent: Int?,
    /** The newer version, or null if there is none or nobody has looked. */
    val available: String?,
    val notesUrl: String?,
    /** Whether it installs without anybody at the phone. */
    val alone: Boolean,
    val checkedAt: Long?,
    val problem: String?,
)

/** [id] stays the same in later versions, the [message] may not. */
@Serializable
data class ProblemJson(val id: String, val message: String)

@Serializable
data class AdminSettingsJson(
    val startOnBoot: Boolean,
    val port: Int,
    val listenMode: String,
    /** Always, since 1.8.0. Only here because older clients need it. */
    val allowTailscale: Boolean = true,
    val httpsEnabled: Boolean,
    val httpsPort: Int,
    /** Never with HTTPS, since 1.8.0. Only here because older clients may look for it. */
    val httpOnLan: Boolean = false,
    val eventStream: Boolean,
    val webhooksPhoneOnly: Boolean,
    val webhookRetrySeconds: Int,
    val webhookRetryHours: Int,
    val retentionDays: Int,
    val tunnel: Boolean,
    val hasTunnelToken: Boolean,
    /** Read only since 1.8.0, and the same as `tunnel.apiHostname` of the status. Only here because older clients need it. */
    val tunnelHostname: String,
    val autoUpdate: Boolean,
    val updateFrequency: String,
    val updateWifiOnly: Boolean,
    val backup: Boolean,
    val backupFrequency: String,
    val backupKeep: Int,
)

@Serializable
data class ApiKeyJson(
    val id: String,
    val name: String,
    /** How the key starts. */
    val prefix: String,
    val scopes: List<String>,
    val enabled: Boolean,
    val needsReview: Boolean,
    val createdAt: Long,
    val lastUsedAt: Long?,
    /** ISO codes, or null for every country. This and the next three are its sending limits, with 0 for none. */
    val countries: List<String>?,
    val maxParts: Int,
    val ratePerMinute: Int,
    val ratePerDay: Int,
    /** The key itself. Only in the answer that creates it. */
    val key: String? = null,
) {
    companion object {
        fun from(k: ApiKeyEntity, plaintext: String? = null) = ApiKeyJson(
            k.id, k.name, k.keyPrefix, k.scopeSet().map { it.wire }, k.enabled, k.needsReview, k.createdAt, k.lastUsedAt,
            SendLimits.of(k).countries?.toList(), k.maxParts, k.ratePerMinute, k.ratePerDay, plaintext,
        )
    }
}

@Serializable
data class AdminWebhookJson(
    val id: String,
    val url: String,
    val events: List<String>,
    val headers: List<HeaderDto>,
    val insecure: Boolean,
    val enabled: Boolean,
    val createdAt: Long,
    /** `api`, `admin`, `phone` or `unknown`. */
    val createdVia: String,
    /** The name of the key that added it. */
    val createdBy: String?,
    /** What signs the deliveries. Only in the answer that creates the webhook. */
    val secret: String? = null,
) {
    companion object {
        fun from(w: WebhookEntity, secret: String? = null) = AdminWebhookJson(
            w.id, w.url, w.eventNames(),
            w.storedHeaders().map { HeaderDto(it.key, if (it.isSecret) WebhookDto.MASK else it.value, it.isSecret) },
            w.insecure, w.enabled, w.createdAt, w.createdVia, w.createdByKeyName, secret,
        )

        /** For a read-only key. Many services put the secret into the address, and headers can have one that isn't marked. */
        fun withoutSecrets(w: WebhookEntity) = from(w).let { all ->
            all.copy(url = onlyHost(all.url), headers = all.headers.map { it.copy(value = WebhookDto.MASK) })
        }

        /** `https://example.com/\u2026`, without a user name, path or query. */
        internal fun onlyHost(url: String): String {
            val (scheme, user, host, rest) = ADDRESS.matchEntire(url)?.destructured ?: return "\u2026"
            return if (user.isEmpty() && rest in setOf("", "/")) url else "$scheme$host/\u2026"
        }

        private val ADDRESS = Regex("(https?://)([^/?#\\\\]*@)?([^/?#@\\\\]+)(.*)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    }
}

@Serializable
data class StatsJson(
    val range: String,
    val columns: List<StatsColumnJson>,
    val received: Int,
    val sent: Int,
    val delivered: Int,
    val failed: Int,
    val onTheWay: Int,
    val parts: Int,
    val byKey: List<TallyJson>,
    val bySim: List<SimTextsJson>,
    val failures: List<TallyJson>,
    /** Messages are kept for so many days, 0 for ever. Older ones aren't counted. */
    val retentionDays: Int,
)

/** One hour or day, by the phone's clock. [name] says which, and [short] fits below a chart. */
@Serializable
data class StatsColumnJson(
    val start: Long,
    val name: String,
    val short: String,
    val received: Int,
    val sent: Int,
    val failed: Int,
    val parts: Int,
    val cpuPercent: Double?,
    val memoryBytes: Double?,
    val diskBytes: Double?,
)

@Serializable
data class TallyJson(val name: String?, val count: Int)

@Serializable
data class LogJson(val lines: List<String>)

/** The admin key that a request came with. */
class AdminCaller(val id: String, val name: String, val readOnly: Boolean = false) {
    constructor(key: AdminKeyEntity) : this(key.id, key.name, key.readOnly)
}
