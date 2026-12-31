package io.github.jpbaking.smsgateway.defaultsms.mms

import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.FileProvider
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.defaultsms.runAsync
import io.github.jpbaking.smsgateway.defaultsms.subscriptionIdOf
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

private const val TAG = "Mms"

/** Far above what carriers allow. A bigger download isn't read, so it can't use up the memory. */
private const val MAX_PDU_BYTES = 16 * 1024 * 1024L

/** Lets the phone's MMS service write a download to, and read an answer from, this app's cache. */
class MmsFileProvider : FileProvider()

/** The network announces an MMS with a small message. The content has to be downloaded. */
class MmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        val data = intent.getByteArrayExtra("data") ?: return
        val subscriptionId = subscriptionIdOf(intent)
        val app = context.applicationContext as GatewayApp
        runAsync(app) {
            val notification = MmsPdu.parse(data) as? MmsPdu.Notification
            if (notification == null) {
                Log.i(TAG, "Ignored a WAP push that announces no MMS (${data.size} bytes)")
                return@runAsync
            }
            val uri = app.phoneStore.saveMmsNotification(notification, subscriptionId) ?: return@runAsync
            // Abroad a download can be expensive, so there it waits for a tap.
            if (MmsDownloader.isRoaming(context, subscriptionId) || !MmsDownloader.start(context, uri, subscriptionId)) {
                app.messageNotifier.showUndownloadedMms(uri)
            }
        }
    }
}

object MmsDownloader {
    fun isRoaming(context: Context, subscriptionId: Int): Boolean =
        context.getSystemService(TelephonyManager::class.java)
            .createForSubscriptionId(subscriptionId).isNetworkRoaming

    /** Asks the phone to download the announced message [announcement]. False if it couldn't even start. */
    fun start(context: Context, announcement: Uri, subscriptionId: Int, attempt: Int = 0): Boolean {
        val app = context.applicationContext as GatewayApp
        val (location, transactionId) = app.phoneStore.mmsLocation(announcement) ?: return false
        return try {
            val file = File(folder(context), "${UUID.randomUUID()}.pdu").apply { createNewFile() }
            val done = Intent(context, MmsDownloadedReceiver::class.java)
                .setData(announcement)
                .putExtra(MmsDownloadedReceiver.EXTRA_FILE, file.name)
                .putExtra(MmsDownloadedReceiver.EXTRA_TRANSACTION, transactionId)
                .putExtra(MmsDownloadedReceiver.EXTRA_SUBSCRIPTION, subscriptionId)
                .putExtra(MmsDownloadedReceiver.EXTRA_ATTEMPT, attempt)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            manager(context, subscriptionId).downloadMultimediaMessage(
                context, location, uriFor(context, file), null, PendingIntent.getBroadcast(context, 0, done, flags),
            )
            true
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't start an MMS download", e)
            false
        }
    }

    /**
     * Tries again a little later, since a download needs mobile data and the signal comes and goes.
     * False once there have been enough attempts.
     */
    fun retry(context: Context, announcement: Uri, subscriptionId: Int, failedAttempt: Int): Boolean {
        val seconds = RETRY_SECONDS.getOrNull(failedAttempt) ?: return false
        val work = OneTimeWorkRequestBuilder<MmsRetryWorker>()
            .setInitialDelay(seconds, TimeUnit.SECONDS)
            .setInputData(
                workDataOf(
                    MmsRetryWorker.MESSAGE to announcement.toString(),
                    MmsRetryWorker.SUBSCRIPTION to subscriptionId,
                    MmsRetryWorker.ATTEMPT to failedAttempt + 1,
                ),
            )
            .build()
        WorkManager.getInstance(context).enqueue(work)
        return true
    }

    private val RETRY_SECONDS = listOf(5L, 60L)

    /** Tells the network the message arrived. If this fails it only announces it again, which is ignored. */
    fun confirm(context: Context, transactionId: String, subscriptionId: Int) {
        try {
            val file = File(folder(context), "${UUID.randomUUID()}.pdu")
            file.writeBytes(MmsPdu.retrievedResponse(transactionId))
            manager(context, subscriptionId).sendMultimediaMessage(context, uriFor(context, file), null, null, null)
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't confirm an MMS", e)
        }
    }

