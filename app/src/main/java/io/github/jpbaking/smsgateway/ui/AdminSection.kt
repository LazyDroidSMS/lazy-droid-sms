package io.github.jpbaking.smsgateway.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.data.AdminKeyEntity
import io.github.jpbaking.smsgateway.data.Settings
import io.github.jpbaking.smsgateway.design.Muted
import io.github.jpbaking.smsgateway.design.Panel
import io.github.jpbaking.smsgateway.design.RadioOption
import io.github.jpbaking.smsgateway.design.Section
import io.github.jpbaking.smsgateway.design.StateMark
import io.github.jpbaking.smsgateway.design.SwitchRow
import io.github.jpbaking.smsgateway.design.Symbol
import io.github.jpbaking.smsgateway.design.SymbolButton
import io.github.jpbaking.smsgateway.design.Wrong
import io.github.jpbaking.smsgateway.design.many
import io.github.jpbaking.smsgateway.service.AdminState
import io.github.jpbaking.smsgateway.service.GatewayService
import io.github.jpbaking.smsgateway.service.lanAddresses
import io.github.jpbaking.smsgateway.tunnel.AccessCheck
import io.github.jpbaking.smsgateway.tunnel.TunnelState
import io.github.jpbaking.smsgateway.tunnel.ofAdmin
import kotlinx.coroutines.launch

/** The row on Connect: whether the admin page is open, and to whom. */
internal fun adminText(state: AdminState, keys: Int?): String = when (state) {
    AdminState.Off -> "Off. Manage this gateway from a browser"
    is AdminState.Error -> "It couldn't be opened"
    is AdminState.Running -> listOfNotNull(
        if (state.plainOnLan || state.httpsPort != null) "Open to the local network" else "Open on this phone",
        keys?.let { if (it == 0) "no keys yet" else many(it.toLong(), "key") },
    ).joinToString(", ")
}

/**
 * Everything about the admin port. It's only here: whoever has an admin key can't open it further, make more keys,
 * or lock out the phone's owner.
 */
