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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.data.ApiKeyEntity
import io.github.jpbaking.smsgateway.data.ApiKeys
import io.github.jpbaking.smsgateway.data.Scope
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

/** Every named API key, each with a page of its own. A key's value is shown once, right after it's issued. */
@Composable
internal fun ApiKeysSection(app: GatewayApp, open: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val keys by remember { app.apiKeys.observe() }.collectAsStateWithLifecycle(initialValue = null)
    var showCreate by remember { mutableStateOf(false) }
    var issued by remember { mutableStateOf<ApiKeys.Issued?>(null) }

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
                scope.launch {
                    try {
                        issued = app.apiKeys.create(name, scopes)
                        showCreate = false
                    } catch (e: IllegalArgumentException) {
                        onError(e.message ?: "Invalid name")
                    }
                }
            },
        )
    }

    issued?.let { ShowApiKeyOnce(it) { issued = null } }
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
    var issued by remember { mutableStateOf<ApiKeys.Issued?>(null) }
    var confirmRegenerate by remember { mutableStateOf(false) }
    var confirmRevoke by remember { mutableStateOf(false) }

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

        Panel {
            SymbolRow(Symbol.REFRESH, "Regenerate", "A new value under the same name", onClick = { confirmRegenerate = true })
            HorizontalDivider()
            SymbolRow(
                Symbol.DELETE, "Revoke", "Deletes the key and the webhooks it registered",
                tint = MaterialTheme.colorScheme.error, onClick = { confirmRevoke = true },
            )
        }
    }

    if (key != null && confirmRegenerate) {
        ConfirmDialog(
            title = "Regenerate \"${key.name}\"?",
            text = "The current key stops working immediately, and any event stream it has open is closed. " +
                "Anything using it needs the new key. Its permissions and webhooks stay as they are.",
            confirmLabel = "Regenerate",
            onDismiss = { confirmRegenerate = false },
            onConfirm = {
                confirmRegenerate = false
                scope.launch { issued = app.apiKeys.regenerate(key.id) }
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

    issued?.let { ShowApiKeyOnce(it) { issued = null } }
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
    var name by remember { mutableStateOf("") }
    var scopes by remember { mutableStateOf(Scope.NEW_KEY) }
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
            }
        },
        confirmButton = {
            TextButton(onClick = { onCreate(name, scopes) { error = it } }) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ShowApiKeyOnce(issued: ApiKeys.Issued, onDone: () -> Unit) = ShowKeyOnceDialog(
    issued.record.name, issued.plaintext, "Copy it now. It won't be shown again; if you lose it, regenerate it.", "API key", onDone,
)

/** For a new key of any kind. [label] names it for the clipboard. */
@Composable
internal fun ShowKeyOnceDialog(name: String, plaintext: String, advice: String, label: String, onDone: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        // Only the explicit button closes it, so the key isn't lost to a stray tap.
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text("Key for \"$name\"") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(advice)
                SelectionContainer {
                    Text(plaintext, fontFamily = FontFamily.Monospace)
                }
                Button(onClick = { copySensitive(context, label, plaintext) }) { Text("Copy") }
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text("Done") } },
    )
}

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
