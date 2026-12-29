package io.github.jpbaking.smsgateway.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.R
import io.github.jpbaking.smsgateway.admin.AdminServer
import io.github.jpbaking.smsgateway.data.Settings
import io.github.jpbaking.smsgateway.net.AccessPolicy
import io.github.jpbaking.smsgateway.net.ListenMode
import io.github.jpbaking.smsgateway.server.GatewayServer
import io.github.jpbaking.smsgateway.tls.TlsFrontend
import io.github.jpbaking.smsgateway.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.net.InetAddress

sealed interface ServerState {
    data object Stopped : ServerState
    /**
     * [port] is the plain HTTP port; [httpsPort] is set when HTTPS is on. With [httpLocalOnly],
     * plain HTTP only answers on 127.0.0.1 (for the tunnel), so other devices must use HTTPS.
     */
    data class Running(val port: Int, val httpsPort: Int? = null, val httpLocalOnly: Boolean = false) : ServerState
    data class Error(val message: String) : ServerState
}

/** The admin port. It's apart from the server: stopping that leaves this open, or nobody could start it from elsewhere. */
sealed interface AdminState {
    data object Off : AdminState

    /**
     * [port] is plain HTTP. Devices on the local network use it too if [plainOnLan], or [httpsPort] if there is one.
     * With neither, only this phone and the tunnel can reach it. [problem] says why that is, if it isn't what was wanted.
     */
    data class Running(
        val port: Int,
        val plainOnLan: Boolean = false,
        val httpsPort: Int? = null,
        val problem: String? = null,
    ) : AdminState
    data class Error(val message: String) : AdminState
}

/**
 * Keeps the HTTP server and the admin port alive. Runs as a foreground service with a persistent notification,
 * and holds wake and Wi-Fi locks so the phone stays reachable with the screen off.
 *
 * It lives as long as one of the two is meant to run: [Settings.serverOn] and [Settings.adminEnabled].
 */
class GatewayService : Service() {

    private lateinit var app: GatewayApp
    private lateinit var server: GatewayServer
    private var tls: TlsFrontend? = null

    private var adminServer: AdminServer? = null

    /** Also read by the threads that answer requests. */
    @Volatile
    private var adminTls: TlsFrontend? = null
    private var adminPlan: AdminPlan? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        app = application as GatewayApp
        server = GatewayServer(app)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val settings = app.settings
        when (intent?.action) {
            ACTION_START, ACTION_RESTART -> settings.serverOn = true
            ACTION_STOP -> settings.serverOn = false
            // ACTION_SYNC, or Android brings the service back: the server goes on as it was.
        }
        if (intent?.action == ACTION_STOP && !settings.adminEnabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        // First of all, because Android only gives the service a few seconds for it.
        goForeground()

        if (server.isRunning && (!settings.serverOn || intent?.action == ACTION_RESTART)) stopServer()
        // Forgets why it couldn't start, also before the next try.
        if (!server.isRunning) _state.value = ServerState.Stopped
        if (settings.serverOn && !server.isRunning) startServer()
        syncAdmin()

        val serverRuns = server.isRunning
        val adminRuns = adminServer != null
        if (serverRuns || adminRuns) {
            app.cellular.start()
            acquireLocks()
        }
        app.tunnel.setRunning(serverRuns, adminRuns, settings.port)
        app.usageRecorder.setRunning(serverRuns || adminRuns)
        if (!serverRuns && !adminRuns) {
            stopSelf()
            return START_NOT_STICKY
        }
        goForeground()
        return START_STICKY
    }

