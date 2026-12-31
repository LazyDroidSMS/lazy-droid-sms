package io.github.jpbaking.smsgateway.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.data.ApiKeyEntity
import io.github.jpbaking.smsgateway.data.ApiKeys
import io.github.jpbaking.smsgateway.data.Countries
import io.github.jpbaking.smsgateway.data.Scope
import io.github.jpbaking.smsgateway.data.SendLimits
import io.github.jpbaking.smsgateway.design.Header
import io.github.jpbaking.smsgateway.design.HeaderSymbol
import io.github.jpbaking.smsgateway.design.Muted
import io.github.jpbaking.smsgateway.design.Page
import io.github.jpbaking.smsgateway.design.Panel
import io.github.jpbaking.smsgateway.design.Section
import io.github.jpbaking.smsgateway.design.SwitchRow
import io.github.jpbaking.smsgateway.design.Symbol
import io.github.jpbaking.smsgateway.design.SymbolButton
import io.github.jpbaking.smsgateway.design.SymbolIcon
import io.github.jpbaking.smsgateway.design.SymbolRow
import io.github.jpbaking.smsgateway.design.Wrong
import io.github.jpbaking.smsgateway.design.palette
import io.github.jpbaking.smsgateway.design.symbolSize
import kotlinx.coroutines.launch
import java.util.Locale

