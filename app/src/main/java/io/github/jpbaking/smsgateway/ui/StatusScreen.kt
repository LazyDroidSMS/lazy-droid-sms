package io.github.jpbaking.smsgateway.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.data.TunnelMode
import io.github.jpbaking.smsgateway.design.HeaderButton
import io.github.jpbaking.smsgateway.design.Muted
import io.github.jpbaking.smsgateway.design.Page
import io.github.jpbaking.smsgateway.design.Panel
import io.github.jpbaking.smsgateway.design.Section
import io.github.jpbaking.smsgateway.design.Symbol
import io.github.jpbaking.smsgateway.design.SymbolIcon
import io.github.jpbaking.smsgateway.design.SymbolTile
import io.github.jpbaking.smsgateway.design.Wrong
import io.github.jpbaking.smsgateway.design.count
import io.github.jpbaking.smsgateway.design.many
import io.github.jpbaking.smsgateway.design.palette
import io.github.jpbaking.smsgateway.design.symbolSize
import io.github.jpbaking.smsgateway.net.ListenMode
import io.github.jpbaking.smsgateway.service.AdminState
import io.github.jpbaking.smsgateway.service.GatewayService
import io.github.jpbaking.smsgateway.service.ServerState
import io.github.jpbaking.smsgateway.service.lanAddresses
import io.github.jpbaking.smsgateway.service.localIpv4Addresses
import io.github.jpbaking.smsgateway.stats.TextStats
import io.github.jpbaking.smsgateway.tunnel.TunnelState
import io.github.jpbaking.smsgateway.tunnel.ofApi
import io.github.jpbaking.smsgateway.updater.ApkInstaller

internal val requiredPermissions: Array<String> = buildList {
    add(Manifest.permission.SEND_SMS)
    add(Manifest.permission.RECEIVE_SMS)
    add(Manifest.permission.READ_PHONE_STATE)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
}.toTypedArray()

/** Home: whether the server runs, where to reach it, the SIMs, and anything that needs attention. No settings here. */
@Composable
internal fun StatusScreen(app: GatewayApp, openSettings: (SettingsPage) -> Unit, openStatistics: () -> Unit) {
    val context = LocalContext.current
    // Bumped when coming back to the app, since permissions and battery settings change outside it.
    var refresh by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refresh++
                app.updater.refreshFromDisk()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val missing = remember(refresh) {
        requiredPermissions.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { refresh++ }

    val state by GatewayService.state.collectAsStateWithLifecycle()
    val keys by remember { app.apiKeys.observe() }.collectAsStateWithLifecycle(initialValue = null)
    val sims = remember(refresh) { app.sims.activeSims() }
    val updateState by app.updater.state.collectAsStateWithLifecycle()
    val canInstallUpdates = remember(refresh) { ApkInstaller.canRequestPackageInstalls(context) }
    val today = rememberTextStats(app, TODAY)

    Page(
        header = {
            TabHeader(
                Tab.STATUS,
                detail = reachOf(app).text,
                title = when (state) {
                    is ServerState.Running -> "Running"
                    is ServerState.Error -> "Not running"
                    ServerState.Stopped -> "Stopped"
                },
                buttons = { StartStop(state is ServerState.Running) },
            )
        },
        columns = true,
    ) {
        (state as? ServerState.Error)?.let { Panel { Wrong(it.message) } }

        if (missing.isNotEmpty()) {
            Section("Permissions needed", Symbol.WARNING, tint = palette.warn) {
                Text("The gateway needs SMS and phone permissions to send, receive and pick a SIM.")
                Button(onClick = { permissionLauncher.launch(requiredPermissions) }) { Text("Grant permissions") }
            }
        }

        UpdateBannerCard(app, updateState, canInstallUpdates, openUpdates = { openSettings(SettingsPage.UPDATES) })

        Attention(app, keys?.isEmpty() == true, keys.orEmpty().count { it.needsReview }, refresh, openSettings)

        if (today != null) TodayCard(today)

        AddressesCard(app, state)

        SimCards(sims, today, "today")

        UsageTiles(app, openStatistics)
    }
}

/** On the header. Stopping asks first, because texts are then no longer forwarded. */
@Composable
private fun StartStop(running: Boolean) {
    val context = LocalContext.current
    val admin by GatewayService.admin.collectAsStateWithLifecycle()
    var confirmStop by remember { mutableStateOf(false) }
    if (running) {
        HeaderButton("Stop", Symbol.STOP) { confirmStop = true }
    } else {
        HeaderButton("Start", Symbol.START, main = true) { GatewayService.start(context) }
    }
    if (confirmStop) {
        ConfirmDialog(
            title = "Stop the server?",
            text = "The API stops answering and incoming SMS are no longer forwarded to webhooks until you start it again." +
                if (admin is AdminState.Running) " The admin page stays open." else "",
            confirmLabel = "Stop",
            onDismiss = { confirmStop = false },
            onConfirm = {
                confirmStop = false
                GatewayService.stop(context)
            },
        )
    }
}

@Composable
private fun TodayCard(today: TextStats) = Section("Today", Symbol.TIME) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberTile(count(today.received.toLong()), "received", Symbol.RECEIVED, palette.received, Modifier.weight(1f))
        NumberTile(count(today.sent.toLong()), "sent", Symbol.SENT, palette.sent, Modifier.weight(1f))
        NumberTile(
            count(today.failed.toLong()), "failed",
            if (today.failed == 0) Symbol.GOOD else Symbol.FAILED,
            if (today.failed == 0) palette.good else MaterialTheme.colorScheme.error,
            Modifier.weight(1f),
        )
    }
    if (today.onTheWay > 0) Muted("${many(today.onTheWay.toLong(), "text")} still on the way.")
}

