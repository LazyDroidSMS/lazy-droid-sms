package io.github.jpbaking.smsgateway.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.data.Direction
import io.github.jpbaking.smsgateway.data.MessageEntity
import io.github.jpbaking.smsgateway.data.MessageStatus
import io.github.jpbaking.smsgateway.design.ListPage
import io.github.jpbaking.smsgateway.design.Muted
import io.github.jpbaking.smsgateway.design.Panel
import io.github.jpbaking.smsgateway.design.Segments
import io.github.jpbaking.smsgateway.design.StateMark
import io.github.jpbaking.smsgateway.design.Symbol
import io.github.jpbaking.smsgateway.design.SymbolIcon
import io.github.jpbaking.smsgateway.design.palette
import io.github.jpbaking.smsgateway.design.symbolSize
import kotlinx.coroutines.launch

private const val RECENT_LIMIT = 200

/** What deleting from the gateway can't do. */
internal const val ELSEWHERE = "What was already sent to webhooks, loaded by apps or saved in backups stays there."

/** The latest messages, newest first, optionally only received or only sent ones. */
@Composable
internal fun MessagesScreen(app: GatewayApp) {
    val messages by remember { app.db.messages().observeRecent(RECENT_LIMIT) }
        .collectAsStateWithLifecycle(initialValue = null)
    var filter by rememberSaveable { mutableStateOf<Direction?>(null) }
    val shown = remember(messages, filter) { messages.orEmpty().filter { filter == null || it.direction == filter } }
    val isDefault = isDefaultSmsApp()
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }

    ListPage(header = { TabHeader(Tab.MESSAGES, "What the gateway received and sent") }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 14.dp,
                end = 14.dp,
                top = padding.calculateTopPadding() + 16.dp,
                bottom = padding.calculateBottomPadding() + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Lines of full width would be hard to read on a tablet or an unfolded phone.
            val width = Modifier.widthIn(max = 720.dp).fillMaxWidth()
            if (isDefault) item { Box(width) { OpenMessagesCard() } }
            item {
                Box(width) {
                    Segments(listOf(null to "All", Direction.IN to "Received", Direction.OUT to "Sent"), filter) { filter = it }
                }
            }
            if (messages != null && shown.isEmpty()) item { Muted("Nothing yet.", width) }
            items(shown, key = { it.id }) { Box(width) { MessageRow(it, onDelete = { deleting = it.id }) } }
            if (messages.orEmpty().size >= RECENT_LIMIT) {
                item { Muted("Showing the latest $RECENT_LIMIT. Use GET /messages for older ones.", width) }
            }
        }
    }

    deleting?.let { id ->
        ConfirmDialog(
            title = "Delete this text?",
            text = "It's deleted from the gateway for good, so the API doesn't have it any more. The phone's own messages keep theirs.\n\n$ELSEWHERE",
            confirmLabel = "Delete",
            onDismiss = { deleting = null },
            onConfirm = {
                deleting = null
                app.scope.launch { app.eraser.delete(id) }
            },
        )
    }
}

@Composable
private fun MessageRow(m: MessageEntity, onDelete: () -> Unit) = Panel {
    val context = LocalContext.current
    val incoming = m.direction == Direction.IN
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow),
            Alignment.Center,
        ) {
            SymbolIcon(
                if (incoming) Symbol.RECEIVED else Symbol.SENT, Modifier.symbolSize(18.dp),
                tint = if (incoming) palette.received else palette.sent,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(m.phoneNumber, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Muted(
                when {
                    incoming -> "Received"
                    // Which API key sent it.
                    m.apiKeyName != null -> "Sent by ${m.apiKeyName}"
                    else -> "Sent"
                },
            )
        }
        // Only the time for today, and the day with it for everything before.
        val flags = if (DateUtils.isToday(m.createdAt)) DateUtils.FORMAT_SHOW_TIME else DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL
        Muted(DateUtils.formatDateTime(context, m.createdAt, flags))
    }
    Text(m.body, maxLines = 4)
    m.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Muted(if (m.simSlot >= 0) "SIM ${m.simSlot + 1}" else "SIM unknown", Modifier.weight(1f))
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        // The words of the API, so they can be found in the guide.
        val (symbol, tint) = when (m.status) {
            MessageStatus.QUEUED, MessageStatus.SENDING -> Symbol.TIME to muted
            MessageStatus.SENT -> Symbol.TICK to muted
            MessageStatus.DELIVERED -> Symbol.GOOD to palette.good
            MessageStatus.FAILED -> Symbol.FAILED to MaterialTheme.colorScheme.error
            MessageStatus.RECEIVED -> Symbol.TICK to muted
        }
        StateMark(m.status.name.lowercase().replaceFirstChar(Char::uppercase), symbol, tint)
        // Not while it's being sent.
        if (m.status != MessageStatus.QUEUED && m.status != MessageStatus.SENDING) {
            IconButton(onClick = onDelete) { SymbolIcon(Symbol.DELETE, Modifier.symbolSize(20.dp), "Delete this text", muted) }
        }
    }
}
