package io.github.jpbaking.smsgateway.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.jpbaking.smsgateway.data.TlsSource
import io.github.jpbaking.smsgateway.design.Muted
import io.github.jpbaking.smsgateway.design.RadioOption
import io.github.jpbaking.smsgateway.design.Section
import io.github.jpbaking.smsgateway.design.Symbol
import io.github.jpbaking.smsgateway.service.localIpv4Addresses
import io.github.jpbaking.smsgateway.tls.TlsMaterial
import java.text.DateFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The server's certificate, as a choice for something else that serves HTTPS. */
internal class ServerCertificate(val material: TlsMaterial?, val use: () -> Unit)

/**
 * Shows a certificate, and lets the user replace or remove it. If there is a [server] certificate to share, that's the
 * first choice, and it's in use as long as [source] is null.
 *
 * [inUse] is whether replacing it interrupts somebody, and [restarts] says whom. [needed] says why it can't be removed.
 */
@Composable
internal fun CertificateCard(
    material: TlsMaterial?,
    source: TlsSource?,
    inUse: Boolean,
    restarts: String,
    needed: String?,
    onSave: (TlsMaterial, TlsSource) -> Unit,
    onRemove: () -> Unit,
    server: ServerCertificate? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var editing by rememberSaveable { mutableStateOf(false) }
    val shares = server != null && source == null
    // Null stands for that of the server.
    fun current() = source ?: TlsSource.SELF_SIGNED.takeUnless { server?.material != null }
    var mode by rememberSaveable { mutableStateOf(current()) }
    var names by rememberSaveable { mutableStateOf((listOf("localhost") + localIpv4Addresses()).joinToString(", ")) }
    var certPem by remember { mutableStateOf("") }
    var keyPem by remember { mutableStateOf("") }
    var p12Uri by remember { mutableStateOf<Uri?>(null) }
    var p12Password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<PendingChange?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }

    val pickP12 = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) p12Uri = uri
    }

    fun close() {
        editing = false
        error = null
        certPem = ""
        keyPem = ""
        p12Password = ""
        p12Uri = null
    }

    val dirty = certPem.isNotBlank() || keyPem.isNotBlank() || p12Uri != null || p12Password.isNotEmpty()
    fun cancel() {
        if (dirty) confirmDiscard = true else close()
    }
    BackHandler(enabled = editing && !busy) { cancel() }

    fun change(commit: () -> Unit) {
        val whole = {
            commit()
            close()
        }
        if (inUse) pending = PendingChange("Use the new certificate?", restarts, "Use it", whole) else whole()
    }

    fun use(newSource: TlsSource, build: () -> TlsMaterial) {
        error = null
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.Default) { runCatching(build) }
            busy = false
            result.onSuccess { built -> change { onSave(built, newSource) } }.onFailure { error = it.message ?: "Couldn't use that certificate" }
        }
    }

    Section(
        title = "Certificate",
        symbol = Symbol.LOCK,
        action = if (editing) {
            null
        } else {
            {
                TextButton(onClick = {
                    mode = current()
                    editing = true
                }) { Text(if (material == null) "Set up" else if (shares) "Change" else "Replace") }
            }
        },
    ) {
        if (!editing) {
            if (shares && material != null) Text("Same as the server")
            when {
                material != null -> CertificateSummary(material, source)
                source != null -> Text("The certificate can't be read any more. Set it up again.", color = MaterialTheme.colorScheme.error)
                else -> Text("No certificate yet.", color = if (needed != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            }
            if (shares && material == null) Muted("Set one up here, or under Connect > Server to use the same one for both.")
            if (material != null && needed != null) Muted(needed)
            if (source != null && needed == null) {
                TextButton(onClick = { confirmRemove = true }) {
                    Text("Remove certificate", color = MaterialTheme.colorScheme.error)
                }
            }
            return@Section
        }

        Column {
            if (server != null) {
                RadioOption(
                    mode == null, "Same as the server",
                    if (server.material != null) "Changes along with the one under Connect > Server." else "Not available: the server has none yet.",
                    enabled = server.material != null,
                ) { mode = null }
            }
            RadioOption(mode == TlsSource.SELF_SIGNED, "Self-signed", "Made on this phone. Clients must trust or pin it.") {
                mode = TlsSource.SELF_SIGNED
            }
            RadioOption(mode == TlsSource.PEM, "Paste certificate and key", "PEM text, e.g. from Let's Encrypt.") {
                mode = TlsSource.PEM
            }
            RadioOption(mode == TlsSource.PKCS12, "PKCS#12 file", "A .p12 or .pfx file and its password.") {
                mode = TlsSource.PKCS12
            }
        }

        val canUse = !busy && when (mode) {
            null -> !shares
            TlsSource.SELF_SIGNED -> names.isNotBlank()
            TlsSource.PEM -> certPem.isNotBlank() && keyPem.isNotBlank()
            TlsSource.PKCS12 -> p12Uri != null
        }

        when (mode) {
            null -> server?.material?.let { CertificateSummary(it, null) }

            TlsSource.SELF_SIGNED -> OutlinedTextField(
                value = names,
                onValueChange = { names = it },
                label = { Text("Host names and IP addresses") },
                supportingText = { Text("Comma-separated. Clients must connect using one of these.") },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )

            TlsSource.PEM -> {
                OutlinedTextField(
                    value = certPem,
                    onValueChange = { certPem = it },
                    label = { Text("Certificate (PEM, with any intermediates)") },
                    placeholder = { Text("-----BEGIN CERTIFICATE-----") },
                    enabled = !busy,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp),
                )
                OutlinedTextField(
                    value = keyPem,
                    onValueChange = { keyPem = it },
                    label = { Text("Private key (PEM, unencrypted)") },
                    placeholder = { Text("-----BEGIN PRIVATE KEY-----") },
                    enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 120.dp),
                )
            }

            TlsSource.PKCS12 -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(enabled = !busy, onClick = { pickP12.launch(arrayOf("*/*")) }) {
                        Text(if (p12Uri == null) "Choose file" else "Choose another file")
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        p12Uri?.lastPathSegment?.substringAfterLast('/') ?: "No file chosen",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                    )
                }
                OutlinedTextField(
                    value = p12Password,
                    onValueChange = { p12Password = it },
                    label = { Text("File password") },
                    enabled = !busy,
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
            }
        }

        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (busy) Muted("Working…")

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            OutlinedButton(enabled = !busy, onClick = { cancel() }) { Text("Cancel") }
            Spacer(Modifier.width(8.dp))
            Button(enabled = canUse, onClick = {
                when (mode) {
                    null -> server?.let { change(it.use) }
                    TlsSource.SELF_SIGNED -> {
                        val list = names.split(',', ' ', '\n')
                        use(TlsSource.SELF_SIGNED) { TlsMaterial.selfSigned(list) }
                    }
                    TlsSource.PEM -> {
                        val text = certPem + "\n" + keyPem
                        use(TlsSource.PEM) { TlsMaterial.fromPem(text) }
                    }
                    TlsSource.PKCS12 -> {
                        val uri = p12Uri ?: return@Button
                        val password = p12Password
                        use(TlsSource.PKCS12) {
                            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                                input.readBytes().also {
                                    require(it.size <= MAX_P12_BYTES) { "That file is too big for a PKCS#12 file" }
                                }
                            } ?: throw IllegalArgumentException("Couldn't read that file")
                            TlsMaterial.fromPkcs12(bytes, password)
                        }
                    }
                }
            }) {
                Text(
                    when (mode) {
                        null -> "Use"
                        TlsSource.SELF_SIGNED -> "Generate"
                        TlsSource.PEM -> "Save"
                        TlsSource.PKCS12 -> "Import"
                    },
                )
            }
        }
    }

    PendingChangeDialog(pending) { pending = null }
    if (confirmDiscard) {
        ConfirmDialog(
            title = "Discard changes?",
            text = "The certificate you entered hasn't been saved.",
            confirmLabel = "Discard",
            onDismiss = { confirmDiscard = false },
            onConfirm = {
                confirmDiscard = false
                close()
            },
        )
    }
    if (confirmRemove) {
        ConfirmDialog(
            title = "Remove the certificate?",
            text = "Its private key is deleted from this phone. " +
                if (server?.material != null) "That of the server takes its place." else "To turn HTTPS on again you'll need to set up a certificate.",
            confirmLabel = "Remove",
            onDismiss = { confirmRemove = false },
            onConfirm = {
                confirmRemove = false
                onRemove()
            },
        )
    }
}

private const val MAX_P12_BYTES = 1 shl 20

@Composable
private fun CertificateSummary(material: TlsMaterial, source: TlsSource?) {
    val leaf = material.leaf
    val expired = leaf.notAfter.time < System.currentTimeMillis()
    Column {
        source?.let { Text(it.label, style = MaterialTheme.typography.bodyMedium) }
        Muted(leaf.subjectX500Principal.name)
        if (material.names.isNotEmpty()) {
            Muted("Valid for: ${material.names.joinToString(", ")}")
        }
        Text(
            (if (expired) "Expired " else "Expires ") +
                DateFormat.getDateInstance(DateFormat.MEDIUM).format(leaf.notAfter),
            style = MaterialTheme.typography.bodySmall,
            color = if (expired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        Text("SHA-256 fingerprint", style = MaterialTheme.typography.labelSmall)
        SelectionContainer {
            Text(material.sha256Fingerprint, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        }
    }
}
