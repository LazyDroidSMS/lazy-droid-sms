package io.github.jpbaking.smsgateway.data

import kotlinx.coroutines.flow.Flow
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Creates, checks and revokes the keys for the admin port, for example `sga-7k3m-...`.
 *
 * Without the letters that are easy to mix up, because people type them on another device. A key has 120 random bits,
 * so there is nothing to guess: a plain SHA-256 is enough, and wrong tries don't have to be counted.
 */
class AdminKeys(private val dao: AdminKeyDao, private val now: () -> Long = System::currentTimeMillis) {

    /** A key as it's shown once to the user, together with its stored record. */
    data class Issued(val record: AdminKeyEntity, val plaintext: String)

    private val lastTouched = ConcurrentHashMap<String, Long>()

    fun observe(): Flow<List<AdminKeyEntity>> = dao.observeAll()

    /** Throws [IllegalArgumentException] if the name is blank, too long or already used. */
    suspend fun create(name: String, readOnly: Boolean = false): Issued {
        val clean = name.trim()
        require(clean.isNotEmpty()) { "Name is required" }
        require(clean.length <= 64) { "Name must be 64 characters or fewer" }
        require(dao.countByName(clean) == 0) { "A key named '$clean' already exists" }
        val plaintext = newKey()
        val record = AdminKeyEntity(
            id = UUID.randomUUID().toString(),
            name = clean,
            keyHash = hash(plaintext),
            keyPrefix = plaintext.take(PREFIX.length + 5),
            createdAt = now(),
            readOnly = readOnly,
        )
        dao.insert(record)
        return Issued(record, plaintext)
    }

    suspend fun setEnabled(id: String, enabled: Boolean) {
        dao.setEnabled(id, enabled)
    }

    suspend fun revoke(id: String) {
        dao.delete(id)
        lastTouched.remove(id)
    }

    /** The key's record if [provided] is a valid key that is on, otherwise null. */
    suspend fun authenticate(provided: String): AdminKeyEntity? {
        val record = dao.byHash(hash(provided))?.takeIf { it.enabled } ?: return null
        val now = now()
        // The page asks every few seconds. That doesn't need a write to the database each time.
        if (now - (lastTouched[record.id] ?: record.lastUsedAt ?: 0L) > TOUCH_INTERVAL_MS) {
            lastTouched[record.id] = now
            dao.touch(record.id, now)
        }
        return record
    }

    companion object {
        private const val PREFIX = "sga"
        private const val LETTERS = "0123456789abcdefghjkmnpqrstvwxyz"
        private const val LENGTH = 24
        private const val TOUCH_INTERVAL_MS = 60_000L

        fun newKey(random: SecureRandom = SecureRandom()): String =
            (1..LENGTH).map { LETTERS[random.nextInt(LETTERS.length)] }.chunked(4)
                .joinToString("-", prefix = "$PREFIX-") { it.joinToString("") }

        /** Forgives what goes wrong when typing: capitals, spaces, missing dashes, and an O for a 0. */
        fun hash(key: String): String {
            val plain = key.lowercase().filter { it.isLetterOrDigit() }.removePrefix(PREFIX)
                .replace('o', '0').replace('i', '1').replace('l', '1')
            return MessageDigest.getInstance("SHA-256").digest(plain.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }
}
