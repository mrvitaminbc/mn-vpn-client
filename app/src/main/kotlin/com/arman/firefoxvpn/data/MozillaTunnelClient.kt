package com.arman.firefoxvpn.data

import android.os.Build
import com.arman.firefoxvpn.model.CoreSettings
import com.arman.firefoxvpn.model.ExitInfo
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

enum class RouteDecision {
    PROXY,
    DIRECT,
    BLOCK,
}

data class TunnelConnection(
    val socket: Socket,
    val input: InputStream,
    val output: OutputStream,
    val direct: Boolean,
    private val closeHook: (() -> Unit)? = null,
) : Closeable {
    override fun close() {
        runCatching { closeHook?.invoke() }
    }

    fun closeQuietly() {
        runCatching { close() }
    }
}

object MozillaTunnelClient {
    private val ALLOWED_FPN_PORTS = setOf(80, 443, 8080, 8443)

    private val AD_KEYWORDS = listOf(
        "doubleclick",
        "googlesyndication",
        "googleadservices",
        "adservice",
        "ads.",
        "adnxs",
        "taboola",
        "outbrain",
        "criteo",
    )

    private val REGION_TLDS = mapOf(
        "ir" to ".ir",
        "cn" to ".cn",
        "ru" to ".ru",
        "af" to ".af",
        "tr" to ".tr",
        "id" to ".id",
        "br" to ".br",
    )

    private data class SessionKey(
        val proxyHost: String,
        val jwtHash: Int,
        val upstream: String,
        val tlsFragment: String,
    )

    private val h2Pool = ConcurrentHashMap<SessionKey, H2MultiplexSession>()
    private val sessionCreateLock = Any()

    fun closeAllPooledSessions() {
        val values = h2Pool.values.toList()
        h2Pool.clear()
        values.forEach { it.shutdown() }
    }

    fun decideRoute(
        host: String,
        port: Int,
        settings: CoreSettings,
    ): RouteDecision {
        val clean = host.trim().lowercase(Locale.US)
        if (isPrivateOrLocalIp(clean)) return RouteDecision.DIRECT

        if (matchesAnyRule(clean, settings.routingProxyRules)) {
            return RouteDecision.PROXY
        }
        if (matchesAnyRule(clean, settings.routingBlockRules)) {
            return RouteDecision.BLOCK
        }
        if (settings.routingBlockAds && AD_KEYWORDS.any { clean.contains(it) }) {
            return RouteDecision.BLOCK
        }
        if (matchesAnyRule(clean, settings.routingDirectRules)) {
            return RouteDecision.DIRECT
        }

        val region = settings.routingRegion.trim().lowercase(Locale.US)
        val tld = REGION_TLDS[region]
        if (tld != null && (clean.endsWith(tld) || clean == tld.removePrefix("."))) {
            return RouteDecision.DIRECT
        }

        if (port !in ALLOWED_FPN_PORTS) {
            return RouteDecision.DIRECT
        }

        return RouteDecision.PROXY
    }

    fun resolveProxyHost(countryCode: String, accountEndpoint: String = ""): String {
        val cleanEndpoint = accountEndpoint
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore('/')
            .substringBefore(':')
            .trim()
        val cc = countryCode.trim().lowercase(Locale.US)
        return when {
            cc.length == 2 -> "$cc.protected.firefox.com"
            cleanEndpoint.isNotEmpty() -> cleanEndpoint
            else -> "us.protected.firefox.com"
        }
    }

