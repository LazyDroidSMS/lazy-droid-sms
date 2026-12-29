package io.github.jpbaking.smsgateway.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.net.ListenMode
import io.github.jpbaking.smsgateway.service.GatewayService
import io.github.jpbaking.smsgateway.service.ServerState
import io.github.jpbaking.smsgateway.tunnel.TunnelState

/** From where apps can connect right now. Being let in still takes an API key. */
internal data class Reach(val phone: Boolean, val localNetwork: Boolean, val internet: Boolean, val open: Boolean = false) {
    /** For the header of Status and Connect. */
    val text: String get() = when {
        !phone -> "Nobody can reach the API"
        open -> "Open to anything that can reach this phone"
        internet && localNetwork -> "Reachable from the internet and the local network"
        internet -> "Reachable from the internet"
        localNetwork -> "Reachable on the local network"
        else -> "Only apps on this phone can reach the API"
    }

    companion object {
        fun of(running: Boolean, mode: ListenMode, tunnelConnected: Boolean) = Reach(
            phone = running,
            localNetwork = running && mode != ListenMode.TUNNEL_ONLY,
            internet = running && tunnelConnected,
            open = running && mode == ListenMode.ANYWHERE,
        )
    }
}

@Composable
internal fun reachOf(app: GatewayApp): Reach {
    val server by GatewayService.state.collectAsStateWithLifecycle()
    val tunnel by app.tunnel.state.collectAsStateWithLifecycle()
    return Reach.of(server is ServerState.Running, app.settings.listenMode, tunnel is TunnelState.Connected)
}
