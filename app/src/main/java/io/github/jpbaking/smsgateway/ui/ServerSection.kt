package io.github.jpbaking.smsgateway.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.data.TunnelMode
import io.github.jpbaking.smsgateway.design.Muted
import io.github.jpbaking.smsgateway.design.RadioOption
import io.github.jpbaking.smsgateway.design.SwitchRow
import io.github.jpbaking.smsgateway.design.Symbol
import io.github.jpbaking.smsgateway.design.Wrong
import io.github.jpbaking.smsgateway.net.ListenMode
import io.github.jpbaking.smsgateway.service.GatewayService

/**
 * The Server page: who can connect, ports and HTTPS in one card, so HTTP and HTTPS are edited (and
 * restarted) together, then the HTTPS certificate.
 */
@Composable
fun ServerSection(app: GatewayApp, running: Boolean) {
    // Bumped after the certificate changes, to re-read it.
    var certVersion by remember { mutableIntStateOf(0) }
    val material = remember(certVersion) { app.settings.tlsMaterial() }
    val source = remember(certVersion) { app.settings.tlsSource }

    ServerOptions(app, running, hasCertificate = material != null)
    val settings = app.settings
    val context = LocalContext.current
    // The admin page may use it too, even while the server doesn't.
    val shared = settings.adminHttps && settings.adminTlsSource == null
    CertificateCard(
        material, source,
        inUse = running && settings.httpsEnabled,
        restarts = "The server restarts to use it. Clients that trust or pin the old certificate need the new one." +
            if (shared && settings.adminEnabled) " So does whoever opens the admin page, which uses it too." else "",
        needed = when {
            settings.httpsEnabled -> "Turn HTTPS off to remove the certificate."
            shared -> "The admin page uses it. To remove it, first turn HTTPS off there, or give it a certificate of its own."
            else -> null
        },
        onSave = { built, from ->
            settings.saveTls(built, from)
            if (running && settings.httpsEnabled) GatewayService.restart(context) else GatewayService.syncAdmin(context)
            certVersion++
        },
        onRemove = {
            settings.clearTls()
            GatewayService.syncAdmin(context)
            certVersion++
        },
    )
}

/** Why plain HTTP stays on with HTTPS, and who can reach it. */
@Composable
private fun PlainHttpExplainer(httpOnLan: Boolean) {
    Muted(
        "Plain HTTP is still needed with HTTPS on: HTTPS and the Cloudflare Tunnel connect to it on this " +
            "phone. " + if (httpOnLan) {
                "Because \"Also allow plain HTTP from other devices\" is on, other devices can reach it too."
            } else {
                "Other devices can't reach it unless \"Also allow plain HTTP from other devices\" is on."
            },
    )
}