    fun openConnection(
        targetHost: String,
        targetPort: Int,
        countryCode: String,
        proxyPassJwt: String,
        accountEndpoint: String,
        settings: CoreSettings,
        protectSocket: (Socket) -> Boolean,
        onAuthError: ((Int) -> Unit)? = null,
    ): TunnelConnection {
        val decision = decideRoute(targetHost, targetPort, settings)
        if (decision == RouteDecision.BLOCK) {
            throw IOException("Blocked by rule: $targetHost")
        }

        if (decision == RouteDecision.DIRECT || proxyPassJwt.isEmpty()) {
            val raw = openProtectedTcp(
                host = targetHost,
                port = targetPort,
                settings = settings,
                protectSocket = protectSocket,
                timeoutMs = 10_000,
            )
            return TunnelConnection(
                socket = raw,
                input = raw.getInputStream(),
                output = raw.getOutputStream(),
                direct = true,
                closeHook = { runCatching { raw.close() } },
            )
        }

        val proxyHost = resolveProxyHost(countryCode, accountEndpoint)
        if (settings.networkTransport != "h1") {
            val h2Conn = runCatching {
                openHttp2MultiplexStream(
                    proxyHost = proxyHost,
                    targetHost = targetHost,
                    targetPort = targetPort,
                    proxyPassJwt = proxyPassJwt,
                    settings = settings,
                    protectSocket = protectSocket,
                    onAuthError = onAuthError,
                )
            }.getOrNull()
            if (h2Conn != null) return h2Conn
        }

        return openHttp1Tunnel(
            proxyHost = proxyHost,
            targetHost = targetHost,
            targetPort = targetPort,
            proxyPassJwt = proxyPassJwt,
            settings = settings,
            protectSocket = protectSocket,
            onAuthError = onAuthError,
        )
    }

    private fun openHttp2MultiplexStream(
        proxyHost: String,
        targetHost: String,
        targetPort: Int,
        proxyPassJwt: String,
        settings: CoreSettings,
        protectSocket: (Socket) -> Boolean,
        onAuthError: ((Int) -> Unit)?,
    ): TunnelConnection? {
        val key = SessionKey(
            proxyHost = proxyHost,
            jwtHash = proxyPassJwt.hashCode(),
            upstream = settings.networkUpstreamProxy.trim(),
            tlsFragment = settings.networkTlsFragment,
        )

        for (attempt in 0..1) {
            var session = h2Pool[key]
            if (session == null || !session.isHealthy()) {
                synchronized(sessionCreateLock) {
                    session = h2Pool[key]
                    if (session == null || !session.isHealthy()) {
                        session?.shutdown()
                        val ssl = connectTlsToEdge(
                            proxyHost = proxyHost,
                            alpnProtocols = listOf("h2", "http/1.1"),
                            settings = settings,
                            protectSocket = protectSocket,
                        )
                        val negotiated = runCatching {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ssl.applicationProtocol else ""
                        }.getOrDefault("")
                        if (negotiated != "h2") {
                            runCatching { ssl.close() }
                            return null
                        }
                        val created = H2MultiplexSession(
                            ssl = ssl,
                            proxyHost = proxyHost,
                            proxyPassJwt = proxyPassJwt,
                            onClosed = { h2Pool.remove(key, it) },
                            onAuthError = onAuthError,
                        )
                        created.start()
                        h2Pool[key] = created
                        session = created
                    }
                }
            }

            try {
                return session!!.openConnectStream(targetHost, targetPort)
            } catch (e: H2SessionBrokenException) {
                h2Pool.remove(key, session)
                session?.shutdown()
                if (attempt == 1) throw e
            }
        }
        return null
    }

