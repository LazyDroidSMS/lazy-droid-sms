package io.github.jpbaking.smsgateway.defaultsms

import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.provider.Telephony

/**
 * Whether this app is the phone's default SMS app. It is off until the user turns it on, and only
 * Android can change it, so nothing about it is stored here: ask [isActive] every time.
 *
 * The default SMS app gets one-time codes that Android 17 holds back from other apps. In return it
 * has to do what a messaging app does: save every text, show notifications, and have screens to
 * read and write.
 */
object DefaultSms {
    fun isActive(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Telephony.Sms.getDefaultSmsPackage() doesn't name this app on Android 17, even when it has the role.
            context.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_SMS)
        } else {
            Telephony.Sms.getDefaultSmsPackage(context) == context.packageName
        }

    /** Opens Android's own question. Start it for a result, or Android ignores it. */
    fun requestIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roles = context.getSystemService(RoleManager::class.java)
            if (!roles.isRoleAvailable(RoleManager.ROLE_SMS)) return null
            return roles.createRequestRoleIntent(RoleManager.ROLE_SMS)
        }
        return Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
            .putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, context.packageName)
    }

    /** An app can't give the role up itself; the user picks another app on this screen. */
    fun systemSettingsIntent(): Intent = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)

    /** Shows the "Gateway Messages" icon in the launcher only while the mode is on. */
    fun syncLauncherIcon(context: Context) {
        val icon = ComponentName(context, "io.github.jpbaking.smsgateway.defaultsms.MessagesLauncher")
        val state = if (isActive(context)) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        }
        val packages = context.packageManager
        if (packages.getComponentEnabledSetting(icon) != state) {
            packages.setComponentEnabledSetting(icon, state, PackageManager.DONT_KILL_APP)
        }
    }
}

/** Android tells the old and the new default SMS app about a change. */
class DefaultSmsChangedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Telephony.Sms.Intents.ACTION_DEFAULT_SMS_PACKAGE_CHANGED) {
            DefaultSms.syncLauncherIcon(context)
        }
    }
}
