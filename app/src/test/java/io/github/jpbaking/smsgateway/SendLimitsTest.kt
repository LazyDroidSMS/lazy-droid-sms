package io.github.jpbaking.smsgateway

import android.app.Application
import androidx.room.Room
import io.github.jpbaking.smsgateway.data.ApiKeyEntity
import io.github.jpbaking.smsgateway.data.AppDatabase
import io.github.jpbaking.smsgateway.data.Countries
import io.github.jpbaking.smsgateway.data.Direction
import io.github.jpbaking.smsgateway.data.MessageEntity
import io.github.jpbaking.smsgateway.data.MessageStatus
import io.github.jpbaking.smsgateway.data.SendLimits
import io.github.jpbaking.smsgateway.server.RateWindow
import io.github.jpbaking.smsgateway.server.Refusal
import io.github.jpbaking.smsgateway.server.SendGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SendLimitsTest {
    private val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java).allowMainThreadQueries().build()
    private var time = 1_800_000_000_000L
    private val gate = newGate()
    private var made = 0

    private fun newGate() = SendGate(db.messages(), RateWindow(60_000) { time }) { time }

    @After
    fun close() = db.close()

    private fun key(id: String = "k1", countries: String? = null, parts: Int = 0, minute: Int = 0, day: Int = 0) =
        ApiKeyEntity(id, id, "hash-$id", "sgw_$id", 1, countries = countries, maxParts = parts, ratePerMinute = minute, ratePerDay = day)

    private fun text(key: ApiKeyEntity) = MessageEntity(
        id = "m${synchronized(this) { ++made }}", direction = Direction.OUT, phoneNumber = "+639171234567", body = "hi", subscriptionId = -1, simSlot = -1,
        status = MessageStatus.QUEUED, createdAt = time, updatedAt = time, apiKeyId = key.id, apiKeyName = key.name,
    )

    private fun send(key: ApiKeyEntity, gate: SendGate = this.gate): Refusal? = runBlocking { gate.admit(key, text(key)) }

    @Test
    fun knowsTheCountryOfANumber() {
        assertEquals("PH", Countries.of("+63 917 123 4567", null))
        assertEquals("PH", Countries.of("0917 123 4567", "PH"))
        assertEquals("GB", Countries.of("00447400123456", "PH"))
        assertEquals("US", Countries.of("(201) 555-0123", "US"))
        // The same +1, but not the same bill.
        assertEquals("JM", Countries.of("+18765230123", "US"))
        assertEquals("DO", Countries.of("8092345678", "US"))
        assertEquals("CA", Countries.of("+14165550123", "US"))
        // Perhaps new, but nobody else has +63.
        assertEquals("PH", Countries.of("+630001234567", "US"))
    }

    @Test
    fun doesNotGuessTheCountry() {
        // Without a country, or with one that the phone's own network might take for another.
        assertNull(Countries.of("0917 123 4567", null))
        assertNull(Countries.of("447400123456", "PH"))
        // Whatever could read differently for Android.
        listOf("", "abc", "*31#+18765230123", "+63917\u0661234567", "\uFF0B639171234567", "+63+18765230123", "tel:+639171234567", "+639171234567x1").forEach {
            assertNull(it, Countries.of(it, "PH"))
        }
        // Satellite and other numbers of no country are expensive.
        assertNull(Countries.of("+881612345678", "PH"))
    }

    @Test
    fun readsCountriesThatSomebodyTyped() {
        assertEquals(setOf("PH", "US"), Countries.read(" ph,US "))
        assertNull(Countries.read("  "))
        listOf("XX", "63", "Philippines").forEach { assertThrows(it, IllegalArgumentException::class.java) { Countries.read(it) } }
    }

    @Test
    fun refusesOtherCountriesAndLongTexts() {
        fun problem(limits: SendLimits, to: String, parts: Int = 1) = SendGate.problem(limits, to, "PH") { parts }
        val home = SendLimits(setOf("PH"), maxParts = 2)
        assertNull(problem(home, "09171234567", 2))
        assertEquals("maxParts", problem(home, "09171234567", 3)?.limit)
        val abroad = problem(home, "+18765230123")!!
        assertEquals("countries", abroad.limit)
        assertTrue(abroad.message, "only send to PH. This number belongs to JM." in abroad.message)
        assertNull("not a matter of time", abroad.waitMillis)
        assertTrue("isn't clear" in problem(home, "447400123456")!!.message)
        // Short codes have a permission of their own.
        assertNull(problem(home, "12345"))
        // A damaged record allows nothing, rather than everything.
        assertNotNull(problem(SendLimits.of(key(countries = "")), "+639171234567"))
        // Keys from before.
        assertNull(problem(SendLimits.of(key()), "+18765230123", 99))
    }

    @Test
    fun limitsTextsPerMinute() {
        val key = key(minute = 2)
        assertNull(send(key))
        time += 20_000
        assertNull(send(key))
        val refused = send(key)!!
        assertEquals("ratePerMinute" to 40_000L, refused.limit to refused.waitMillis)
        assertEquals("This API key may send 2 texts a minute. Try again in 40 seconds.", refused.message)
        // Another key has its own count.
        assertNull(send(key("k2", minute = 2)))
        // Refused texts aren't saved, and don't make the wait longer.
        assertEquals(2, runBlocking { db.messages().listSentBy("k1", 10, 0) }.size)
        time += 40_000
        assertNull(send(key))
        assertNotNull(send(key))
    }

    @Test
    fun limitsTextsPerDayAlsoAfterARestart() {
        val key = key(day = 2)
        assertNull(send(key))
        time += 3_600_000
        assertNull(send(key))
        val refused = send(key, newGate())!!
        assertEquals("ratePerDay" to 23 * 3_600_000L, refused.limit to refused.waitMillis)
        assertTrue(refused.message, "2 texts in 24 hours. Try again in 23 hours." in refused.message)
        time += 23 * 3_600_000L
        assertNull(send(key))
    }

    @Test
    fun aClockThatWasSetBackDoesNotBlockForLong() {
        val key = key(day = 1)
        assertNull(send(key))
        time -= 40L * 24 * 3_600_000
        assertEquals(24 * 3_600_000L, send(key)!!.waitMillis)
    }

    @Test
    fun requestsAtTheSameTimeDontGetPastTheLimit(): Unit = runBlocking {
        val key = key(day = 5)
        val answers = (1..40).map { async(Dispatchers.Default) { gate.admit(key, text(key)) } }.awaitAll()
        assertEquals(5, answers.count { it == null })
        assertEquals(5, db.messages().listSentBy("k1", 100, 0).size)
    }

    @Test
    fun knowsWhenLimitsGetLooser() {
        val limits = SendLimits(setOf("PH", "US"), 6, 10, 200)
        listOf(
            limits.copy(countries = null), limits.copy(countries = setOf("PH", "DE")),
            limits.copy(maxParts = 0), limits.copy(ratePerMinute = 11), limits.copy(ratePerDay = 0),
        ).forEach { assertTrue("$it", it.allowsMoreThan(limits)) }
        listOf(limits, SendLimits(setOf("PH"), 1, 1, 1)).forEach { assertFalse("$it", it.allowsMoreThan(limits)) }
        assertFalse(limits.allowsMoreThan(SendLimits()))
        assertNull("no SIM, so no country to go by", SendLimits.forNewKey(emptySet()).countries)
    }
}
