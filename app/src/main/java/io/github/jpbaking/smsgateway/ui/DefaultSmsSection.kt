package io.github.jpbaking.smsgateway.ui

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.jpbaking.smsgateway.defaultsms.DefaultSms
import io.github.jpbaking.smsgateway.defaultsms.MessagingActivity
import io.github.jpbaking.smsgateway.design.Section
import io.github.jpbaking.smsgateway.design.Symbol

/** Checked again on every return to the app, because the user changes it in Android's own screens. */
@Composable
internal fun isDefaultSmsApp(): Boolean {
    val context = LocalContext.current
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose { }
    }
    return remember(resumes) { DefaultSms.isActive(context) }
}

@Composable
internal fun DefaultSmsSection() {
    val context = LocalContext.current
    val active = isDefaultSmsApp()
    var explain by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK && !DefaultSms.isActive(context)) {
            Toast.makeText(context, "The default SMS app wasn't changed", Toast.LENGTH_LONG).show()
        }
    }

    fun askAndroid() {
        val request = DefaultSms.requestIntent(context)
        if (request != null) launcher.launch(request)
        else Toast.makeText(context, "This phone doesn't let apps be the SMS app", Toast.LENGTH_LONG).show()
    }

    // The role brings these permissions along, but takes back the ones the user never gave when it
    // ends. The gateway would then stop without a word, so get them from the user first.
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.all { it }) askAndroid()
        else Toast.makeText(context, "Allow these first, so the gateway keeps working if you turn this off again", Toast.LENGTH_LONG).show()
    }

    Section("Default SMS app", Symbol.MESSAGES) {
        ValueRow("Status", if (active) "On" else "Off")
        if (active) {
            Text(
                "Texts on this phone are read and written in Gateway Messages, which has its own icon. " +
                    "One-time codes arrive right away. The gateway works as before.",
            )
            Button(onClick = { context.startActivity(Intent(context, MessagingActivity::class.java)) }) { Text("Open Gateway Messages") }
            Text("To turn it off, pick another SMS app in Android's settings. Your texts stay on the phone.")
            OutlinedButton(onClick = { context.startActivity(DefaultSms.systemSettingsIntent()) }) { Text("Change SMS app") }
        } else {
            Text(
                "Android 17 holds back some one-time codes for 3 hours, except for the phone's default SMS app. " +
                    "Turn this on to get them right away. Android 16 and older don't need it.",
            )
            Text("Meant for a spare phone: SMS Gateway then replaces the messaging app you use now.")
            Button(onClick = { explain = true }) { Text("Turn on") }
        }
    }

    if (explain) {
        ConfirmDialog(
            title = "Replace your messaging app?",
            text = "\u2022 Texts then arrive in Gateway Messages. Your current app stops receiving them.\n" +
                "\u2022 RCS chats don't work here. Turn RCS off in your current app first, or people who use it " +
                "may keep sending chats that never arrive.\n" +
                "\u2022 You can receive pictures and group messages, but not send them.\n\n" +
                "Your texts stay on the phone, and you can switch back at any time. Android asks you to confirm.",
            confirmLabel = "Continue",
            destructive = false,
            onDismiss = { explain = false },
            onConfirm = {
                explain = false
                val missing = requiredPermissions.filter {
                    ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                }
                if (missing.isEmpty()) askAndroid() else permissions.launch(missing.toTypedArray())
            },
        )
    }
}

/** On the Messages tab, which stays the gateway's own log with API keys and delivery states. */
@Composable
internal fun OpenMessagesCard() {
    val context = LocalContext.current
    Section("Gateway Messages", Symbol.MESSAGES) {
        Text("Read and write texts as conversations. The list below is the gateway's own log.")
        Button(
            onClick = { context.startActivity(Intent(context, MessagingActivity::class.java)) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Open Gateway Messages") }
    }
}