    private fun startServer() {
        val settings = app.settings
        val port = settings.port
        val mode = settings.listenMode
        val tunnelOnly = mode == ListenMode.TUNNEL_ONLY
        // Tunnel only: nothing but this phone connects, so there is nobody to serve HTTPS to.
        val httpsPort = settings.httpsPort.takeIf { settings.httpsEnabled && !tunnelOnly }
        val httpLocalOnly = tunnelOnly || (httpsPort != null && !settings.httpOnLan)
        try {
            // Read the certificate first, so a bad one doesn't leave plain HTTP running alone.
            val material = httpsPort?.let {
                settings.tlsMaterial()
                    ?: throw IllegalStateException("HTTPS is on, but no certificate is set up")
            }
            app.cellular.start()
            val policy = AccessPolicy(mode, settings.allowTailscale, app.cellular::contains)
            server.start(port, host = if (httpLocalOnly) LOOPBACK else "0.0.0.0", policy = policy)
            if (material != null && httpsPort != null) {
                tls = TlsFrontend(
                    sslContext = material.sslContext(),
                    port = httpsPort,
                    backendPort = port,
                    accept = policy::allows,
                    onError = { message, e -> Log.w(TAG, message, e) },
                ).also { it.start() }
            }
            _state.value = ServerState.Running(port, httpsPort, httpLocalOnly)
            resendQueued(app)
        } catch (e: Exception) {
            Log.e(TAG, "Could not start server", e)
            val ports = listOfNotNull(port, httpsPort).joinToString(" and ")
            stopServer()
            _state.value = ServerState.Error("Could not start on port $ports: ${e.message}")
        }
    }

    private fun stopServer() {
        tls?.stop()
        tls = null
        server.stop()
        _state.value = ServerState.Stopped
    }

    /** What the admin port runs with. As long as that stays the same, it goes on, also while the server restarts. */
    private data class AdminPlan(val port: Int, val onLan: Boolean, val https: Boolean, val httpsPort: Int, val certificate: String?)

    /** Opens, closes or reopens the admin port, as the settings want it. */
    private fun syncAdmin() {
        val settings = app.settings
        val material = if (settings.adminEnabled && settings.adminOnLan && settings.httpsEnabled) settings.tlsMaterial() else null
        val plan = if (!settings.adminEnabled) null else AdminPlan(
            settings.adminPort, settings.adminOnLan, settings.httpsEnabled, settings.adminHttpsPort, material?.certificatePem(),
        )
        if (plan == adminPlan && (plan == null || adminServer != null)) return
        stopAdmin()
        if (plan == null) return
        try {
            app.cellular.start()
            // Asked for every connection, so a change of that setting doesn't need a restart. The local network at most:
            // never mobile data, and never "Anywhere".
            fun accept(remote: InetAddress?, local: InetAddress?) =
                AccessPolicy(ListenMode.LAN, settings.allowTailscale, app.cellular::contains).allows(remote, local)

            // HTTPS for the server means that nothing should cross the network in the clear, so that goes for the admin key too.
            val plainOnLan = plan.onLan && !plan.https
            val starting = AdminServer(
                api = app.adminApi,
                authenticate = app.adminKeys::authenticate,
                accept = ::accept,
                clientBehind = { adminTls?.clientBehind(it) },
                page = { name -> runCatching { app.assets.open("admin/$name").use { it.readBytes() } }.getOrNull() },
            )
            adminServer = starting
            starting.start(plan.port, if (plainOnLan) "0.0.0.0" else LOOPBACK)
            if (material != null) {
                adminTls = TlsFrontend(
                    sslContext = material.sslContext(),
                    port = plan.httpsPort,
                    backendPort = plan.port,
                    accept = ::accept,
                    onError = { message, e -> Log.w(TAG, message, e) },
                ).also { it.start() }
            }
            adminPlan = plan
            _admin.value = AdminState.Running(
                plan.port, plainOnLan, plan.httpsPort.takeIf { material != null },
                problem = "HTTPS is on, but there is no certificate, so devices on the local network can't open it."
                    .takeIf { plan.onLan && plan.https && material == null },
            )
        } catch (e: Exception) {
            Log.e(TAG, "Could not open the admin port", e)
            stopAdmin()
            val ports = listOfNotNull(plan.port, plan.httpsPort.takeIf { material != null }).joinToString(" and ")
            _admin.value = AdminState.Error("Could not start on port $ports: ${e.message}")
        }
    }

    private fun stopAdmin() {
        adminTls?.stop()
        adminTls = null
        adminServer?.stop()
        adminServer = null
        adminPlan = null
        _admin.value = AdminState.Off
    }

    override fun onDestroy() {
        // Not reached when an update kills the app, so this only forgets it after a normal stop.
        if (app.settings.restartAfterUpdate) app.settings.restartAfterUpdate = false
        app.tunnel.setRunning(server = false, admin = false)
        app.usageRecorder.setRunning(false)
        app.cellular.stop()
        // If one of them couldn't start, that stays to be read.
        if (server.isRunning) stopServer()
        if (adminServer != null) stopAdmin()
        releaseLocks()
        super.onDestroy()
    }

