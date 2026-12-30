package io.github.jpbaking.smsgateway.ui

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jpbaking.smsgateway.BuildConfig
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.data.AppDatabase
import io.github.jpbaking.smsgateway.data.Settings
import io.github.jpbaking.smsgateway.design.Header
import io.github.jpbaking.smsgateway.design.HeaderSymbol
import io.github.jpbaking.smsgateway.design.LookRow
import io.github.jpbaking.smsgateway.design.Muted
import io.github.jpbaking.smsgateway.design.Page
import io.github.jpbaking.smsgateway.design.Panel
import io.github.jpbaking.smsgateway.design.Section
import io.github.jpbaking.smsgateway.design.SwitchRow
import io.github.jpbaking.smsgateway.design.Symbol
import io.github.jpbaking.smsgateway.design.SymbolRow
import io.github.jpbaking.smsgateway.design.bytes
import io.github.jpbaking.smsgateway.design.many
import io.github.jpbaking.smsgateway.maintenance.CleanupWorker
import io.github.jpbaking.smsgateway.server.EventStream
import io.github.jpbaking.smsgateway.service.GatewayService
import io.github.jpbaking.smsgateway.service.ServerState
import io.github.jpbaking.smsgateway.updater.UpdateState
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The pages behind the rows of Connect and Settings. [tab] is where the row stands, and [help] the page
 * of the user guide ([docsUrl]) that the "?" in the header opens.
 */
internal enum class SettingsPage(val tab: Tab, val title: String, val symbol: Symbol, val summary: String, val help: String) {
    SERVER(Tab.CONNECT, "Server", Symbol.PEOPLE, "Who can connect, ports, HTTPS", "settings.md#server"),
    TUNNEL(Tab.CONNECT, "Cloudflare Tunnel", Symbol.CLOUD, "Reach the API from the internet", "tunnel.md"),
    API_KEYS(Tab.CONNECT, "API keys", Symbol.KEY, "Who may use the API, and what each key may do", "security.md#api-keys"),
    WEBHOOKS(Tab.CONNECT, "Webhooks", Symbol.WEBHOOK, "Where messages are forwarded, and retries", "webhooks.md"),
    ADMIN(Tab.CONNECT, "Admin page", Symbol.WEBSITE, "Manage this gateway from a browser", "admin.md"),
    EVENT_STREAM(Tab.CONNECT, "Event stream", Symbol.LIVE, "Live events for client apps (SSE)", "events.md"),
    DEFAULT_SMS(Tab.SETTINGS, "Default SMS app", Symbol.MESSAGES, "Get every one-time code, and read and write texts here", "default-sms-app.md"),
    STORAGE(Tab.SETTINGS, "Storage", Symbol.STORAGE, "How long messages are kept", "settings.md#storage"),
    BACKUP(Tab.SETTINGS, "Backup & restore", Symbol.SAVE, "Save or restore everything", "settings.md#backup-and-restore"),
    UPDATES(Tab.SETTINGS, "Updates", Symbol.UPDATE, "New versions of this app", "settings.md#updates"),
    ABOUT(Tab.SETTINGS, "About & help", Symbol.GUIDE, "User guide, source code, and where to report a problem", "README.md"),
}