@Composable
private fun AddressesCard(app: GatewayApp, state: ServerState) = Section("Reach the API at", Symbol.LINK) {
    val tunnelState by app.tunnel.state.collectAsStateWithLifecycle()
    val quickUrl by app.tunnel.quickUrl.collectAsStateWithLifecycle()
    val routes by app.tunnel.routes.collectAsStateWithLifecycle()
    if (state !is ServerState.Running) {
        Muted("Nowhere while the server is stopped. Texts still arrive on the phone, but they aren't forwarded.")
        return@Section
    }
    if (tunnelState is TunnelState.Connected) {
        val url = when (app.settings.tunnelMode) {
            TunnelMode.QUICK -> quickUrl
            TunnelMode.TOKEN -> routes.ofApi(app.settings)?.let { "https://$it" }
        }
        url?.let { AddressRow(Symbol.CLOUD, it, "From the internet") }
    }
    // In "Tunnel only" nothing on the network can connect, so there are no addresses to show.
    if (app.settings.listenMode != ListenMode.TUNNEL_ONLY) {
        val addresses = if (app.settings.listenMode == ListenMode.LAN) lanAddresses(app.cellular) else localIpv4Addresses()
        addresses.forEach { ip ->
            state.httpsPort?.let { AddressRow(Symbol.NETWORK, "https://$ip:$it", "On the local network") }
            if (!state.httpLocalOnly) AddressRow(Symbol.NETWORK, "http://$ip:${state.port}", "On the local network")
        }
    }
    if (app.settings.tunnelEnabled && tunnelState !is TunnelState.Connected && tunnelState != TunnelState.Off) {
        Muted("Tunnel: ${tunnelStatusText(tunnelState)}")
    }
    Muted(
        when (app.settings.listenMode) {
            ListenMode.TUNNEL_ONLY -> if (app.settings.tunnelEnabled) {
                "Only the Cloudflare Tunnel and apps on this phone (localhost) can connect."
            } else {
                "The tunnel is off, so only apps on this phone (localhost) can reach the API."
            }
            ListenMode.LAN -> "Of the devices around, only those on the local network can connect. Mobile data and public addresses are refused."
            ListenMode.ANYWHERE -> "Anything that can reach this phone can connect."
        },
    )
    if (app.settings.listenMode == ListenMode.ANYWHERE && !app.settings.httpsEnabled) {
        Wrong("API keys and messages cross the network unencrypted. Turn on HTTPS under Connect → Server.")
    }
}