/** Every named API key, each with a page of its own. A key's value is shown once, right after it's issued. */
@Composable
internal fun ApiKeysSection(app: GatewayApp, open: (String) -> Unit) {
    val keys by remember { app.apiKeys.observe() }.collectAsStateWithLifecycle(initialValue = null)
    var showCreate by rememberSaveable { mutableStateOf(false) }

    Section("API keys", Symbol.KEY) {
        Muted(
            "Each app or user gets its own key, with only the permissions it needs. Send it as the " +
                "X-API-Key header, or as Authorization: Bearer <key>.",
        )
        val list = keys ?: return@Section
        if (list.isEmpty()) Wrong("No keys yet. The API refuses every request until you create one.")
        list.forEach { key ->
            HorizontalDivider()
            SymbolRow(
                Symbol.KEY, key.name,
                when {
                    !key.enabled -> "Off, its requests are refused"
                    key.needsReview -> "To review: it may do everything"
                    else -> lastUsedText(key)
                },
                tint = when {
                    !key.enabled -> palette.asleep
                    key.needsReview -> palette.warn
                    else -> MaterialTheme.colorScheme.primary
                },
                onClick = { open(key.id) },
            ) { SymbolIcon(Symbol.MORE, Modifier.symbolSize(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        SymbolButton("New key", Symbol.ADD) { showCreate = true }
    }

    if (showCreate) {
        CreateKeyDialog(
            onDismiss = { showCreate = false },
            onCreate = { name, scopes, onError ->
                // Goes on if the screen is built anew in the meantime. Otherwise, the key would be there, but nobody would have seen it.
                app.scope.launch {
                    try {
                        app.once = once(app.apiKeys.create(name, scopes))
                        showCreate = false
                    } catch (e: IllegalArgumentException) {
                        onError(e.message ?: "Invalid name")
                    }
                }
            },
        )
    }
}

private fun lastUsedText(key: ApiKeyEntity): String =
    key.lastUsedAt?.let { "Last used ${formatDateTime(it)}" } ?: "Never used"

/** One API key: whether it's let in, what it may do, a new value for it, and its end. */
@Composable
internal fun ApiKeyScreen(app: GatewayApp, id: String, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keys by remember { app.apiKeys.observe() }.collectAsStateWithLifecycle(initialValue = null)
    val key = keys?.firstOrNull { it.id == id }
    var confirmRegenerate by remember { mutableStateOf(false) }
    var confirmRevoke by remember { mutableStateOf(false) }
    var editLimits by rememberSaveable { mutableStateOf(false) }

    // Revoked, or gone after a backup was restored.
    LaunchedEffect(keys) { if (keys != null && key == null) back() }

    Page(
        header = {
            Header(
                key?.name.orEmpty(), key?.let { if (it.enabled) lastUsedText(it) else "Off, its requests are refused" },
                asleep = serverSleeps(), back = back,
                help = { openInBrowser(context, docsUrl(SettingsPage.API_KEYS.help)) },
                art = { HeaderSymbol(Symbol.KEY) },
            )
        },
        columns = true,
    ) {
        if (key == null) return@Page

        if (key.needsReview) {
            Section("Review this key", Symbol.WARNING, tint = palette.warn) {
                Text("It was made before permissions existed, so it has all of them. Switch off what it doesn't need.")
                TextButton(onClick = { scope.launch { app.apiKeys.setScopes(key.id, key.scopeSet()) } }) {
                    Text("Keep them as they are")
                }
            }
        }

        Panel {
            SwitchRow(
                "Let it in", key.enabled, { on -> scope.launch { app.apiKeys.setEnabled(key.id, on) } },
                detail = if (key.enabled) {
                    "Off refuses its requests and pauses its webhooks, without deleting it."
                } else {
                    "Off: its requests are refused and its webhooks are paused."
                },
                symbol = Symbol.POWER,
            )
            HorizontalDivider()
            ValueRow("Starts with", "${key.keyPrefix}\u2026", monospace = true)
            ValueRow("Created", formatDateTime(key.createdAt))
        }

        Section("What it may do", Symbol.LOCK) {
            val scopes = key.scopeSet()
            Scope.entries.forEachIndexed { i, one ->
                if (i > 0) HorizontalDivider()
                val on = one in scopes
                // Without "send", "send to short codes" has nothing to add to.
                val next = when {
                    !on -> scopes + one
                    one == Scope.SEND -> scopes - one - Scope.SEND_SHORTCODE
                    else -> scopes - one
                }
                SwitchRow(
                    one.label, on, { scope.launch { runCatching { app.apiKeys.setScopes(key.id, next) } } },
                    detail = when {
                        one == Scope.SEND_SHORTCODE && Scope.SEND !in scopes -> "Needs \"${Scope.SEND.label}\" first. ${one.detail}"
                        on && next.isEmpty() -> "${one.detail} A key needs at least one permission. To stop it, switch it off above."
                        else -> one.detail
                    },
                    enabled = next.isNotEmpty() && (one != Scope.SEND_SHORTCODE || Scope.SEND in scopes),
                )
            }
            Muted("Changes apply at once. Without \"${Scope.EVENTS.label.lowercase()}\", an event stream the key has open is closed.")
        }

        if (key.has(Scope.SEND)) {
            Section("Sending limits", Symbol.SEND) {
                val limits = SendLimits.of(key)
                Muted("If somebody else gets hold of the key, they can't run up a big bill. Texts that you write on this phone aren't limited.")
                ValueRow("Countries", limits.countries?.let(::countryNames) ?: "All")
                ValueRow("SMS parts per text", limitText(limits.maxParts))
                ValueRow("Texts a minute", limitText(limits.ratePerMinute))
                ValueRow("Texts in 24 hours", limitText(limits.ratePerDay))
                TextButton(onClick = { editLimits = true }) { Text("Change limits") }
            }
        }

        Panel {
            SymbolRow(Symbol.REFRESH, "Regenerate", "A new value under the same name", onClick = { confirmRegenerate = true })
            HorizontalDivider()
            SymbolRow(
                Symbol.DELETE, "Revoke", "Deletes the key and the webhooks it registered",
                tint = MaterialTheme.colorScheme.error, onClick = { confirmRevoke = true },
            )
        }
    }

    if (key != null && editLimits) {
        LimitsDialog(SendLimits.of(key), onDismiss = { editLimits = false }) { limits ->
            editLimits = false
            app.scope.launch { app.apiKeys.setLimits(key.id, limits) }
        }
    }

    if (key != null && confirmRegenerate) {
        RegenerateKeyDialog(
            app, key,
            onDismiss = { confirmRegenerate = false },
            onConfirm = { deleteWebhooks ->
                confirmRegenerate = false
                app.scope.launch { app.once = app.apiKeys.regenerate(key.id, deleteWebhooks)?.let(::once) }
            },
        )
    }

    if (key != null && confirmRevoke) {
        // The webhooks that go with the key, so nothing is deleted unseen.
        val hooks by produceState<List<String>?>(initialValue = null, key.id) {
            value = app.db.webhooks().byKey(key.id).map { it.url }
        }
        val hookText = hooks.orEmpty().let { urls ->
            when (urls.size) {
                0 -> ""
                1 -> "\n\nThe webhook it registered is deleted too:\n${urls.first()}"
                else -> "\n\nThe ${urls.size} webhooks it registered are deleted too:\n${urls.joinToString("\n")}"
            }
        }
        ConfirmDialog(
            title = "Revoke \"${key.name}\"?",
            text = "The key stops working immediately and is deleted, and any event stream it has open is " +
                "closed. Messages it already sent keep its name.$hookText",
            confirmLabel = "Revoke",
            onDismiss = { confirmRevoke = false },
            onConfirm = {
                confirmRevoke = false
                app.scope.launch { app.apiKeys.revoke(key.id) }
            },
        )
    }
}

/**
 * Shows the webhooks that would outlive the old value, and offers to delete them: whoever had a leaked
 * key may have added one.
 */
@Composable
private fun RegenerateKeyDialog(
    app: GatewayApp,
    key: ApiKeyEntity,
    onDismiss: () -> Unit,
    onConfirm: (deleteWebhooks: Boolean) -> Unit,
) {
    val hooks by produceState<List<String>?>(initialValue = null, key.id) {
        value = app.db.webhooks().byKey(key.id).map { it.url }
    }
    var deleteWebhooks by remember { mutableStateOf(false) }
    val urls = hooks.orEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Regenerate \"${key.name}\"?") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "The current key stops working immediately, and any event stream it has open is closed. " +
                        "Anything using it needs the new key. Its permissions stay as they are.",
                )
                if (urls.isNotEmpty()) {
                    val one = urls.size == 1
                    Text(
                        (if (one) "The webhook it registered keeps" else "The ${urls.size} webhooks it registered keep") +
                            " working, unless you delete ${if (one) "it" else "them"}:\n${firstFew(urls)}",
                    )
                    Row(
                        Modifier.fillMaxWidth().toggleable(deleteWebhooks, role = Role.Checkbox) { deleteWebhooks = it }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Checkbox(checked = deleteWebhooks, onCheckedChange = null)
                        Text(if (one) "Also delete this webhook" else "Also delete these ${urls.size} webhooks")
                    }
                    Muted("Did the key leak? Then revoke it instead, or delete its webhooks here.")
                }
            }
        },
        confirmButton = {
            // Not before its webhooks are known, so none is kept unseen.
            TextButton(enabled = hooks != null, onClick = { onConfirm(deleteWebhooks) }) {
                Text("Regenerate", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** The first [max] of [items], one per line, and how many more there are. */
internal fun firstFew(items: List<String>, max: Int = 5): String {
    // One line each, whatever is in them: a backup file can come from anywhere.
    val lines = items.take(max).map { it.replace(Regex("\\s+"), " ") }
    return (lines + listOfNotNull("and ${items.size - max} more".takeIf { items.size > max })).joinToString("\n")
}

/** What a new key may do. Short codes only make sense for a key that can send. */
@Composable
private fun ScopePicker(selected: Set<Scope>, onChange: (Set<Scope>) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Scope.entries.forEach { s ->
            val available = s != Scope.SEND_SHORTCODE || Scope.SEND in selected
            Row(
                Modifier.fillMaxWidth().toggleable(s in selected, available, Role.Checkbox) { on ->
                    val next = if (on) selected + s else selected - s
                    // Without "send", "send to short codes" has nothing to add to.
                    onChange(if (Scope.SEND in next) next else next - Scope.SEND_SHORTCODE)
                }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Checkbox(checked = s in selected, enabled = available, onCheckedChange = null)
                Column {
                    Text(
                        s.label, style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (available) 1f else 0.38f),
                    )
                    Muted(s.detail)
                }
            }
        }
    }
}

@Composable
private fun CreateKeyDialog(onDismiss: () -> Unit, onCreate: (String, Set<Scope>, (String) -> Unit) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var scopes by rememberSaveable { mutableStateOf(Scope.NEW_KEY) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New API key") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; error = null },
                    label = { Text("Name, e.g. billing-app") },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { msg -> @Composable { Text(msg) } },
                )
                Text("This key may:", style = MaterialTheme.typography.titleSmall)
                ScopePicker(scopes) { scopes = it; error = null }
                if (Scope.SEND in scopes) Muted("It gets sending limits, which you can change afterwards.")
            }
        },
        confirmButton = {
            TextButton(onClick = { onCreate(name, scopes) { error = it } }) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun limitText(limit: Int) = if (limit == 0) "No limit" else "Up to $limit"

/** In the phone's language, with the code for those who type it. */
private fun countryNames(codes: Set<String>): String =
    codes.sorted().joinToString("\n") { "${Locale("", it).displayCountry} ($it)" }.ifEmpty { "None" }

/** All limits of a key at once. An empty field is no limit. */
@Composable
private fun LimitsDialog(limits: SendLimits, onDismiss: () -> Unit, onSave: (SendLimits) -> Unit) {
    fun shown(limit: Int) = if (limit == 0) "" else limit.toString()
    var countries by rememberSaveable { mutableStateOf(limits.countries.orEmpty().sorted().joinToString()) }
    var parts by rememberSaveable { mutableStateOf(shown(limits.maxParts)) }
    var perMinute by rememberSaveable { mutableStateOf(shown(limits.ratePerMinute)) }
    var perDay by rememberSaveable { mutableStateOf(shown(limits.ratePerDay)) }
    var error by remember { mutableStateOf<String?>(null) }

    @Composable
    fun number(label: String, value: String, onChange: (String) -> Unit) = OutlinedTextField(
        value, { onChange(digits(it)) }, label = { Text(label) }, singleLine = true,
        placeholder = { Text("No limit") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sending limits") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Muted("Leave a field empty for no limit.")
                OutlinedTextField(
                    countries, { countries = it; error = null }, label = { Text("Countries, e.g. PH, US") }, singleLine = true,
                    placeholder = { Text("All") }, isError = error != null, supportingText = error?.let { msg -> @Composable { Text(msg) } },
                )
                number("SMS parts per text", parts) { parts = it }
                number("Texts a minute", perMinute) { perMinute = it }
                number("Texts in 24 hours", perDay) { perDay = it }
                Muted("A long text is sent in parts, and carriers charge for each. A part has up to 160 characters, or 70 with emoji or other special characters.")
            }
        },
        confirmButton = {
            TextButton(onClick = {
                fun read(text: String, range: IntRange) = (text.toIntOrNull() ?: 0).coerceIn(range)
                try {
                    onSave(
                        SendLimits(
                            Countries.read(countries), read(parts, SendLimits.PARTS),
                            read(perMinute, SendLimits.PER_MINUTE), read(perDay, SendLimits.PER_DAY),
                        ),
                    )
                } catch (e: IllegalArgumentException) {
                    error = e.message
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun once(issued: ApiKeys.Issued) = Once(
    "Key for \"${issued.record.name}\"", "Copy it now. It won't be shown again; if you lose it, regenerate it.", "API key", issued.plaintext,
)

/** Copies text and, on Android 13+, marks it sensitive so the clipboard preview hides it. */
internal fun copySensitive(context: Context, label: String, text: String) {
    val clip = ClipData.newPlainText(label, text)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        // Android 13+ shows its own "copied" confirmation.
        Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
    }
}