    fun folder(context: Context): File {
        val folder = File(context.cacheDir, "mms").apply { mkdirs() }
        // Answers are read by the phone's MMS service whenever it gets to them, so clear them a day later.
        val old = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        folder.listFiles()?.filter { it.lastModified() < old }?.forEach { it.delete() }
        return folder
    }

    private fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.mms", file)

    @Suppress("DEPRECATION")
    private fun manager(context: Context, subscriptionId: Int): SmsManager = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val base = context.getSystemService(SmsManager::class.java)
            if (subscriptionId >= 0) base.createForSubscriptionId(subscriptionId) else base
        }
        subscriptionId >= 0 -> SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
        else -> SmsManager.getDefault()
    }
}

class MmsRetryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val message = Uri.parse(inputData.getString(MESSAGE) ?: return Result.failure())
        val subscriptionId = inputData.getInt(SUBSCRIPTION, -1)
        val app = applicationContext as GatewayApp
        // Gone if it was downloaded or deleted in the meantime.
        if (app.phoneStore.mmsLocation(message) == null) return Result.success()
        if (!MmsDownloader.start(applicationContext, message, subscriptionId, inputData.getInt(ATTEMPT, 0))) {
            app.messageNotifier.showUndownloadedMms(message)
        }
        return Result.success()
    }

    companion object {
        const val MESSAGE = "message"
        const val SUBSCRIPTION = "subscription"
        const val ATTEMPT = "attempt"
    }
}

class MmsDownloadedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val announcement = intent.data ?: return
        val file = File(MmsDownloader.folder(context), File(intent.getStringExtra(EXTRA_FILE) ?: return).name)
        val transactionId = intent.getStringExtra(EXTRA_TRANSACTION).orEmpty()
        val subscriptionId = intent.getIntExtra(EXTRA_SUBSCRIPTION, -1)
        val attempt = intent.getIntExtra(EXTRA_ATTEMPT, 0)
        val result = resultCode
        val app = context.applicationContext as GatewayApp
        runAsync(app) {
            try {
                val readable = result == Activity.RESULT_OK && file.length() in 1..MAX_PDU_BYTES
                val message = if (readable) MmsPdu.parse(file.readBytes()) else null
                if (message !is MmsPdu.Retrieved || message.parts.isEmpty()) {
                    Log.w(TAG, "MMS download failed (result $result, ${file.length()} bytes)")
                    if (!MmsDownloader.retry(context, announcement, subscriptionId, attempt)) {
                        app.messageNotifier.showUndownloadedMms(announcement)
                    }
                    return@runAsync
                }
                val own = ownNumbers(app)
                val threadId = app.phoneStore.saveMms(message, announcement, transactionId, subscriptionId, own)
                if (threadId == null) {
                    app.messageNotifier.showUndownloadedMms(announcement)
                    return@runAsync
                }
                app.messageNotifier.show(threadId)
                MmsDownloader.confirm(context, transactionId, subscriptionId)
            } finally {
                file.delete()
            }
        }
    }

    /** The SIM list often lacks the number, while this older call has it. The default SMS app may ask. */
    @SuppressLint("MissingPermission", "HardwareIds")
    @Suppress("DEPRECATION")
    private fun ownNumbers(app: GatewayApp): Set<String> {
        val phone = app.getSystemService(TelephonyManager::class.java)
        return app.sims.activeSims().flatMap { sim ->
            listOf(sim.number, runCatching { phone.createForSubscriptionId(sim.subscriptionId).line1Number }.getOrNull())
        }.filterNot { it.isNullOrBlank() }.filterNotNull().toSet()
    }

    companion object {
        const val EXTRA_FILE = "file"
        const val EXTRA_TRANSACTION = "transaction"
        const val EXTRA_SUBSCRIPTION = "subscription"
        const val EXTRA_ATTEMPT = "attempt"
    }
}
