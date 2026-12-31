package io.github.jpbaking.smsgateway

import io.github.jpbaking.smsgateway.tls.Der
import io.github.jpbaking.smsgateway.tls.TlsFrontend
import io.github.jpbaking.smsgateway.tls.TlsMaterial
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread

class TlsTest {

    @Test
    fun selfSignedCertificateHasNamesAndVerifies() {
        val material = TlsMaterial.selfSigned(listOf("localhost", "127.0.0.1", "192.168.1.20"))
        material.leaf.verify(material.leaf.publicKey)
        material.leaf.checkValidity()
        assertTrue(material.isSelfSigned)
        assertEquals(listOf("localhost", "127.0.0.1", "192.168.1.20"), material.names)
        assertEquals(listOf("1.3.6.1.5.5.7.3.1"), material.leaf.extendedKeyUsage)
        assertEquals(-1, material.leaf.basicConstraints)
        assertEquals(32 * 3 - 1, material.sha256Fingerprint.length)
    }

    /** Macs and iPhones refuse a longer one, even if the user trusts it. */
    @Test
    fun selfSignedIsShortEnoughForApple() {
        val leaf = TlsMaterial.selfSigned(listOf("localhost")).leaf
        assertEquals(825 * 86_400_000L, leaf.notAfter.time - leaf.notBefore.time)
    }

    @Test
    fun selfSignedRejectsBadNames() {
        assertThrows(IllegalArgumentException::class.java) { TlsMaterial.selfSigned(listOf("not a host")) }
        assertThrows(IllegalArgumentException::class.java) { TlsMaterial.selfSigned(emptyList()) }
    }

    @Test
    fun pemRoundTrip() {
        val material = TlsMaterial.selfSigned(listOf("localhost"))
        val parsed = TlsMaterial.fromPem(material.privateKeyPem() + "\n" + material.certificatePem())
        assertEquals(material.sha256Fingerprint, parsed.sha256Fingerprint)
        assertEquals(material.privateKey, parsed.privateKey)
    }

    @Test
    fun readsSec1EcKey() {
        val material = TlsMaterial.selfSigned(listOf("localhost"))
        // The OCTET STRING inside PKCS#8 is the SEC1 ECPrivateKey ("BEGIN EC PRIVATE KEY").
        val sec1 = Der.parse(material.privateKey.encoded).children()[2].content
        val parsed = TlsMaterial.fromPem(material.certificatePem() + pem("EC PRIVATE KEY", sec1))
        assertEquals(material.privateKey, parsed.privateKey)
    }

    @Test
    fun readsPkcs1RsaKeyAndRejectsMismatch() {
        val ec = TlsMaterial.selfSigned(listOf("localhost"))
        val rsa = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val pkcs1 = Der.parse(rsa.private.encoded).children()[2].content
        val error = assertThrows(IllegalArgumentException::class.java) {
            TlsMaterial.fromPem(ec.certificatePem() + pem("RSA PRIVATE KEY", pkcs1))
        }
        assertTrue(error.message!!.contains("doesn't match"))
    }

    @Test
    fun rejectsMismatchedEcKeyAndEncryptedKeys() {
        val a = TlsMaterial.selfSigned(listOf("localhost"))
        val b = TlsMaterial.selfSigned(listOf("localhost"))
        assertThrows(IllegalArgumentException::class.java) { TlsMaterial.fromPem(a.certificatePem() + b.privateKeyPem()) }
        val encrypted = a.certificatePem() + "-----BEGIN ENCRYPTED PRIVATE KEY-----\nAAAA\n-----END ENCRYPTED PRIVATE KEY-----\n"
        val error = assertThrows(IllegalArgumentException::class.java) { TlsMaterial.fromPem(encrypted) }
        assertTrue(error.message!!.contains("password"))
        assertThrows(IllegalArgumentException::class.java) { TlsMaterial.fromPem(a.certificatePem()) }
        assertThrows(IllegalArgumentException::class.java) { TlsMaterial.fromPem("hello") }
    }

