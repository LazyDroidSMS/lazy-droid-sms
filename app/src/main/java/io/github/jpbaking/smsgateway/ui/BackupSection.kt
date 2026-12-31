package io.github.jpbaking.smsgateway.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.backup.BackupConfig
import io.github.jpbaking.smsgateway.backup.BackupFrequency
import io.github.jpbaking.smsgateway.backup.BackupManager
import io.github.jpbaking.smsgateway.backup.BackupUiState
import io.github.jpbaking.smsgateway.backup.ParsedBackupArchive
import io.github.jpbaking.smsgateway.data.GatewayBackupCodec
import io.github.jpbaking.smsgateway.design.Muted
import io.github.jpbaking.smsgateway.design.Section
import io.github.jpbaking.smsgateway.design.SwitchRow
import io.github.jpbaking.smsgateway.design.Symbol
import io.github.jpbaking.smsgateway.design.Wrong
import kotlinx.coroutines.launch

private enum class BackupFolderPurpose {
    SELECT_ONLY,
    MANUAL_BACKUP,
    ENABLE_SCHEDULED,
}

@Composable
internal fun BackupSection(app: GatewayApp) {
    val config by app.backupManager.config.collectAsStateWithLifecycle()
    val uiState by app.backupManager.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var pendingPurpose by remember { mutableStateOf<BackupFolderPurpose?>(null) }
    var warningFor by remember { mutableStateOf<BackupFolderPurpose?>(null) }
    var pendingRestore by remember { mutableStateOf<ParsedBackupArchive?>(null) }
    var inspectError by remember { mutableStateOf<String?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) app.backupManager.refreshConfig()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        val purpose = pendingPurpose
        pendingPurpose = null
        if (uri == null) return@rememberLauncherForActivityResult
        app.backupManager.setBackupFolder(uri).onSuccess {
            when (purpose) {
                BackupFolderPurpose.MANUAL_BACKUP -> app.backupManager.runManualBackup()
                BackupFolderPurpose.ENABLE_SCHEDULED -> app.backupManager.setScheduledEnabled(true)
                else -> Unit
            }
        }
    }

    val restoreFilePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        inspectError = null
        scope.launch {
            app.backupManager.inspectBackup(uri)
                .onSuccess { pendingRestore = it }
                .onFailure { inspectError = it.message ?: "Could not read backup file." }
        }
    }

    // Reads the config itself, so that a folder that was just chosen shows up at once.
    val hasFolder = config.treeUri != null && app.backupManager.hasWritableFolder()
    val busy = uiState is BackupUiState.Busy

    Section("Backup & restore", Symbol.SAVE) {
        Muted(
            "Backups save settings, messages, webhooks, API keys, tunnel config, and HTTPS certificate " +
                "to an unencrypted .zip file in a folder you choose. A pre-update backup also runs before " +
                "in-app APK updates.",
        )

        ValueRow(
            "Backup folder",
            if (hasFolder) config.folderDisplayName ?: "Selected" else "Not set",
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !busy,
                onClick = {
                    inspectError = null
                    warningFor = BackupFolderPurpose.MANUAL_BACKUP
                },
            ) { Text("Back up now") }

            OutlinedButton(
                enabled = !busy,
                onClick = {
                    inspectError = null
                    restoreFilePicker.launch(arrayOf("application/zip", "*/*"))
                },
            ) { Text("Restore…") }
        }

        TextButton(
            enabled = !busy,
            onClick = {
                pendingPurpose = BackupFolderPurpose.SELECT_ONLY
                folderPicker.launch(null)
            },
        ) { Text(if (hasFolder) "Change backup folder" else "Choose backup folder") }

        when (val s = uiState) {
            is BackupUiState.Busy -> {
                Text(s.message, style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            is BackupUiState.Success -> {
                Muted(s.message)
            }
            is BackupUiState.Error -> {
                Text(s.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            BackupUiState.Idle -> Unit
        }

        inspectError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        HorizontalDivider()

        SwitchRow(
            label = "Scheduled backups",
            checked = config.scheduledEnabled,
            enabled = !busy,
            onCheckedChange = { enable ->
                if (enable) {
                    warningFor = BackupFolderPurpose.ENABLE_SCHEDULED
                } else {
                    app.backupManager.setScheduledEnabled(false)
                }
            },
            detail = "Automatically saves an unencrypted .zip backup on the schedule below.",
        )

        if (config.scheduledEnabled) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BackupFrequency.entries.forEach { freq ->
                    FilterChip(
                        selected = config.frequency == freq,
                        onClick = { app.backupManager.setFrequency(freq) },
                        label = { Text(freq.label) },
                    )
                }
            }
        }

        Muted("Keep last backups")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BackupConfig.KEEP_LAST_OPTIONS.forEach { count ->
                FilterChip(
                    selected = config.keepLast == count,
                    onClick = { app.backupManager.setKeepLast(count) },
                    label = { Text(count.toString()) },
                )
            }
        }

        if (config.lastBackupAtMs > 0L) {
            val fileNote = config.lastBackupFileName?.let { " ($it)" }.orEmpty()
            Muted(
                "Last backup: ${formatDateTime(config.lastBackupAtMs)}$fileNote",
            )
        }
        config.lastBackupError?.let {
            Wrong(
                "Last backup error: $it",
            )
        }
    }

    warningFor?.let { purpose ->
        val needsFolder = !app.backupManager.hasWritableFolder()
        val title = when (purpose) {
            BackupFolderPurpose.MANUAL_BACKUP -> "Create unencrypted backup?"
            BackupFolderPurpose.ENABLE_SCHEDULED -> "Enable scheduled unencrypted backups?"
            BackupFolderPurpose.SELECT_ONLY -> "Choose backup folder"
        }
        val extra = if (needsFolder) {
            "\n\nNext, you will be asked to choose and grant access to a backup folder."
        } else {
            ""
        }
        ConfirmDialog(
            title = title,
            text = BackupManager.UNENCRYPTED_WARNING + extra,
            confirmLabel = if (needsFolder) "Choose folder" else "Continue",
            destructive = false,
            onDismiss = { warningFor = null },
            onConfirm = {
                warningFor = null
                if (needsFolder) {
                    pendingPurpose = purpose
                    folderPicker.launch(null)
                } else {
                    when (purpose) {
                        BackupFolderPurpose.MANUAL_BACKUP -> app.backupManager.runManualBackup()
                        BackupFolderPurpose.ENABLE_SCHEDULED -> app.backupManager.setScheduledEnabled(true)
                        else -> Unit
                    }
                }
            },
        )
    }

    pendingRestore?.let { archive ->
        val m = archive.manifest
        val preview = remember(archive) { runCatching { GatewayBackupCodec.preview(archive) }.getOrNull() }
        val details = buildString {
            append("Created: ${formatDateTime(m.createdAtMs)}\n")
            append("App version: ${m.appVersion}\n")
            if (m.summary.isNotBlank()) append("Contents: ${m.summary}\n")
            append("\nThis will REPLACE all current settings, messages, webhooks, and API keys. ")
            append("If the server is running, it will be stopped and restarted.\n\n")
            if (preview == null) {
                append("The API keys and webhooks in this backup couldn't be read.\n\n")
            } else {
                if (preview.apiKeyNames.isNotEmpty()) {
                    append("API keys in the backup (${preview.apiKeyNames.size}):\n${firstFew(preview.apiKeyNames)}\n\n")
                }
                if (preview.webhookUrls.isNotEmpty()) {
                    append("Webhooks in the backup (${preview.webhookUrls.size}):\n${firstFew(preview.webhookUrls)}\n\n")
                }
            }
            append("The backup's API keys and webhooks come back, even ones you revoked or deleted since. ")
            append("If the file was in a shared or cloud-synced folder, rotate the webhook secrets, ")
            append("the tunnel token, and the HTTPS certificate afterwards.")
        }
        // Not a ConfirmDialog: with the lists, the text has to scroll on a small screen.
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text("Restore backup?") },
            text = { Text(details, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRestore = null
                        app.backupManager.restore(archive)
                    },
                ) { Text("Replace & restore", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingRestore = null }) { Text("Cancel") } },
        )
    }
}