/** An address with a button that copies it. */
@Composable
internal fun AddressRow(symbol: Symbol, address: String, detail: String) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SymbolTile(symbol)
        Column(Modifier.weight(1f)) {
            SelectionContainer { Text(address, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium) }
            Muted(detail)
        }
        IconButton(onClick = {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Address", address))
            // Android 13 and newer say it themselves.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
        }) { SymbolIcon(Symbol.COPY, Modifier.symbolSize(20.dp), "Copy the address", MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** Things that stop the gateway from working well, each with a way to fix it. */
@SuppressLint("BatteryLife")
@Composable
private fun Attention(
    app: GatewayApp,
    noKeys: Boolean,
    keysToReview: Int,
    refresh: Int,
    openSettings: (SettingsPage) -> Unit,
) {
    val context = LocalContext.current
    val power = context.getSystemService(PowerManager::class.java)
    val batteryRestricted = remember(refresh) { !power.isIgnoringBatteryOptimizations(context.packageName) }
    val httpsWithoutCert = remember(refresh) { app.settings.httpsEnabled && app.settings.tlsMaterial() == null }
    var quickTunnelNotice by remember { mutableStateOf(app.settings.quickTunnelRemovedNotice) }
    // "Tunnel only" can't be picked without a working tunnel, but an install from before that rule
    // can still be in this state.
    val tunnelOnlyWithoutTunnel = remember(refresh) {
        app.settings.listenMode == ListenMode.TUNNEL_ONLY && !(app.tunnel.isBundled && app.settings.tunnelReady)
    }
    if (!noKeys && !batteryRestricted && !httpsWithoutCert && keysToReview == 0 && !quickTunnelNotice &&
        !tunnelOnlyWithoutTunnel
    ) {
        return
    }

    Section("Needs attention", Symbol.WARNING, tint = palette.warn) {
        if (quickTunnelNotice) {
            Text(
                "Quick tunnels have been removed, because they made it too easy to put the gateway on the " +
                    "internet by accident. Your tunnel was turned off. To reach the gateway from outside, set " +
                    "up a tunnel from your own Cloudflare account.",
            )
            TextButton(onClick = { openSettings(SettingsPage.TUNNEL) }) { Text("Set up a tunnel") }
            TextButton(onClick = {
                app.settings.quickTunnelRemovedNotice = false
                quickTunnelNotice = false
            }) { Text("Dismiss") }
        }
        if (tunnelOnlyWithoutTunnel) {
            Text(
                "\"Who can connect\" is set to \"${ListenMode.TUNNEL_ONLY.label}\", but the Cloudflare Tunnel is off " +
                    "or has no token, so only apps on this phone can reach the API.",
            )
            TextButton(onClick = { openSettings(SettingsPage.TUNNEL) }) { Text("Set up the tunnel") }
            TextButton(onClick = { openSettings(SettingsPage.SERVER) }) { Text("Change who can connect") }
        }
        if (keysToReview > 0) {
            Text(
                (if (keysToReview == 1) "1 API key has" else "$keysToReview API keys have") +
                    " every permission, from before permissions existed. Keep only what each one needs.",
            )
            TextButton(onClick = { openSettings(SettingsPage.API_KEYS) }) { Text("Review API keys") }
        }
        if (noKeys) {
            Text("No API keys yet, so the API refuses every request.")
            TextButton(onClick = { openSettings(SettingsPage.API_KEYS) }) { Text("Create an API key") }
        }
        if (httpsWithoutCert) {
            Text("HTTPS is on but there's no certificate, so the server can't start.")
            TextButton(onClick = { openSettings(SettingsPage.SERVER) }) { Text("Set up HTTPS") }
        }
        if (batteryRestricted) {
            Text("Battery optimization may pause the server when the screen is off.")
            TextButton(onClick = {
                context.startActivity(
                    Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                        .setData(Uri.parse("package:${context.packageName}")),
                )
            }) { Text("Allow running in background") }
        }
    }
}
