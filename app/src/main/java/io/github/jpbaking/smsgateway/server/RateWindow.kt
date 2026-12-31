package io.github.jpbaking.smsgateway.server

import android.os.SystemClock

/**
 * Remembers when something happened during the last [length] milliseconds, for each API key. Only in memory, and by a
 * clock that nobody can set.
 */
class RateWindow(private val length: Long, private val clock: () -> Long = SystemClock::elapsedRealtime) {
    private val times = HashMap<String, ArrayDeque<Long>>()

    /** How many milliseconds until [key] may do it again, or 0 for right now. A [limit] of 0 is none. */
    @Synchronized
    fun wait(key: String, limit: Int): Long {
        val past = times[key] ?: return 0
        val now = clock()
        while (past.isNotEmpty() && past.first() <= now - length) past.removeFirst()
        if (past.isEmpty()) times.remove(key)
        return if (limit == 0 || past.size < limit) 0 else past[past.size - limit] + length - now
    }

    @Synchronized
    fun add(key: String) { times.getOrPut(key) { ArrayDeque() }.addLast(clock()) }

    /** Both in one step: counts it if there is room. */
    @Synchronized
    fun take(key: String, limit: Int): Long = wait(key, limit).also { if (it == 0L) add(key) }
}
