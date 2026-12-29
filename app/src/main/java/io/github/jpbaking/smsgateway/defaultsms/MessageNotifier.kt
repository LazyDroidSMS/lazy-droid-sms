package io.github.jpbaking.smsgateway.defaultsms

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.R

/** One notification per conversation, with Reply, Mark as read, and Copy code when there is one. */
class MessageNotifier(private val context: Context, private val store: PhoneStore, private val contacts: PhoneContacts) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    /** The conversation on screen right now: its texts need no notification. */
    @Volatile
    var visibleThread: Long? = null

    fun show(threadId: Long) {
        if (visibleThread == threadId) {
            store.markRead(threadId)
            return
        }
        if (!canNotify()) return
        val unread = store.unread(threadId, limit = 8).reversed()
        val latest = unread.lastOrNull() ?: return
        val group = store.recipientsOf(threadId).size > 1

        val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
            .setGroupConversation(group)
        if (group) style.conversationTitle = store.recipientsOf(threadId).joinToString { contacts.nameOrNumber(it) }
        for (m in unread) {
            val person = Person.Builder().setName(contacts.nameOrNumber(m.address)).setKey(m.address).build()
            style.addMessage(m.body.ifBlank { if (m.attachments.any { it.isImage }) "Picture" else "Multimedia message" }, m.date, person)
        }

        val builder = base(threadId).setStyle(style)
        OneTimeCode.find(latest.body)?.let { code ->
            builder.addAction(0, "Copy code", action(ACTION_COPY, threadId) { putExtra(EXTRA_CODE, code) })
        }
        if (!group) {
            val reply = RemoteInput.Builder(EXTRA_REPLY).setLabel("Reply").build()
            builder.addAction(
                NotificationCompat.Action.Builder(0, "Reply", action(ACTION_REPLY, threadId, mutable = true) {
                    putExtra(EXTRA_ADDRESS, latest.address)
                    putExtra(EXTRA_SUBSCRIPTION, latest.subscriptionId)
                })
                    .addRemoteInput(reply)
                    .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                    .setShowsUserInterface(false)
                    .build(),
            )
        }
        builder.addAction(
            NotificationCompat.Action.Builder(0, "Mark as read", action(ACTION_READ, threadId))
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
                .setShowsUserInterface(false)
                .build(),
        )
        manager.notify(TAG, idOf(threadId), builder.build())
    }

    fun showUndownloadedMms(message: Uri) {
        val threadId = store.threadOf(message) ?: return
        if (!canNotify()) return
        val sender = store.recipientsOf(threadId).firstOrNull()?.let(contacts::nameOrNumber) ?: "Unknown"
        manager.notify(
            TAG, idOf(threadId),
            base(threadId).setContentTitle(sender)
                .setContentText("Multimedia message not downloaded. Tap to open it.").build(),
        )
    }

    /** The notification is then the only place on the phone that has the text. */
    fun showUnsaved(sender: String, body: String) {
        if (!canNotify()) return
        val text = "$body\n\nThe phone couldn't save this text. Check its storage."
        manager.notify(
            "unsaved", (System.currentTimeMillis() % Int.MAX_VALUE).toInt(),
            base(threadId = -1).setContentTitle(contacts.nameOrNumber(sender)).setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text)).build(),
        )
    }

    fun sendFailed(address: String) {
        if (!canNotify()) return
        val threadId = store.threadIdFor(address)
        if (visibleThread == threadId) return
        manager.notify(
            TAG, idOf(threadId),
            base(threadId).setContentTitle(contacts.nameOrNumber(address)).setContentText("Message not sent").build(),
        )
    }

    fun cancel(threadId: Long) = manager.cancel(TAG, idOf(threadId))

    private fun base(threadId: Long): NotificationCompat.Builder {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Text messages", NotificationManager.IMPORTANCE_HIGH),
        )
        val open = PendingIntent.getActivity(
            context, 0, MessagingActivity.threadIntent(context, threadId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nav_messages)
            .setColor(0xFF0A6EDD.toInt())
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            // A locked screen shows that a text came, not what it says, if the user set that up.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)
    }

    private fun action(name: String, threadId: Long, mutable: Boolean = false, extras: Intent.() -> Unit = {}): PendingIntent {
        val intent = Intent(name, Uri.parse("smsgateway://thread/$threadId"))
            .setClass(context, MessageActionReceiver::class.java)
            .putExtra(EXTRA_THREAD, threadId)
            .apply(extras)
        // Android adds the typed reply to the intent, so that one must be mutable.
        val mutability = when {
            !mutable -> PendingIntent.FLAG_IMMUTABLE
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> PendingIntent.FLAG_MUTABLE
            else -> 0
        }
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutability)
    }

    private fun canNotify(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun idOf(threadId: Long) = (threadId % Int.MAX_VALUE).toInt()

    internal companion object {
        const val CHANNEL_ID = "messages"
        const val TAG = "thread"
        const val ACTION_REPLY = "io.github.jpbaking.smsgateway.REPLY"
        const val ACTION_READ = "io.github.jpbaking.smsgateway.MARK_READ"
        const val ACTION_COPY = "io.github.jpbaking.smsgateway.COPY_CODE"
        const val EXTRA_THREAD = "thread"
        const val EXTRA_ADDRESS = "address"
        const val EXTRA_SUBSCRIPTION = "subscription"
        const val EXTRA_CODE = "code"
        const val EXTRA_REPLY = "reply"
    }
}

/** The buttons on a message notification. */
class MessageActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as GatewayApp
        val threadId = intent.getLongExtra(MessageNotifier.EXTRA_THREAD, -1).takeIf { it >= 0 } ?: return
        when (intent.action) {
            MessageNotifier.ACTION_COPY -> copyCode(context, intent.getStringExtra(MessageNotifier.EXTRA_CODE) ?: return)
            MessageNotifier.ACTION_REPLY -> {
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(MessageNotifier.EXTRA_REPLY)?.toString()?.trim()
                val to = intent.getStringExtra(MessageNotifier.EXTRA_ADDRESS)
                if (text.isNullOrEmpty() || to.isNullOrEmpty()) return
                val subscription = intent.getIntExtra(MessageNotifier.EXTRA_SUBSCRIPTION, -1)
                runAsync(app) {
                    app.sendFromPhone(to, text, app.simForReply(subscription))
                    app.phoneStore.markRead(threadId)
                    app.messageNotifier.cancel(threadId)
                }
                return
            }
        }
        runAsync(app) {
            app.phoneStore.markRead(threadId)
            app.messageNotifier.cancel(threadId)
        }
    }
}

internal fun copyCode(context: Context, code: String) {
    val clip = ClipData.newPlainText("Code", code)
    // Keeps the code out of the clipboard preview on Android 13 and newer.
    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}
