package io.github.jpbaking.smsgateway.defaultsms

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.BaseColumns
import android.provider.Telephony
import android.util.Log
import io.github.jpbaking.smsgateway.defaultsms.mms.MmsPdu
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/** One row of the conversation list. */
data class PhoneThread(
    val id: Long,
    val addresses: List<String>,
    val snippet: String,
    val date: Long,
    val unread: Int,
    val failed: Boolean,
) {
    val isGroup: Boolean get() = addresses.size > 1
}

data class Attachment(val uri: Uri, val mimeType: String) {
    val isImage: Boolean get() = mimeType.startsWith("image/")
}

enum class SendState { NONE, SENDING, SENT, DELIVERED, FAILED }

data class PhoneMessage(
    val uri: Uri,
    val threadId: Long,
    /** The sender of an incoming message, the recipient of an outgoing one. */
    val address: String,
    val body: String,
    val date: Long,
    val incoming: Boolean,
    val state: SendState,
    val subscriptionId: Int,
    val attachments: List<Attachment> = emptyList(),
    /** An MMS that is announced but not downloaded yet. */
    val notDownloaded: Boolean = false,
) {
    /** The gateway only has texts. */
    val isMms: Boolean get() = uri.authority == Telephony.Mms.CONTENT_URI.authority
}

/**
 * The phone's own message store, which every messaging app shares. Unlike the gateway's database it
 * also has the texts from before this app, and keeps them when the user goes back to another app.
 *
 * Only the default SMS app can write here. Every call does disk work: stay off the main thread.
 */
class PhoneStore(private val context: Context) {
    private val resolver: ContentResolver = context.contentResolver