@Composable
internal fun AdminSection(app: GatewayApp) {
    val context = LocalContext.current
    val settings = app.settings
    val state by GatewayService.admin.collectAsStateWithLifecycle()
    var enabled by remember { mutableStateOf(settings.adminEnabled) }
    var onLan by remember { mutableStateOf(settings.adminOnLan) }
    var problem by remember { mutableStateOf<String?>(null) }
    var confirmLan by remember { mutableStateOf(false) }
    // Counted up after a change below, to read these again. The key of a certificate has to be decrypted for it.
    var changes by remember { mutableIntStateOf(0) }
    val https = remember(changes) { settings.adminHttps }
    val certificate = remember(changes) { settings.adminTlsMaterial() }
    val certificateSource = remember(changes) { settings.adminTlsSource }
    val serverCertificate = remember(changes) { settings.tlsMaterial() }
    val tunnel by app.tunnel.state.collectAsStateWithLifecycle()
    val routes by app.tunnel.routes.collectAsStateWithLifecycle()
    val hostname = remember(changes, routes, tunnel) { routes.ofAdmin(settings).takeIf { tunnel is TunnelState.Connected } }

    /** Saves both switches, unless the ports don't work out. */
    fun apply(newEnabled: Boolean, newOnLan: Boolean) {
        problem = settings.ports.copy(
            admin = settings.adminPort.takeIf { newEnabled },
            adminHttps = settings.adminHttpsPort.takeIf { newEnabled && newOnLan && settings.adminHttps },
        ).problem()
        if (problem != null) return
        settings.adminEnabled = newEnabled
        settings.adminOnLan = newOnLan
        enabled = newEnabled
        onLan = newOnLan
        GatewayService.syncAdmin(context)
    }

    Panel {
        SwitchRow(
            "Admin page", enabled, { apply(it, onLan) },
            detail = "Manage this gateway from the browser of another device. It has a port and keys of its own.",
            symbol = Symbol.POWER,
        )
        problem?.let { Wrong(it) }
        (state as? AdminState.Error)?.let { Wrong(it.message) }
        Muted("Stopping the server leaves it open. After a restart of the phone, it comes back if \"Start on boot\" is on.")
    }

    if (enabled) Section("Open it at", Symbol.LINK) {
        val running = state as? AdminState.Running
        running?.problem?.let { Wrong(it) }
        if (running != null) {
            lanAddresses(app.cellular).forEach { ip ->
                running.httpsPort?.let { AddressRow(Symbol.NETWORK, "https://$ip:$it", "On the local network") }
                if (running.plainOnLan) AddressRow(Symbol.NETWORK, "http://$ip:${running.port}", "On the local network, not encrypted")
            }
            AddressRow(Symbol.PHONE, "http://localhost:${running.port}", "In a browser on this phone")
            if (hostname != null) AddressRow(Symbol.CLOUD, "https://$hostname", "From anywhere, through the tunnel")
        }
        HorizontalDivider()
        SwitchRow(
            "Local network", onLan, { if (it) confirmLan = true else apply(enabled, false) },
            detail = "Lets devices on the same Wi-Fi, Ethernet or VPN open the page. They still need a key. " +
                "Apart from \"Who can connect\", and never over mobile data.",
            symbol = Symbol.NETWORK,
        )
        if (onLan && !https) Muted("The key crosses the network unencrypted. Turn on HTTPS below to change that.")
    }

    AdminKeysCard(app, enabled)
    AdminPorts(
        app, https, hasCertificate = certificate != null,
        onSaved = {
            problem = null
            changes++
        },
    )
    CertificateCard(
        certificate, certificateSource,
        inUse = https && onLan && enabled,
        restarts = "Browsers warn again if they don't know it, and lds asks to compare the new fingerprint: run lds login once more. " +
            "The server for messages isn't affected.",
        needed = "Turn HTTPS off to remove the certificate.".takeIf { https && certificateSource != null },
        onSave = { built, from ->
            settings.saveAdminTls(built, from)
            GatewayService.syncAdmin(context)
            changes++
        },
        onRemove = {
            settings.clearAdminTls()
            GatewayService.syncAdmin(context)
            changes++
        },
        server = ServerCertificate(serverCertificate) {
            settings.clearAdminTls()
            GatewayService.syncAdmin(context)
            changes++
        },
    )
    if (app.tunnel.isBundled) AdminTunnelCard(settings.adminPort, hostname, enabled, connected = tunnel is TunnelState.Connected)

    if (confirmLan) {
        ConfirmDialog(
            title = "Open it to the local network?",
            text = "Every device on this Wi-Fi, Ethernet or VPN can then open the login page. Whoever has an admin key with full access " +
                "can do almost everything here, and read every text with an API key they make." +
                if (https) "" else "\n\nWithout HTTPS, others on the same network could pick up the key.",
            confirmLabel = "Open",
            destructive = false,
            onDismiss = { confirmLan = false },
            onConfirm = {
                confirmLan = false
                apply(enabled, true)
            },
        )
    }
}

