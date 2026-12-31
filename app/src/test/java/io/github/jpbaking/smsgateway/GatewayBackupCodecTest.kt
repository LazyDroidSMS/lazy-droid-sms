package io.github.jpbaking.smsgateway.data

import io.github.jpbaking.smsgateway.backup.BackupAppTag
import io.github.jpbaking.smsgateway.backup.BackupException
import io.github.jpbaking.smsgateway.backup.BackupManifest
import io.github.jpbaking.smsgateway.backup.ParsedBackupArchive
import io.github.jpbaking.smsgateway.ui.firstFew
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GatewayBackupCodecTest {
    @Test
    fun roundTripsGatewayBackupSnapshot() {
        val original = GatewayBackupSnapshot(
            settings = GatewaySettingsSnapshot(
                port = 9090,
                autoStart = true,
                tunnelEnabled = true,
                tunnelToken = "cf-secret-token",
                httpsEnabled = true,
                httpsPort = 8443,
            ),
            messages = listOf(
                MessageSnapshot(
                    id = "m1",
                    direction = Direction.IN.name,
                    phoneNumber = "+15551234567",
                    body = "Hello world",
                    subscriptionId = 1,
                    simSlot = 0,
                    status = MessageStatus.RECEIVED.name,
                    createdAt = 1000L,
                    updatedAt = 1000L,
                ),
            ),
            webhooks = listOf(
                WebhookSnapshot(
                    id = "w1",
                    url = "https://hooks.example.com/sms",
                    events = "sms:received",
                    secret = "whsec_plain",
                    createdAt = 2000L,
                    headers = listOf(StoredHeader("Authorization", "Bearer tok", isSecret = true)),
                ),
            ),
            apiKeys = listOf(
                ApiKeySnapshot(
                    id = "k1",
                    name = "Companion",
                    keyHash = "a".repeat(64),
                    keyPrefix = "sgw_1234",
                    createdAt = 3000L,
                    scopes = "send,read,events",
                ),
            ),
        )

        val decoded = GatewayBackupCodec.decode(GatewayBackupCodec.encode(original))
        assertEquals(original, decoded)
    }

    @Test
    fun previewsTheKeysAndWebhooksARestoreBringsBack() {
        fun archive(data: String) = ParsedBackupArchive(
            BackupManifest(app = BackupAppTag.GATEWAY, appVersion = "1.0", createdAtMs = 1L, reason = "manual"), data,
        )
        fun key(name: String) = ApiKeySnapshot(
            id = name, name = name, keyHash = "a".repeat(64), keyPrefix = "sgw_1234", createdAt = 1L, scopes = "send",
        )
        fun hook(url: String) = WebhookSnapshot(id = url, url = url, events = "sms:received", secret = "s", createdAt = 1L)
        val empty = GatewayBackupSnapshot(GatewaySettingsSnapshot())
        val full = empty.copy(
            apiKeys = listOf(key("billing"), key("old phone")),
            webhooks = listOf(hook("https://hooks.example.com/sms")),
        )

        val preview = GatewayBackupCodec.preview(archive(GatewayBackupCodec.encode(full)))
        assertEquals(listOf("billing", "old phone"), preview.apiKeyNames)
        assertEquals(listOf("https://hooks.example.com/sms"), preview.webhookUrls)

        val nothing = GatewayBackupCodec.preview(archive(GatewayBackupCodec.encode(empty)))
        assertEquals(GatewayBackupCodec.RestorePreview(emptyList(), emptyList()), nothing)

        assertThrows(BackupException::class.java) { GatewayBackupCodec.preview(archive("{")) }
    }

    @Test
    fun longListsAreCutShortAndEachItemStaysOnItsLine() {
        assertEquals("", firstFew(emptyList()))
        assertEquals("1\n2\n3\n4\n5", firstFew(List(5) { "${it + 1}" }))
        assertEquals("1\n2\n3\n4\n5\nand 2 more", firstFew(List(7) { "${it + 1}" }))
        assertEquals("a b\nc", firstFew(listOf("a\n\nb", "c")))
    }

    private fun message(status: MessageStatus, error: String? = null) = MessageSnapshot(
        id = "m", direction = Direction.OUT.name, phoneNumber = "+15551234567", body = "Hi",
        subscriptionId = 1, simSlot = 0, status = status.name, error = error, createdAt = 1L, updatedAt = 1L,
    )

    @Test
    fun aMessageStillBeingSentIsNotSentAgainAfterARestore() {
        for (status in listOf(MessageStatus.QUEUED, MessageStatus.SENDING)) {
            val restored = message(status).toEntity()
            assertEquals(MessageStatus.FAILED, restored.status)
            assertEquals(UNFINISHED_ERROR, restored.error)
        }
    }

    @Test
    fun aFinishedMessageKeepsItsStatusAndError() {
        assertEquals(MessageStatus.DELIVERED, message(MessageStatus.DELIVERED).toEntity().status)
        assertNull(message(MessageStatus.DELIVERED).toEntity().error)
        assertEquals("No service", message(MessageStatus.FAILED, "No service").toEntity().error)
    }

    @Test
    fun refusesPortsTheServerCouldNotUse() {
        val good = GatewaySettingsSnapshot()
        GatewayBackupCodec.validate(good)
        // Only matters with HTTPS on, and then the settings screen refuses it too.
        GatewayBackupCodec.validate(good.copy(port = 8443, httpsPort = 8443))
        for (bad in listOf(
            good.copy(port = 80),
            good.copy(httpsPort = 70_000),
            good.copy(httpsEnabled = true, port = 8443, httpsPort = 8443),
        )) {
            assertThrows(BackupException::class.java) { GatewayBackupCodec.validate(bad) }
        }
    }

    @Test
    fun refusesRetryAndRetentionValuesTheSettingsWouldNotAccept() {
        val good = GatewaySettingsSnapshot()
        for (ok in listOf(
            good.copy(webhookRetryIntervalSeconds = 10),
            good.copy(webhookRetryIntervalSeconds = 99_999),
            // Older versions stored 0 for no limit.
            good.copy(webhookRetryMaxHours = 0),
            good.copy(webhookRetryMaxHours = Settings.MAX_RETRY_MAX_HOURS),
            good.copy(messageRetentionDays = 0),
            good.copy(messageRetentionDays = 99_999),
        )) {
            GatewayBackupCodec.validate(ok)
        }
        for (bad in listOf(
            good.copy(webhookRetryIntervalSeconds = 9),
            good.copy(webhookRetryIntervalSeconds = 100_000),
            good.copy(webhookRetryMaxHours = -1),
            good.copy(webhookRetryMaxHours = Settings.MAX_RETRY_MAX_HOURS + 1),
            good.copy(messageRetentionDays = -1),
            good.copy(messageRetentionDays = 100_000),
        )) {
            assertThrows(bad.toString(), BackupException::class.java) { GatewayBackupCodec.validate(bad) }
        }
    }

    @Test
    fun refusesWebhooksTheApiWouldNotAccept() {
        fun header(key: String, value: String = "x") = StoredHeader(key, value)
        val good = WebhookSnapshot(
            id = "w1",
            url = "https://hooks.example.com/sms",
            events = "sms:received, sms:failed",
            secret = "whsec_plain",
            createdAt = 1L,
            headers = listOf(header("Authorization", "Bearer tok")),
        )
        GatewayBackupCodec.validateWebhooks(emptyList())
        GatewayBackupCodec.validateWebhooks(listOf(good, good.copy(id = "w2", headers = emptyList())))

        for ((bad, reason) in listOf(
            good.copy(id = " ") to "no ID",
            good.copy(url = "file:///data/secret") to "http(s) URL",
            good.copy(events = "sms:received,sms:unknown") to "Unknown events",
            good.copy(events = "") to "Unknown events",
            good.copy(headers = listOf(header("X-Test", "a\r\nX-Injected: b"))) to "line break",
            good.copy(headers = listOf(header("X-Gateway-Signature"))) to "set by the gateway",
            good.copy(headers = listOf(header("X-Test"), header("x-test"))) to "Duplicate header",
        )) {
            // Behind a good one, so that every webhook has to be looked at.
            val e = assertThrows(reason, BackupException::class.java) {
                GatewayBackupCodec.validateWebhooks(listOf(good, bad))
            }
            val message = e.message.orEmpty()
            assertTrue(message, message.startsWith("Backup contains an invalid webhook: ") && reason in message)
        }
    }
}
