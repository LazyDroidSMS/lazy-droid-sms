package io.github.jpbaking.smsgateway.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.jpbaking.smsgateway.R
import io.github.jpbaking.smsgateway.data.Scope
import io.github.jpbaking.smsgateway.ui.MainActivity
import java.net.URI

/** Tells the phone's owner about things done through the API that they should know about. */
class Notifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    /**
     * A webhook is a new place for every incoming SMS to go, so adding one through the API is
     * never silent. Shows only the URL's host: the rest can carry tokens. [who] is the key that did it.
     */
    fun webhookAdded(who: String, url: String) {
        val host = runCatching { URI(url).host }.getOrNull() ?: "a new address"
        show("Webhook added", "$who now forwards messages to $host. Not expected? Remove it under Connect > Webhooks.")
    }

    /** An API key can read every text, so one that wasn't made at the phone is never silent either. */
    fun apiKeyAdded(who: String, name: String) =
        show("API key added", "$who has created the API key \"$name\". Not expected? Revoke it under Connect > API keys.")

    /** Whoever has the key can do more with it from then on, such as reading every text. [added] is what's new. */
    fun apiKeyScopesExpanded(who: String, name: String, added: Set<Scope>) = show(
        "API key can do more",
        "$who has given the API key \"$name\" more permissions: ${added.sorted().joinToString { it.label }}. " +
            "Not expected? Change them under Connect > API keys.",
    )

    /** From then on, a leaked key can cost more. */
    fun apiKeyLimitsRaised(who: String, name: String) = show(
        "API key can send more",
        "$who has raised the sending limits of the API key \"$name\". Not expected? Change them under Connect > API keys.",
    )

    /** Whoever owns the tunnel decides what it leads to, which can be more than this app: the phone's local network too. */
    fun tunnelTokenChanged(who: String) =
        show("Tunnel token changed", "$who has replaced the token of the Cloudflare Tunnel. Not expected? Check it under Connect > Cloudflare Tunnel.")

    /** From then on, only the API key stands between the texts and whatever can reach the phone. */
    fun listenModeOpened(who: String) =
        show("Server open to Anywhere", "$who now lets anything that can reach this phone connect. Not expected? Change it under Connect > Server.")

    private fun show(title: String, text: String) {
        if (!canNotify()) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Security", NotificationManager.IMPORTANCE_DEFAULT),
        )
        val openApp = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.brand_green))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        manager.notify(nextId(), notification)
    }

    private var lastTime = 0L

    /** A different id each time, also within a millisecond, so one notification doesn't replace another. */
    @Synchronized
    private fun nextId(): Int {
        lastTime = maxOf(lastTime + 1, System.currentTimeMillis())
        return FIRST_ID + (lastTime % 100_000).toInt()
    }

    private fun canNotify(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private companion object {
        const val CHANNEL_ID = "security"
        const val FIRST_ID = 1_000
    }
}
