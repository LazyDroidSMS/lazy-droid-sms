package io.github.jpbaking.smsgateway.tls

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/**
 * Serves HTTPS by terminating TLS and passing the plain bytes to the HTTP server on loopback.
 *
 * Ktor's CIO engine has no TLS support, and the Netty engine would add several megabytes and
 * a second server to keep working on Android. Android's own TLS stack (Conscrypt) does the
 * crypto here; this class only copies bytes, so HTTP keep-alive, chunked bodies and so on
 * work exactly as they do over plain HTTP.
 */
class TlsFrontend(
    private val sslContext: SSLContext,
    private val port: Int,
    private val backendPort: Int,
    private val backendHost: String = "127.0.0.1",
    private val maxConnections: Int = 64,
    /**
     * Asked for every new connection, with the address it came from and the phone's own address
     * it arrived at, before the TLS handshake. False closes the connection at once.
     */
    private val accept: (remote: InetAddress?, local: InetAddress?) -> Boolean = { _, _ -> true },
    /** Gets unexpected errors. Kept out of android.util.Log so this class runs in unit tests. */
    private val onError: (String, Throwable) -> Unit = { _, _ -> },
    /** How many of [maxConnections] one address can have, so that a single peer can't take them all. */
    private val maxConnectionsPerIp: Int = 16,
) {
    private var serverSocket: ServerSocket? = null
    private var executor: ExecutorService? = null
    private val connections: MutableSet<Socket> = Collections.synchronizedSet(mutableSetOf())
    private val active = AtomicInteger()
    private val perIp = ConcurrentHashMap<String, AtomicInteger>()

    /** Sockets that a thread is writing to or closing now, which can wait forever for a peer that doesn't read. */
    private val sending: MutableSet<Socket> = ConcurrentHashMap.newKeySet()

    /** The port actually bound, useful when [port] is 0. */
    val localPort: Int get() = serverSocket?.localPort ?: -1

    @Synchronized
    fun start() {
        if (serverSocket != null) return
        val socket = sslContext.serverSocketFactory.createServerSocket() as SSLServerSocket
        socket.reuseAddress = true
        socket.enabledProtocols = socket.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
        socket.bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), port), BACKLOG)
        // Two threads per connection, one that accepts, and one spare. Never queues: a task without a thread is refused.
        val pool = ThreadPoolExecutor(0, maxConnections * 2 + 2, 60L, TimeUnit.SECONDS, SynchronousQueue(), daemonThreads())
        serverSocket = socket
        executor = pool
        pool.execute { acceptLoop(socket, pool) }
    }

    @Synchronized
    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        synchronized(connections) { connections.toList() }.forEach { socket ->
            // Desktop Java's close() waits for a write that is going on, unless the socket doesn't linger.
            // Only then, because this also drops what the peer hasn't received yet.
            if (socket in sending) runCatching { socket.setSoLinger(true, 0) }
            runCatching { socket.close() }
        }
        connections.clear()
        executor?.shutdownNow()
        executor = null
    }

    private fun acceptLoop(server: ServerSocket, pool: ExecutorService) {
        while (!server.isClosed) {
            val client = try {
                server.accept()
            } catch (e: IOException) {
                if (server.isClosed) return
                onError("accept failed", e)
                try {
                    Thread.sleep(100)
                } catch (_: InterruptedException) {
                    return
                }
                continue
            }
            if (!accept(client.inetAddress, client.localAddress)) {
                runCatching { client.close() }
                continue
            }
            val slot = acquireSlot(client.inetAddress?.hostAddress ?: "")
            if (slot == null) {
                runCatching { client.close() }
                continue
            }
            try {
                pool.execute { handle(client as SSLSocket, server, pool, slot) }
            } catch (e: Exception) {
                runCatching { client.close() }
                slot.release()
            }
        }
    }

    /** Null if there are too many connections, in total or from [ip]. */
    private fun acquireSlot(ip: String): Slot? {
        if (active.incrementAndGet() > maxConnections) {
            active.decrementAndGet()
            return null
        }
        val limit = maxConnectionsPerIp.coerceIn(1, maxConnections)
        var acquired = false
        perIp.compute(ip) { _, count ->
            (count ?: AtomicInteger()).also {
                acquired = it.get() < limit
                if (acquired) it.incrementAndGet()
            }
        }
        if (acquired) return Slot(ip)
        active.decrementAndGet()
        return null
    }

    /** The place of one connection in the counts. Taken until both directions are done, or [release]. */
    private inner class Slot(private val ip: String) {
        private val directions = AtomicInteger(2)
        private val released = AtomicBoolean()

        fun directionDone() {
            if (directions.decrementAndGet() == 0) release()
        }

        fun release() {
            if (!released.compareAndSet(false, true)) return
            perIp.compute(ip) { _, count -> if (count == null || count.decrementAndGet() <= 0) null else count }
            active.decrementAndGet()
        }
    }

    private fun handle(client: SSLSocket, server: ServerSocket, pool: ExecutorService, slot: Slot) {
        var backend: Socket? = null
        var answering = false
        try {
            track(client, server)
            client.soTimeout = HANDSHAKE_TIMEOUT_MS
            client.startHandshake()
            client.soTimeout = IDLE_TIMEOUT_MS
            val upstream = Socket()
            backend = upstream
            track(upstream, server)
            upstream.tcpNoDelay = true
            upstream.connect(InetSocketAddress(backendHost, backendPort), CONNECT_TIMEOUT_MS)
            upstream.soTimeout = IDLE_TIMEOUT_MS
            client.tcpNoDelay = true
            // Response direction on another thread; when the backend is done, the connection is.
            pool.execute {
                try {
                    copy(upstream, client)
                } finally {
                    close(client, upstream)
                    slot.directionDone()
                }
            }
            answering = true
            copy(client, upstream)
            // The client stopped sending. Let the backend finish its response, which ends the connection.
            runCatching { upstream.shutdownOutput() }
        } catch (e: Exception) {
            // Handshake failures (e.g. a client that doesn't trust the certificate) land here. Normal.
            close(client, backend)
        } finally {
            // While the answer is still on its way, the connection keeps its slot.
            if (answering) slot.directionDone() else slot.release()
        }
    }

    /** So that [stop] closes it. It closes [server] first, so a socket that comes too late is noticed here. */
    private fun track(socket: Socket, server: ServerSocket) {
        connections += socket
        if (server.isClosed) throw IOException("stopped")
    }

    private fun copy(from: Socket, to: Socket) {
        val buffer = ByteArray(16 * 1024)
        try {
            val input = from.getInputStream()
            val output = to.getOutputStream()
            while (true) {
                val read = input.read(buffer)
                if (read < 0) return
                sending(to) {
                    output.write(buffer, 0, read)
                    output.flush()
                }
            }
        } catch (_: IOException) {
            // Peer closed or timed out.
        }
    }

    private fun close(vararg sockets: Socket?) {
        for (socket in sockets) {
            if (socket == null) continue
            sending(socket) { runCatching { socket.close() } }
            connections -= socket
        }
    }

    private inline fun sending(socket: Socket, block: () -> Unit) {
        sending += socket
        try {
            block()
        } finally {
            sending -= socket
        }
    }

    private fun daemonThreads(): ThreadFactory {
        val count = AtomicInteger()
        return ThreadFactory { r -> Thread(r, "tls-${count.incrementAndGet()}").apply { isDaemon = true } }
    }

    private companion object {
        const val BACKLOG = 50
        const val HANDSHAKE_TIMEOUT_MS = 15_000
        const val CONNECT_TIMEOUT_MS = 5_000
        const val IDLE_TIMEOUT_MS = 5 * 60_000
    }
}