@Composable
internal fun SettingsScreen(app: GatewayApp, open: (SettingsPage) -> Unit) {
    val look by app.look.look.collectAsStateWithLifecycle()
    val update by app.updater.state.collectAsStateWithLifecycle()
    val isDefaultSms = isDefaultSmsApp()
    var autoStart by remember { mutableStateOf(app.settings.autoStart) }
    val version = "Version ${BuildConfig.VERSION_NAME}"
    val newer = when (val state = update) {
        is UpdateState.UpdateAvailable -> state.release.tagName
        is UpdateState.ReadyToInstall -> state.release.tagName
        else -> null
    }

    Page(
        header = {
            TabHeader(
                Tab.SETTINGS,
                when {
                    newer != null -> "$version. $newer is available"
                    update is UpdateState.UpToDate -> "$version, up to date"
                    else -> version
                },
            )
        },
        columns = true,
    ) {
        Panel { LookRow(look, app.look::choose) }
        Panel {
            SwitchRow(
                "Start on boot", autoStart,
                {
                    app.settings.autoStart = it
                    autoStart = it
                },
                detail = "Brings the server and the admin page back after a restart of the phone or an app update.",
                symbol = Symbol.POWER,
            )
            HorizontalDivider()
            PageRow(SettingsPage.DEFAULT_SMS, open, if (isDefaultSms) "On" else "Off")
        }
        Panel {
            val days = app.settings.messageRetentionDays
            PageRow(SettingsPage.STORAGE, open, if (days == 0) "Messages are kept forever" else "Messages are kept for ${many(days.toLong(), "day")}")
            HorizontalDivider()
            PageRow(SettingsPage.BACKUP, open)
            HorizontalDivider()
            PageRow(SettingsPage.UPDATES, open, newer?.let { "$it is available" } ?: SettingsPage.UPDATES.summary)
            HorizontalDivider()
            PageRow(SettingsPage.ABOUT, open)
        }
    }
}

@Composable
internal fun SettingsPageScreen(app: GatewayApp, page: SettingsPage, back: () -> Unit, openKey: (String) -> Unit) {
    val context = LocalContext.current
    val state by GatewayService.state.collectAsStateWithLifecycle()
    val running = state is ServerState.Running
    Page(
        header = {
            Header(
                page.title, page.summary, asleep = !running,
                // Through the dispatcher, so a page with unsaved changes can ask first.
                back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher?.let { { it.onBackPressed() } } ?: back,
                help = { openInBrowser(context, docsUrl(page.help)) },
                art = { HeaderSymbol(page.symbol) },
            )
        },
        columns = true,
    ) {
        when (page) {
            SettingsPage.SERVER -> ServerSection(app, running)
            SettingsPage.TUNNEL -> TunnelSection(app, (state as? ServerState.Running)?.port ?: app.settings.port)
            SettingsPage.API_KEYS -> ApiKeysSection(app, openKey)
            SettingsPage.WEBHOOKS -> {
                WebhooksSection(app)
                WebhookRetrySettings(app)
            }
            SettingsPage.EVENT_STREAM -> EventStreamSettings(app)
            SettingsPage.ADMIN -> AdminSection(app)
            SettingsPage.DEFAULT_SMS -> DefaultSmsSection()
            SettingsPage.STORAGE -> StorageSettings(app)
            SettingsPage.BACKUP -> BackupSection(app)
            SettingsPage.UPDATES -> UpdateSection(app)
            SettingsPage.ABOUT -> {
                Section("Version", Symbol.PHONE) {
                    ValueRow("Version", BuildConfig.VERSION_NAME)
                    ValueRow("App ID", BuildConfig.APPLICATION_ID, monospace = true)
                }
                HelpLinks()
            }
        }
    }
}

/** Ways into the user guide, and to the project, for the About page. */
@Composable
private fun HelpLinks() {
    val context = LocalContext.current
    Section("Help", Symbol.GUIDE) {
        Muted(
            "The user guide is on GitHub. The ? at the top of each screen opens the part about that screen.",
        )
        listOf(
            Triple(Symbol.GUIDE, "User guide", docsUrl("README.md")),
            Triple(Symbol.START, "Getting started", docsUrl("getting-started.md")),
            Triple(Symbol.PAGE, "API reference", docsUrl("api.md")),
            Triple(Symbol.HELP, "Troubleshooting", docsUrl("troubleshooting.md")),
            Triple(Symbol.WARNING, "Report a problem", "$REPO_URL/issues"),
            Triple(Symbol.WEBSITE, "Source code and releases", REPO_URL),
        ).forEach { (symbol, label, url) ->
            SymbolRow(symbol, label, null, onClick = { openInBrowser(context, url) })
        }
    }
}

/** A change waiting for the user to confirm it in a dialog, e.g. one that restarts the server. */
internal class PendingChange(val title: String, val text: String, val confirmLabel: String, val commit: () -> Unit)

