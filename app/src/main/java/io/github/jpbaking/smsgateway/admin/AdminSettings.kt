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
    val allowTailscale: Boolean,
    val httpsEnabled: Boolean,
    val httpsPort: Int,
    val httpOnLan: Boolean,
    val eventStream: Boolean,
    val webhooksPhoneOnly: Boolean,
    val webhookRetrySeconds: Int,
    val webhookRetryHours: Int,
    val retentionDays: Int,
    val tunnel: Boolean,
    val hasTunnelToken: Boolean,
    /** Only when somebody changes it. Reading the settings never gives it away. */
    val newTunnelToken: String? = null,
    val tunnelHostname: String,
    val autoUpdate: Boolean,
    val updateFrequency: UpdateFrequency,
    val updateWifiOnly: Boolean,
    val backup: Boolean,
    val backupFrequency: BackupFrequency,
    val backupKeep: Int,
) {
    fun toJson() = AdminSettingsJson(
        startOnBoot, ports.http, nameOf(listenMode), allowTailscale, httpsEnabled, httpsPort, httpOnLan,
        eventStream, webhooksPhoneOnly, webhookRetrySeconds, webhookRetryHours, retentionDays,
        tunnel, hasTunnelToken, tunnelHostname,
        autoUpdate, updateFrequency.name.lowercase(), updateWifiOnly,
        backup, backupFrequency.name.lowercase(), backupKeep,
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
