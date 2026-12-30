package io.github.jpbaking.smsgateway.defaultsms.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.jpbaking.smsgateway.design.Muted
import io.github.jpbaking.smsgateway.ui.ELSEWHERE

/** Asks before deleting from the phone's messages. [inGateway] is false for what the gateway never has, such as MMS. */
@Composable
internal fun DeleteDialog(title: String, text: String, inGateway: Boolean, onDismiss: () -> Unit, onConfirm: (alsoGateway: Boolean) -> Unit) {
    var also by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text)
                if (inGateway) {
                    Row(
                        Modifier.fillMaxWidth().toggleable(also, role = Role.Checkbox) { also = it }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Checkbox(also, onCheckedChange = null)
                        Text("Also delete it from the gateway", color = MaterialTheme.colorScheme.onSurface)
                    }
                    Muted(if (also) "$ELSEWHERE A text that is still being sent stays too." else "Otherwise, the gateway's own list and the API keep their copy.")
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(also) }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
