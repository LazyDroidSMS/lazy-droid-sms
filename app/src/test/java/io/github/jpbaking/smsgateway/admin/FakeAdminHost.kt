package io.github.jpbaking.smsgateway.admin

import io.github.jpbaking.smsgateway.backup.BackupFrequency
import io.github.jpbaking.smsgateway.data.ApiKeyEntity
import io.github.jpbaking.smsgateway.data.ApiKeys
import io.github.jpbaking.smsgateway.data.Erased
import io.github.jpbaking.smsgateway.data.Ports
import io.github.jpbaking.smsgateway.data.Scope
import io.github.jpbaking.smsgateway.data.SendLimits
import io.github.jpbaking.smsgateway.data.WebhookEntity
import io.github.jpbaking.smsgateway.data.WebhookOrigin
import io.github.jpbaking.smsgateway.design.Range
import io.github.jpbaking.smsgateway.net.ListenMode
import io.github.jpbaking.smsgateway.server.CreateWebhookRequest
import io.github.jpbaking.smsgateway.updater.UpdateFrequency

/** A gateway that only remembers what it was told. */
class FakeAdminHost : AdminHost {
    /** What was asked for, apart from settings, keys and webhooks. */
    val done = mutableListOf<String>()
    var running = true
    var updateProblem: String? = null
    val keys = mutableListOf<ApiKeyEntity>()
    val hooks = mutableListOf<WebhookEntity>()

    override var settings = AdminSettings(
        startOnBoot = false, ports = Ports(8080, admin = 8088), listenMode = ListenMode.LAN,
        httpsEnabled = false, httpsPort = 8443, eventStream = false, webhooksPhoneOnly = false,
        webhookRetrySeconds = 300, webhookRetryHours = 72, retentionDays = 30,
        tunnel = false, hasTunnelToken = false, tunnelHostname = "",
        autoUpdate = false, updateFrequency = UpdateFrequency.WEEKLY, updateWifiOnly = true,
        backup = false, backupFrequency = BackupFrequency.WEEKLY, backupKeep = 5,
    )
    var saves = 0

    /** Who saved the settings last. */
    var savedBy: AdminCaller? = null
    override suspend fun save(after: AdminSettings, by: AdminCaller) {
        settings = after
        savedBy = by
        saves++
    }
    override var hasBackupFolder = true

    override suspend fun status() = AdminStatusJson(
        time = 1, version = "1.5.0", features = ADMIN_FEATURES, connection = ConnectionJson(),
        server = ServerJson(if (running) "running" else "stopped", null, 8080, null, emptyList()),
        phone = PhoneJson("Test phone", "17", 80, true, 30.0), sims = emptyList(), tunnel = TunnelJson("off", null, 0),
        today = TodayJson(0, 0, 0, 0, emptyList()), usage = UsageJson(null, 1, 2, 1, null, 3, 1),
        apiKeys = keys.size, webhooks = hooks.size, listeners = 0,
        backup = BackupJson(hasBackupFolder, "Backups", false, null, null, null),
        update = UpdateJson("idle", null, null, null, true, null, null), problems = emptyList(),
    )

    override suspend fun switch(on: Boolean) { running = on }

    override suspend fun apiKeys() = keys.toList()
    override suspend fun createApiKey(name: String, scopes: Set<Scope>, by: AdminCaller, limits: (SendLimits) -> SendLimits): ApiKeys.Issued {
        require(keys.none { it.name == name }) { "A key named '$name' already exists" }
        val record = ApiKeyEntity("k${keys.size + 1}", name, "hash-$name", "sgw_1234", 1, scopes = Scope.format(scopes)).with(limits(SendLimits.forNewKey(setOf("PH"))))
        keys += record
        done += "key $name by ${by.name}"
        return ApiKeys.Issued(record, "sgw_plain")
    }

    /** Who changed an API key last. */
    var keyChangedBy: AdminCaller? = null
    override suspend fun changeApiKey(id: String, enabled: Boolean?, scopes: Set<Scope>?, by: AdminCaller, limits: ((SendLimits) -> SendLimits)?) {
        keyChangedBy = by
        keys.replaceAll {
            if (it.id != id) it else it.copy(enabled = enabled ?: it.enabled, scopes = scopes?.let(Scope::format) ?: it.scopes).with((limits ?: { old -> old })(SendLimits.of(it)))
        }
    }
    private fun ApiKeyEntity.with(limits: SendLimits) = copy(
        countries = limits.countries?.joinToString(","), maxParts = limits.maxParts, ratePerMinute = limits.ratePerMinute, ratePerDay = limits.ratePerDay,
    )
    override suspend fun regenerateApiKey(id: String) = keys.firstOrNull { it.id == id }?.let { ApiKeys.Issued(it, "sgw_again") }
    override suspend fun revokeApiKey(id: String) { keys.removeAll { it.id == id } }

    override suspend fun webhooks() = hooks.toList()
    override suspend fun addWebhook(request: CreateWebhookRequest, by: AdminCaller): Pair<WebhookEntity, String> {
        val hook = WebhookEntity(
            "w${hooks.size + 1}", request.url, request.events.orEmpty().joinToString(","), "encrypted", 1,
            createdByKeyName = by.name, createdVia = WebhookOrigin.ADMIN,
        )
        hooks += hook
        return hook to "the-secret"
    }
    override suspend fun switchWebhook(id: String, on: Boolean) = hooks.replaceAll { if (it.id == id) it.copy(enabled = on) else it }
    override suspend fun deleteWebhook(id: String) { hooks.removeAll { it.id == id } }

    override suspend fun deleteMessage(id: String) = when (id) {
        "m1" -> Erased.DONE.also { done += "delete $id" }
        "sending" -> Erased.STILL_SENDING
        else -> Erased.NOT_FOUND
    }

    override suspend fun stats(range: Range) = StatsJson(range.name.lowercase(), emptyList(), 0, 0, 0, 0, 0, 0, emptyList(), emptyList(), emptyList(), 30)
    override fun tunnelLog() = listOf("line")
    override fun checkForUpdate() { done += "check" }
    override fun installUpdate() = updateProblem ?: null.also { done += "install" }
    override fun backUp() { done += "backup" }
}
