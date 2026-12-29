package io.github.jpbaking.smsgateway.defaultsms.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.defaultsms.DefaultSms
import io.github.jpbaking.smsgateway.defaultsms.OpenRequest
import io.github.jpbaking.smsgateway.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Screen { LIST, SEARCH, NEW, THREAD }

@Composable
fun MessagingRoot(app: GatewayApp, request: OpenRequest?, onRequestHandled: () -> Unit) {
    val context = LocalContext.current
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        app.phoneContacts.refresh()
        onPauseOrDispose { }
    }
    val active = remember(resumes) { DefaultSms.isActive(context) }

    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        if (!active) NotDefault() else Messages(app, request, onRequestHandled)
    }
}

@Composable
private fun Messages(app: GatewayApp, request: OpenRequest?, onRequestHandled: () -> Unit) {
    var screen by rememberSaveable { mutableStateOf(Screen.LIST) }
    var threadId by rememberSaveable { mutableLongStateOf(-1L) }
    /** A search hit to scroll to. */
    var focus by rememberSaveable { mutableStateOf<String?>(null) }
    /** Text another app wants to send, kept until a recipient is picked. */
    var carried by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val saved = rememberSaveableStateHolder()

    fun openThread(id: Long, at: String? = null) {
        threadId = id
        focus = at
        screen = Screen.THREAD
    }

    fun openNumber(number: String) {
        scope.launch {
            val id = withContext(Dispatchers.IO) { runCatching { app.phoneStore.threadIdFor(number) }.getOrNull() } ?: return@launch
            carried?.let { app.messagingPrefs.setDraft(id, it) }
            carried = null
            openThread(id)
        }
    }

    LaunchedEffect(request) {
        when (request) {
            null -> return@LaunchedEffect
            is OpenRequest.Thread -> openThread(request.id)
            is OpenRequest.Compose -> {
                carried = request.body
                if (request.to != null) openNumber(request.to) else screen = Screen.NEW
            }
        }
        onRequestHandled()
    }

    BackHandler(enabled = screen != Screen.LIST) {
        carried = null
        screen = Screen.LIST
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        when (screen) {
            // Kept while a conversation is open, so Back returns to the same place in the list.
            Screen.LIST -> saved.SaveableStateProvider("list") {
                HomeScreen(
                    app,
                    openThread = { openThread(it) },
                    openNumber = ::openNumber,
                    openSearch = { screen = Screen.SEARCH },
                    newMessage = { screen = Screen.NEW },
                )
            }
            Screen.SEARCH -> SearchScreen(app, back = { screen = Screen.LIST }, open = ::openThread)
            Screen.NEW -> NewMessageScreen(app, back = { carried = null; screen = Screen.LIST }, open = ::openNumber)
            Screen.THREAD -> androidx.compose.runtime.key(threadId) {
                ThreadScreen(app, threadId, focus, back = { screen = Screen.LIST })
            }
        }
    }
}

@Composable
private fun NotDefault() {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text(
            "LazyDroidSMS isn't this phone's default SMS app, so it can't show or write messages here.",
            textAlign = TextAlign.Center,
        )
        Button(onClick = { context.startActivity(Intent(context, MainActivity::class.java)) }) { Text("Open LazyDroidSMS") }
    }
}
