package io.github.jpbaking.smsgateway.admin

import android.Manifest
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import io.github.jpbaking.smsgateway.BuildConfig
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.backup.BackupUiState
import io.github.jpbaking.smsgateway.data.Scope
import io.github.jpbaking.smsgateway.data.SecretBox
import io.github.jpbaking.smsgateway.data.SendLimits
import io.github.jpbaking.smsgateway.data.WebhookOrigin
import io.github.jpbaking.smsgateway.design.Range
import io.github.jpbaking.smsgateway.net.ListenMode
import io.github.jpbaking.smsgateway.server.CreateWebhookRequest
import io.github.jpbaking.smsgateway.server.toEntity
import io.github.jpbaking.smsgateway.service.GatewayService
import io.github.jpbaking.smsgateway.service.ServerState
import io.github.jpbaking.smsgateway.service.lanAddresses
import io.github.jpbaking.smsgateway.service.localIpv4Addresses
import io.github.jpbaking.smsgateway.stats.TextStats
import io.github.jpbaking.smsgateway.stats.UsageReading
import io.github.jpbaking.smsgateway.stats.usageColumns
import io.github.jpbaking.smsgateway.tunnel.TunnelState
import io.github.jpbaking.smsgateway.tunnel.ofAdmin
import io.github.jpbaking.smsgateway.tunnel.ofApi
import io.github.jpbaking.smsgateway.updater.ApkInstaller
import io.github.jpbaking.smsgateway.updater.InstallLaunchResult
import io.github.jpbaking.smsgateway.updater.UpdateState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.ZoneId

/** The real app behind the admin port. */
class AppAdminHost(private val app: GatewayApp) : AdminHost {
    private val saved get() = app.settings

    // The server

    override suspend fun switch(on: Boolean) {
        if (on) GatewayService.start(app) else GatewayService.stop(app)
        withTimeoutOrNull(SWITCH_MS) { GatewayService.state.first { (it is ServerState.Running) == on } }
    }

    override suspend fun status(): AdminStatusJson {
        val state = GatewayService.state.value
        val tunnel = app.tunnel.state.value
        val keys = app.db.apiKeys().all()
        return AdminStatusJson(
            time = System.currentTimeMillis(),
            version = BuildConfig.VERSION_NAME,
            features = ADMIN_FEATURES,
            connection = ConnectionJson(),
            server = ServerJson(
                state = when (state) {
                    is ServerState.Running -> "running"
                    is ServerState.Error -> "failed"
                    ServerState.Stopped -> "stopped"
                },
                problem = (state as? ServerState.Error)?.message,
                port = (state as? ServerState.Running)?.port ?: saved.port,
                httpsPort = (state as? ServerState.Running)?.httpsPort,
                addresses = addresses(state, tunnel),
            ),
            phone = phone(),
            sims = app.sims.activeSims(),
            tunnel = tunnelJson(tunnel),
            today = today(),
            usage = usage(),
            apiKeys = keys.size,
            webhooks = app.db.webhooks().all().size,
            listeners = app.events.clients.value,
            backup = backup(),
            update = update(),
            problems = problems(keys.size, keys.count { it.needsReview }),
        )
    }

    private fun addresses(state: ServerState, tunnel: TunnelState): List<AddressJson> {
        if (state !is ServerState.Running) return emptyList()
        val hostname = app.tunnel.routes.value.ofApi(saved).takeIf { tunnel is TunnelState.Connected }
        val local = when (saved.listenMode) {
            ListenMode.TUNNEL_ONLY -> emptyList()
            ListenMode.LAN -> lanAddresses(app.cellular)
            ListenMode.ANYWHERE -> localIpv4Addresses()
        }.flatMap { ip ->
            listOfNotNull(
                state.httpsPort?.let { "https://$ip:$it" },
                "http://$ip:${state.port}".takeUnless { state.httpLocalOnly },
            )
        }
        return listOfNotNull(hostname?.let { AddressJson("internet", "https://$it") }) + local.map { AddressJson("local", it) }
    }

    private fun tunnelJson(state: TunnelState) = TunnelJson(
        state = when (state) {
            TunnelState.Off -> "off"
            TunnelState.Connecting -> "connecting"
            is TunnelState.Connected -> "connected"
            else -> "problem"
        },
        problem = when (state) {
            TunnelState.NotBundled -> "cloudflared isn't included in this build."
            TunnelState.MissingToken -> "The tunnel has no token."
            TunnelState.WaitingForNetwork -> "Waiting for Wi-Fi or mobile data."
            is TunnelState.Reconnecting -> "Reconnecting: ${state.reason}"
            else -> null
        },
        connections = (state as? TunnelState.Connected)?.connections ?: 0,
        apiHostname = app.tunnel.routes.value.ofApi(saved),
        adminHostname = app.tunnel.routes.value.ofAdmin(saved),
    )

