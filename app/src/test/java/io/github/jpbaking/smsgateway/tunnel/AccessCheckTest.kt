package io.github.jpbaking.smsgateway.tunnel

import io.github.jpbaking.smsgateway.tunnel.AccessCheck.Companion.judge
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class AccessCheckTest {
    private val page = File("src/main/assets/admin/index.html").readText().take(1_000)

    @Test fun `Cloudflare Access is in front`() {
        assertEquals(AccessCheck.PROTECTED, judge(302, "https://team.cloudflareaccess.com/cdn-cgi/access/login/x", "", cloudflare = true))
        // A login on a domain of one's own, and an application for service tokens only.
        assertEquals(AccessCheck.PROTECTED, judge(302, "https://login.example.com/cdn-cgi/access/login/x", "", cloudflare = true))
        assertEquals(AccessCheck.PROTECTED, judge(403, null, "", cloudflare = true))
    }

    @Test fun `it never says so by mistake`() {
        assertEquals(AccessCheck.OPEN, judge(200, null, page, cloudflare = true))
        assertEquals(AccessCheck.UNCLEAR, judge(403, null, "", cloudflare = true, stopped = true))
        assertEquals(AccessCheck.ELSEWHERE, judge(403, null, "", cloudflare = false))
        assertEquals(AccessCheck.ELSEWHERE, judge(301, "https://example.com/", "", cloudflare = true))
        assertEquals(AccessCheck.ELSEWHERE, judge(200, null, "<title>Something else</title>", cloudflare = true))
        assertEquals(AccessCheck.ELSEWHERE, judge(404, null, "", cloudflare = true))
        assertEquals(AccessCheck.TUNNEL_DOWN, judge(530, null, "", cloudflare = true))
    }
}