@Composable
internal fun PendingChangeDialog(pending: PendingChange?, onDismiss: () -> Unit) {
    pending ?: return
    ConfirmDialog(
        title = pending.title,
        text = pending.text,
        confirmLabel = pending.confirmLabel,
        destructive = false,
        onDismiss = onDismiss,
        onConfirm = {
            onDismiss()
            pending.commit()
        },
    )
}

@Composable
private fun WebhookRetrySettings(app: GatewayApp) {
    val settings = app.settings
    var editing by rememberSaveable { mutableStateOf(false) }
    var interval by rememberSaveable { mutableStateOf(settings.webhookRetryIntervalSeconds.toString()) }
    var maxHours by rememberSaveable { mutableStateOf(settings.webhookRetryMaxHours.toString()) }

    fun reset() {
        interval = settings.webhookRetryIntervalSeconds.toString()
        maxHours = settings.webhookRetryMaxHours.toString()
    }

    EditableSection(
        title = "Webhook retries",
        symbol = Symbol.REFRESH,
        editing = editing,
        onEditingChange = { editing = it },
        dirty = interval != settings.webhookRetryIntervalSeconds.toString() ||
            maxHours != settings.webhookRetryMaxHours.toString(),
        onDiscard = ::reset,
        onSave = save@{
            val newInterval = interval.toIntOrNull()?.takeIf { it >= 10 }
                ?: return@save "The retry interval must be at least 10 seconds."
            val newMax = maxHours.toIntOrNull()?.takeIf { it in 1..Settings.MAX_RETRY_MAX_HOURS }
                ?: return@save "Give up after 1 to ${Settings.MAX_RETRY_MAX_HOURS} hours (30 days)."
            settings.webhookRetryIntervalSeconds = newInterval
            settings.webhookRetryMaxHours = newMax
            editing = false
            null
        },
        view = {
            Muted(
                "A failed webhook is retried after 10s, 20s, 40s, ... and then at this interval.",
            )
            ValueRow("Retry interval", "${settings.webhookRetryIntervalSeconds} s")
            ValueRow("Give up after", "${settings.webhookRetryMaxHours} h")
        },
        edit = {
            OutlinedTextField(
                value = interval,
                onValueChange = { interval = digits(it) },
                label = { Text("Retry interval (seconds, min 10)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            OutlinedTextField(
                value = maxHours,
                onValueChange = { maxHours = digits(it) },
                label = { Text("Give up after (hours, 1 to ${Settings.MAX_RETRY_MAX_HOURS})") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        },
    )
}

@Composable
private fun EventStreamSettings(app: GatewayApp) {
    val stream = app.events
    val enabled by stream.enabled.collectAsStateWithLifecycle()
    val clients by stream.clients.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf(false) }
    var on by rememberSaveable { mutableStateOf(enabled) }
    var pending by remember { mutableStateOf<PendingChange?>(null) }

    EditableSection(
        title = "Event stream",
        symbol = Symbol.LIVE,
        editing = editing,
        onEditingChange = { editing = it },
        dirty = on != enabled,
        onDiscard = { on = enabled },
        onSave = save@{
            if (on == enabled) {
                editing = false
                return@save null
            }
            val commit = {
                val wanted = on
                app.scope.launch { stream.setEnabled(wanted) }
                editing = false
            }
            pending = if (on) {
                PendingChange(
                    title = "Turn on the event stream?",
                    text = "GET /api/v1/events starts answering. Any API key with the \"follow the event " +
                        "stream\" permission can then follow every incoming SMS and status update live.\n\nFrom now on, events are also kept in the " +
                        "database (as long as messages, at most ${EventStream.MAX_KEPT}) so clients can catch up " +
                        "after a dropped connection.",
                    confirmLabel = "Turn on",
                    commit = commit,
                )
            } else {
                PendingChange(
                    title = "Turn off the event stream?",
                    text = (if (clients > 0) "$clients connected client${if (clients == 1) " is" else "s are"} " +
                        "disconnected. " else "") +
                        "GET /api/v1/events answers 404 until you turn it on again. The events kept for it are deleted. " +
                        "Your messages stay.",
                    confirmLabel = "Turn off",
                    commit = commit,
                )
            }
            null
        },
        view = {
            Muted(
                "Server-Sent Events at GET /api/v1/events: the same events webhooks get, pushed live to " +
                    "apps that keep a connection open, such as a client app on another phone. " +
                    "Needs an API key with the \"follow the event stream\" permission.",
            )
            ValueRow("Serve the event stream", onOff(enabled))
            if (enabled) ValueRow("Connected clients", clients.toString())
        },
        edit = {
            SwitchRow(
                "Serve the event stream",
                on,
                { on = it },
                detail = "When off, the endpoint isn't served (404).",
            )
        },
    )

    PendingChangeDialog(pending) { pending = null }
}

@Composable
private fun StorageSettings(app: GatewayApp) {
    val context = LocalContext.current
    val settings = app.settings
    val scope = rememberCoroutineScope()
    var editing by rememberSaveable { mutableStateOf(false) }
    var days by rememberSaveable { mutableStateOf(settings.messageRetentionDays.toString()) }
    var pending by remember { mutableStateOf<PendingChange?>(null) }
    var confirmCleanup by remember { mutableStateOf(false) }
    var sizeRefresh by remember { mutableIntStateOf(0) }
    val dbBytes = remember(sizeRefresh) {
        AppDatabase.sizeOnDisk(context)
    }

    fun retentionText(d: Int) = if (d == 0) "Forever" else "$d day${if (d == 1) "" else "s"}"

    EditableSection(
        title = "Message retention",
        symbol = Symbol.TIME,
        editing = editing,
        onEditingChange = { editing = it },
        dirty = days != settings.messageRetentionDays.toString(),
        onDiscard = { days = settings.messageRetentionDays.toString() },
        onSave = save@{
            val newDays = days.toIntOrNull() ?: return@save "Enter a number of days, or 0 to keep forever."
            val old = settings.messageRetentionDays
            val commit = {
                settings.messageRetentionDays = newDays
                editing = false
            }
            if (newDays != 0 && (old == 0 || newDays < old)) {
                pending = PendingChange(
                    title = "Keep messages for ${retentionText(newDays).lowercase()}?",
                    text = "At the next daily cleanup, messages older than ${retentionText(newDays).lowercase()} " +
                        "are deleted for good.",
                    confirmLabel = "Save",
                    commit = commit,
                )
            } else {
                commit()
            }
            null
        },
        view = {
            Muted(
                "Once a day, older messages are deleted and the database is compacted. " +
                    "Messages still being sent are always kept.",
            )
            ValueRow("Keep messages for", retentionText(settings.messageRetentionDays))
        },
        edit = {
            OutlinedTextField(
                value = days,
                onValueChange = { days = digits(it) },
                label = { Text("Keep messages for (days, 0 = forever)") },
                supportingText = { Text("Default ${Settings.DEFAULT_RETENTION_DAYS}") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        },
    )

    Section("Database", Symbol.STORAGE) {
        ValueRow("Size", bytes(dbBytes))
        OutlinedButton(onClick = { confirmCleanup = true }) { Text("Clean up now") }
    }

    PendingChangeDialog(pending) { pending = null }
    if (confirmCleanup) {
        ConfirmDialog(
            title = "Clean up now?",
            text = if (settings.messageRetentionDays == 0) {
                "Nothing is deleted, since messages are kept forever. The database is compacted."
            } else {
                "Messages older than ${retentionText(settings.messageRetentionDays).lowercase()} are deleted " +
                    "for good, and the database is compacted."
            },
            confirmLabel = "Clean up",
            onDismiss = { confirmCleanup = false },
            onConfirm = {
                confirmCleanup = false
                CleanupWorker.runNow(context)
                // The job runs in the background; re-read the size once it has had time to finish.
                scope.launch {
                    delay(3_000)
                    sizeRefresh++
                }
            },
        )
    }
}

internal fun formatDateTime(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(millis))