    /** Messages accepted by the API but not yet handed to the radio when the app last died. */
    private fun resendQueued(app: GatewayApp) {
        app.scope.launch {
            for (message in app.db.messages().queued()) {
                val sim = message.subscriptionId.takeIf { it >= 0 }?.let { app.sims.bySubscriptionId(it) }
                    ?: app.sims.resolve(null, null)
                app.sender.send(message, sim)
            }
        }
    }

    private fun goForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notification_channel_name), NotificationManager.IMPORTANCE_LOW),
        )
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, GatewayService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val (title, text) = notificationText(_state.value, _admin.value, lanAddresses(app.cellular).firstOrNull() ?: "this phone")
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(this, R.color.brand_green))
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openApp)
            .apply { if (_state.value is ServerState.Running) addAction(0, "Stop", stop) }
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wakeLock != null) return
        val power = getSystemService(PowerManager::class.java)
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SmsGateway::server").apply {
            setReferenceCounted(false)
            acquire()
        }
        val wifi = applicationContext.getSystemService(WifiManager::class.java)
        wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "SmsGateway::server").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseLocks() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wifiLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        wifiLock = null
    }

    companion object {
        private const val TAG = "GatewayService"
        private const val CHANNEL_ID = "gateway"
        private const val NOTIFICATION_ID = 1
        private const val LOOPBACK = "127.0.0.1"
        private const val ACTION_START = "io.github.jpbaking.smsgateway.START"
        private const val ACTION_STOP = "io.github.jpbaking.smsgateway.STOP"
        private const val ACTION_RESTART = "io.github.jpbaking.smsgateway.RESTART"
        private const val ACTION_SYNC = "io.github.jpbaking.smsgateway.SYNC"

        private val _state = MutableStateFlow<ServerState>(ServerState.Stopped)
        val state: StateFlow<ServerState> = _state.asStateFlow()

        private val _admin = MutableStateFlow<AdminState>(AdminState.Off)
        val admin: StateFlow<AdminState> = _admin.asStateFlow()

        /** Starts the server, and opens the admin port if that's on. */
        fun start(context: Context) = send(context, ACTION_START)

        /** Restarts the server so it picks up changed ports or HTTPS settings. Starts it if it's stopped. */
        fun restart(context: Context) = send(context, ACTION_RESTART)

        /** Brings back what ran before the app was updated. */
        fun resume(context: Context) = send(context, ACTION_SYNC)

        /** After a change to the settings of the admin port. Leaves the server alone. */
        fun syncAdmin(context: Context) {
            val app = context.applicationContext as GatewayApp
            if (_admin.value is AdminState.Error) _admin.value = AdminState.Off
            if (app.settings.adminEnabled || _admin.value !is AdminState.Off) {
                // Not started before, for example because the server was stopped: then only the admin port is wanted.
                if (_state.value !is ServerState.Running) app.settings.serverOn = false
                send(context, ACTION_SYNC)
            }
        }

        /** Stops the server. The admin port stays open if it's on. */
        fun stop(context: Context) {
            // While the service runs, the app may do this from the background too.
            runCatching { context.startService(Intent(context, GatewayService::class.java).setAction(ACTION_STOP)) }
                .onFailure { Log.w(TAG, "Could not ask the service to stop the server", it) }
        }

        private fun send(context: Context, action: String) = ContextCompat.startForegroundService(
            context, Intent(context, GatewayService::class.java).setAction(action),
        )
    }
}

/** Title and text of the notification that stays while the service runs. */
internal fun notificationText(server: ServerState, admin: AdminState, address: String): Pair<String, String> {
    if (server is ServerState.Running) {
        val addresses = listOfNotNull(
            server.httpsPort?.let { "https://$address:$it" },
            "http://$address:${server.port}".takeUnless { server.httpLocalOnly },
        )
        return "SMS gateway running" to addresses.joinToString("  ").ifEmpty { "Reachable through the tunnel and on this phone" }
    }
    if (admin !is AdminState.Running) return "SMS gateway" to "Starting"
    val title = if (server is ServerState.Error) "SMS gateway couldn't start" else "SMS gateway stopped"
    return title to "The admin page is open"
}