    @Test
    fun pkcs12RoundTrip() {
        val material = TlsMaterial.selfSigned(listOf("localhost"))
        val bytes = ByteArrayOutputStream().also { out ->
            KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setKeyEntry("server", material.privateKey, "secret".toCharArray(), material.chain.toTypedArray())
            }.store(out, "secret".toCharArray())
        }.toByteArray()
        assertEquals(material.sha256Fingerprint, TlsMaterial.fromPkcs12(bytes, "secret").sha256Fingerprint)
        assertThrows(IllegalArgumentException::class.java) { TlsMaterial.fromPkcs12(bytes, "wrong") }
    }

    @Test
    fun frontendServesHttpsToBackend() {
        val material = TlsMaterial.selfSigned(listOf("127.0.0.1"))
        val backend = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!backend.isClosed) {
                val socket = runCatching { backend.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    socket.use {
                        val reader = it.getInputStream().bufferedReader()
                        val requestLine = reader.readLine()
                        while (reader.readLine()?.isNotEmpty() == true) Unit
                        val body = "you asked for $requestLine"
                        it.getOutputStream().write(
                            "HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray(),
                        )
                    }
                }
            }
        }
        val frontend = TlsFrontend(material.sslContext(), port = 0, backendPort = backend.localPort)
        frontend.start()
        try {
            val trust = KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setCertificateEntry("gateway", material.leaf)
            }
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trust) }
            val trusting = SSLContext.getInstance("TLS").apply { init(null, tmf.trustManagers, null) }
            val connection = URI("https://127.0.0.1:${frontend.localPort}/health").toURL()
                .openConnection(java.net.Proxy.NO_PROXY) as HttpsURLConnection
            connection.sslSocketFactory = trusting.socketFactory
            assertEquals(200, connection.responseCode)
            assertEquals("you asked for GET /health HTTP/1.1", connection.inputStream.bufferedReader().readText())
        } finally {
            frontend.stop()
            backend.close()
        }
        assertNotEquals(0, material.leaf.serialNumber.signum())
    }

    @Test
    fun frontendClosesRefusedCallersBeforeTheHandshake() {
        val material = TlsMaterial.selfSigned(listOf("127.0.0.1"))
        val asked = CopyOnWriteArrayList<InetAddress?>()
        val frontend = TlsFrontend(
            material.sslContext(),
            port = 0,
            // Nothing listens here, and nothing should be asked to.
            backendPort = 1,
            accept = { remote, local ->
                asked += remote
                asked += local
                false
            },
        )
        frontend.start()
        try {
            Socket("127.0.0.1", frontend.localPort).use { socket ->
                socket.soTimeout = 5_000
                // Closed without a byte: no certificate, no TLS alert.
                val first = runCatching { socket.getInputStream().read() }.getOrDefault(-1)
                assertEquals(-1, first)
            }
            assertEquals(2, asked.size)
            assertTrue(asked.all { it?.isLoopbackAddress == true })
        } finally {
            frontend.stop()
        }
    }

    @Test
    fun halfClosedClientsKeepTheirSlotUntilTheAnswerIsDone() = withFrontend(maxConnections = 2, maxConnectionsPerIp = 2) { gateway ->
        val stuck = List(2) { gateway.askAndNeverRead() }
        assertTrue("still counted", gateway.refusesNewConnection())
        stuck.forEach { it.abort() }
        gateway.awaitAnswer()

        // One that doesn't read must not hold up stop() either.
        gateway.askAndNeverRead().use {
            val stopping = thread(isDaemon = true) { gateway.frontend.stop() }
            stopping.join(2_000)
            assertFalse("stop() hangs", stopping.isAlive)
        }
    }

    @Test
    fun oneAddressCannotTakeAllConnections() = withFrontend(maxConnections = 4, maxConnectionsPerIp = 2) { gateway ->
        val open = List(2) { gateway.connect().apply { startHandshake() } }
        assertTrue("over the limit", gateway.refusesNewConnection())
        open.first().abort()
        gateway.awaitAnswer()
        // The other one was there all along.
        assertEquals("HTTP/1.1 200 OK", gateway.ask(open.last()))
        open.last().abort()
    }

    /** A frontend, and a backend that answers "/big" with more than any socket buffer holds. */
    private class TestGateway(maxConnections: Int, maxConnectionsPerIp: Int) : AutoCloseable {
        private val material = TlsMaterial.selfSigned(listOf("127.0.0.1"))
        private val backend = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        private val requestEnded = Semaphore(0)
        private val chunksSent = AtomicInteger()
        private val trusting = SSLContext.getInstance("TLS").apply {
            val trust = KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setCertificateEntry("gateway", material.leaf)
            }
            init(null, TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trust) }.trustManagers, null)
        }
        val frontend = TlsFrontend(
            material.sslContext(),
            port = 0,
            backendPort = backend.localPort,
            maxConnections = maxConnections,
            maxConnectionsPerIp = maxConnectionsPerIp,
        )

        init {
            thread(isDaemon = true) {
                while (true) {
                    val socket = runCatching { backend.accept() }.getOrNull() ?: break
                    thread(isDaemon = true) { runCatching { socket.use(::answer) } }
                }
            }
            frontend.start()
        }

        private fun answer(socket: Socket) {
            val reader = socket.getInputStream().bufferedReader()
            val big = reader.readLine().startsWith("GET /big ")
            while (reader.readLine()?.isNotEmpty() == true) Unit
            val output = socket.getOutputStream()
            output.write("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n".toByteArray())
            if (!big) return
            // The client's half-close came through, so only the answer is left of this connection.
            if (reader.read() == -1) requestEnded.release()
            val chunk = ByteArray(64 * 1024)
            repeat(4096) {
                output.write(chunk)
                chunksSent.incrementAndGet()
            }
        }

        fun connect(): SSLSocket = (trusting.socketFactory.createSocket() as SSLSocket).apply {
            receiveBufferSize = 16 * 1024
            soTimeout = 5_000
            connect(InetSocketAddress("127.0.0.1", frontend.localPort), 5_000)
        }

        fun ask(socket: SSLSocket, path: String = "/"): String? {
            socket.outputStream.write("GET $path HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
            return socket.inputStream.bufferedReader().readLine()
        }

        fun askAndNeverRead(): SSLSocket = connect().apply {
            outputStream.write("GET /big HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
            shutdownOutput()
            assertTrue("half-close reaches the backend", requestEnded.tryAcquire(5, TimeUnit.SECONDS))
            // Until all buffers are full, and the frontend waits in a write.
            do {
                val before = chunksSent.get()
                Thread.sleep(200)
            } while (chunksSent.get() != before)
        }

        /** Closed without a byte. A connection that is let in hears nothing until it starts the handshake. */
        fun refusesNewConnection(): Boolean = Socket("127.0.0.1", frontend.localPort).use { socket ->
            socket.soTimeout = 3_000
            try {
                socket.getInputStream().read() == -1
            } catch (_: SocketTimeoutException) {
                false
            } catch (_: IOException) {
                true
            }
        }

        /** A slot is free a moment after its connection closes, so this tries for a while. */
        fun awaitAnswer() {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            var last: Result<String?>
            do {
                last = runCatching { connect().use { ask(it) } }
                if (last.getOrNull() == "HTTP/1.1 200 OK") return
                Thread.sleep(20)
            } while (System.nanoTime() < deadline)
            throw AssertionError("no slot came free: $last")
        }

        override fun close() {
            frontend.stop()
            backend.close()
        }
    }

    private fun withFrontend(maxConnections: Int, maxConnectionsPerIp: Int, block: (TestGateway) -> Unit) =
        TestGateway(maxConnections, maxConnectionsPerIp).use(block)

    /** Closes at once, whatever is still unread. */
    private fun Socket.abort() {
        setSoLinger(true, 0)
        close()
    }

    private fun pem(type: String, der: ByteArray): String =
        "-----BEGIN $type-----\n" + Base64.getMimeEncoder().encodeToString(der) + "\n-----END $type-----\n"
}