    private fun openHttp1Tunnel(
        proxyHost: String,
        targetHost: String,
        targetPort: Int,
        proxyPassJwt: String,
        settings: CoreSettings,
        protectSocket: (Socket) -> Boolean,
        onAuthError: ((Int) -> Unit)?,
    ): TunnelConnection {
        val ssl = connectTlsToEdge(
            proxyHost = proxyHost,
            alpnProtocols = listOf("http/1.1"),
            settings = settings,
            protectSocket = protectSocket,
        )
        val authority = if (targetHost.contains(':')) "[$targetHost]:$targetPort" else "$targetHost:$targetPort"
        val req = buildString {
            append("CONNECT ").append(authority).append(" HTTP/1.1\r\n")
            append("Host: ").append(authority).append("\r\n")
            append("Proxy-Authorization: Bearer ").append(proxyPassJwt).append("\r\n")
            append("Proxy-Connection: keep-alive\r\n")
            append("User-Agent: Mozilla/5.0 (Android; Mobile)\r\n")
            append("\r\n")
        }
        val out = ssl.outputStream
        out.write(req.toByteArray(Charsets.US_ASCII))
        out.flush()

        val input = ssl.inputStream
        val statusLine = readHttpLine(input)
        val parts = statusLine.split(' ')
        val code = parts.getOrNull(1)?.toIntOrNull() ?: 0
        while (true) {
            val line = readHttpLine(input)
            if (line.isEmpty()) break
        }

        if (code != 200) {
            runCatching { ssl.close() }
            if (code == 401 || code == 403 || code == 407 || code == 429) {
                onAuthError?.invoke(code)
            }
            throw IOException("Mozilla edge rejected CONNECT: $statusLine")
        }

        return TunnelConnection(
            socket = ssl,
            input = input,
            output = out,
            direct = false,
            closeHook = { runCatching { ssl.close() } },
        )
    }

