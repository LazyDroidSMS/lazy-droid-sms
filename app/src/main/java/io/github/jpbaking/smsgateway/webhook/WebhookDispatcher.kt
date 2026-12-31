package io.github.jpbaking.smsgateway.webhook

import android.content.Context
import android.util.Log
import androidx.work.Data
import io.github.jpbaking.smsgateway.data.ApiKeys
import io.github.jpbaking.smsgateway.data.MessageEntity
import io.github.jpbaking.smsgateway.data.WebhookDao
import io.github.jpbaking.smsgateway.data.WebhookEntity
import io.github.jpbaking.smsgateway.server.EventStream
import java.util.UUID

/**
 * Queues one delivery job per matching webhook. Jobs survive restarts; see [WebhookWorker] for
 * retries. The same payload also goes to the [EventStream], when that's on.
 *
 * A webhook that is switched off, or whose API key is disabled or lost the `webhooks` scope, gets
 * nothing: events that happen meanwhile are not kept for it and are not sent later.
 */
class WebhookDispatcher(
    context: Context,
    private val webhooks: WebhookDao,
    private val stream: EventStream,
    private val apiKeys: ApiKeys,
    private val enqueue: (Data) -> Unit = { WebhookWorker.enqueue(context, it, delayMillis = 0) },
) {

    /**
     * Whether [hook] may be delivered to right now: it is on, and the key that registered it is on
     * too and still has the `webhooks` scope.
     */
    suspend fun isActive(hook: WebhookEntity): Boolean =
        hook.enabled && (hook.createdByKeyId == null || apiKeys.allowsDelivery(hook.createdByKeyId))

    suspend fun dispatch(event: WebhookEvent, message: MessageEntity) {
        val targets = webhooks.all().filter { hook -> event.wireName in hook.eventNames() && isActive(hook) }
        if (targets.isEmpty() && !stream.enabled.value) return

        // The same for the stream and every webhook, and for every retry.
        val eventId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        runCatching { stream.record(event.wireName, WebhookWorker.payloadJson(eventId, event.wireName, now, message)) }
        for (hook in targets) {
            // One that can't be queued must not keep the others from getting the event.
            runCatching {
                enqueue(
                    WebhookWorker.buildInputData(
                        webhookId = hook.id,
                        event = event.wireName,
                        messageId = message.id,
                        eventId = eventId,
                        eventTimestamp = now,
                        attempt = 0,
                        firstAttemptAt = now,
                    ),
                )
            }.onFailure { Log.e(TAG, "Could not queue ${event.wireName} for webhook ${hook.id}", it) }
        }
    }

    private companion object {
        const val TAG = "WebhookDispatcher"
    }
}
