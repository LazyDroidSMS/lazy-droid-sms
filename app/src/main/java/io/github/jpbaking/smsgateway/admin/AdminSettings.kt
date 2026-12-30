package io.github.jpbaking.smsgateway.admin

import io.github.jpbaking.smsgateway.backup.BackupFrequency
import io.github.jpbaking.smsgateway.data.Ports
import io.github.jpbaking.smsgateway.net.ListenMode
import io.github.jpbaking.smsgateway.updater.UpdateFrequency

/** The settings of the gateway that the admin port shows, and most of which it can change. */
data class AdminSettings(
    val startOnBoot: Boolean,
    val ports: Ports,
    val listenMode: ListenMode,
    val httpsEnabled: Boolean,
    val httpsPort: Int,
    val eventStream: Boolean,
    val webhooksPhoneOnly: Boolean,
    val webhookRetrySeconds: Int,
    val webhookRetryHours: Int,
    val retentionDays: Int,
    val tunnel: Boolean,
    val hasTunnelToken: Boolean,
    /** Only when somebody changes it. Reading the settings never gives it away. */
    val newTunnelToken: String? = null,
    /** Can't be changed: it comes from Cloudflare. */
    val tunnelHostname: String,
    val autoUpdate: Boolean,
    val updateFrequency: UpdateFrequency,
    val updateWifiOnly: Boolean,
    val backup: Boolean,
    val backupFrequency: BackupFrequency,
    val backupKeep: Int,
) {
    fun toJson() = AdminSettingsJson(
        startOnBoot = startOnBoot, port = ports.http, listenMode = nameOf(listenMode), httpsEnabled = httpsEnabled, httpsPort = httpsPort,
        eventStream = eventStream, webhooksPhoneOnly = webhooksPhoneOnly,
        webhookRetrySeconds = webhookRetrySeconds, webhookRetryHours = webhookRetryHours, retentionDays = retentionDays,
        tunnel = tunnel, hasTunnelToken = hasTunnelToken, tunnelHostname = tunnelHostname,
        autoUpdate = autoUpdate, updateFrequency = updateFrequency.name.lowercase(), updateWifiOnly = updateWifiOnly,
        backup = backup, backupFrequency = backupFrequency.name.lowercase(), backupKeep = backupKeep,
    )

    companion object {
        fun nameOf(mode: ListenMode) = when (mode) {
            ListenMode.TUNNEL_ONLY -> "tunnel"
            ListenMode.LAN -> "local"
            ListenMode.ANYWHERE -> "anywhere"
        }

        /** The token alone. The dashboard shows it as part of a command, which people paste as a whole. */
        fun findToken(text: String): String? = Regex("eyJ[A-Za-z0-9+/_-]{20,}={0,2}").find(text)?.value
    }
}
