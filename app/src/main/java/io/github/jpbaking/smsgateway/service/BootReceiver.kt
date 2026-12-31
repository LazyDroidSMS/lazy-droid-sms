package io.github.jpbaking.smsgateway.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.jpbaking.smsgateway.GatewayApp

/**
 * Restarts the server and the admin port after a reboot or an app update, if auto-start is on. After an
 * update the app installed itself, also brings back what was running before. Any other broadcast is ignored.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext as GatewayApp
        val resume = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED && app.settings.restartAfterUpdate
        app.settings.restartAfterUpdate = false
        if (app.settings.autoStart) GatewayService.start(context) else if (resume) GatewayService.resume(context)
    }
}