@Composable
private fun AdminKeysCard(app: GatewayApp, enabled: Boolean) {
    val scope = rememberCoroutineScope()
    val keys by remember { app.adminKeys.observe() }.collectAsStateWithLifecycle(initialValue = null)
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var confirmRevoke by remember { mutableStateOf<AdminKeyEntity?>(null) }

    Section("Admin keys", Symbol.KEY) {
        Muted(
            "One for each person or program that manages or watches this gateway. An admin key with full access is worth as much as " +
                "all your texts: it can create an API key that reads them. A read-only one can't change anything. API keys don't work on the admin page, and admin keys nowhere else.",
        )
        val list = keys ?: return@Section
        if (list.isEmpty() && enabled) Wrong("No keys yet, so nobody can sign in.")
        list.forEach { key ->
            HorizontalDivider()
            SwitchRow(
                key.name, key.enabled, { on -> scope.launch { app.adminKeys.setEnabled(key.id, on) } },
                detail = "${key.keyPrefix}\u2026  \u00b7  " + (if (key.readOnly) "Read-only  \u00b7  " else "") + when {
                    !key.enabled -> "Off, it can't sign in"
                    key.lastUsedAt == null -> "Never used"
                    else -> "Last used ${formatDateTime(key.lastUsedAt)}"
                },
                symbol = Symbol.KEY,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { confirmRevoke = key }) { Text("Revoke \"${key.name}\"", color = MaterialTheme.colorScheme.error) }
            }
        }
        SymbolButton("New admin key", Symbol.ADD) { showCreate = true }
    }

    if (showCreate) {
        var name by rememberSaveable { mutableStateOf("") }
        var readOnly by rememberSaveable { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("New admin key") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it; error = null },
                        label = { Text("Name, e.g. my-laptop") },
                        singleLine = true,
                        isError = error != null,
                        supportingText = error?.let { msg -> @Composable { Text(msg) } },
                    )
                    Column(Modifier.selectableGroup()) {
                        RadioOption(!readOnly, "Full access", "It can do everything on the admin page. Only give it to somebody who may read all texts of this phone.") { readOnly = false }
                        RadioOption(readOnly, "Read-only", "For a program that only watches this phone, such as a dashboard. It can't change anything, or read texts.") { readOnly = true }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    // Goes on if the screen is built anew in the meantime, so that the key is always shown.
                    app.scope.launch {
                        try {
                            val issued = app.adminKeys.create(name, readOnly)
                            app.once = Once(
                                "Key for \"${issued.record.name}\"",
                                "Copy it, or type it on the other device. It won't be shown again; if you lose it, make a new one.",
                                if (issued.record.readOnly) "Read-only admin key" else "Admin key", issued.plaintext,
                            )
                            showCreate = false
                        } catch (e: IllegalArgumentException) {
                            error = e.message ?: "Invalid name"
                        }
                    }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Cancel") } },
        )
    }

    confirmRevoke?.let { key ->
        ConfirmDialog(
            title = "Revoke \"${key.name}\"?",
            text = "Whoever uses it is signed out at once. What they set up stays, also API keys and webhooks.",
            confirmLabel = "Revoke",
            onDismiss = { confirmRevoke = null },
            onConfirm = {
                confirmRevoke = null
                app.scope.launch { app.adminKeys.revoke(key.id) }
            },
        )
    }
}

@Composable
private fun AdminPorts(app: GatewayApp, https: Boolean, hasCertificate: Boolean, onSaved: () -> Unit) {
    val context = LocalContext.current
    val settings = app.settings
    var editing by rememberSaveable { mutableStateOf(false) }
    var port by rememberSaveable { mutableStateOf(settings.adminPort.toString()) }
    var httpsOn by rememberSaveable { mutableStateOf(https) }
    var httpsPort by rememberSaveable { mutableStateOf(settings.adminHttpsPort.toString()) }

    fun reset() {
        port = settings.adminPort.toString()
        httpsOn = settings.adminHttps
        httpsPort = settings.adminHttpsPort.toString()
    }

    EditableSection(
        title = "Ports and HTTPS",
        symbol = Symbol.SETTINGS,
        editing = editing,
        onEditingChange = { editing = it },
        dirty = port != settings.adminPort.toString() || httpsOn != https || httpsPort != settings.adminHttpsPort.toString(),
        onDiscard = ::reset,
        onSave = save@{
            val newPort = port.toIntOrNull() ?: 0
            val newHttpsPort = if (httpsOn) httpsPort.toIntOrNull() ?: 0 else settings.adminHttpsPort
            // Checked even while they aren't open, so that the switches work later.
            settings.ports.copy(admin = newPort, adminHttps = newHttpsPort.takeIf { httpsOn }).problem()?.let { return@save it }
            if (httpsOn && !hasCertificate) return@save "Set up a certificate below before turning HTTPS on."
            settings.adminPort = newPort
            settings.adminHttpsPort = newHttpsPort
            // As long as nobody changes it, it goes along with the server.
            if (httpsOn != https) settings.adminHttps = httpsOn
            GatewayService.syncAdmin(context)
            editing = false
            onSaved()
            reset()
            null
        },
        view = {
            ValueRow("Port", settings.adminPort.toString(), monospace = true)
            ValueRow("Serve HTTPS", onOff(https))
            if (https) ValueRow("HTTPS port", settings.adminHttpsPort.toString(), monospace = true)
            Muted(
                if (https) {
                    "The local network can use only the HTTPS port. The other one is for this phone and the tunnel, which Cloudflare encrypts."
                } else {
                    "Turn on HTTPS to encrypt the admin key on the local network."
                },
            )
        },
        edit = {
            NumberField("Port", port, "Default ${Settings.DEFAULT_ADMIN_PORT}. If a tunnel leads here, change it at Cloudflare too.") { port = it }
            SwitchRow(
                "Serve HTTPS", httpsOn, { httpsOn = it },
                detail = "For the local network, which then can't use plain HTTP any more. It's apart from HTTPS for the server.",
            )
            if (httpsOn) NumberField("HTTPS port", httpsPort, "Default ${Settings.DEFAULT_ADMIN_HTTPS_PORT}") { httpsPort = it }
        },
    )
}

