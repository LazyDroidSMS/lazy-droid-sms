package io.github.jpbaking.smsgateway.defaultsms

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Pinned conversations and unsent drafts. The phone's message store has no place for pins. */
class MessagingPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("messaging", Context.MODE_PRIVATE)

    private val _pinned = MutableStateFlow(
        prefs.getStringSet(PINNED, emptySet()).orEmpty().mapNotNull(String::toLongOrNull).toSet(),
    )
    val pinned: StateFlow<Set<Long>> = _pinned.asStateFlow()

    private val _drafts = MutableStateFlow(
        prefs.all.mapNotNull { (key, value) ->
            val id = key.removePrefix(DRAFT).takeIf { key.startsWith(DRAFT) }?.toLongOrNull()
            if (id != null && value is String) id to value else null
        }.toMap(),
    )
    val drafts: StateFlow<Map<Long, String>> = _drafts.asStateFlow()

    fun setPinned(threads: Set<Long>, pinned: Boolean) {
        _pinned.value = if (pinned) _pinned.value + threads else _pinned.value - threads
        prefs.edit { putStringSet(PINNED, _pinned.value.map(Long::toString).toSet()) }
    }

    fun setDraft(thread: Long, text: String) {
        if (text.isBlank()) {
            _drafts.value -= thread
            prefs.edit { remove(DRAFT + thread) }
        } else {
            _drafts.value += thread to text
            prefs.edit { putString(DRAFT + thread, text) }
        }
    }

    /** Saves [text] from another app as the draft, unless one is there already. False: ask before replacing it. */
    fun offerDraft(thread: Long, text: String): Boolean {
        val free = canTakeDraft(_drafts.value[thread], text)
        if (free && text.isNotBlank()) setDraft(thread, text)
        return free
    }

    fun forget(threads: Set<Long>) {
        setPinned(threads, false)
        threads.forEach { setDraft(it, "") }
    }

    private companion object {
        const val PINNED = "pinned"
        const val DRAFT = "draft_"
    }
}

/** Whether [offered] can become the draft without losing the text that's there. */
internal fun canTakeDraft(existing: String?, offered: String): Boolean =
    offered.isBlank() || existing.isNullOrBlank() || existing == offered
