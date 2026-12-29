package io.github.jpbaking.smsgateway.server

import io.github.jpbaking.smsgateway.data.SecretBox
import io.github.jpbaking.smsgateway.data.Settings
import io.github.jpbaking.smsgateway.data.StoredHeader
import io.github.jpbaking.smsgateway.data.WebhookEntity
import io.github.jpbaking.smsgateway.webhook.WebhookEvent
import java.net.URI
import java.util.UUID

private const val MAX_HEADERS = 20

// RFC 9110 token characters.
private val HEADER_NAME = Regex("^[!#$%&'*+.^_`|~0-9A-Za-z-]+$")

private val RESERVED_HEADERS = setOf("content-type", "content-length", "host", "connection", "transfer-encoding")

/** Says what is wrong with the webhook, or null if it's fine. */
internal fun CreateWebhookRequest.problem(): String? {
    val scheme = runCatching { URI(url).scheme?.lowercase() }.getOrNull()
    if (scheme != "http" && scheme != "https") return "'url' must be an http(s) URL"
    val unknown = events.orEmpty().filter { WebhookEvent.fromWireName(it) == null }
    if (events?.isEmpty() == true || unknown.isNotEmpty()) {
        return "Unknown events: $unknown. Valid: ${WebhookEvent.entries.map { it.wireName }}"
    }
    return problemOf(headers.orEmpty())
}

private fun problemOf(headers: List<HeaderInput>): String? {
    if (headers.size > MAX_HEADERS) return "At most $MAX_HEADERS headers are allowed"
    val seen = mutableSetOf<String>()
    for (h in headers) {
        val key = h.key.trim()
        if (!HEADER_NAME.matches(key)) return "Invalid header name: '${h.key}'"
        val lower = key.lowercase()
        if (lower in RESERVED_HEADERS || lower.startsWith("x-gateway-")) {
            return "Header '$key' is set by the gateway and can't be overridden"
        }
        if (!seen.add(lower)) return "Duplicate header: '$key'"
        if (h.value.any { it == '\r' || it == '\n' }) return "Header '$key' contains a line break"
    }
    return null
}

/** As it's stored: with secrets encrypted, every event unless told otherwise, and a secret of its own if none was given. */
internal fun CreateWebhookRequest.toEntity(keyId: String?, keyName: String, via: String) = WebhookEntity(
    id = UUID.randomUUID().toString(),
    url = url,
    events = (events ?: WebhookEvent.entries.map { it.wireName }).joinToString(","),
    secret = SecretBox.encrypt(secret?.takeIf { it.isNotBlank() } ?: Settings.randomToken()),
    createdAt = System.currentTimeMillis(),
    headers = StoredHeader.encode(
        headers.orEmpty().map {
            StoredHeader(it.key.trim(), if (it.isSecret) SecretBox.encrypt(it.value) else it.value, it.isSecret)
        },
    ),
    insecure = insecure,
    createdByKeyId = keyId,
    createdByKeyName = keyName,
    createdVia = via,
)
