package io.github.jpbaking.smsgateway

import android.app.Application
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.jpbaking.smsgateway.admin.AdminApi
import io.github.jpbaking.smsgateway.admin.AppAdminHost
import io.github.jpbaking.smsgateway.backup.BackupAppTag
import io.github.jpbaking.smsgateway.backup.BackupHost
import io.github.jpbaking.smsgateway.backup.BackupManager
import io.github.jpbaking.smsgateway.backup.BackupPayload
import io.github.jpbaking.smsgateway.backup.ParsedBackupArchive
import io.github.jpbaking.smsgateway.data.AdminKeys
import io.github.jpbaking.smsgateway.data.ApiKeys
import io.github.jpbaking.smsgateway.data.AppDatabase
import io.github.jpbaking.smsgateway.data.GatewayBackupCodec
import io.github.jpbaking.smsgateway.data.MessageEraser
import io.github.jpbaking.smsgateway.data.SendLimits
import io.github.jpbaking.smsgateway.data.Settings
import io.github.jpbaking.smsgateway.data.TunnelMode
import io.github.jpbaking.smsgateway.defaultsms.DefaultSms
import io.github.jpbaking.smsgateway.defaultsms.MessageNotifier
import io.github.jpbaking.smsgateway.defaultsms.MessagingPrefs
import io.github.jpbaking.smsgateway.defaultsms.PhoneContacts
import io.github.jpbaking.smsgateway.defaultsms.PhoneStore
import io.github.jpbaking.smsgateway.design.LookStore
import io.github.jpbaking.smsgateway.maintenance.CleanupWorker
import io.github.jpbaking.smsgateway.net.CellularAddresses
import io.github.jpbaking.smsgateway.service.Notifier
import io.github.jpbaking.smsgateway.server.EventStream
import io.github.jpbaking.smsgateway.service.AdminState
import io.github.jpbaking.smsgateway.service.GatewayService
import io.github.jpbaking.smsgateway.service.ServerState
import io.github.jpbaking.smsgateway.sms.SimRepository
import io.github.jpbaking.smsgateway.sms.SmsSender
import io.github.jpbaking.smsgateway.stats.UsageMeter
import io.github.jpbaking.smsgateway.stats.UsageRecorder
import io.github.jpbaking.smsgateway.tunnel.CloudflaredTunnel
import io.github.jpbaking.smsgateway.ui.Once
import io.github.jpbaking.smsgateway.updater.AppUpdater
import io.github.jpbaking.smsgateway.webhook.WebhookDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Holds the app-wide singletons. A DI framework would be overkill for this size of app.
 *
 * The transport-facing pieces (HTTP server today, a cloud relay client later) only talk to
 * [sender], [sims], [db] and [webhooks], so a second transport can be added next to the
 * HTTP server without touching the SMS code.
 */
class GatewayApp : Application(), BackupHost {
    /** For work that outlives a screen or a broadcast. What fails in it is logged, and doesn't take the app down. */
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Log.e(TAG, "Background work failed", e) },
    )

    override val backupAppTag: String = BackupAppTag.GATEWAY
    // From the app's former name. With another one, older backups would no longer count as its own, and never be cleaned up.
    override val backupFilePrefix: String = "sms-gateway-backup"
    override lateinit var backupManager: BackupManager
        private set

    lateinit var db: AppDatabase
        private set
    lateinit var settings: Settings
        private set
    lateinit var apiKeys: ApiKeys
        private set
    lateinit var adminKeys: AdminKeys
        private set
    lateinit var sims: SimRepository
        private set
    lateinit var webhooks: WebhookDispatcher
        private set
    lateinit var events: EventStream
        private set
    lateinit var eraser: MessageEraser
        private set
    lateinit var sender: SmsSender
        private set
    lateinit var tunnel: CloudflaredTunnel
        private set
    lateinit var usageMeter: UsageMeter
        private set
    lateinit var usageRecorder: UsageRecorder
        private set
    lateinit var look: LookStore
        private set
    lateinit var cellular: CellularAddresses
        private set
    lateinit var notifier: Notifier
        private set
    lateinit var updater: AppUpdater
        private set
    lateinit var phoneStore: PhoneStore
        private set
    lateinit var phoneContacts: PhoneContacts
        private set
    lateinit var messageNotifier: MessageNotifier
        private set
    lateinit var messagingPrefs: MessagingPrefs
        private set

    /** The key or secret that was just made on the phone, until somebody has read it. Only in memory. */
    var once by mutableStateOf<Once?>(null)

    override fun onCreate() {
        super.onCreate()
        instance = this
        settings = Settings(this)
        settings.settleDefaults(existing = AppDatabase.exists(this))
        db = AppDatabase.create(this)
        retireQuickTunnel()
        events = EventStream(db.events(), settings)
        eraser = MessageEraser(db, events)
        // A key that is disabled, revoked or regenerated loses its open event streams at once.
        sims = SimRepository(this)
        apiKeys = ApiKeys(db.apiKeys(), settings, db.webhooks(), onAccessReduced = events::closeStreamsOf) { SendLimits.forNewKey(sims.countries()) }
        scope.launch { apiKeys.migrateLegacyKey() }
        adminKeys = AdminKeys(db.adminKeys())
        CleanupWorker.schedule(this)
        webhooks = WebhookDispatcher(this, db.webhooks(), events, apiKeys)
        phoneStore = PhoneStore(this)
        phoneContacts = PhoneContacts(this)
        messagingPrefs = MessagingPrefs(this)
        messageNotifier = MessageNotifier(this, phoneStore, phoneContacts)
        sender = SmsSender(this, db.messages(), webhooks, phoneStore)
        tunnel = CloudflaredTunnel(this, settings)
        usageMeter = UsageMeter(this)
        usageRecorder = UsageRecorder(usageMeter, db.usage(), scope)
        look = LookStore(this)
        cellular = CellularAddresses(this)
        notifier = Notifier(this)
        scope.launch { DefaultSms.syncLauncherIcon(this@GatewayApp) }
        backupManager = BackupManager(context = this, host = this, scope = scope)
        updater = AppUpdater(
            context = this,
            currentVersion = BuildConfig.VERSION_NAME,
            apkAssetPrefix = "lazy-droid-sms-",
            owner = "LazyDroidSMS",
            repo = "lazy-droid-sms",
            appName = "LazyDroidSMS",
            scope = scope,
        )
    }

    /**
     * Quick tunnels are switched off in this build. If one was in use, turn the tunnel off and
     * leave a notice for the Status screen, instead of failing to connect without a word.
     */
    private fun retireQuickTunnel() {
        if (BuildConfig.QUICK_TUNNEL_ENABLED || settings.tunnelMode != TunnelMode.QUICK) return
        if (settings.tunnelEnabled) {
            settings.tunnelEnabled = false
            settings.quickTunnelRemovedNotice = true
        }
        settings.tunnelMode = TunnelMode.TOKEN
    }

    override suspend fun exportBackupPayload(reason: String): BackupPayload =
        GatewayBackupCodec.export(this, reason)

    override suspend fun importBackupPayload(archive: ParsedBackupArchive) =
        GatewayBackupCodec.restore(this, archive)

    /** What the admin port can do. Measures what it shows since the last time, so there is only one. */
    val adminApi by lazy { AdminApi(AppAdminHost(this)) }

    override fun beforeSelfUpdate() {
        settings.restartAfterUpdate = GatewayService.state.value is ServerState.Running ||
            GatewayService.admin.value is AdminState.Running
    }

    companion object {
        private const val TAG = "GatewayApp"

        lateinit var instance: GatewayApp
            private set
    }
}