    private fun phone(): PhoneJson {
        // Android keeps the last one, so this only reads it.
        val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        fun value(name: String) = battery?.getIntExtra(name, -1)?.takeIf { it >= 0 }
        val level = value(BatteryManager.EXTRA_LEVEL)
        val scale = value(BatteryManager.EXTRA_SCALE)?.takeIf { it > 0 }
        return PhoneJson(
            model = Build.MODEL,
            android = Build.VERSION.RELEASE,
            batteryPercent = if (level != null && scale != null) level * 100 / scale else null,
            charging = value(BatteryManager.EXTRA_PLUGGED)?.let { it > 0 },
            batteryCelsius = value(BatteryManager.EXTRA_TEMPERATURE)?.let { it / 10.0 },
        )
    }

    private suspend fun today(): TodayJson {
        val midnight = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val stats = TextStats.of(app.db.messages().observeFacts(midnight).first(), listOf(midnight))
        return TodayJson(stats.received, stats.sent, stats.failed, stats.onTheWay, bySim(stats))
    }

    private fun bySim(stats: TextStats) = stats.bySim.map { SimTextsJson(it.slot.takeIf { slot -> slot >= 0 }, it.received, it.sent) }

    private var lastReading: UsageReading? = null
    private var lastPercent: Double? = null

    /** Measuring takes a moment, so pages that ask at the same time share the numbers of the last seconds. */
    @Synchronized
    private fun usage(): UsageJson {
        val meter = app.usageMeter
        val now = meter.read()
        val before = lastReading
        if (before == null || now.atMillis - before.atMillis >= READING_MS) {
            lastPercent = before?.let { now.cpuPercentSince(it, meter.cores) }
            lastReading = now
        }
        val phone = meter.phone()
        return UsageJson(lastPercent, now.memory, phone.memory, phone.freeMemory, meter.disk()?.total, phone.disk, phone.freeDisk)
    }