@Composable
private fun ServerOptions(app: GatewayApp, running: Boolean, hasCertificate: Boolean) {
    val context = LocalContext.current
    val settings = app.settings
    var editing by rememberSaveable { mutableStateOf(false) }
    var port by rememberSaveable { mutableStateOf(settings.port.toString()) }
    var httpsEnabled by rememberSaveable { mutableStateOf(settings.httpsEnabled) }
    var httpsPort by rememberSaveable { mutableStateOf(settings.httpsPort.toString()) }
    var httpOnLan by rememberSaveable { mutableStateOf(settings.httpOnLan) }
    var listenMode by rememberSaveable { mutableStateOf(settings.listenMode) }
    var allowTailscale by rememberSaveable { mutableStateOf(settings.allowTailscale) }
    var pending by remember { mutableStateOf<PendingChange?>(null) }
    // Read when the form opens or closes: the tunnel is set up on another page, and reading the
    // token means decrypting it.
    val tunnelReady = remember(editing) { app.tunnel.isBundled && settings.tunnelReady }

    fun reset() {
        listenMode = settings.listenMode
        allowTailscale = settings.allowTailscale
        port = settings.port.toString()
        httpsEnabled = settings.httpsEnabled
        httpsPort = settings.httpsPort.toString()
        httpOnLan = settings.httpOnLan
    }

    EditableSection(
        title = "Server",
        symbol = Symbol.PEOPLE,
        editing = editing,
        onEditingChange = { editing = it },
        dirty = port != settings.port.toString() ||
            httpsEnabled != settings.httpsEnabled ||
            httpsPort != settings.httpsPort.toString() ||
            httpOnLan != settings.httpOnLan ||
            listenMode != settings.listenMode ||
            allowTailscale != settings.allowTailscale,
        onDiscard = ::reset,
        onSave = save@{
            val newPort = port.toIntOrNull()?.takeIf { it in 1024..65535 }
                ?: return@save "The HTTP port must be between 1024 and 65535."
            val newHttpsPort = if (httpsEnabled) {
                httpsPort.toIntOrNull()?.takeIf { it in 1024..65535 }
                    ?: return@save "The HTTPS port must be between 1024 and 65535."
            } else {
                settings.httpsPort
            }
            settings.ports.copy(
                http = newPort,
                https = newHttpsPort.takeIf { httpsEnabled },
                adminHttps = settings.adminHttpsPort.takeIf { settings.adminEnabled && settings.adminOnLan && settings.adminHttpsIf(httpsEnabled) },
            ).problem()?.let { return@save it }
            if (httpsEnabled && !hasCertificate) return@save "Set up a certificate below before turning HTTPS on."
            if (listenMode == ListenMode.TUNNEL_ONLY && !tunnelReady) {
                return@save "\"${ListenMode.TUNNEL_ONLY.label}\" needs the Cloudflare Tunnel. Turn it on and add its " +
                    "token under Connect → Cloudflare Tunnel, or pick \"${ListenMode.LAN.label}\"."
            }
            // Nothing outside this phone connects directly in "Tunnel only", so there are no other devices to allow.
            val newHttpOnLan = httpOnLan && listenMode != ListenMode.TUNNEL_ONLY

            // What changes for clients, for the confirmation.
            val effects = buildList {
                if (listenMode != settings.listenMode) {
                    add(
                        when (listenMode) {
                            ListenMode.TUNNEL_ONLY -> "Only the Cloudflare Tunnel and apps on this phone (localhost) " +
                                "can connect. Devices on Wi-Fi lose access, and HTTPS isn't served."
                            ListenMode.LAN -> "Only devices on the local network can connect, plus the Cloudflare " +
                                "Tunnel. Connections over mobile data or from public addresses are refused."
                            ListenMode.ANYWHERE -> "Anything that can reach this phone can connect, which can " +
                                "include the internet. Only the API key protects it."
                        },
                    )
                }
                if (allowTailscale != settings.allowTailscale && listenMode == ListenMode.LAN) {
                    add(
                        if (allowTailscale) {
                            "Addresses in 100.64.0.0/10 (Tailscale) are let in."
                        } else {
                            "Addresses in 100.64.0.0/10 (Tailscale) are refused."
                        },
                    )
                }
                if (newPort != settings.port) {
                    add("Plain HTTP moves from port ${settings.port} to $newPort.")
                    if (settings.tunnelEnabled && settings.tunnelMode == TunnelMode.TOKEN) {
                        add("In the Cloudflare dashboard, point your tunnel at http://localhost:$newPort.")
                    }
                }
                if (httpsEnabled && !settings.httpsEnabled) add("HTTPS starts on port $newHttpsPort.")
                if (!httpsEnabled && settings.httpsEnabled) add("HTTPS stops; clients using https:// lose access.")
                if (httpsEnabled && settings.httpsEnabled && newHttpsPort != settings.httpsPort) {
                    add("HTTPS moves from port ${settings.httpsPort} to $newHttpsPort.")
                }
                val adminBefore = settings.adminHttps
                val adminAfter = settings.adminHttpsIf(httpsEnabled)
                if (settings.adminEnabled && settings.adminOnLan && adminAfter != adminBefore) {
                    add(
                        "The admin page goes along with it: the local network then opens it with " +
                            if (adminAfter) "https:// on port ${settings.adminHttpsPort}." else "http:// on port ${settings.adminPort}, not encrypted.",
                    )
                }
                val lanBefore = !settings.httpsEnabled || settings.httpOnLan
                val lanAfter = !httpsEnabled || newHttpOnLan
                if (lanBefore && !lanAfter) add("Plain HTTP stops answering other devices (the tunnel still works).")
                if (!lanBefore && lanAfter) add("Plain HTTP answers other devices again.")
            }
            val commit = {
                settings.port = newPort
                settings.httpsEnabled = httpsEnabled
                settings.httpsPort = newHttpsPort
                settings.httpOnLan = newHttpOnLan
                settings.listenMode = listenMode
                settings.allowTailscale = allowTailscale
                // The admin page uses HTTPS too, also while the server is stopped.
                if (running && effects.isNotEmpty()) GatewayService.restart(context) else GatewayService.syncAdmin(context)
                editing = false
                reset()
            }
            if (running && effects.isNotEmpty()) {
                pending = PendingChange(
                    title = "Restart the server?",
                    text = (effects + "The server restarts to apply this.").joinToString("\n\n"),
                    confirmLabel = "Restart",
                    commit = commit,
                )
            } else {
                commit()
            }
            null
        },
        view = {
            ValueRow("Who can connect", settings.listenMode.label)
            Muted(settings.listenMode.detail)
            if (settings.listenMode == ListenMode.TUNNEL_ONLY && !tunnelReady) {
                Wrong(
                    "The Cloudflare Tunnel is off or has no token, so only apps on this phone can reach " +
                        "the API. Set up the tunnel under Connect → Cloudflare Tunnel, or tap Edit and pick " +
                        "\"${ListenMode.LAN.label}\".",
                )
            }
            if (settings.listenMode == ListenMode.LAN) {
                ValueRow("Tailscale addresses", if (settings.allowTailscale) "Allowed" else "Refused")
            }
            HorizontalDivider()
            ValueRow("HTTP port", settings.port.toString(), monospace = true)
            if (settings.httpsEnabled && settings.listenMode != ListenMode.TUNNEL_ONLY) {
                ValueRow("Plain HTTP from other devices", if (settings.httpOnLan) "Allowed" else "Blocked")
                PlainHttpExplainer(settings.httpOnLan)
            }
            HorizontalDivider()
            ValueRow("Serve HTTPS", onOff(settings.httpsEnabled))
            if (settings.httpsEnabled && settings.listenMode == ListenMode.TUNNEL_ONLY) {
                Muted(
                    "Not served while no other device can connect: Cloudflare already encrypts the tunnel.",
                )
            } else if (settings.httpsEnabled) {
                ValueRow("HTTPS port", settings.httpsPort.toString(), monospace = true)
            } else {
                Muted(
                    "Turn on HTTPS to encrypt API keys and messages on the network.",
                )
            }
        },
        edit = {
            Text("Who can connect", style = MaterialTheme.typography.titleSmall)
            Column {
                ListenMode.entries.forEach { m ->
                    // Without a tunnel, "Tunnel only" would leave only apps on this phone able to reach the server.
                    val available = m != ListenMode.TUNNEL_ONLY || tunnelReady
                    RadioOption(
                        selected = listenMode == m,
                        title = m.label,
                        detail = if (available) {
                            m.detail
                        } else {
                            "Not available: turn on the Cloudflare Tunnel and add its token under " +
                                "Connect → Cloudflare Tunnel first."
                        },
                        enabled = available,
                    ) {
                        listenMode = m
                        if (m == ListenMode.TUNNEL_ONLY) httpOnLan = false
                    }
                }
            }
            if (listenMode == ListenMode.LAN) {
                SwitchRow(
                    "Also allow Tailscale addresses",
                    allowTailscale,
                    { allowTailscale = it },
                    detail = "100.64.0.0/10. Leave off unless you use Tailscale: mobile carriers use the same range.",
                )
            }
            HorizontalDivider()
            OutlinedTextField(
                value = port,
                onValueChange = { port = digits(it) },
                label = { Text("HTTP port") },
                supportingText = { Text("1024 to 65535") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            if (listenMode == ListenMode.TUNNEL_ONLY) {
                // Locked off: in "Tunnel only" no other device connects, over HTTP or anything else.
                SwitchRow(
                    "Also allow plain HTTP from other devices",
                    checked = false,
                    onCheckedChange = {},
                    detail = "Off in \"${ListenMode.TUNNEL_ONLY.label}\", where no other device can connect. " +
                        "To let other devices in, set \"Who can connect\" to at least \"${ListenMode.LAN.label}\".",
                    enabled = false,
                )
            } else if (httpsEnabled) {
                SwitchRow(
                    "Also allow plain HTTP from other devices",
                    httpOnLan,
                    { httpOnLan = it },
                )
                PlainHttpExplainer(httpOnLan)
            }
            HorizontalDivider()
            SwitchRow(
                "Serve HTTPS",
                httpsEnabled,
                { httpsEnabled = it },
                detail = "Encrypts API keys and messages on the network.",
            )
            if (httpsEnabled) {
                OutlinedTextField(
                    value = httpsPort,
                    onValueChange = { httpsPort = digits(it) },
                    label = { Text("HTTPS port") },
                    supportingText = { Text("1024 to 65535, different from the HTTP port") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
        },
    )
    PendingChangeDialog(pending) { pending = null }
}
