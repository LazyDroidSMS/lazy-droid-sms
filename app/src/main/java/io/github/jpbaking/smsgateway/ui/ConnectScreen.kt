package io.github.jpbaking.smsgateway.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.design.Page
import io.github.jpbaking.smsgateway.design.Panel
import io.github.jpbaking.smsgateway.design.Section
import io.github.jpbaking.smsgateway.design.StateMark
import io.github.jpbaking.smsgateway.design.Symbol
import io.github.jpbaking.smsgateway.design.SymbolIcon
import io.github.jpbaking.smsgateway.design.SymbolRow
import io.github.jpbaking.smsgateway.design.SymbolTile
import io.github.jpbaking.smsgateway.design.many
import io.github.jpbaking.smsgateway.design.palette
import io.github.jpbaking.smsgateway.design.symbolSize
import io.github.jpbaking.smsgateway.design.wholeWidth
import io.github.jpbaking.smsgateway.net.ListenMode
import io.github.jpbaking.smsgateway.service.GatewayService

/** Everything that decides who gets in, and which apps do. */
@Composable
internal fun ConnectScreen(app: GatewayApp, open: (SettingsPage) -> Unit) {
    val reach = reachOf(app)
    val settings = app.settings
    val tunnel by app.tunnel.state.collectAsStateWithLifecycle()
    val keys by remember { app.apiKeys.observe() }.collectAsStateWithLifecycle(initialValue = null)
    val hooks by remember { app.db.webhooks().observeAll() }.collectAsStateWithLifecycle(initialValue = null)
    val streaming by app.events.enabled.collectAsStateWithLifecycle()
    val clients by app.events.clients.collectAsStateWithLifecycle()
    val admin by GatewayService.admin.collectAsStateWithLifecycle()
    val adminKeys by remember { app.adminKeys.observe() }.collectAsStateWithLifecycle(initialValue = null)

    Page(header = { TabHeader(Tab.CONNECT, reach.text) }, columns = true) {
        Box(Modifier.wholeWidth()) {
            Panel {
                Row(Modifier.fillMaxWidth()) {
                    Place(Symbol.PHONE, "This phone", reach.phone, Modifier.weight(1f))
                    Place(Symbol.NETWORK, "Local network", reach.localNetwork, Modifier.weight(1f))
                    // "Anywhere" lets the internet in, but nobody knows if the network does.
                    Place(Symbol.WEBSITE, "Internet", if (reach.open && !reach.internet) null else reach.internet, Modifier.weight(1f))
                }
            }
        }

        Section("Ways in", Symbol.LINK) {
            val https = settings.httpsEnabled && settings.listenMode != ListenMode.TUNNEL_ONLY
            PageRow(
                SettingsPage.SERVER, open,
                "${settings.listenMode.label}, " + if (https) "HTTPS on port ${settings.httpsPort}" else "port ${settings.port}, HTTPS off",
            )
            HorizontalDivider()
            PageRow(
                SettingsPage.TUNNEL, open,
                when {
                    !app.tunnel.isBundled -> "Not in this build"
                    !settings.tunnelEnabled -> "Off"
                    else -> tunnelStatusText(tunnel)
                },
            )
        }

        Section("Apps that use it", Symbol.KEY) {
            val list = keys
            val review = list.orEmpty().count { it.needsReview }
            PageRow(
                SettingsPage.API_KEYS, open,
                when {
                    list == null -> null
                    list.isEmpty() -> "None yet, so every request is refused"
                    review > 0 -> "${many(list.size.toLong(), "key")}, $review to review"
                    else -> many(list.size.toLong(), "key")
                },
            )
            HorizontalDivider()
            PageRow(
                SettingsPage.WEBHOOKS, open,
                hooks?.let { all ->
                    val on = all.count { it.enabled }
                    when {
                        all.isEmpty() -> "None. New texts aren't forwarded"
                        on == all.size -> many(on.toLong(), "webhook")
                        else -> "${many(all.size.toLong(), "webhook")}, ${all.size - on} off"
                    }
                },
            )
            HorizontalDivider()
            PageRow(SettingsPage.EVENT_STREAM, open, if (streaming) "On, ${many(clients.toLong(), "app")} listening" else "Off")
        }

        Section("From elsewhere", Symbol.PERSON) { PageRow(SettingsPage.ADMIN, open, adminText(admin, adminKeys?.size)) }
    }
}

/** One place from which apps may connect. [reached] is null if nobody can tell. */
@Composable
private fun Place(symbol: Symbol, name: String, reached: Boolean?, modifier: Modifier) = Column(
    modifier.semantics(mergeDescendants = true) { },
    verticalArrangement = Arrangement.spacedBy(6.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    SymbolTile(symbol, if (reached == true) MaterialTheme.colorScheme.primary else palette.asleep)
    Text(name, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
    when (reached) {
        true -> StateMark("Yes", Symbol.GOOD)
        false -> StateMark("No", null)
        null -> StateMark("Maybe", Symbol.WARNING, palette.warn)
    }
}

/** A row that opens a [page]. */
@Composable
internal fun PageRow(page: SettingsPage, open: (SettingsPage) -> Unit, detail: String? = page.summary) =
    SymbolRow(page.symbol, page.title, detail, onClick = { open(page) }) {
        SymbolIcon(Symbol.MORE, Modifier.symbolSize(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