/** The way in from the internet: the tunnel of the server, with a hostname of its own and Cloudflare Access in front. */
@Composable
private fun AdminTunnelCard(port: Int, hostname: String?, enabled: Boolean, connected: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var found by remember(hostname) { mutableStateOf<AccessCheck?>(null) }

    suspend fun check(name: String) {
        checking = true
        found = null
        try {
            found = AccessCheck.of(name)
        } finally {
            checking = false
        }
    }
    // Nobody has to enter the hostname here, so nobody would think of checking it either.
    LaunchedEffect(hostname, enabled) { if (hostname != null && enabled) check(hostname) }

    Section("From the internet", Symbol.CLOUD) {
        Muted("The Cloudflare Tunnel of the API can lead here too, with a second hostname.")
        if (enabled && !connected) Muted("The tunnel isn't connected right now. It's under Connect > Cloudflare Tunnel.")
        if (hostname != null) {
            ValueRow("Public hostname", hostname)
            when (found) {
                AccessCheck.PROTECTED -> StateMark("Cloudflare lets no strangers through to the login page", Symbol.GOOD)
                AccessCheck.OPEN -> Wrong("Anyone on the internet can open the login page. Put Cloudflare Access in front, as in step 1.")
                AccessCheck.UNCLEAR -> Muted("Cloudflare takes this phone for a robot, so it can't tell. Open the address in a private window of a browser instead.")
                AccessCheck.ELSEWHERE -> Wrong("This hostname doesn't lead to the admin page. Check the service URL in step 2.")
                AccessCheck.TUNNEL_DOWN -> Wrong("Cloudflare is there, but doesn't reach the admin page. Is the tunnel connected, and the service URL right?")
                AccessCheck.UNREACHABLE -> Wrong("Nothing answers there. A new hostname can take some minutes. Is this phone online?")
                null -> Unit
            }
            SymbolButton(if (checking) "Checking\u2026" else "Check if it's protected", Symbol.LOCK, enabled = enabled && !checking) { scope.launch { check(hostname) } }
        }
        if (hostname == null || (found != null && found != AccessCheck.PROTECTED)) {
            HorizontalDivider()
            Text("1. Protect it with Cloudflare Access", style = MaterialTheme.typography.titleSmall)
            Muted(
                "First of all, so that strangers never get to see the login page. At Cloudflare, under Zero Trust > Access controls > " +
                    "Applications, add a self-hosted application for a new hostname, such as phone-admin.example.com. Give it two policies: " +
                    "\"Allow\" for your email address, to use the page in a browser, and " +
                    "\"Service Auth\" for a service token, to use lds. It asks for the token when you log in.",
            )
            Text("2. Lead the tunnel here", style = MaterialTheme.typography.titleSmall)
            Muted("Under Networking > Tunnels, open the same tunnel. Under Routes, add a published application with that name and this service URL:")
            AddressRow(Symbol.LINK, "http://localhost:$port", "Also with HTTPS on. Cloudflare encrypts the way to this phone")
            TextButton(onClick = { openInBrowser(context, docsUrl("admin.md#from-anywhere")) }) { Text("Show me how") }
            if (hostname == null) Muted("The app then finds the hostname by itself, shows the address here, and checks if it's protected.")
        }
    }
}

@Composable
private fun NumberField(label: String, value: String, hint: String, onChange: (String) -> Unit) = OutlinedTextField(
    value = value,
    onValueChange = { onChange(digits(it)) },
    label = { Text(label) },
    supportingText = { Text(hint) },
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
)
