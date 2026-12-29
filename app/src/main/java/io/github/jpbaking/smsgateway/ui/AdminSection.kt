package io.github.jpbaking.smsgateway.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import io.github.jpbaking.smsgateway.data.AdminKeys
import io.github.jpbaking.smsgateway.data.Settings
import io.github.jpbaking.smsgateway.design.Muted
import io.github.jpbaking.smsgateway.design.Panel
import io.github.jpbaking.smsgateway.design.Section
import io.github.jpbaking.smsgateway.design.SwitchRow
import io.github.jpbaking.smsgateway.design.Symbol
import io.github.jpbaking.smsgateway.design.SymbolButton
import io.github.jpbaking.smsgateway.design.Wrong
import io.github.jpbaking.smsgateway.design.many
import io.github.jpbaking.smsgateway.service.AdminState
import io.github.jpbaking.smsgateway.service.GatewayService
import io.github.jpbaking.smsgateway.service.lanAddresses
import io.github.jpbaking.smsgateway.tunnel.TunnelState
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

    /** Saves both switches, unless the ports don't work out. */
    fun apply(newEnabled: Boolean, newOnLan: Boolean) {
        problem = settings.ports.copy(
            admin = settings.adminPort.takeIf { newEnabled },
            adminHttps = settings.adminHttpsPort.takeIf { newEnabled && newOnLan && settings.httpsEnabled },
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
        val tunnel by app.tunnel.state.collectAsStateWithLifecycle()
        val running = state as? AdminState.Running
        running?.problem?.let { Wrong(it) }
        if (running != null) {
            lanAddresses(app.cellular).forEach { ip ->
                running.httpsPort?.let { AddressRow(Symbol.NETWORK, "https://$ip:$it", "On the local network") }
                if (running.plainOnLan) AddressRow(Symbol.NETWORK, "http://$ip:${running.port}", "On the local network, not encrypted")
            }
            AddressRow(Symbol.PHONE, "http://localhost:${running.port}", "In a browser on this phone")
        }
        HorizontalDivider()
        SwitchRow(
            "Local network", onLan, { if (it) confirmLan = true else apply(enabled, false) },
            detail = "Lets devices on the same Wi-Fi, Ethernet or VPN open the page. They still need a key. " +
                "Apart from \"Who can connect\", and never over mobile data.",
            symbol = Symbol.NETWORK,
        )
        if (onLan && !settings.httpsEnabled) {
            Muted("The key crosses the network unencrypted. Turn on HTTPS under Connect > Server to change that.")
        }
        if (app.tunnel.isBundled) HorizontalDivider()
        if (app.tunnel.isBundled) Muted(
            "From the internet: add a second public hostname to your Cloudflare tunnel, with the service " +
                "http://localhost:${settings.adminPort}, and protect it with Cloudflare Access." +
                if (tunnel is TunnelState.Connected) "" else " The tunnel isn't connected right now.",
        )
    }

    AdminKeysCard(app, enabled)
    AdminPorts(app, onSaved = { problem = null })

    if (confirmLan) {
        ConfirmDialog(
            title = "Open it to the local network?",
            text = "Every device on this Wi-Fi, Ethernet or VPN can then open the login page. Whoever has an admin key " +
                "can do almost everything here, and read every text with an API key they make." +
                if (settings.httpsEnabled) "" else "\n\nWithout HTTPS, others on the same network could pick up the key.",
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
    var showCreate by remember { mutableStateOf(false) }
    var issued by remember { mutableStateOf<AdminKeys.Issued?>(null) }
    var confirmRevoke by remember { mutableStateOf<AdminKeyEntity?>(null) }

    Section("Admin keys", Symbol.KEY) {
        Muted(
            "One for each person or program that manages this gateway. An admin key is worth as much as all your texts: " +
                "it can create an API key that reads them. API keys don't work on the admin page, and admin keys nowhere else.",
        )
        val list = keys ?: return@Section
        if (list.isEmpty() && enabled) Wrong("No keys yet, so nobody can sign in.")
        list.forEach { key ->
            HorizontalDivider()
            SwitchRow(
                key.name, key.enabled, { on -> scope.launch { app.adminKeys.setEnabled(key.id, on) } },
                detail = "${key.keyPrefix}\u2026  \u00b7  " + when {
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
        var name by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("New admin key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it; error = null },
                        label = { Text("Name, e.g. my-laptop") },
                        singleLine = true,
                        isError = error != null,
                        supportingText = error?.let { msg -> @Composable { Text(msg) } },
                    )
                    Text("It can do everything on the admin page. Only give it to somebody who may read all texts of this phone.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        try {
                            issued = app.adminKeys.create(name)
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

    issued?.let {
        ShowKeyOnceDialog(
            it.record.name, it.plaintext, "Copy it, or type it on the other device. It won't be shown again; if you lose it, make a new one.",
            label = "Admin key", onDone = { issued = null },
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
private fun AdminPorts(app: GatewayApp, onSaved: () -> Unit) {
    val context = LocalContext.current
    val settings = app.settings
    var editing by rememberSaveable { mutableStateOf(false) }
    var port by rememberSaveable { mutableStateOf(settings.adminPort.toString()) }
    var httpsPort by rememberSaveable { mutableStateOf(settings.adminHttpsPort.toString()) }

    fun reset() {
        port = settings.adminPort.toString()
        httpsPort = settings.adminHttpsPort.toString()
    }

    EditableSection(
        title = "Ports",
        symbol = Symbol.SETTINGS,
        editing = editing,
        onEditingChange = { editing = it },
        dirty = port != settings.adminPort.toString() || httpsPort != settings.adminHttpsPort.toString(),
        onDiscard = ::reset,
        onSave = save@{
            val newPort = port.toIntOrNull() ?: 0
            // Checked even while they aren't open, so that the switches work later.
            val newHttpsPort = httpsPort.toIntOrNull() ?: 0
            settings.ports.copy(admin = newPort, adminHttps = newHttpsPort).problem()?.let { return@save it }
            settings.adminPort = newPort
            settings.adminHttpsPort = newHttpsPort
            GatewayService.syncAdmin(context)
            editing = false
            onSaved()
            null
        },
        view = {
            ValueRow("Port", settings.adminPort.toString(), monospace = true)
            ValueRow("HTTPS port", settings.adminHttpsPort.toString(), monospace = true)
            Muted(
                if (settings.httpsEnabled) {
                    "HTTPS is on, so the local network uses the HTTPS port, with the certificate of the server. The other one is for this phone and the tunnel."
                } else {
                    "The HTTPS port is used once HTTPS is on under Connect > Server."
                },
            )
        },
        edit = {
            NumberField("Port", port, "Default ${Settings.DEFAULT_ADMIN_PORT}. If a tunnel leads here, change it at Cloudflare too.") { port = it }
            NumberField("HTTPS port", httpsPort, "Default ${Settings.DEFAULT_ADMIN_HTTPS_PORT}") { httpsPort = it }
        },
    )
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
