package com.arman.firefoxvpn.data

import com.arman.firefoxvpn.model.CoreSettings
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class LocalProxyServer(
    private val listenAddress: String,
    private val usernameProvider: () -> String,
    private val passwordProvider: () -> String,
    private val settingsProvider: () -> CoreSettings,
    private val activeTokenProvider: () -> Triple<String, String, String>,
    private val probeHostProvider: (String) -> String = { "" },
    private val protectSocket: (Socket) -> Boolean,
    private val onTraffic: (bytesIn: Long, bytesOut: Long, direct: Boolean) -> Unit,
    private val onConnectionEvent: (
        destination: String,
        inbound: String,
        route: String,
        bytesIn: Long,
        bytesOut: Long,
        durationSec: Int,
    ) -> Unit,
    private val onAuthError: (Int) -> Unit,
    private val onLog: (level: String, message: String) -> Unit,
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private val pool: ExecutorService = Executors.newCachedThreadPool()

    @Volatile
    var boundListenAddress: String = listenAddress
        private set

    fun start(): Result<Unit> {
        if (running.get()) return Result.success(Unit)
        return runCatching {
            val parts = parseHostPort(listenAddress)
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(InetAddress.getByName(parts.first), parts.second), 128)
            serverSocket = ss
            boundListenAddress = "${parts.first}:${ss.localPort}"
            running.set(true)

            Thread({
                onLog("INFO", "Local mixed proxy listening on $boundListenAddress")
                while (running.get()) {
                    val client = runCatching { ss.accept() }.getOrNull() ?: break
                    pool.execute { handleClient(client) }
                }
            }, "fxvpn-local-proxy").apply {
                isDaemon = true
                start()
            }
            Unit
        }
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { pool.shutdownNow() }
    }

    private fun handleClient(client: Socket) {
        val startedAt = System.currentTimeMillis()
        var destination = "unknown"
        var inbound = "SOCKS5"
        var route = "proxy"
        val inBytes = AtomicLong(0L)
        val outBytes = AtomicLong(0L)

        try {
            client.tcpNoDelay = true
            client.soTimeout = 30_000
            val input = BufferedInputStream(client.getInputStream())
            val output = client.getOutputStream()

            input.mark(2)
            val first = input.read()
            if (first < 0) return
            input.reset()

            if (first == 0x05) {
                inbound = "SOCKS5"
                val target = negotiateSocks5(input, output) ?: return
                destination = "${target.first}:${target.second}"
                route = routeLabel(target.first, target.second)

                val (cc, jwt, endpoint) = activeTokenProvider()
                val settings = settingsProvider()
                val tunnel = MozillaTunnelClient.openConnection(
                    targetHost = target.first,
                    targetPort = target.second,
                    countryCode = cc,
                    proxyPassJwt = jwt,
                    accountEndpoint = endpoint,
                    probeHost = probeHostProvider(cc),
                    settings = settings,
                    protectSocket = protectSocket,
                    onAuthError = onAuthError,
                    onLog = onLog,
                )
                route = if (tunnel.direct) "direct" else "proxy"
                output.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
                output.flush()
                relayBidirectional(client, input, output, tunnel, inBytes, outBytes)
            } else {
                inbound = "HTTP"
                handleHttpProxy(client, input, output, startedAt)
                return
            }
        } catch (t: Throwable) {
            route = "failed"
            if (destination != "unknown") {
                onLog("ERROR", "SOCKS5 $destination failed: ${t.message ?: t.javaClass.simpleName}")
            }
        } finally {
            runCatching { client.close() }
            if (destination != "unknown") {
                val dur = ((System.currentTimeMillis() - startedAt) / 1000L).toInt().coerceAtLeast(0)
                onConnectionEvent(destination, inbound, route, inBytes.get(), outBytes.get(), dur)
            }
        }
    }

    private fun negotiateSocks5(input: BufferedInputStream, output: OutputStream): Pair<String, Int>? {
        val din = DataInputStream(input)
        val ver = din.readUnsignedByte()
        if (ver != 0x05) return null
        val nMethods = din.readUnsignedByte()
        val methods = ByteArray(nMethods)
        din.readFully(methods)

        val user = usernameProvider()
        val pass = passwordProvider()
        val needAuth = user.isNotEmpty() || pass.isNotEmpty()

        if (needAuth) {
            if (!methods.contains(0x02)) {
                output.write(byteArrayOf(0x05, 0xFF.toByte()))
                output.flush()
                return null
            }
            output.write(byteArrayOf(0x05, 0x02))
            output.flush()

            val authVer = din.readUnsignedByte()
            val uLen = din.readUnsignedByte()
            val uBytes = ByteArray(uLen)
            din.readFully(uBytes)
            val pLen = din.readUnsignedByte()
            val pBytes = ByteArray(pLen)
            din.readFully(pBytes)
            val ok = authVer == 0x01 &&
                String(uBytes, Charsets.UTF_8) == user &&
                String(pBytes, Charsets.UTF_8) == pass
            output.write(byteArrayOf(0x01, if (ok) 0x00 else 0x01))
            output.flush()
            if (!ok) return null
        } else {
            if (!methods.contains(0x00)) {
                output.write(byteArrayOf(0x05, 0xFF.toByte()))
                output.flush()
                return null
            }
            output.write(byteArrayOf(0x05, 0x00))
            output.flush()
        }

        val reqVer = din.readUnsignedByte()
        val cmd = din.readUnsignedByte()
        din.readUnsignedByte()
        val atyp = din.readUnsignedByte()
        if (reqVer != 0x05 || cmd != 0x01) {
            output.write(byteArrayOf(0x05, 0x07, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            output.flush()
            return null
        }

        val host = when (atyp) {
            0x01 -> {
                val b = ByteArray(4)
                din.readFully(b)
                InetAddress.getByAddress(b).hostAddress ?: return null
            }
            0x04 -> {
                val b = ByteArray(16)
                din.readFully(b)
                InetAddress.getByAddress(b).hostAddress ?: return null
            }
            0x03 -> {
                val len = din.readUnsignedByte()
                val b = ByteArray(len)
                din.readFully(b)
                String(b, Charsets.UTF_8)
            }
            else -> return null
        }
        val port = din.readUnsignedShort()
        return host to port
    }

    private fun handleHttpProxy(
        client: Socket,
        input: InputStream,
        output: OutputStream,
        startedAt: Long,
    ) {
        val headers = mutableListOf<String>()
        while (true) {
            val line = readLine(input) ?: return
            if (line.isEmpty()) break
            headers.add(line)
        }
        if (headers.isEmpty()) return
        val firstParts = headers[0].split(' ')
        if (firstParts.size < 2) return
        val method = firstParts[0].uppercase()
        val rawTarget = firstParts[1]

        val reqUser = usernameProvider()
        val reqPass = passwordProvider()
        if (reqUser.isNotEmpty() || reqPass.isNotEmpty()) {
            val authLine = headers.firstOrNull { it.startsWith("Proxy-Authorization:", ignoreCase = true) }
            val b64 = authLine?.substringAfter("Basic ", "")?.trim().orEmpty()
            val decoded = runCatching { String(Base64.getDecoder().decode(b64), Charsets.UTF_8) }.getOrDefault("")
            if (decoded != "$reqUser:$reqPass") {
                output.write(
                    "HTTP/1.1 407 Proxy Authentication Required\r\nProxy-Authenticate: Basic realm=\"FX VPN\"\r\nContent-Length: 0\r\n\r\n"
                        .toByteArray(Charsets.US_ASCII),
                )
                output.flush()
                return
            }
        }

        val (host, port) = if (method == "CONNECT") {
            parseHostPort(rawTarget, defaultPort = 443)
        } else {
            val withoutScheme = rawTarget.substringAfter("://", rawTarget).substringBefore('/')
            parseHostPort(withoutScheme, defaultPort = 80)
        }

        val (cc, jwt, endpoint) = activeTokenProvider()
        val settings = settingsProvider()
        val inBytes = AtomicLong(0L)
        val outBytes = AtomicLong(0L)
        var route = "proxy"

        try {
            val tunnel = MozillaTunnelClient.openConnection(
                targetHost = host,
                targetPort = port,
                countryCode = cc,
                proxyPassJwt = jwt,
                accountEndpoint = endpoint,
                probeHost = probeHostProvider(cc),
                settings = settings,
                protectSocket = protectSocket,
                onAuthError = onAuthError,
                onLog = onLog,
            )
            route = if (tunnel.direct) "direct" else "proxy"
            if (method == "CONNECT") {
                output.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.US_ASCII))
                output.flush()
            } else {
                val rebuilt = buildString {
                    val path = "/" + rawTarget.substringAfter("://", rawTarget).substringAfter('/', "")
                    append(method).append(' ').append(path).append(' ').append(firstParts.getOrElse(2) { "HTTP/1.1" }).append("\r\n")
                    for (i in 1 until headers.size) {
                        if (!headers[i].startsWith("Proxy-", ignoreCase = true)) {
                            append(headers[i]).append("\r\n")
                        }
                    }
                    append("\r\n")
                }
                tunnel.output.write(rebuilt.toByteArray(Charsets.US_ASCII))
                tunnel.output.flush()
            }
            relayBidirectional(client, input, output, tunnel, inBytes, outBytes)
        } catch (t: Throwable) {
            route = "failed"
            onLog("ERROR", "HTTP $host:$port failed: ${t.message ?: t.javaClass.simpleName}")
            runCatching {
                output.write("HTTP/1.1 502 Bad Gateway\r\n\r\n".toByteArray(Charsets.US_ASCII))
                output.flush()
            }
        } finally {
            val dur = ((System.currentTimeMillis() - startedAt) / 1000L).toInt().coerceAtLeast(0)
            onConnectionEvent("$host:$port", "HTTP", route, inBytes.get(), outBytes.get(), dur)
        }
    }

    private fun relayBidirectional(
        client: Socket,
        clientIn: InputStream,
        clientOut: OutputStream,
        tunnel: TunnelConnection,
        inCounter: AtomicLong,
        outCounter: AtomicLong,
    ) {
        client.soTimeout = 0
        val up = Thread({
            val buf = ByteArray(65536)
            try {
                while (true) {
                    val n = clientIn.read(buf)
                    if (n <= 0) break
                    tunnel.output.write(buf, 0, n)
                    tunnel.output.flush()
                    outCounter.addAndGet(n.toLong())
                    onTraffic(0L, n.toLong(), tunnel.direct)
                }
            } catch (_: Throwable) {
            } finally {
                // On HTTP/1.1 SSLSocket, closing outputStream closes the whole socket immediately.
                if (tunnel.isMultiplexed) {
                    runCatching { tunnel.output.close() }
                } else if (tunnel.direct) {
                    runCatching { tunnel.socket.shutdownOutput() }
                }
            }
        }, "fxvpn-proxy-up").apply {
            isDaemon = true
            start()
        }

        val buf = ByteArray(65536)
        try {
            while (true) {
                val n = tunnel.input.read(buf)
                if (n <= 0) break
                clientOut.write(buf, 0, n)
                clientOut.flush()
                inCounter.addAndGet(n.toLong())
                onTraffic(n.toLong(), 0L, tunnel.direct)
            }
        } catch (_: Throwable) {
        } finally {
            tunnel.closeQuietly()
            runCatching { client.close() }
            runCatching { up.join(500) }
        }
    }

    private fun routeLabel(host: String, port: Int): String =
        when (MozillaTunnelClient.decideRoute(host, port, settingsProvider())) {
            RouteDecision.DIRECT -> "direct"
            RouteDecision.BLOCK -> "blocked"
            RouteDecision.PROXY -> "proxy"
        }

    private fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (buf.size() == 0) null else buf.toString("US-ASCII")
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
        }
        return buf.toString("US-ASCII")
    }

    private fun parseHostPort(addr: String, defaultPort: Int = 10810): Pair<String, Int> {
        val clean = addr.trim()
        if (clean.startsWith("[")) {
            val end = clean.indexOf(']')
            if (end > 0) {
                val host = clean.substring(1, end)
                val port = clean.substring(end + 1).removePrefix(":").toIntOrNull() ?: defaultPort
                return host to port
            }
        }
        val colon = clean.lastIndexOf(':')
        return if (colon > 0) {
            clean.substring(0, colon) to (clean.substring(colon + 1).toIntOrNull() ?: defaultPort)
        } else {
            clean.ifEmpty { "127.0.0.1" } to defaultPort
        }
    }
}
