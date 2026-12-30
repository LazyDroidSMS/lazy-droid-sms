package io.github.jpbaking.smsgateway.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jpbaking.smsgateway.BuildConfig
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.data.Settings
import io.github.jpbaking.smsgateway.data.TunnelMode
import io.github.jpbaking.smsgateway.design.Muted
import io.github.jpbaking.smsgateway.design.RadioOption
import io.github.jpbaking.smsgateway.design.Section
import io.github.jpbaking.smsgateway.design.SwitchRow
import io.github.jpbaking.smsgateway.design.Symbol
import io.github.jpbaking.smsgateway.design.Wrong
import io.github.jpbaking.smsgateway.net.ListenMode
import io.github.jpbaking.smsgateway.service.GatewayService
import io.github.jpbaking.smsgateway.service.ServerState
import io.github.jpbaking.smsgateway.tunnel.Route
import io.github.jpbaking.smsgateway.tunnel.TunnelState
import io.github.jpbaking.smsgateway.tunnel.ofAdmin
import io.github.jpbaking.smsgateway.tunnel.ofApi

/** Settings and status for the built-in Cloudflare Tunnel, which makes the API reachable from the internet. */
@Composable
fun TunnelSection(app: GatewayApp, port: Int) {
    val tunnel = app.tunnel
    if (!tunnel.isBundled) {
        Section("Cloudflare Tunnel", Symbol.CLOUD) {
            Wrong(
                "This build doesn't include cloudflared for this phone's processor, so the tunnel isn't available.",
            )
        }
        return
    }
    TunnelSettings(app, port)
    TunnelLogCard(app)
}

