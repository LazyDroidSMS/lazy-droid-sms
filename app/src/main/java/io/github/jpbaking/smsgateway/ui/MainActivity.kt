package io.github.jpbaking.smsgateway.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.design.GatewayWindow
import io.github.jpbaking.smsgateway.design.Header
import io.github.jpbaking.smsgateway.design.Menu
import io.github.jpbaking.smsgateway.design.Pose
import io.github.jpbaking.smsgateway.design.Symbol
import io.github.jpbaking.smsgateway.service.GatewayService
import io.github.jpbaking.smsgateway.service.ServerState

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as GatewayApp
        setContent {
            GatewayWindow(app.look) { GatewayRoot(app) }
        }
    }
}

/** [help] is the page of the user guide ([docsUrl]) that the "?" in the header opens. */
internal enum class Tab(val label: String, val symbol: Symbol, val pose: Pose, val help: String) {
    STATUS("Status", Symbol.OVERVIEW, Pose.PLAIN, "getting-started.md"),
    MESSAGES("Messages", Symbol.MESSAGES, Pose.MESSAGES, "api.md#message-status"),
    STATISTICS("Statistics", Symbol.STATISTICS, Pose.STATISTICS, "settings.md#statistics"),
    CONNECT("Connect", Symbol.LINK, Pose.CONNECT, "settings.md#connect"),
    SETTINGS("Settings", Symbol.SETTINGS, Pose.SETTINGS, "settings.md#settings"),
}

/**
 * Five sections: Status, Messages, Statistics, Connect (who gets in, and which apps do) and Settings.
 * The rows of the last two open pages of their own. The menu is hidden there, so a half-edited setting
 * can't be lost by switching sections; Back leaves the page instead (asking first if there are unsaved
 * changes).
 */
@Composable
private fun GatewayRoot(app: GatewayApp) {
    var tab by rememberSaveable { mutableStateOf(Tab.STATUS) }
    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    // The API key whose own page is open, on top of the list of keys.
    var keyId by rememberSaveable { mutableStateOf<String?>(null) }

    // Composed before the pages, so a page's own Back handling (unsaved changes) wins over these.
    BackHandler(enabled = page != null) { if (keyId != null) keyId = null else page = null }
    BackHandler(enabled = page == null && tab != Tab.STATUS) { tab = Tab.STATUS }

    fun open(target: SettingsPage) {
        tab = target.tab
        page = target
    }

    val current = page
    val key = keyId
    when {
        current == SettingsPage.API_KEYS && key != null -> ApiKeyScreen(app, key, back = { keyId = null })
        current != null -> SettingsPageScreen(app, current, back = { page = null }, openKey = { keyId = it })
        else -> Menu(Tab.entries.map { it.symbol to it.label }, tab.ordinal, { tab = Tab.entries[it] }) {
            when (tab) {
                Tab.STATUS -> StatusScreen(app, ::open, openStatistics = { tab = Tab.STATISTICS })
                Tab.MESSAGES -> MessagesScreen(app)
                Tab.STATISTICS -> StatisticsScreen(app)
                Tab.CONNECT -> ConnectScreen(app, ::open)
                Tab.SETTINGS -> SettingsScreen(app, ::open)
            }
        }
    }
    OnceDialog(app)
}

/** Grey on every screen while the server is stopped, because then nothing gets in or out through it. */
@Composable
internal fun serverSleeps(): Boolean {
    val state by GatewayService.state.collectAsStateWithLifecycle()
    return state !is ServerState.Running
}

/** The header of a section, with its pose and its help. */
@Composable
internal fun TabHeader(tab: Tab, detail: String?, title: String = tab.label, buttons: (@Composable () -> Unit)? = null) {
    val context = LocalContext.current
    Header(
        title, detail, tab.pose, asleep = serverSleeps(),
        help = { openInBrowser(context, docsUrl(tab.help)) }, buttons = buttons,
    )
}
