package io.github.jpbaking.smsgateway.defaultsms

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.provider.Telephony
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.data.Direction
import io.github.jpbaking.smsgateway.data.MessageEntity
import io.github.jpbaking.smsgateway.data.MessageStatus
import io.github.jpbaking.smsgateway.sms.SimInfo
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Only the default SMS app gets `SMS_DELIVER`. Android sends it `SMS_RECEIVED` for the same text too,
 * which [io.github.jpbaking.smsgateway.sms.SmsReceiver] handles as always. So this one only does the
 * messaging app's part, saving to the phone and notifying, and never touches the gateway's database
 * or webhooks. Otherwise every text would be there twice.
 */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val pdus = Telephony.Sms.Intents.getMessagesFromIntent(intent)?.filterNotNull().orEmpty()
        if (pdus.isEmpty()) return
        val subscriptionId = subscriptionIdOf(intent)
        val app = context.applicationContext as GatewayApp
        runAsync(app) {
            for ((sender, parts) in pdus.groupBy { it.displayOriginatingAddress ?: "Unknown" }) {
                val body = parts.joinToString("") { it.displayMessageBody.orEmpty() }
                val threadId = app.phoneStore.saveIncomingSms(
                    address = sender,
                    body = body,
                    sentAt = parts.first().timestampMillis,
                    subscriptionId = subscriptionId,
                )
                if (threadId != null) app.messageNotifier.show(threadId) else app.messageNotifier.showUnsaved(sender, body)
            }
        }
    }
}

/** Runs [block] off the main thread while keeping the process alive until it's done. */
internal fun BroadcastReceiver.runAsync(app: GatewayApp, block: suspend () -> Unit) {
    val pending = goAsync()
    app.scope.launch {
        try {
            block()
        } finally {
            pending.finish()
        }
    }
}

internal fun subscriptionIdOf(intent: Intent): Int =
    intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", intent.getIntExtra("subscription", -1))

/**
 * Sends a text written on this phone. It goes the same way as one from the API, so it also shows up
 * in the gateway's message list, webhooks and the companion app, just without an API key.
 */
suspend fun GatewayApp.sendFromPhone(to: String, body: String, sim: SimInfo?) {
    val now = System.currentTimeMillis()
    val message = MessageEntity(
        id = UUID.randomUUID().toString(),
        direction = Direction.OUT,
        phoneNumber = to,
        body = body,
        subscriptionId = sim?.subscriptionId ?: -1,
        simSlot = sim?.slot ?: -1,
        status = MessageStatus.QUEUED,
        createdAt = now,
        updatedAt = now,
    )
    db.messages().insert(message)
    sender.send(message, sim)
}

/** The SIM a conversation last used, or else the phone's default. */
fun GatewayApp.simForReply(subscriptionId: Int?): SimInfo? =
    subscriptionId?.let(sims::bySubscriptionId) ?: sims.resolve(slot = null, subscriptionId = null)

/** "Reply with message" when declining a call. */
class RespondViaMessageService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val to = intent?.data?.schemeSpecificPart?.substringBefore('?')?.trim()
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
        if (to.isNullOrEmpty() || text.isNullOrEmpty()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val app = application as GatewayApp
        app.scope.launch {
            try {
                app.sendFromPhone(to, text, app.simForReply(null))
            } finally {
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }
}