@Composable
private fun TunnelSettings(app: GatewayApp, port: Int) {
    val tunnel = app.tunnel
    val settings = app.settings
    val state by tunnel.state.collectAsStateWithLifecycle()
    val quickUrl by tunnel.quickUrl.collectAsStateWithLifecycle()

    var editing by rememberSaveable { mutableStateOf(false) }
    var enabled by rememberSaveable { mutableStateOf(settings.tunnelEnabled) }
    var mode by rememberSaveable { mutableStateOf(settings.tunnelMode) }
    var tokenText by remember { mutableStateOf("") }
    val routes by tunnel.routes.collectAsStateWithLifecycle()
    // Bumped when the saved token changes, to re-read it.
    var tokenVersion by remember { mutableIntStateOf(0) }
    val hasToken = remember(tokenVersion) { !settings.tunnelToken.isNullOrBlank() }
    var pending by remember { mutableStateOf<PendingChange?>(null) }
    var confirmRemoveToken by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val serverState by GatewayService.state.collectAsStateWithLifecycle()

    /**
     * In "Tunnel only" the tunnel is the only way in from outside, so taking a working tunnel away
     * would leave the server reachable only by apps on this phone. True when a change that leaves the tunnel [enabledAfter]
     * and with or without a token ([tokenAfter]) does that; the change then has to be confirmed
     * and followed by [leaveTunnelOnly].
     */
    fun endsTunnelOnly(enabledAfter: Boolean, modeAfter: TunnelMode, tokenAfter: Boolean): Boolean =
        settings.listenMode == ListenMode.TUNNEL_ONLY &&
            Settings.tunnelReady(settings.tunnelEnabled, settings.tunnelMode, hasToken) &&
            !Settings.tunnelReady(enabledAfter, modeAfter, tokenAfter)

    /** Moves "Who can connect" to "Local network". Only after the user agreed to [tunnelOnlyWarning]. */
    fun leaveTunnelOnly() {
        settings.listenMode = ListenMode.LAN
        // The server listens on this phone only in "Tunnel only"; it has to start again to listen
        // on the network.
        if (serverState is ServerState.Running) GatewayService.restart(context)
    }
    val restartNote = if (serverState is ServerState.Running) " The server restarts to apply this." else ""
    val tunnelOnlyWarning = "\"Who can connect\" is set to \"${ListenMode.TUNNEL_ONLY.label}\", and without the " +
        "tunnel only apps on this phone could reach the API. It will switch to " +
        "\"${ListenMode.LAN.label}\": devices on the same Wi-Fi, Ethernet or VPN will be able to connect (they still need an API key).$restartNote"

    fun reset() {
        enabled = settings.tunnelEnabled
        mode = settings.tunnelMode
        tokenText = ""
    }

    EditableSection(
        title = "Cloudflare Tunnel",
        symbol = Symbol.CLOUD,
        editing = editing,
        onEditingChange = { editing = it },
        dirty = enabled != settings.tunnelEnabled ||
            mode != settings.tunnelMode ||
            tokenText.isNotBlank(),
        onDiscard = ::reset,
        onSave = save@{
            if (enabled && mode == TunnelMode.TOKEN && !hasToken && tokenText.isBlank()) {
                return@save "Paste the tunnel token from the Cloudflare dashboard."
            }
            val leaving = endsTunnelOnly(enabled, mode, tokenAfter = hasToken || tokenText.isNotBlank())
            val commit = {
                if (tokenText.isNotBlank()) {
                    settings.tunnelToken = tokenText
                    tokenVersion++
                }
                settings.tunnelMode = mode
                settings.tunnelEnabled = enabled
                tunnel.reload()
                if (leaving) leaveTunnelOnly()
                editing = false
                reset()
            }
            if (leaving) {
                pending = PendingChange(
                    title = "Turn off the tunnel?",
                    text = tunnelOnlyWarning,
                    confirmLabel = "Turn off and switch",
                    commit = commit,
                )
            } else if (enabled && !settings.tunnelEnabled) {
                pending = PendingChange(
                    title = "Make the API public?",
                    text = "Anyone on the internet who has the tunnel's URL can reach the API. Requests still " +
                        "need an API key, so keep your keys secret.",
                    confirmLabel = "Turn on",
                    commit = commit,
                )
            } else {
                commit()
            }
            null
        },
        view = {
            Muted(
                "Makes the API reachable from the internet without opening ports.",
            )
            ValueRow("Tunnel", onOff(settings.tunnelEnabled))
            if (BuildConfig.QUICK_TUNNEL_ENABLED) {
                ValueRow(
                    "Kind",
                    when (settings.tunnelMode) {
                        TunnelMode.TOKEN -> "My Cloudflare tunnel"
                        TunnelMode.QUICK -> "Quick tunnel"
                    },
                )
            }
            if (settings.tunnelMode == TunnelMode.TOKEN) {
                ValueRow("Token", if (hasToken) "Saved" else "Not set")
            }
            if (settings.tunnelEnabled) {
                Text(tunnelStatusText(state), style = MaterialTheme.typography.bodyLarge)
                if (state is TunnelState.Connected) when (settings.tunnelMode) {
                    TunnelMode.QUICK -> quickUrl?.let { AddressRow(Symbol.CLOUD, it, "The API") }
                    TunnelMode.TOKEN -> Hostnames(settings, routes)
                }
            }
            if (settings.tunnelMode == TunnelMode.TOKEN && hasToken) {
                TextButton(onClick = { confirmRemoveToken = true }) {
                    Text("Remove token", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        edit = {
            SwitchRow(
                "Enable tunnel",
                enabled,
                { enabled = it },
                detail = "Runs while the server is running.",
            )
            // With quick tunnels switched off there is only one kind, so there is nothing to pick.
            if (BuildConfig.QUICK_TUNNEL_ENABLED) {
                Column {
                    RadioOption(
                        selected = mode == TunnelMode.TOKEN,
                        title = "My Cloudflare tunnel",
                        detail = "Uses a tunnel token from the Cloudflare dashboard. Your own hostname, which never changes.",
                    ) { mode = TunnelMode.TOKEN }
                    RadioOption(
                        selected = mode == TunnelMode.QUICK,
                        title = "Quick tunnel (for testing)",
                        detail = "No account needed. Gets a random trycloudflare.com URL that changes every time it starts.",
                    ) { mode = TunnelMode.QUICK }
                }
            }
            if (mode == TunnelMode.TOKEN) {
                Muted(
                    "At Cloudflare, go to Networking > Tunnels, create a tunnel, and copy its token. " +
                        "Under Routes, add a published application with the service URL http://localhost:$port." +
                        if (settings.adminEnabled) " For the admin page, add another one, with http://localhost:${settings.adminPort}." else "",
                )
                OutlinedTextField(
                    value = tokenText,
                    onValueChange = { tokenText = it.trim() },
                    label = { Text(if (hasToken) "Tunnel token (saved, paste to replace)" else "Tunnel token") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
                Muted("The app then shows the hostname by itself.")
            }
        },
    )

    PendingChangeDialog(pending) { pending = null }
    if (confirmRemoveToken) {
        val leaving = endsTunnelOnly(settings.tunnelEnabled, settings.tunnelMode, tokenAfter = false)
        val consequence = if (settings.tunnelEnabled) {
            "The tunnel disconnects and the API is no longer reachable from the internet until you paste a token again."
        } else {
            "You'll need to paste the token again to use your Cloudflare tunnel."
        }
        ConfirmDialog(
            title = "Remove the tunnel token?",
            text = if (leaving) "$consequence\n\n$tunnelOnlyWarning" else consequence,
            confirmLabel = if (leaving) "Remove and switch" else "Remove",
            onDismiss = { confirmRemoveToken = false },
            onConfirm = {
                confirmRemoveToken = false
                settings.tunnelToken = null
                tokenVersion++
                tunnel.reload()
                if (leaving) leaveTunnelOnly()
            },
        )
    }
}

/** Where the tunnel leads, as set up at Cloudflare. */
@Composable
private fun Hostnames(settings: Settings, routes: List<Route>) {
    val api = routes.ofApi(settings)
    val admin = routes.ofAdmin(settings).takeIf { settings.adminEnabled }
    api?.let { AddressRow(Symbol.CLOUD, "https://$it", "The API") }
    admin?.let { AddressRow(Symbol.CLOUD, "https://$it", "The admin page") }
    if (api == null) {
        Muted(
            "No hostname leads to the API yet. At Cloudflare, add a published application to this tunnel, with the service URL " +
                "http://localhost:${settings.port}. It shows up here by itself.",
        )
    }
    if (admin == null && settings.adminEnabled) Muted("The same tunnel can lead to the admin page. How to set that up is under Connect > Admin page.")
    // After a change of the port, for example. Another app on this phone may be meant, so it's only a hint.
    val ports = listOf(settings.port, settings.httpsPort, settings.adminPort, settings.adminHttpsPort)
    routes.filter { it.port != null && it.port !in ports }.forEach {
        Muted("${it.hostname} leads to port ${it.port} on this phone, which isn't one of this app.")
    }
}

@Composable
private fun TunnelLogCard(app: GatewayApp) {
    val log by app.tunnel.log.collectAsStateWithLifecycle()
    var showLog by rememberSaveable { mutableStateOf(false) }
    Section(
        title = "Log",
        symbol = Symbol.PAGE,
        action = { TextButton(onClick = { showLog = !showLog }) { Text(if (showLog) "Hide" else "Show") } },
    ) {
        if (showLog) {
            SelectionContainer {
                Text(
                    log.takeLast(40).joinToString("\n").ifEmpty { "Nothing yet." },
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

internal fun tunnelStatusText(state: TunnelState): String = when (state) {
    TunnelState.Off -> "Starts when the server is running."
    TunnelState.NotBundled -> "cloudflared isn't included in this build."
    TunnelState.MissingToken -> "Paste a tunnel token to connect."
    TunnelState.WaitingForNetwork -> "Waiting for Wi-Fi or mobile data…"
    TunnelState.Connecting -> "Connecting to Cloudflare…"
    is TunnelState.Connected -> "Connected (${state.connections} connection${if (state.connections == 1) "" else "s"} to Cloudflare)"
    is TunnelState.Reconnecting -> "Reconnecting: ${state.reason}"
}