    /** Emits once at the start and again after each change to any SMS or MMS. */
    fun changes(): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        resolver.registerContentObserver(Telephony.MmsSms.CONTENT_URI, true, observer)
        resolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, observer)
        resolver.registerContentObserver(Telephony.Mms.CONTENT_URI, true, observer)
        trySend(Unit)
        awaitClose { resolver.unregisterContentObserver(observer) }
    }.conflate()

    // Conversations

    fun threads(): List<PhoneThread> {
        val unread = unreadByThread()
        val recipients = canonicalAddresses()
        val uri = Telephony.Threads.CONTENT_URI.buildUpon().appendQueryParameter("simple", "true").build()
        return query(uri, arrayOf("_id", "date", "message_count", "recipient_ids", "snippet", "error"), sort = "date DESC") { c ->
            if (c.getInt(2) == 0) return@query null
            val addresses = c.getString(3).orEmpty().split(' ').mapNotNull { recipients[it.toLongOrNull()] }
            if (addresses.isEmpty()) return@query null
            val id = c.getLong(0)
            PhoneThread(
                id = id,
                addresses = addresses,
                // For an MMS this column holds the subject, which is usually missing.
                snippet = c.getString(4)?.takeIf { it.isNotBlank() } ?: mmsSnippet(id),
                date = c.getLong(1),
                unread = unread[id] ?: 0,
                failed = c.getInt(5) != 0,
            )
        }
    }

    private fun mmsSnippet(threadId: Long): String {
        val latest = mms("thread_id = ?", arrayOf("$threadId"), limit = 1).firstOrNull() ?: return ""
        return when {
            latest.body.isNotBlank() -> latest.body
            latest.attachments.any { it.isImage } -> "Picture"
            else -> "Multimedia message"
        }
    }

    private fun unreadByThread(): Map<Long, Int> {
        val sms = query(Telephony.Sms.CONTENT_URI, arrayOf("thread_id"), "read = 0 AND type = 1") { it.getLong(0) }
        val mms = query(Telephony.Mms.CONTENT_URI, arrayOf("thread_id"), "read = 0 AND msg_box = 1") { it.getLong(0) }
        return (sms + mms).groupingBy { it }.eachCount()
    }

    private fun canonicalAddresses(): Map<Long, String> =
        query(Uri.parse("content://mms-sms/canonical-addresses"), arrayOf("_id", "address")) { c ->
            c.getString(1)?.let { c.getLong(0) to it }
        }.toMap()

    /** Who a conversation is with. Works before its first message, too. */
    fun recipientsOf(threadId: Long): List<String> {
        val uri = Telephony.Threads.CONTENT_URI.buildUpon().appendQueryParameter("simple", "true").build()
        val ids = query(uri, arrayOf("recipient_ids"), "_id = ?", arrayOf("$threadId")) { it.getString(0) }.firstOrNull() ?: return emptyList()
        val recipients = canonicalAddresses()
        return ids.split(' ').mapNotNull { recipients[it.toLongOrNull()] }
    }

    fun threadOf(message: Uri): Long? = query(message, arrayOf("thread_id")) { it.getLong(0) }.firstOrNull()

    fun threadIdFor(address: String): Long = Telephony.Threads.getOrCreateThreadId(context, address)

    /** The newest [limit] messages of a conversation, newest first. */
    fun messages(threadId: Long, limit: Int): List<PhoneMessage> {
        val args = arrayOf("$threadId")
        // Drafts (type 3) are other apps' unsent text, not messages.
        val sms = sms("thread_id = ? AND type != 3", args, limit)
        return (sms + mms("thread_id = ? AND msg_box != 3", args, limit)).sortedByDescending { it.date }.take(limit)
    }

    fun unread(threadId: Long, limit: Int): List<PhoneMessage> {
        val args = arrayOf("$threadId")
        val sms = sms("thread_id = ? AND read = 0 AND type = 1", args, limit)
        return (sms + mms("thread_id = ? AND read = 0 AND msg_box = 1", args, limit))
            .sortedByDescending { it.date }.take(limit)
    }

    /** Texts that contain [text], newest first. */
    fun search(text: String, limit: Int = 100): List<PhoneMessage> {
        val escaped = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        val pattern = arrayOf("%$escaped%")
        val parts = query(
            Uri.parse("content://mms/part"), arrayOf("mid"), "ct = 'text/plain' AND text LIKE ? ESCAPE '\\'", pattern,
        ) { it.getLong(0) }.distinct().take(limit)
        val mms = if (parts.isEmpty()) emptyList() else mms("_id IN (${parts.joinToString()}) AND msg_box != 3", emptyArray(), limit)
        return (sms("type != 3 AND body LIKE ? ESCAPE '\\'", pattern, limit) + mms).sortedByDescending { it.date }.take(limit)
    }

    private fun sms(where: String, args: Array<String>, limit: Int): List<PhoneMessage> = query(
        Telephony.Sms.CONTENT_URI,
        arrayOf("_id", "thread_id", "address", "body", "date", "type", "status", "sub_id"),
        where, args, "date DESC LIMIT $limit",
    ) { c ->
        val type = c.getInt(5)
        PhoneMessage(
            uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, c.getLong(0)),
            threadId = c.getLong(1),
            address = c.getString(2).orEmpty(),
            body = c.getString(3).orEmpty(),
            date = c.getLong(4),
            incoming = type == Telephony.Sms.MESSAGE_TYPE_INBOX,
            state = when (type) {
                Telephony.Sms.MESSAGE_TYPE_INBOX -> SendState.NONE
                Telephony.Sms.MESSAGE_TYPE_FAILED -> SendState.FAILED
                Telephony.Sms.MESSAGE_TYPE_OUTBOX, Telephony.Sms.MESSAGE_TYPE_QUEUED -> SendState.SENDING
                else -> if (c.getInt(6) == Telephony.Sms.STATUS_COMPLETE) SendState.DELIVERED else SendState.SENT
            },
            subscriptionId = c.getInt(7),
        )
    }

    private fun mms(where: String, args: Array<String>, limit: Int): List<PhoneMessage> = query(
        Telephony.Mms.CONTENT_URI,
        arrayOf("_id", "thread_id", "date", "msg_box", "sub_id", "m_type", "sub"),
        where, args, "date DESC LIMIT $limit",
    ) { c ->
        val id = c.getLong(0)
        val box = c.getInt(3)
        val incoming = box == Telephony.Mms.MESSAGE_BOX_INBOX
        val parts = mmsParts(id)
        val text = parts.mapNotNull { it.second }.joinToString("\n")
        val subject = c.getString(6)?.takeIf { it.isNotBlank() }
        PhoneMessage(
            uri = ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id),
            threadId = c.getLong(1),
            address = mmsAddress(id, if (incoming) MmsPdu.FROM else MmsPdu.TO),
            body = listOfNotNull(subject, text.takeIf { it.isNotBlank() }).joinToString("\n"),
            date = c.getLong(2) * 1000, // MMS dates are in seconds
            incoming = incoming,
            state = when (box) {
                Telephony.Mms.MESSAGE_BOX_INBOX -> SendState.NONE
                Telephony.Mms.MESSAGE_BOX_OUTBOX -> SendState.SENDING
                Telephony.Mms.MESSAGE_BOX_FAILED -> SendState.FAILED
                else -> SendState.SENT
            },
            subscriptionId = c.getInt(4),
            attachments = parts.mapNotNull { it.first },
            notDownloaded = c.getInt(5) == MmsPdu.TYPE_NOTIFICATION,
        )
    }

    private fun mmsParts(id: Long): List<Pair<Attachment?, String?>> = query(
        Uri.parse("content://mms/$id/part"), arrayOf("_id", "ct", "text"),
    ) { c ->
        when (val mime = c.getString(1).orEmpty()) {
            "application/smil" -> null // layout, not content
            "text/plain" -> null to c.getString(2)
            else -> Attachment(Uri.parse("content://mms/part/${c.getLong(0)}"), mime) to null
        }
    }

    private fun mmsAddress(id: Long, type: Int): String =
        query(Uri.parse("content://mms/$id/addr"), arrayOf("address"), "type = $type") { it.getString(0) }
            .firstOrNull().orEmpty()

    // Changes

    fun markRead(threadId: Long) {
        val values = ContentValues().apply { put("read", 1); put("seen", 1) }
        val args = arrayOf("$threadId")
        attempt { resolver.update(Telephony.Sms.CONTENT_URI, values, "thread_id = ? AND read = 0", args) }
        attempt { resolver.update(Telephony.Mms.CONTENT_URI, values, "thread_id = ? AND read = 0", args) }
    }

    fun deleteThread(threadId: Long) {
        attempt { resolver.delete(ContentUris.withAppendedId(Telephony.Threads.CONTENT_URI, threadId), null, null) }
    }

    fun delete(message: Uri) {
        attempt { resolver.delete(message, null, null) }
    }

    /** Returns the conversation, or null if the phone couldn't save it, e.g. because its storage is full. */
    fun saveIncomingSms(address: String, body: String, sentAt: Long, subscriptionId: Int): Long? = attempt {
        val threadId = threadIdFor(address)
        val values = ContentValues().apply {
            put("thread_id", threadId)
            put("address", address)
            put("body", body)
            put("date", System.currentTimeMillis())
            put("date_sent", sentAt)
            put("read", 0)
            put("seen", 0)
            put("sub_id", subscriptionId)
        }
        resolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)?.let { threadId }
    }

    /**
     * Android saves sent texts by itself, except for the default SMS app. Returns null when this
     * isn't the default SMS app, so nothing is saved twice.
     */
    fun saveOutgoingSms(address: String, body: String, subscriptionId: Int): Uri? {
        if (!DefaultSms.isActive(context)) return null
        return attempt {
            val values = ContentValues().apply {
                put("thread_id", threadIdFor(address))
                put("address", address)
                put("body", body)
                put("date", System.currentTimeMillis())
                put("read", 1)
                put("seen", 1)
                put("sub_id", subscriptionId)
            }
            resolver.insert(Telephony.Sms.Outbox.CONTENT_URI, values)
        }
    }

    fun setOutgoingState(uri: Uri, state: SendState) {
        val values = ContentValues().apply {
            when (state) {
                SendState.SENT -> put("type", Telephony.Sms.MESSAGE_TYPE_SENT)
                SendState.FAILED -> put("type", Telephony.Sms.MESSAGE_TYPE_FAILED)
                SendState.DELIVERED -> {
                    put("type", Telephony.Sms.MESSAGE_TYPE_SENT)
                    put("status", Telephony.Sms.STATUS_COMPLETE)
                }
                else -> return
            }
        }
        attempt { resolver.update(uri, values, null, null) }
    }

    // MMS

    /** Saves the announcement of an MMS, so it isn't lost if the download fails. Null if already known. */
    fun saveMmsNotification(n: MmsPdu.Notification, subscriptionId: Int): Uri? = attempt {
        val known = query(Telephony.Mms.CONTENT_URI, arrayOf("_id"), "tr_id = ?", arrayOf(n.transactionId)) { it.getLong(0) }
        if (known.isNotEmpty()) return@attempt null // the network repeats announcements it got no answer to
        val from = n.from ?: UNKNOWN_SENDER
        val uri = resolver.insert(
            Telephony.Mms.Inbox.CONTENT_URI,
            mmsValues(threadIdFor(from), System.currentTimeMillis(), MmsPdu.TYPE_NOTIFICATION, subscriptionId).apply {
                put("tr_id", n.transactionId)
                put("ct_l", n.contentLocation)
                n.subject?.let { put("sub", it) }
            },
        ) ?: return@attempt null
        addMmsAddress(uri, from, MmsPdu.FROM)
        uri
    }

    fun mmsLocation(uri: Uri): Pair<String, String>? =
        query(uri, arrayOf("ct_l", "tr_id")) { c -> c.getString(0)?.let { it to c.getString(1).orEmpty() } }.firstOrNull()

    /**
     * Puts the downloaded message in place of its announcement. Returns its conversation, or null if
     * the phone couldn't save it; then the announcement stays, to try again with.
     */
    fun saveMms(m: MmsPdu.Retrieved, announcement: Uri, transactionId: String, subscriptionId: Int, ownNumbers: Set<String>): Long? = attempt {
        val from = m.from ?: UNKNOWN_SENDER
        val threadId = Telephony.Threads.getOrCreateThreadId(context, MmsPdu.participants(from, m.to + m.cc, ownNumbers))
        val uri = checkNotNull(
            resolver.insert(
                Telephony.Mms.Inbox.CONTENT_URI,
                mmsValues(threadId, System.currentTimeMillis(), MmsPdu.TYPE_RETRIEVED, subscriptionId).apply {
                    put("tr_id", transactionId)
                    put("ct_t", "application/vnd.wap.multipart.related")
                    m.messageId?.let { put("m_id", it) }
                    m.subject?.let { put("sub", it) }
                    m.date?.let { put("date_sent", it / 1000) }
                },
            ),
        ) { "The phone refused to save an MMS" }
        try {
            saveMmsContent(uri, from, m)
        } catch (e: Exception) {
            delete(uri) // half a message is worse than one to download again
            throw e
        }
        delete(announcement)
        threadId
    }

    private fun saveMmsContent(uri: Uri, from: String, m: MmsPdu.Retrieved) {
        addMmsAddress(uri, from, MmsPdu.FROM)
        m.to.forEach { addMmsAddress(uri, it, MmsPdu.TO) }
        m.cc.forEach { addMmsAddress(uri, it, MmsPdu.CC) }
        val id = ContentUris.parseId(uri)
        m.parts.forEachIndexed { i, part ->
            val values = ContentValues().apply {
                put("mid", id)
                put("seq", if (part.contentType == "application/smil") -1 else i)
                put("ct", part.contentType)
                put("name", part.name ?: "part$i")
                put("cl", part.name ?: "part$i")
                part.contentId?.let { put("cid", it) }
                if (part.contentType == "text/plain") {
                    put("chset", 106) // UTF-8
                    put("text", part.text())
                }
            }
            val partUri = resolver.insert(Uri.parse("content://mms/$id/part"), values)
            checkNotNull(partUri) { "The phone refused to save part of an MMS" }
            if (part.contentType != "text/plain") resolver.openOutputStream(partUri)?.use { it.write(part.data) }
        }
    }

    private fun mmsValues(threadId: Long, now: Long, type: Int, subscriptionId: Int) = ContentValues().apply {
        put("thread_id", threadId)
        put("date", now / 1000)
        put("msg_box", Telephony.Mms.MESSAGE_BOX_INBOX)
        put("m_type", type)
        put("v", 0x12) // MMS 1.2
        put("read", 0)
        put("seen", 0)
        put("sub_id", subscriptionId)
    }

    private fun addMmsAddress(message: Uri, address: String, type: Int) {
        val values = ContentValues().apply {
            put("address", address)
            put("type", type)
            put("charset", 106)
        }
        resolver.insert(Uri.parse("content://mms/${ContentUris.parseId(message)}/addr"), values)
    }

    private fun <T : Any> query(
        uri: Uri,
        columns: Array<String>,
        where: String? = null,
        args: Array<String>? = null,
        sort: String? = null,
        row: (Cursor) -> T?,
    ): List<T> = attempt {
        resolver.query(uri, columns, where, args, sort)?.use { c ->
            buildList { while (c.moveToNext()) row(c)?.let(::add) }
        }
    }.orEmpty()

    /** The role can be taken away at any moment, and then the store refuses. That must not crash the gateway. */
    private inline fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (e: Exception) {
        Log.w(TAG, "The phone's message store refused", e)
        null
    }

    private companion object {
        const val TAG = "PhoneStore"
        const val UNKNOWN_SENDER = "Unknown"
    }
}
