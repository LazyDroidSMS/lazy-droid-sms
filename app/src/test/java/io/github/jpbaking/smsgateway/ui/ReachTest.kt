package io.github.jpbaking.smsgateway.ui

import io.github.jpbaking.smsgateway.net.ListenMode
import org.junit.Assert.assertEquals
import org.junit.Test

class ReachTest {
    private fun text(running: Boolean, mode: ListenMode, tunnel: Boolean) = Reach.of(running, mode, tunnel).text

    @Test
    fun saysFromWhereAppsCanConnect() {
        assertEquals("Reachable on the local network", text(true, ListenMode.LAN, false))
        assertEquals("Reachable from the internet and the local network", text(true, ListenMode.LAN, true))
        assertEquals("Reachable from the internet", text(true, ListenMode.TUNNEL_ONLY, true))
        assertEquals("Only apps on this phone can reach the API", text(true, ListenMode.TUNNEL_ONLY, false))
        assertEquals("Open to anything that can reach this phone", text(true, ListenMode.ANYWHERE, false))
    }

    @Test
    fun aStoppedServerIsOutOfReachWhateverIsSet() {
        for (mode in ListenMode.entries) assertEquals(Reach(false, false, false), Reach.of(false, mode, tunnelConnected = true))
    }
}
