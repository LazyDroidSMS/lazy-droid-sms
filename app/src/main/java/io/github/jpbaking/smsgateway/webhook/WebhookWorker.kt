package io.github.jpbaking.smsgateway.webhook

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.data.MessageDao
import io.github.jpbaking.smsgateway.data.MessageEntity
import io.github.jpbaking.smsgateway.data.SecretBox
import io.github.jpbaking.smsgateway.server.MessageDto
import io.github.jpbaking.smsgateway.server.WebhookPayload
import io.github.jpbaking.smsgateway.server.apiJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.util.concurrent.TimeUnit

/**
 * POSTs one webhook payload.
 *
 * The job only holds ids: WorkManager refuses more than 10,240 bytes, which a long SMS exceeds. The
 * message is read from the database on every attempt, and once it's deleted there, retries stop.
 *
 * On network errors, 5xx, 408 and 429 it schedules the next attempt itself, waiting
 * 10s, 20s, 40s, ... up to the configured retry interval (default 5 minutes), and keeps going
 * forever unless a maximum retry time is set. (WorkManager's own backoff can't be capped below
 * 5 hours, which would leave a recovered server waiting far too long.) While the phone is
 * offline, the network constraint holds the job back without spending attempts.
 *
 * Redirects are not followed, and end the delivery like most 4xx: following one would hand the
 * webhook's headers to another server, or turn the POST into a GET that loses the message.
 */
class WebhookWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val webhookId = inputData.getString(KEY_WEBHOOK_ID) ?: return@withContext Result.failure()
        val app = applicationContext as GatewayApp
        // Read the webhook fresh on every attempt: deleting it stops retries, and secrets stay
        // encrypted in the database instead of being copied into WorkManager's own storage.
        val hook = app.db.webhooks().get(webhookId) ?: return@withContext Result.success()
        // Switched off, or its API key was disabled or lost the scope, since this was queued: drop it, don't retry.
        if (!app.webhooks.isActive(hook)) return@withContext Result.success()
        val url = hook.url
        val secret = SecretBox.decrypt(hook.secret)
        val extraHeaders = hook.storedHeaders().map {
            it.key to if (it.isSecret) SecretBox.decrypt(it.value) else it.value
        }
        val event = inputData.getString(KEY_EVENT) ?: ""
        val body = bodyOf(inputData, app.db.messages())
            // Without a body, either the message was deleted since, or the job is broken.
            ?: return@withContext if (inputData.getString(KEY_MESSAGE_ID) != null) Result.success() else Result.failure()
        val attempt = inputData.getInt(KEY_ATTEMPT, 0)
        val firstAttemptAt = inputData.getLong(KEY_FIRST_ATTEMPT_AT, System.currentTimeMillis())

        val code = post(url, hook.insecure, secret, extraHeaders, event, body)
        if (code in 200..299) return@withContext Result.success()
        if (isPermanentFailure(code)) {
            Log.w(TAG, "Webhook ${hostOf(url)} answered with $code, giving up")
            return@withContext Result.failure()
        }

        val delay = nextDelayMillis(attempt, app.settings.webhookRetryIntervalSeconds * 1000L)
        val maxAgeMs = app.settings.webhookRetryMaxHours * 3_600_000L
        if (System.currentTimeMillis() + delay - firstAttemptAt > maxAgeMs) {
            Log.w(TAG, "Webhook ${hostOf(url)} still failing after ${attempt + 1} attempts, giving up")
            return@withContext Result.failure()
        }
        // Everything else stays as it was, also for a job from before the update, which has the body in it.
        val next = Data.Builder()
            .putAll(inputData)
            .putInt(KEY_ATTEMPT, attempt + 1)
            .putLong(KEY_FIRST_ATTEMPT_AT, firstAttemptAt)
            .build()
        enqueue(applicationContext, next, delay)
        Result.success()
    }

    companion object {
        private const val KEY_WEBHOOK_ID = "webhook_id"
        private const val KEY_EVENT = "event"
        private const val KEY_MESSAGE_ID = "message_id"
        private const val KEY_EVENT_ID = "event_id"
        private const val KEY_EVENT_TIMESTAMP = "event_timestamp"

        /** Only in jobs that were queued before the message was looked up by its id. */
        private const val KEY_BODY = "body"
        private const val KEY_ATTEMPT = "attempt"
        private const val KEY_FIRST_ATTEMPT_AT = "first_attempt_at"
        private const val TAG = "WebhookWorker"

        const val WORK_TAG = "webhook"
        const val BASE_DELAY_MS = 10_000L

        /** 10s, 20s, 40s, ... doubling per attempt, never more than [maxDelayMs]. */
        fun nextDelayMillis(attempt: Int, maxDelayMs: Long): Long =
            (BASE_DELAY_MS shl attempt.coerceIn(0, 20)).coerceAtMost(maxDelayMs.coerceAtLeast(BASE_DELAY_MS))

        /** Answers that trying again won't change: redirects, and 4xx except 408 and 429. */
        internal fun isPermanentFailure(code: Int): Boolean =
            code in 300..399 || (code in 400..499 && code != 408 && code != 429)

        fun payloadJson(eventId: String, event: String, timestamp: Long, message: MessageEntity): String =
            apiJson.encodeToString(
                WebhookPayload.serializer(),
                WebhookPayload(id = eventId, event = event, timestamp = timestamp, message = MessageDto.from(message)),
            )

        /** What a job needs to know, without the message itself. */
        internal fun buildInputData(
            webhookId: String,
            event: String,
            messageId: String,
            eventId: String,
            eventTimestamp: Long,
            attempt: Int,
            firstAttemptAt: Long,
        ): Data = workDataOf(
            KEY_WEBHOOK_ID to webhookId,
            KEY_EVENT to event,
            KEY_MESSAGE_ID to messageId,
            KEY_EVENT_ID to eventId,
            KEY_EVENT_TIMESTAMP to eventTimestamp,
            KEY_ATTEMPT to attempt,
            KEY_FIRST_ATTEMPT_AT to firstAttemptAt,
        )

        /** The JSON to send for a job, or null if its message is no longer there. */
        internal suspend fun bodyOf(data: Data, messages: MessageDao): String? {
            val messageId = data.getString(KEY_MESSAGE_ID) ?: return data.getString(KEY_BODY)
            val message = messages.get(messageId) ?: return null
            return payloadJson(
                eventId = data.getString(KEY_EVENT_ID) ?: "",
                event = data.getString(KEY_EVENT) ?: "",
                timestamp = data.getLong(KEY_EVENT_TIMESTAMP, 0L),
                message = message,
            )
        }

        /** For the log: the rest of a webhook's URL can carry tokens. */
        internal fun hostOf(url: String): String = runCatching { URI(url).host }.getOrNull() ?: "webhook"

        /** Returns the HTTP status code, or -1 if the request didn't complete. */
        internal fun post(
            url: String,
            insecure: Boolean,
            secret: String,
            extraHeaders: List<Pair<String, String>>,
            event: String,
            body: String,
        ): Int {
            val timestamp = System.currentTimeMillis() / 1000
            return try {
                val conn = URL(url).openConnection() as HttpURLConnection
                if (insecure && conn is HttpsURLConnection) InsecureTls.apply(conn)
                try {
                    conn.instanceFollowRedirects = false
                    conn.requestMethod = "POST"
                    conn.connectTimeout = 15_000
                    conn.readTimeout = 15_000
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    // The former name of the app. Servers may filter by it, so it stays.
                    conn.setRequestProperty("User-Agent", "sms-gateway-android")
                    // Extra headers go after the defaults (so they can replace User-Agent) and before
                    // the X-Gateway-* headers (which the API refuses to let them override).
                    for ((key, value) in extraHeaders) conn.setRequestProperty(key, value)
                    conn.setRequestProperty("X-Gateway-Event", event)
                    conn.setRequestProperty("X-Gateway-Timestamp", timestamp.toString())
                    conn.setRequestProperty("X-Gateway-Signature", WebhookSigner.sign(secret, timestamp, body))
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    conn.responseCode
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Webhook ${hostOf(url)} failed: ${e.message?.replace(url, hostOf(url))}")
                -1
            }
        }

        internal fun enqueue(context: Context, data: Data, delayMillis: Long) {
            val request = OneTimeWorkRequestBuilder<WebhookWorker>()
                .setInputData(data)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
                .addTag(WORK_TAG)
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }
}
