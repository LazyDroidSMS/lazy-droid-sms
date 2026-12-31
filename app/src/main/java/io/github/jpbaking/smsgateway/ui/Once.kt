package io.github.jpbaking.smsgateway.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import io.github.jpbaking.smsgateway.GatewayApp

/** A new key or secret, which nobody can look up later. [label] names it for the clipboard. */
class Once(val title: String, val advice: String, val label: String, val secret: String)

/**
 * Shows [GatewayApp.once] until somebody taps Done. It's kept there and not in a screen, because Android builds the screens
 * anew when the phone is turned. `rememberSaveable` would keep it too, but hands it to Android.
 */
@Composable
internal fun OnceDialog(app: GatewayApp) {
    val once = app.once ?: return
    val context = LocalContext.current
    AlertDialog(
        // Only the button closes it, so that a stray tap doesn't lose it.
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            // Keeps the secret out of screenshots, screen recordings and the list of recent apps.
            securePolicy = SecureFlagPolicy.SecureOn,
        ),
        title = { Text(once.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(once.advice)
                SelectionContainer { Text(once.secret, fontFamily = FontFamily.Monospace) }
                Button(onClick = { copySensitive(context, once.label, once.secret) }) { Text("Copy") }
            }
        },
        confirmButton = { TextButton(onClick = { app.once = null }) { Text("Done") } },
    )
}