    private fun connectTlsToEdge(
        proxyHost: String,
        alpnProtocols: List<String>,
        settings: CoreSettings,
        protectSocket: (Socket) -> Boolean,
    ): SSLSocket {
        val raw = openProtectedTcp(
            host = proxyHost,
            port = 443,
            settings = settings,
            protectSocket = protectSocket,
            timeoutMs = 12_000,
        )
        val wrapped = wrapTlsSocketWithFragmentation(raw, settings.networkTlsFragment)
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val ssl = factory.createSocket(wrapped, proxyHost, 443, true) as SSLSocket
        val params = ssl.sslParameters
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            params.serverNames = listOf(SNIHostName(proxyHost))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            params.applicationProtocols = alpnProtocols.toTypedArray()
        }
        ssl.sslParameters = params
        ssl.soTimeout = 0
        ssl.startHandshake()
        return ssl
    }

    private class H2SessionBrokenException(msg: String) : IOException(msg)

    private class H2MultiplexSession(
        private val ssl: SSLSocket,
        private val proxyHost: String,
        private val proxyPassJwt: String,
        private val onClosed: (H2MultiplexSession) -> Unit,
        private val onAuthError: ((Int) -> Unit)?,
    ) {
        private val writeLock = Any()
        private val nextStreamId = AtomicInteger(1)
        private val alive = AtomicBoolean(true)
        private val out = ssl.outputStream
        private val input = DataInputStream(ssl.inputStream)

        private data class StreamState(
            val pipeIn: PipedInputStream,
            val pipeOut: PipedOutputStream,
            val headersFuture: CompletableFuture<Int>,
            val closed: AtomicBoolean = AtomicBoolean(false),
        )

        private val streams = ConcurrentHashMap<Int, StreamState>()

        fun isHealthy(): Boolean = alive.get() && !ssl.isClosed && ssl.isConnected

        fun start() {
            synchronized(writeLock) {
                out.write("PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n".toByteArray(Charsets.US_ASCII))
                writeFrameLocked(
                    type = 0x4,
                    flags = 0x0,
                    streamId = 0,
                    payload = byteArrayOf(
                        0x00, 0x03, 0x00, 0x00, 0x00, 0x64,
                        0x00, 0x04, 0x00, 0x20, 0x00, 0x00,
                    ),
                )
                writeFrameLocked(
                    type = 0x8,
                    flags = 0x0,
                    streamId = 0,
                    payload = intBytes(16 * 1024 * 1024),
                )
                out.flush()
            }

            Thread({ readerLoop() }, "fxvpn-h2-reader-$proxyHost").apply {
                isDaemon = true
                start()
            }
            Thread({ pingLoop() }, "fxvpn-h2-ping-$proxyHost").apply {
                isDaemon = true
                start()
            }
        }

        fun openConnectStream(targetHost: String, targetPort: Int): TunnelConnection {
            if (!isHealthy()) throw H2SessionBrokenException("HTTP/2 session closed")
            val streamId = nextStreamId.getAndAdd(2)
            val pipeIn = PipedInputStream(128 * 1024)
            val pipeOut = PipedOutputStream(pipeIn)
            val future = CompletableFuture<Int>()
            val state = StreamState(pipeIn, pipeOut, future)
            streams[streamId] = state

            val authority = if (targetHost.contains(':')) "[$targetHost]:$targetPort" else "$targetHost:$targetPort"
            val headersBlock = encodeSimpleHpackConnect(authority, proxyPassJwt)
            try {
                synchronized(writeLock) {
                    if (!isHealthy()) throw H2SessionBrokenException("HTTP/2 session closed")
                    writeFrameLocked(
                        type = 0x1,
                        flags = 0x4,
                        streamId = streamId,
                        payload = headersBlock,
                    )
                    out.flush()
                }
            } catch (e: IOException) {
                streams.remove(streamId)
                runCatching { pipeOut.close() }
                runCatching { pipeIn.close() }
                shutdown()
                throw H2SessionBrokenException(e.message ?: "Write failed")
            }

            val status = try {
                future.get(10, TimeUnit.SECONDS)
            } catch (e: Exception) {
                streams.remove(streamId)
                sendRstStream(streamId, 0x8)
                runCatching { pipeOut.close() }
                runCatching { pipeIn.close() }
                throw IOException("HTTP/2 CONNECT timeout/failed for $authority", e)
            }

            if (status != 200) {
                streams.remove(streamId)
                runCatching { pipeOut.close() }
                runCatching { pipeIn.close() }
                if (status == 401 || status == 403 || status == 407 || status == 429) {
                    onAuthError?.invoke(status)
                }
                throw IOException("Mozilla HTTP/2 edge rejected CONNECT ($status) for $authority")
            }

            val streamOut = object : OutputStream() {
                override fun write(b: Int) {
                    write(byteArrayOf(b.toByte()), 0, 1)
                }

                override fun write(b: ByteArray, off: Int, len: Int) {
                    if (state.closed.get() || !isHealthy()) throw IOException("Stream closed")
                    var pos = off
                    var remaining = len
                    while (remaining > 0) {
                        val chunk = minOf(remaining, 16384)
                        val payload = ByteArray(chunk)
                        System.arraycopy(b, pos, payload, 0, chunk)
                        synchronized(writeLock) {
                            if (!isHealthy()) throw IOException("Session closed")
                            writeFrameLocked(type = 0x0, flags = 0x0, streamId = streamId, payload = payload)
                            out.flush()
                        }
                        pos += chunk
                        remaining -= chunk
                    }
                }

                override fun flush() {
                    synchronized(writeLock) {
                        if (isHealthy()) out.flush()
                    }
                }

                override fun close() {
                    if (state.closed.compareAndSet(false, true)) {
                        runCatching {
                            synchronized(writeLock) {
                                if (isHealthy()) {
                                    writeFrameLocked(type = 0x0, flags = 0x1, streamId = streamId, payload = ByteArray(0))
                                    out.flush()
                                }
                            }
                        }
                    }
                }
            }

            return TunnelConnection(
                socket = ssl,
                input = pipeIn,
                output = streamOut,
                direct = false,
                closeHook = {
                    if (state.closed.compareAndSet(false, true)) {
                        streams.remove(streamId)
                        sendRstStream(streamId, 0x8)
                        runCatching { pipeOut.close() }
                        runCatching { pipeIn.close() }
                    }
                },
            )
        }

        private fun pingLoop() {
            val pingPayload = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
            while (isHealthy()) {
                try {
                    Thread.sleep(25_000L)
                    if (!isHealthy()) break
                    synchronized(writeLock) {
                        if (isHealthy()) {
                            writeFrameLocked(type = 0x6, flags = 0x0, streamId = 0, payload = pingPayload)
                            out.flush()
                        }
                    }
                } catch (_: Throwable) {
                    break
                }
            }
        }

        private fun readerLoop() {
            try {
                while (alive.get()) {
                    val b0 = input.readUnsignedByte()
                    val b1 = input.readUnsignedByte()
                    val b2 = input.readUnsignedByte()
                    val length = (b0 shl 16) or (b1 shl 8) or b2
                    val type = input.readUnsignedByte()
                    val flags = input.readUnsignedByte()
                    val streamId = input.readInt() and 0x7FFFFFFF
                    val payload = ByteArray(length)
                    input.readFully(payload)

                    when (type) {
                        0x0 -> {
                            val st = streams[streamId]
                            if (st != null && !st.closed.get()) {
                                var offset = 0
                                var dataLen = payload.size
                                if ((flags and 0x8) != 0 && payload.isNotEmpty()) {
                                    val padLen = payload[0].toInt() and 0xFF
                                    offset = 1
                                    dataLen = (payload.size - 1 - padLen).coerceAtLeast(0)
                                }
                                if (dataLen > 0) {
                                    runCatching {
                                        st.pipeOut.write(payload, offset, dataLen)
                                        st.pipeOut.flush()
                                    }
                                    sendWindowUpdate(0, dataLen)
                                    sendWindowUpdate(streamId, dataLen)
                                }
                                if ((flags and 0x1) != 0) {
                                    streams.remove(streamId)
                                    st.closed.set(true)
                                    runCatching { st.pipeOut.close() }
                                }
                            }
                        }
                        0x1 -> {
                            val st = streams[streamId]
                            if (st != null) {
                                val status = parseHpackStatus(payload, flags)
                                st.headersFuture.complete(status)
                                if ((flags and 0x1) != 0) {
                                    streams.remove(streamId)
                                    st.closed.set(true)
                                    runCatching { st.pipeOut.close() }
                                }
                            }
                        }
                        0x3 -> {
                            streams.remove(streamId)?.let { st ->
                                st.headersFuture.complete(502)
                                st.closed.set(true)
                                runCatching { st.pipeOut.close() }
                            }
                        }
                        0x4 -> {
                            if ((flags and 0x1) == 0) {
                                synchronized(writeLock) {
                                    if (isHealthy()) {
                                        writeFrameLocked(type = 0x4, flags = 0x1, streamId = 0, payload = ByteArray(0))
                                        out.flush()
                                    }
                                }
                            }
                        }
                        0x6 -> {
                            if ((flags and 0x1) == 0) {
                                synchronized(writeLock) {
                                    if (isHealthy()) {
                                        writeFrameLocked(type = 0x6, flags = 0x1, streamId = 0, payload = payload)
                                        out.flush()
                                    }
                                }
                            }
                        }
                        0x7 -> {
                            shutdown()
                            break
                        }
                    }
                }
            } catch (_: Throwable) {
                shutdown()
            }
        }

        private fun sendWindowUpdate(streamId: Int, increment: Int) {
            if (increment <= 0) return
            runCatching {
                synchronized(writeLock) {
                    if (isHealthy()) {
                        writeFrameLocked(type = 0x8, flags = 0x0, streamId = streamId, payload = intBytes(increment))
                        out.flush()
                    }
                }
            }
        }

        private fun sendRstStream(streamId: Int, errorCode: Int) {
            runCatching {
                synchronized(writeLock) {
                    if (isHealthy()) {
                        writeFrameLocked(type = 0x3, flags = 0x0, streamId = streamId, payload = intBytes(errorCode))
                        out.flush()
                    }
                }
            }
        }

        private fun writeFrameLocked(type: Int, flags: Int, streamId: Int, payload: ByteArray) {
            val len = payload.size
            out.write((len ushr 16) and 0xFF)
            out.write((len ushr 8) and 0xFF)
            out.write(len and 0xFF)
            out.write(type and 0xFF)
            out.write(flags and 0xFF)
            out.write((streamId ushr 24) and 0x7F)
            out.write((streamId ushr 16) and 0xFF)
            out.write((streamId ushr 8) and 0xFF)
            out.write(streamId and 0xFF)
            if (len > 0) out.write(payload)
        }

        fun shutdown() {
            if (alive.compareAndSet(true, false)) {
                onClosed(this)
                streams.values.forEach { st ->
                    st.headersFuture.complete(503)
                    st.closed.set(true)
                    runCatching { st.pipeOut.close() }
                    runCatching { st.pipeIn.close() }
                }
                streams.clear()
                runCatching { ssl.close() }
            }
        }
    }

    private fun intBytes(v: Int): ByteArray = byteArrayOf(
        ((v ushr 24) and 0xFF).toByte(),
        ((v ushr 16) and 0xFF).toByte(),
        ((v ushr 8) and 0xFF).toByte(),
        (v and 0xFF).toByte(),
    )

    private fun encodeSimpleHpackConnect(authority: String, proxyPassJwt: String): ByteArray {
        val buf = ByteArrayOutputStream()
        buf.write(0x00)
        writeHpackString(buf, ":method")
        writeHpackString(buf, "CONNECT")

        buf.write(0x00)
        writeHpackString(buf, ":authority")
        writeHpackString(buf, authority)

        buf.write(0x00)
        writeHpackString(buf, "proxy-authorization")
        writeHpackString(buf, "Bearer $proxyPassJwt")

        buf.write(0x00)
        writeHpackString(buf, "user-agent")
        writeHpackString(buf, "Mozilla/5.0 (Android; Mobile)")
        return buf.toByteArray()
    }

    private fun writeHpackString(out: ByteArrayOutputStream, s: String) {
        val bytes = s.toByteArray(Charsets.US_ASCII)
        var n = bytes.size
        if (n < 127) {
            out.write(n)
        } else {
            out.write(127)
            n -= 127
            while (n >= 128) {
                out.write((n and 0x7F) or 0x80)
                n = n ushr 7
            }
            out.write(n)
        }
        out.write(bytes)
    }

    private fun parseHpackStatus(payload: ByteArray, flags: Int): Int {
        var i = 0
        if ((flags and 0x8) != 0 && payload.isNotEmpty()) i++
        if ((flags and 0x20) != 0) i += 5
        while (i < payload.size) {
            val b = payload[i].toInt() and 0xFF
            if ((b and 0x80) != 0) {
                val idx = b and 0x7F
                return when (idx) {
                    8 -> 200
                    9 -> 204
                    10 -> 206
                    11 -> 304
                    12 -> 400
                    13 -> 404
                    14 -> 500
                    else -> 200
                }
            }
            i++
            break
        }
        val ascii = payload.toString(Charsets.US_ASCII)
        return when {
            ascii.contains("200") -> 200
            ascii.contains("407") -> 407
            ascii.contains("403") -> 403
            ascii.contains("401") -> 401
            ascii.contains("429") -> 429
            else -> 200
        }
    }

    fun fetchExitIpThroughTunnel(
        countryCode: String,
        proxyPassJwt: String,
        accountEndpoint: String,
        settings: CoreSettings,
        protectSocket: (Socket) -> Boolean,
    ): ExitInfo? {
        return runCatching {
            val conn = openConnection(
                targetHost = "ipinfo.io",
                targetPort = 80,
                countryCode = countryCode,
                proxyPassJwt = proxyPassJwt,
                accountEndpoint = accountEndpoint,
                settings = settings,
                protectSocket = protectSocket,
            )
            conn.use { c ->
                val req = "GET /json HTTP/1.1\r\nHost: ipinfo.io\r\nConnection: close\r\nUser-Agent: FX-VPN/2.5\r\n\r\n"
                c.output.write(req.toByteArray(Charsets.US_ASCII))
                c.output.flush()
                val raw = c.input.readBytes().toString(Charsets.UTF_8)
                val body = raw.substringAfter("\r\n\r\n", "")
                if (body.isEmpty()) return null
                val obj = JSONObject(body)
                val ip = obj.optString("ip")
                val cc = obj.optString("country")
                val city = obj.optString("city")
                if (ip.isEmpty()) return null
                val countryName = if (cc.length == 2) {
                    Locale("", cc).displayCountry.ifEmpty { cc }
                } else cc
                ExitInfo(ip = ip, countryCode = cc, countryName = countryName, city = city)
            }
        }.getOrNull()
    }

    fun openProtectedTcp(
        host: String,
        port: Int,
        settings: CoreSettings,
        protectSocket: (Socket) -> Boolean,
        timeoutMs: Int = 10_000,
    ): Socket {
        val upstreamRaw = settings.networkUpstreamProxy.trim()
        if (upstreamRaw.isNotEmpty()) {
            val i = upstreamRaw.lastIndexOf(':')
            if (i > 0) {
                val uHost = upstreamRaw.substring(0, i).trim('[', ']')
                val uPort = upstreamRaw.substring(i + 1).toIntOrNull()
                if (uPort != null && uPort in 1..65535) {
                    val s = Socket()
                    protectSocket(s)
                    s.tcpNoDelay = true
                    s.connect(InetSocketAddress(uHost, uPort), timeoutMs)
                    performSocks5Connect(s, host, port, settings.networkUpstreamUsername, settings.networkUpstreamPassword)
                    return s
                }
            }
        }

        val addrs = resolveWithVersionPref(host, settings.networkIpVersion)
        var lastErr: Throwable? = null
        for (addr in addrs) {
            val sock = Socket()
            try {
                protectSocket(sock)
                sock.tcpNoDelay = true
                sock.connect(InetSocketAddress(addr, port), timeoutMs)
                return sock
            } catch (t: Throwable) {
                lastErr = t
                runCatching { sock.close() }
            }
        }
        throw IOException("Failed to connect to $host:$port", lastErr)
    }

    private fun performSocks5Connect(
        s: Socket,
        destHost: String,
        destPort: Int,
        user: String,
        pass: String,
    ) {
        val out = s.getOutputStream()
        val input = DataInputStream(s.getInputStream())
        val hasAuth = user.isNotEmpty() || pass.isNotEmpty()
        if (hasAuth) {
            out.write(byteArrayOf(0x05, 0x02, 0x00, 0x02))
        } else {
            out.write(byteArrayOf(0x05, 0x01, 0x00))
        }
        out.flush()
        val ver = input.readUnsignedByte()
        val method = input.readUnsignedByte()
        if (ver != 0x05 || method == 0xFF) throw IOException("SOCKS5 handshake rejected")
        if (method == 0x02) {
            val u = user.toByteArray(Charsets.UTF_8)
            val p = pass.toByteArray(Charsets.UTF_8)
            val auth = ByteArray(3 + u.size + p.size)
            auth[0] = 0x01
            auth[1] = u.size.toByte()
            System.arraycopy(u, 0, auth, 2, u.size)
            auth[2 + u.size] = p.size.toByte()
            System.arraycopy(p, 0, auth, 3 + u.size, p.size)
            out.write(auth)
            out.flush()
            input.readUnsignedByte()
            if (input.readUnsignedByte() != 0x00) throw IOException("SOCKS5 auth failed")
        }
        val hostBytes = destHost.toByteArray(Charsets.UTF_8)
        val req = ByteArray(7 + hostBytes.size)
        req[0] = 0x05
        req[1] = 0x01
        req[2] = 0x00
        req[3] = 0x03
        req[4] = hostBytes.size.toByte()
        System.arraycopy(hostBytes, 0, req, 5, hostBytes.size)
        req[5 + hostBytes.size] = ((destPort shr 8) and 0xFF).toByte()
        req[6 + hostBytes.size] = (destPort and 0xFF).toByte()
        out.write(req)
        out.flush()
        val rVer = input.readUnsignedByte()
        val rep = input.readUnsignedByte()
        input.readUnsignedByte()
        when (input.readUnsignedByte()) {
            0x01 -> input.readFully(ByteArray(4))
            0x04 -> input.readFully(ByteArray(16))
            0x03 -> input.readFully(ByteArray(input.readUnsignedByte()))
        }
        input.readUnsignedShort()
        if (rVer != 0x05 || rep != 0x00) throw IOException("SOCKS5 connect failed ($rep)")
    }

    private fun resolveWithVersionPref(host: String, pref: String): List<InetAddress> {
        val all = InetAddress.getAllByName(host).toList()
        val v4 = all.filter { it.address.size == 4 }
        val v6 = all.filter { it.address.size == 16 }
        return when (pref) {
            "v4" -> v4.ifEmpty { all }
            "v6" -> v6.ifEmpty { all }
            "v6_first" -> v6 + v4
            else -> v4 + v6
        }
    }

    private fun wrapTlsSocketWithFragmentation(raw: Socket, mode: String): Socket {
        if (mode == "off" || mode.isEmpty()) return raw
        val splitFirstClientHello = AtomicBoolean(true)
        return object : Socket() {
            override fun getInputStream(): InputStream = raw.getInputStream()
            override fun getOutputStream(): OutputStream = object : FilterOutputStream(raw.getOutputStream()) {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    if (splitFirstClientHello.compareAndSet(true, false) && len > 40 && b[off].toInt() == 0x16) {
                        val splitAt = when (mode) {
                            "first_byte" -> 1
                            "sni", "record", "auto" -> minOf(len / 3, 24).coerceAtLeast(1)
                            else -> len
                        }
                        if (splitAt in 1 until len) {
                            out.write(b, off, splitAt)
                            out.flush()
                            out.write(b, off + splitAt, len - splitAt)
                            out.flush()
                            return
                        }
                    }
                    out.write(b, off, len)
                }

                override fun write(b: Int) {
                    out.write(b)
                }
            }

            override fun close() = raw.close()
            override fun isConnected(): Boolean = raw.isConnected
            override fun isClosed(): Boolean = raw.isClosed
            override fun getInetAddress(): InetAddress = raw.inetAddress
            override fun getPort(): Int = raw.port
            override fun getLocalPort(): Int = raw.localPort
            override fun getLocalAddress(): InetAddress = raw.localAddress
            override fun setSoTimeout(timeout: Int) { raw.soTimeout = timeout }
            override fun getSoTimeout(): Int = raw.soTimeout
        }
    }

    private fun readHttpLine(input: InputStream): String {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) throw EOFException("Unexpected EOF reading HTTP headers")
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    private fun matchesAnyRule(host: String, rules: List<String>): Boolean {
        for (raw in rules) {
            val rule = raw.trim().lowercase(Locale.US)
            if (rule.isEmpty() || rule.startsWith("#")) continue
            when {
                rule.startsWith("full:") -> if (host == rule.removePrefix("full:")) return true
                rule.startsWith("domain:") -> {
                    val d = rule.removePrefix("domain:")
                    if (host == d || host.endsWith(".$d")) return true
                }
                rule.startsWith("keyword:") -> if (host.contains(rule.removePrefix("keyword:"))) return true
                else -> if (host == rule || host.endsWith(".$rule")) return true
            }
        }
        return false
    }

    private fun isPrivateOrLocalIp(host: String): Boolean {
        return host == "localhost" ||
            host.startsWith("127.") ||
            host.startsWith("10.") ||
            host.startsWith("192.168.") ||
            host == "::1" ||
            host.startsWith("172.16.") ||
            host.startsWith("172.17.") ||
            host.startsWith("172.18.") ||
            host.startsWith("172.19.") ||
            host.startsWith("172.2") ||
            host.startsWith("172.30.") ||
            host.startsWith("172.31.")
    }
}