    private fun problems(keys: Int, toReview: Int) = buildList {
        fun problem(id: String, message: String) = add(ProblemJson(id, message))
        (GatewayService.state.value as? ServerState.Error)?.let { problem("server", it.message) }
        val missing = listOf(Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_PHONE_STATE)
            .any { ContextCompat.checkSelfPermission(app, it) != PackageManager.PERMISSION_GRANTED }
        if (missing) problem("permissions", "The app lacks permissions for SMS or the SIM cards. Grant them on the phone.")
        if (saved.httpsEnabled && saved.tlsMaterial() == null) {
            problem("certificate", "HTTPS is on, but there is no certificate, so the server can't start. Set it up on the phone.")
        }
        if (saved.listenMode == ListenMode.TUNNEL_ONLY && !(app.tunnel.isBundled && saved.tunnelReady)) {
            problem("tunnel-only", "Only the tunnel may reach the server, but it is off or has no token.")
        }
        if (keys == 0) problem("no-keys", "There are no API keys yet, so the server refuses every request.")
        if (toReview > 0) {
            val who = if (toReview == 1) "1 API key has" else "$toReview API keys have"
            problem("keys-to-review", "$who every permission, from before permissions existed. Keep only what each one needs.")
        }
        if (!app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName)) {
            problem("battery", "Battery optimization may pause the gateway while the screen is off. Allow it to run in the background on the phone.")
        }
        app.backupManager.config.value.lastBackupError?.let { problem("backup", "The last backup failed: $it") }
    }

    // Settings

    override val settings: AdminSettings
        get() {
            val update = app.updater.config.value
            val backup = app.backupManager.config.value
            return AdminSettings(
                startOnBoot = saved.autoStart,
                ports = saved.ports,
                listenMode = saved.listenMode,
                httpsEnabled = saved.httpsEnabled,
                httpsPort = saved.httpsPort,
                eventStream = saved.eventStreamEnabled,
                webhooksPhoneOnly = saved.webhooksPhoneOnly,
                webhookRetrySeconds = saved.webhookRetryIntervalSeconds,
                webhookRetryHours = saved.webhookRetryMaxHours,
                retentionDays = saved.messageRetentionDays,
                tunnel = saved.tunnelEnabled,
                hasTunnelToken = !saved.tunnelToken.isNullOrBlank(),
                tunnelHostname = app.tunnel.routes.value.ofApi(saved).orEmpty(),
                autoUpdate = update.autoUpdateEnabled,
                updateFrequency = update.frequency,
                updateWifiOnly = update.wifiOnly,
                backup = backup.scheduledEnabled,
                backupFrequency = backup.frequency,
                backupKeep = backup.keepLast,
            )
        }

    override suspend fun save(after: AdminSettings, by: AdminCaller) {
        val before = settings
        saved.autoStart = after.startOnBoot
        saved.port = after.ports.http
        saved.listenMode = after.listenMode
        if (after.eventStream != before.eventStream) app.events.setEnabled(after.eventStream)
        saved.webhooksPhoneOnly = after.webhooksPhoneOnly
        saved.webhookRetryIntervalSeconds = after.webhookRetrySeconds
        saved.webhookRetryMaxHours = after.webhookRetryHours
        saved.messageRetentionDays = after.retentionDays

        saved.tunnelEnabled = after.tunnel
        if (after.newTunnelToken != null) saved.tunnelToken = after.newTunnelToken else if (!after.hasTunnelToken) saved.tunnelToken = null
        // Before anything restarts, so the owner hears of it in any case.
        if (after.newTunnelToken != null) runCatching { app.notifier.tunnelTokenChanged(nameOf(by)) }
        if (after.listenMode == ListenMode.ANYWHERE && before.listenMode != ListenMode.ANYWHERE) {
            runCatching { app.notifier.listenModeOpened(nameOf(by)) }
        }
        // Leaves the tunnel alone if none of that matters to it.
        app.tunnel.reload()

        if (after.autoUpdate != before.autoUpdate) app.updater.setAutoUpdateEnabled(after.autoUpdate)
        if (after.updateFrequency != before.updateFrequency) app.updater.setFrequency(after.updateFrequency)
        if (after.updateWifiOnly != before.updateWifiOnly) app.updater.setWifiOnly(after.updateWifiOnly)
        if (after.backup != before.backup) app.backupManager.setScheduledEnabled(after.backup)
        if (after.backupFrequency != before.backupFrequency) app.backupManager.setFrequency(after.backupFrequency)
        if (after.backupKeep != before.backupKeep) app.backupManager.setKeepLast(after.backupKeep)

        val elsewhere = after.ports != before.ports || after.listenMode != before.listenMode
        if (elsewhere && GatewayService.state.value is ServerState.Running) GatewayService.restart(app)
    }

    // API keys and webhooks

    override suspend fun apiKeys() = app.db.apiKeys().all()

    override suspend fun createApiKey(name: String, scopes: Set<Scope>, by: AdminCaller, limits: (SendLimits) -> SendLimits) = app.apiKeys.create(name, scopes, limits)
        .also { runCatching { app.notifier.apiKeyAdded(nameOf(by), it.record.name) } }

    override suspend fun changeApiKey(id: String, enabled: Boolean?, scopes: Set<Scope>?, by: AdminCaller, limits: ((SendLimits) -> SendLimits)?) {
        if (scopes != null) {
            val existing = app.db.apiKeys().get(id)
            app.apiKeys.setScopes(id, scopes)
            val added = scopes - existing?.scopeSet().orEmpty()
            if (existing != null && added.isNotEmpty()) {
                runCatching { app.notifier.apiKeyScopesExpanded(nameOf(by), existing.name, added) }
            }
        }
        if (limits != null) app.db.apiKeys().get(id)?.let { existing ->
            val before = SendLimits.of(existing)
            val after = limits(before)
            app.apiKeys.setLimits(id, after)
            if (after.allowsMoreThan(before)) runCatching { app.notifier.apiKeyLimitsRaised(nameOf(by), existing.name) }
        }
        enabled?.let { app.apiKeys.setEnabled(id, it) }
    }

    override suspend fun regenerateApiKey(id: String) = app.apiKeys.regenerate(id)
    override suspend fun revokeApiKey(id: String) { app.apiKeys.revoke(id) }

    override suspend fun webhooks() = app.db.webhooks().all()

    override suspend fun addWebhook(request: CreateWebhookRequest, by: AdminCaller) =
        request.toEntity(keyId = null, keyName = by.name, via = WebhookOrigin.ADMIN).let { hook ->
            app.db.webhooks().insert(hook)
            runCatching { app.notifier.webhookAdded(nameOf(by), hook.url) }
            hook to SecretBox.decrypt(hook.secret)
        }

    override suspend fun switchWebhook(id: String, on: Boolean) { app.db.webhooks().setEnabled(id, on) }
    override suspend fun deleteWebhook(id: String) { app.db.webhooks().delete(id) }

    override suspend fun deleteMessage(id: String) = app.eraser.delete(id)

    private fun nameOf(caller: AdminCaller) = "Admin key \"${caller.name}\""

    // The rest

    override suspend fun stats(range: Range): StatsJson {
        val starts = range.starts(System.currentTimeMillis())
        val stats = TextStats.of(app.db.messages().observeFacts(starts.first()).first(), starts)
        val usage = usageColumns(app.db.usage().observeSince(starts.first()).first(), starts)
        return StatsJson(
            range = range.name.lowercase(),
            columns = stats.columns.zip(usage) { texts, used ->
                StatsColumnJson(
                    texts.start, range.nameOf(texts.start, long = true), range.nameOf(texts.start, long = false),
                    texts.received, texts.sent, texts.failed, texts.parts, used.cpuPercent, used.memory, used.disk,
                )
            },
            received = stats.received,
            sent = stats.sent,
            delivered = stats.delivered,
            failed = stats.failed,
            onTheWay = stats.onTheWay,
            parts = stats.parts,
            byKey = stats.byKey.map { TallyJson(it.name, it.count) },
            bySim = bySim(stats),
            failures = stats.failures.map { TallyJson(it.name, it.count) },
            retentionDays = saved.messageRetentionDays,
        )
    }

    override fun tunnelLog() = app.tunnel.log.value

    override val hasBackupFolder get() = app.backupManager.hasWritableFolder()
    override fun backUp() = app.backupManager.runManualBackup()

    private fun backup() = app.backupManager.config.value.let {
        BackupJson(
            folder = hasBackupFolder,
            folderName = it.folderDisplayName,
            running = app.backupManager.state.value is BackupUiState.Busy,
            lastAt = it.lastBackupAtMs.takeIf { at -> at > 0 },
            lastFile = it.lastBackupFileName,
            problem = it.lastBackupError,
        )
    }

    /** Android 12 lets an app update itself without a tap. A debug build isn't what a release would replace. */
    private val updatesAlone
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !BuildConfig.DEBUG && ApkInstaller.canRequestPackageInstalls(app)

    private fun update(): UpdateJson {
        val state = app.updater.state.value
        val release = when (state) {
            is UpdateState.UpdateAvailable -> state.release
            is UpdateState.Downloading -> state.release
            is UpdateState.ReadyToInstall -> state.release
            is UpdateState.BackingUpBeforeInstall -> state.release
            is UpdateState.Installing -> state.release
            is UpdateState.Error -> state.release
            else -> null
        }
        return UpdateJson(
            activity = when (state) {
                UpdateState.Checking -> "checking"
                is UpdateState.Downloading -> "downloading"
                is UpdateState.BackingUpBeforeInstall, is UpdateState.Installing -> "installing"
                else -> "idle"
            },
            percent = (state as? UpdateState.Downloading)?.takeIf { it.totalBytes > 0 }?.let { (it.bytesDownloaded * 100 / it.totalBytes).toInt() },
            available = release?.tagName,
            notesUrl = release?.htmlUrl,
            alone = updatesAlone,
            checkedAt = app.updater.config.value.lastCheckedAtMs.takeIf { it > 0 },
            problem = (state as? UpdateState.Error)?.message,
        )
    }

    override fun checkForUpdate() = app.updater.checkForUpdates()

    override fun installUpdate(): String? {
        if (!updatesAlone) {
            return "Somebody has to install it on the phone. It works from here with Android 12 or newer, once the app may install apps."
        }
        // An update always makes a backup first.
        if (!hasBackupFolder) return "Somebody has to choose a folder for backups on the phone first, under Settings > Backup & restore."
        val state = app.updater.state.value
        return when {
            state is UpdateState.ReadyToInstall -> install()
            state is UpdateState.UpdateAvailable -> null.also { downloadAndInstall(state) }
            state is UpdateState.Downloading || state is UpdateState.BackingUpBeforeInstall || state is UpdateState.Installing -> null
            else -> "There is no newer version. Check first."
        }
    }

    private fun downloadAndInstall(found: UpdateState.UpdateAvailable) {
        app.updater.download(found.release)
        app.scope.launch {
            // Not if somebody at the phone has stopped the download in the meantime.
            if (app.updater.state.first { it !is UpdateState.Downloading } is UpdateState.ReadyToInstall) install()
        }
    }

    private fun install(): String? = when (val result = app.updater.install(app)) {
        InstallLaunchResult.Committed -> null
        is InstallLaunchResult.Failed -> result.message
        is InstallLaunchResult.NeedsPermission, InstallLaunchResult.NeedsBackupFolder -> "Somebody has to install it on the phone."
    }

    private companion object {
        const val SWITCH_MS = 5_000L
        const val READING_MS = 3_000L
    }
}
