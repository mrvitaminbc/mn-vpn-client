package com.arman.firefoxvpn.data

import android.os.Build
import com.arman.firefoxvpn.model.CoreSettings
import com.arman.firefoxvpn.model.ExitInfo
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.nio.channels.SocketChannel
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.random.Random
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

enum class RouteDecision {
    PROXY,
    DIRECT,
    BLOCK,
}

data class ProxyEndpoint(
    val host: String,
    val port: Int = MozillaFpnClient.DEFAULT_PROXY_PORT,
) {
    val label: String get() = "$host:$port"
}

data class TunnelConnection(
    val socket: Socket,
    val input: InputStream,
    val output: OutputStream,
    val direct: Boolean,
    val isMultiplexed: Boolean = false,
    val proxyLabel: String = "",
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
    private val lastErrorLogAtMs = AtomicLong(0L)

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
        val proxyPort: Int,
        val jwtHash: Int,
        val upstream: String,
        val tlsFragment: String,
        val tlsVersion: String,
    )

    private const val MAX_H2_POOL_SIZE = 4
    private const val H2_TARGET_STREAMS_PER_CONN = 6
    private const val H2_INITIAL_STREAM_WINDOW = 4 * 1024 * 1024   // 4 MiB
    private const val H2_INITIAL_CONN_WINDOW = 32 * 1024 * 1024    // 32 MiB
    private const val H2_MAX_FRAME_SIZE = 65536                    // 64 KiB
    private const val H2_STREAM_WINDOW_UPDATE_THRESHOLD = 256 * 1024
    private const val H2_CONN_WINDOW_UPDATE_THRESHOLD = 1024 * 1024

    private val h2Pool = ConcurrentHashMap<SessionKey, CopyOnWriteArrayList<H2MultiplexSession>>()
    private val preferredEndpointCache = ConcurrentHashMap<String, ProxyEndpoint>()
    private val sessionCreateLock = Any()

    fun closeAllPooledSessions() {
        val allLists = h2Pool.values.toList()
        h2Pool.clear()
        preferredEndpointCache.clear()
        allLists.forEach { list -> list.forEach { it.shutdown() } }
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

    /**
     * Parses a host or `host:port` string into a [ProxyEndpoint].
     */
    fun parseEndpoint(raw: String, defaultPort: Int = MozillaFpnClient.DEFAULT_PROXY_PORT): ProxyEndpoint? {
        val clean = raw
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore('/')
            .trim()
        if (clean.isEmpty()) return null
        if (clean.contains("protected.firefox.com", ignoreCase = true)) return null
        if (clean.startsWith("[")) {
            val end = clean.indexOf(']')
            if (end > 0) {
                val h = clean.substring(1, end).trim()
                val p = clean.substring(end + 1).removePrefix(":").toIntOrNull() ?: defaultPort
                if (h.isNotEmpty()) return ProxyEndpoint(h, if (p in 1..65535) p else defaultPort)
            }
            return null
        }
        val colon = clean.lastIndexOf(':')
        return if (colon > 0) {
            val h = clean.substring(0, colon).trim()
            val p = clean.substring(colon + 1).toIntOrNull() ?: defaultPort
            if (h.isNotEmpty()) ProxyEndpoint(h, if (p in 1..65535) p else defaultPort) else null
        } else {
            ProxyEndpoint(clean, defaultPort)
        }
    }

    /**
     * Builds the ordered list of real Mozilla IP Protection / Fastly MASQUE proxy endpoints.
     * Uses port 2499 primarily (Fastly MASQUE), with Remote Settings `probeHost` and Guardian
     * `accountEndpoint` prioritized over generated defaults, and 443 fallback only when needed.
     */
    fun resolveProxyEndpoints(
        countryCode: String,
        accountEndpoint: String = "",
        probeHost: String = "",
        preferPort443: Boolean = false,
    ): List<ProxyEndpoint> {
        val cc = countryCode.trim().lowercase(Locale.US)
        val out = LinkedHashSet<ProxyEndpoint>()

        val primaryPort = if (preferPort443) 443 else MozillaFpnClient.DEFAULT_PROXY_PORT
        val secondaryPort = if (preferPort443) MozillaFpnClient.DEFAULT_PROXY_PORT else 443

        preferredEndpointCache["$cc:$primaryPort"]?.let { out.add(it) }
        if (preferPort443) {
            parseEndpoint(probeHost)?.let { out.add(ProxyEndpoint(it.host, 443)) }
            parseEndpoint(accountEndpoint)?.let { out.add(ProxyEndpoint(it.host, 443)) }
            if (cc.length == 2) out.add(ProxyEndpoint("$cc.m1.fastly-masque.net", 443))
            out.add(ProxyEndpoint(MozillaFpnClient.DEFAULT_PROXY_HOST, 443))
            out.add(ProxyEndpoint("proxy.m1.fastly-masque.net", 443))
        }
        parseEndpoint(probeHost)?.let { out.add(it) }
        parseEndpoint(accountEndpoint)?.let { out.add(it) }

        if (cc.length == 2) {
            out.add(ProxyEndpoint("$cc.m1.fastly-masque.net", primaryPort))
        }
        out.add(ProxyEndpoint(MozillaFpnClient.DEFAULT_PROXY_HOST, primaryPort))
        out.add(ProxyEndpoint("proxy.m1.fastly-masque.net", primaryPort))
        if (cc.length == 2) {
            out.add(ProxyEndpoint("$cc.m1.fastly-masque.net", secondaryPort))
        }
        out.add(ProxyEndpoint(MozillaFpnClient.DEFAULT_PROXY_HOST, secondaryPort))
        return out.toList()
    }

    fun resolveProxyHost(countryCode: String, accountEndpoint: String = "", probeHost: String = ""): String =
        resolveProxyEndpoints(countryCode, accountEndpoint, probeHost).first().host

    fun probeEndpoint(
        endpoint: ProxyEndpoint,
        settings: CoreSettings,
        protectSocket: (Socket) -> Boolean,
        timeoutMs: Int = 4_000,
    ): Int? {
        val t0 = System.currentTimeMillis()
        return runCatching {
            val s = openProtectedTcp(
                host = endpoint.host,
                port = endpoint.port,
                settings = settings,
                protectSocket = protectSocket,
                timeoutMs = timeoutMs,
            )
            s.close()
            (System.currentTimeMillis() - t0).toInt().coerceAtLeast(1)
        }.getOrNull()
    }

    fun openConnection(
        targetHost: String,
        targetPort: Int,
        countryCode: String,
        proxyPassJwt: String,
        accountEndpoint: String,
        probeHost: String = "",
        settings: CoreSettings,
        protectSocket: (Socket) -> Boolean,
        onAuthError: ((Int) -> Unit)? = null,
        onLog: ((String, String) -> Unit)? = null,
    ): TunnelConnection {
        val decision = decideRoute(targetHost, targetPort, settings)
        if (decision == RouteDecision.BLOCK) {
            throw IOException("Blocked by rule: $targetHost")
        }

        if (decision == RouteDecision.DIRECT) {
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
                isMultiplexed = false,
                proxyLabel = "direct",
                closeHook = { runCatching { raw.close() } },
            )
        }

        if (proxyPassJwt.isEmpty()) {
            throw IOException("Missing Mozilla ProxyPass token. Sign in again or refresh account.")
        }

        val transport = settings.networkTransport
        val isRace = transport == "race"
        val preferPort443 = transport in setOf("h3_443", "h2_443", "h2_dedicated_443", "h1_443")
        val primaryPort = if (preferPort443) 443 else MozillaFpnClient.DEFAULT_PROXY_PORT
        val baseCandidates = resolveProxyEndpoints(countryCode, accountEndpoint, probeHost, preferPort443 = preferPort443)
        val ccKey = if (isRace) {
            "${countryCode.trim().lowercase(Locale.US)}:race"
        } else {
            "${countryCode.trim().lowercase(Locale.US)}:$primaryPort"
        }
        val candidates = if (isRace && settings.networkUpstreamProxy.isBlank()) {
            val cached = preferredEndpointCache[ccKey]
            if (cached != null) {
                (listOf(cached) + baseCandidates).distinct()
            } else {
                val winner = raceFastestEndpoint(baseCandidates, settings, protectSocket)
                if (winner != null) {
                    preferredEndpointCache[ccKey] = winner
                    logRateLimited(onLog, "DEBUG", "Race winner: ${winner.label}")
                    (listOf(winner) + baseCandidates).distinct()
                } else {
                    baseCandidates
                }
            }
        } else {
            baseCandidates
        }
        var lastError: Throwable? = null
        val errors = mutableListOf<String>()

        val isH1Only = transport == "h1" || transport == "h1_443"
        val forceDedicatedH2 = transport in setOf("h2_dedicated", "h2_dedicated_443") || (!settings.networkMuxEnabled && !isH1Only)
        val useH2 = !isH1Only && (forceDedicatedH2 || settings.networkMuxEnabled)
        for (endpoint in candidates) {
            // Try HTTP/2 when enabled (dedicated 1-stream TLS socket or pooled multi-stream mux)
            if (useH2) {
                try {
                    val h2Conn = openHttp2MultiplexStream(
                        endpoint = endpoint,
                        targetHost = targetHost,
                        targetPort = targetPort,
                        proxyPassJwt = proxyPassJwt,
                        settings = settings,
                        dedicated = forceDedicatedH2,
                        protectSocket = protectSocket,
                        onAuthError = onAuthError,
                        onLog = onLog,
                    )
                    if (h2Conn != null) {
                        preferredEndpointCache[ccKey] = endpoint
                        return h2Conn
                    }
                } catch (e: AuthRejectedException) {
                    throw e
                } catch (e: Throwable) {
                    lastError = e
                    logRateLimited(onLog, "DEBUG", "H2 ${endpoint.label} failed: ${e.message}")
                }
            }

            // Fallback to HTTP/1.1 CONNECT over TLS on the same Fastly MASQUE endpoint
            try {
                val h1Conn = openHttp1Tunnel(
                    endpoint = endpoint,
                    targetHost = targetHost,
                    targetPort = targetPort,
                    proxyPassJwt = proxyPassJwt,
                    settings = settings,
                    protectSocket = protectSocket,
                    onAuthError = onAuthError,
                )
                preferredEndpointCache[ccKey] = endpoint
                return h1Conn
            } catch (e: AuthRejectedException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
                errors.add("${endpoint.label}: ${e.message ?: e.javaClass.simpleName}")
                logRateLimited(onLog, "DEBUG", "H1 ${endpoint.label} failed: ${e.message}")
            }
        }

        if (isRace) {
            preferredEndpointCache.remove(ccKey)
        }
        val summary = if (errors.isNotEmpty()) errors.take(2).joinToString(" | ") else lastError?.message ?: "Unreachable"
        throw IOException("All Mozilla edge endpoints failed ($summary)", lastError)
    }

    private fun raceFastestEndpoint(
        candidates: List<ProxyEndpoint>,
        settings: CoreSettings,
        protectSocket: (Socket) -> Boolean,
    ): ProxyEndpoint? {
        val host = candidates.firstOrNull()?.host ?: return null
        val raceTargets = listOf(
            ProxyEndpoint(host, MozillaFpnClient.DEFAULT_PROXY_PORT),
            ProxyEndpoint(host, 443),
        )
        val result = CompletableFuture<ProxyEndpoint?>()
        val winnerClaimed = AtomicBoolean(false)
        val remaining = AtomicInteger(raceTargets.size)
        for (target in raceTargets) {
            Thread {
                var sock: Socket? = null
                try {
                    sock = openProtectedTcp(
                        host = target.host,
                        port = target.port,
                        settings = settings,
                        protectSocket = protectSocket,
                        timeoutMs = 5_000,
                    )
                    if (winnerClaimed.compareAndSet(false, true)) {
                        result.complete(target)
                    }
                } catch (_: Throwable) {
                    // Loser or unreachable port
                } finally {
                    runCatching { sock?.close() }
                    if (remaining.decrementAndGet() == 0 && !result.isDone) {
                        result.complete(null)
                    }
                }
            }.apply {
                isDaemon = true
                name = "fx-race-${target.port}"
                start()
            }
        }
        return runCatching { result.get(5_500L, TimeUnit.MILLISECONDS) }.getOrNull()
    }

    private class AuthRejectedException(val httpStatus: Int, message: String) : IOException(message)

    private fun logRateLimited(onLog: ((String, String) -> Unit)?, level: String, msg: String) {
        if (onLog == null) return
        val now = System.currentTimeMillis()
        val prev = lastErrorLogAtMs.get()
        if (level == "ERROR" || now - prev > 2_000L) {
            lastErrorLogAtMs.set(now)
            onLog(level, msg)
        }
    }

    private fun openHttp2MultiplexStream(
        endpoint: ProxyEndpoint,
        targetHost: String,
        targetPort: Int,
        proxyPassJwt: String,
        settings: CoreSettings,
        dedicated: Boolean = false,
        protectSocket: (Socket) -> Boolean,
        onAuthError: ((Int) -> Unit)?,
        onLog: ((String, String) -> Unit)?,
    ): TunnelConnection? {
        if (dedicated) {
            val ssl = connectTlsToEdge(
                endpoint = endpoint,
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
            val session = H2MultiplexSession(
                ssl = ssl,
                endpoint = endpoint,
                proxyPassJwt = proxyPassJwt,
                dedicated = true,
                onClosed = {},
                onAuthError = onAuthError,
                onLog = onLog,
            )
            session.start()
            return try {
                session.openConnectStream(targetHost, targetPort)
            } catch (t: Throwable) {
                session.shutdown()
                throw t
            }
        }

        val key = SessionKey(
            proxyHost = endpoint.host,
            proxyPort = endpoint.port,
            jwtHash = proxyPassJwt.hashCode(),
            upstream = settings.networkUpstreamProxy.trim(),
            tlsFragment = settings.networkTlsFragment,
            tlsVersion = settings.networkTlsVersion,
        )

        val list = h2Pool.computeIfAbsent(key) { CopyOnWriteArrayList() }

        for (attempt in 0..1) {
            var chosen: H2MultiplexSession? = list
                .filter { it.isHealthy() }
                .minByOrNull { it.activeStreamCount() }

            val needsNew = chosen == null ||
                (chosen.activeStreamCount() >= H2_TARGET_STREAMS_PER_CONN && list.count { it.isHealthy() } < MAX_H2_POOL_SIZE)

            if (needsNew) {
                synchronized(sessionCreateLock) {
                    list.removeIf { !it.isHealthy() }
                    val existing = list.minByOrNull { it.activeStreamCount() }
                    if (existing != null &&
                        (existing.activeStreamCount() < H2_TARGET_STREAMS_PER_CONN || list.size >= MAX_H2_POOL_SIZE)
                    ) {
                        chosen = existing
                    } else {
                        val ssl = connectTlsToEdge(
                            endpoint = endpoint,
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
                            endpoint = endpoint,
                            proxyPassJwt = proxyPassJwt,
                            dedicated = false,
                            onClosed = { dead -> list.remove(dead) },
                            onAuthError = onAuthError,
                            onLog = onLog,
                        )
                        created.start()
                        list.add(created)
                        chosen = created
                    }
                }
            }

            try {
                return chosen!!.openConnectStream(targetHost, targetPort)
            } catch (e: H2SessionBrokenException) {
                list.remove(chosen)
                chosen?.shutdown()
                if (attempt == 1) throw e
            }
        }
        return null
    }

    private fun openHttp1Tunnel(
        endpoint: ProxyEndpoint,
        targetHost: String,
        targetPort: Int,
        proxyPassJwt: String,
        settings: CoreSettings,
        protectSocket: (Socket) -> Boolean,
        onAuthError: ((Int) -> Unit)?,
    ): TunnelConnection {
        val ssl = connectTlsToEdge(
            endpoint = endpoint,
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
            append("User-Agent: Mozilla/5.0 (Android 14; Mobile; rv:145.0) Gecko/145.0 Firefox/145.0\r\n")
            append("\r\n")
        }
        val out = ssl.outputStream
        out.write(req.toByteArray(Charsets.US_ASCII))
        out.flush()

        ssl.soTimeout = 12_000
        val input = ssl.inputStream
        val statusLine = readHttpLine(input)
        val parts = statusLine.split(' ')
        val code = parts.getOrNull(1)?.toIntOrNull() ?: 0
        while (true) {
            val line = readHttpLine(input)
            if (line.isEmpty()) break
        }
        ssl.soTimeout = 0

        if (code != 200) {
            runCatching { ssl.close() }
            if (code == 401 || code == 407 || code == 429) {
                onAuthError?.invoke(code)
                throw AuthRejectedException(code, "Mozilla edge ${endpoint.label} rejected auth ($statusLine)")
            }
            throw IOException("Mozilla edge ${endpoint.label} rejected CONNECT: $statusLine")
        }

        return TunnelConnection(
            socket = ssl,
            input = input,
            output = out,
            direct = false,
            isMultiplexed = false,
            proxyLabel = endpoint.label,
            closeHook = { runCatching { ssl.close() } },
        )
    }

    private fun connectTlsToEdge(
        endpoint: ProxyEndpoint,
        alpnProtocols: List<String>,
        settings: CoreSettings,
        protectSocket: (Socket) -> Boolean,
    ): SSLSocket {
        val frag = settings.networkTlsFragment
        if (frag != "off" && frag.isNotEmpty()) {
            try {
                return performTlsHandshake(endpoint, alpnProtocols, settings, protectSocket, frag)
            } catch (_: Throwable) {
                // Retry once without custom Socket wrapper in case Conscrypt rejects wrapping
            }
        }
        return performTlsHandshake(endpoint, alpnProtocols, settings, protectSocket, "off")
    }

    private fun performTlsHandshake(
        endpoint: ProxyEndpoint,
        alpnProtocols: List<String>,
        settings: CoreSettings,
        protectSocket: (Socket) -> Boolean,
        fragmentMode: String,
    ): SSLSocket {
        val raw = openProtectedTcp(
            host = endpoint.host,
            port = endpoint.port,
            settings = settings,
            protectSocket = protectSocket,
            timeoutMs = 10_000,
        )
        try {
            val underlying = wrapTlsSocketWithFragmentation(raw, fragmentMode)
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val ssl = factory.createSocket(underlying, endpoint.host, endpoint.port, true) as SSLSocket
            val params = ssl.sslParameters
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                params.serverNames = listOf(SNIHostName(endpoint.host))
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                params.applicationProtocols = alpnProtocols.toTypedArray()
            }
            val requestedProtocol = when (settings.networkTlsVersion) {
                "tls13" -> "TLSv1.3"
                "tls12" -> "TLSv1.2"
                else -> null
            }
            if (requestedProtocol != null && ssl.supportedProtocols.contains(requestedProtocol)) {
                ssl.enabledProtocols = arrayOf(requestedProtocol)
            }
            ssl.sslParameters = params
            ssl.soTimeout = 10_000
            ssl.startHandshake()
            ssl.soTimeout = 0
            return ssl
        } catch (t: Throwable) {
            runCatching { raw.close() }
            throw t
        }
    }

    private class H2SessionBrokenException(msg: String) : IOException(msg)

    /**
     * Non-blocking producer / blocking consumer byte-chunk queue for HTTP/2 streams.
     * Avoids PipedInputStream's 1000ms wait() stalls and never blocks the H2 reader thread.
     */
    private class H2StreamBuffer(
        private val onConsumed: (Int, Boolean) -> Unit,
        private val onDropped: (Int) -> Unit,
    ) : InputStream() {
        private val lock = ReentrantLock()
        private val notEmpty = lock.newCondition()
        private val queue = ArrayDeque<ByteArray>()
        private var headOffset = 0
        private var bufferedBytes = 0
        private var eof = false
        private var closed = false

        fun push(data: ByteArray, off: Int, len: Int) {
            if (len <= 0) return
            val chunk = if (off == 0 && len == data.size) data else data.copyOfRange(off, off + len)
            var dropped = 0
            lock.withLock {
                if (closed || eof) {
                    dropped = chunk.size
                } else {
                    queue.addLast(chunk)
                    bufferedBytes += chunk.size
                    notEmpty.signalAll()
                }
            }
            if (dropped > 0) {
                onDropped(dropped)
            }
        }

        fun markEof() {
            lock.withLock {
                eof = true
                notEmpty.signalAll()
            }
        }

        override fun close() {
            val dropped = lock.withLock {
                val d = bufferedBytes
                closed = true
                eof = true
                queue.clear()
                headOffset = 0
                bufferedBytes = 0
                notEmpty.signalAll()
                d
            }
            if (dropped > 0) {
                onDropped(dropped)
            }
        }

        override fun available(): Int = lock.withLock { bufferedBytes }

        override fun read(): Int {
            val one = ByteArray(1)
            val n = read(one, 0, 1)
            return if (n <= 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            var total = 0
            var emptyAfter = false
            lock.withLock {
                while (bufferedBytes == 0 && !eof && !closed) {
                    try {
                        notEmpty.await()
                    } catch (_: InterruptedException) {
                        return -1
                    }
                }
                if (bufferedBytes == 0) return -1
                while (total < len && queue.isNotEmpty()) {
                    val head = queue.first()
                    val avail = head.size - headOffset
                    val take = minOf(avail, len - total)
                    System.arraycopy(head, headOffset, b, off + total, take)
                    total += take
                    headOffset += take
                    bufferedBytes -= take
                    if (headOffset >= head.size) {
                        queue.removeFirst()
                        headOffset = 0
                    }
                }
                emptyAfter = bufferedBytes == 0
            }
            if (total > 0) {
                onConsumed(total, emptyAfter)
            }
            return total
        }
    }

    private class H2MultiplexSession(
        private val ssl: SSLSocket,
        private val endpoint: ProxyEndpoint,
        private val proxyPassJwt: String,
        private val dedicated: Boolean = false,
        private val onClosed: (H2MultiplexSession) -> Unit,
        private val onAuthError: ((Int) -> Unit)?,
        private val onLog: ((String, String) -> Unit)?,
    ) {
        private val writeLock = Any()
        private val flowLock = ReentrantLock()
        private val flowAvailable = flowLock.newCondition()
        private val nextStreamId = AtomicInteger(1)
        private val alive = AtomicBoolean(true)
        private val out = ssl.outputStream
        private val input = DataInputStream(BufferedInputStream(ssl.inputStream, 131072))
        private val lastInboundAtMs = AtomicLong(System.currentTimeMillis())
        private val awaitingPingAckSinceMs = AtomicLong(0L)

        @Volatile private var remoteMaxFrameSize = 16384
        @Volatile private var remoteInitialWindowSize = 65535L
        private var connSendWindow = 65535L
        private val pendingConnWindowUpdate = AtomicInteger(0)

        private var pendingHeaderStreamId = -1
        private var pendingHeaderFlags = 0
        private var pendingHeaderBuf: ByteArrayOutputStream? = null

        private class StreamState(
            val streamId: Int,
            val buffer: H2StreamBuffer,
            val headersFuture: CompletableFuture<Int>,
            var sendWindow: Long,
            val closed: AtomicBoolean = AtomicBoolean(false),
            val serverEnded: AtomicBoolean = AtomicBoolean(false),
            val pendingStreamWindowUpdate: AtomicInteger = AtomicInteger(0),
        )

        private val streams = ConcurrentHashMap<Int, StreamState>()

        fun isHealthy(): Boolean {
            if (!alive.get() || ssl.isClosed || !ssl.isConnected) return false
            val pingSentAt = awaitingPingAckSinceMs.get()
            if (pingSentAt > 0L && System.currentTimeMillis() - pingSentAt > 12_000L) return false
            return true
        }

        fun activeStreamCount(): Int = streams.size

        fun start() {
            val settingsPayload = ByteArray(24)
            writeSetting(settingsPayload, 0, 0x02, 0)                         // ENABLE_PUSH = 0
            writeSetting(settingsPayload, 6, 0x03, 128)                       // MAX_CONCURRENT_STREAMS = 128
            writeSetting(settingsPayload, 12, 0x04, H2_INITIAL_STREAM_WINDOW) // INITIAL_WINDOW_SIZE = 4 MiB
            writeSetting(settingsPayload, 18, 0x05, H2_MAX_FRAME_SIZE)        // MAX_FRAME_SIZE = 64 KiB

            val preface = "PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n".toByteArray(Charsets.US_ASCII)
            synchronized(writeLock) {
                out.write(preface)
                writeFrameLocked(type = 0x4, flags = 0x0, streamId = 0, payload = settingsPayload)
                writeFrameLocked(type = 0x8, flags = 0x0, streamId = 0, payload = intBytes(H2_INITIAL_CONN_WINDOW - 65535))
                out.flush()
            }

            Thread({ readerLoop() }, "fxvpn-h2-reader-${endpoint.host}").apply {
                isDaemon = true
                start()
            }
            if (!dedicated) {
                Thread({ pingLoop() }, "fxvpn-h2-ping-${endpoint.host}").apply {
                    isDaemon = true
                    start()
                }
            }
        }

        private fun writeSetting(buf: ByteArray, offset: Int, id: Int, value: Int) {
            buf[offset] = ((id ushr 8) and 0xFF).toByte()
            buf[offset + 1] = (id and 0xFF).toByte()
            buf[offset + 2] = ((value ushr 24) and 0xFF).toByte()
            buf[offset + 3] = ((value ushr 16) and 0xFF).toByte()
            buf[offset + 4] = ((value ushr 8) and 0xFF).toByte()
            buf[offset + 5] = (value and 0xFF).toByte()
        }

        fun openConnectStream(targetHost: String, targetPort: Int): TunnelConnection {
            if (!isHealthy()) throw H2SessionBrokenException("HTTP/2 session closed")
            val streamId = nextStreamId.getAndAdd(2)
            val future = CompletableFuture<Int>()
            lateinit var state: StreamState
            val buffer = H2StreamBuffer(
                onConsumed = { consumed, emptyAfter ->
                    onStreamBytesConsumed(state, consumed, emptyAfter)
                },
                onDropped = { dropped ->
                    // CRITICAL: always return unread dropped bytes to the connection-level window
                    // so HTTP/2 never stalls at 0 window when streams are cancelled/closed early!
                    creditConnWindow(dropped)
                },
            )
            val initSendWin = flowLock.withLock { remoteInitialWindowSize }
            state = StreamState(streamId, buffer, future, initSendWin)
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
                buffer.close()
                shutdown()
                throw H2SessionBrokenException(e.message ?: "Write failed")
            }

            val status = try {
                future.get(10, TimeUnit.SECONDS)
            } catch (e: Exception) {
                streams.remove(streamId)
                if (!state.serverEnded.get()) sendRstStream(streamId, 0x8)
                buffer.close()
                if (dedicated) shutdown()
                throw IOException("HTTP/2 CONNECT timeout/failed for $authority via ${endpoint.label}", e)
            }

            if (status != 200) {
                streams.remove(streamId)
                buffer.close()
                if (dedicated) shutdown()
                if (status == 401 || status == 407 || status == 429) {
                    onAuthError?.invoke(status)
                    throw AuthRejectedException(status, "Mozilla H2 edge ${endpoint.label} rejected auth (HTTP $status)")
                }
                throw IOException("Mozilla H2 edge ${endpoint.label} rejected CONNECT (status=$status) for $authority")
            }

            val streamOut = object : OutputStream() {
                private val halfClosed = AtomicBoolean(false)

                override fun write(b: Int) {
                    write(byteArrayOf(b.toByte()), 0, 1)
                }

                override fun write(b: ByteArray, off: Int, len: Int) {
                    if (halfClosed.get() || state.closed.get() || !isHealthy()) throw IOException("Stream closed")
                    var pos = off
                    var remaining = len
                    while (remaining > 0) {
                        val maxFrame = remoteMaxFrameSize.coerceIn(16384, H2_MAX_FRAME_SIZE)
                        val chunk = reserveSendWindow(state, minOf(remaining, maxFrame))
                        if (chunk <= 0) throw IOException("Stream closed")
                        synchronized(writeLock) {
                            if (!isHealthy() || state.closed.get()) throw IOException("Session closed")
                            writeFrameLocked(type = 0x0, flags = 0x0, streamId = streamId, payload = b, payloadOff = pos, payloadLen = chunk)
                        }
                        pos += chunk
                        remaining -= chunk
                    }
                    synchronized(writeLock) {
                        if (isHealthy()) out.flush()
                    }
                }

                override fun flush() {
                    synchronized(writeLock) {
                        if (isHealthy()) out.flush()
                    }
                }

                override fun close() {
                    if (halfClosed.compareAndSet(false, true) && !state.closed.get()) {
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
                input = buffer,
                output = streamOut,
                direct = false,
                isMultiplexed = !dedicated,
                proxyLabel = if (dedicated) "${endpoint.label} (h2-ded)" else "${endpoint.label} (h2)",
                closeHook = {
                    if (state.closed.compareAndSet(false, true)) {
                        streams.remove(streamId)
                        if (!dedicated && !state.serverEnded.get()) {
                            sendRstStream(streamId, 0x8)
                        }
                        buffer.close()
                        flowLock.withLock { flowAvailable.signalAll() }
                        if (dedicated) shutdown()
                    }
                },
            )
        }

        private fun reserveSendWindow(state: StreamState, wanted: Int): Int {
            flowLock.withLock {
                while (!state.closed.get() && isHealthy()) {
                    val avail = minOf(connSendWindow, state.sendWindow)
                    if (avail > 0L) {
                        val grant = minOf(avail, wanted.toLong()).toInt()
                        connSendWindow -= grant
                        state.sendWindow -= grant
                        return grant
                    }
                    try {
                        flowAvailable.await(200, TimeUnit.MILLISECONDS)
                    } catch (_: InterruptedException) {
                        return 0
                    }
                }
                return 0
            }
        }

        private fun onStreamBytesConsumed(state: StreamState, bytes: Int, emptyAfter: Boolean) {
            if (bytes <= 0 || !isHealthy()) return
            var connInc = 0
            val cTotal = pendingConnWindowUpdate.addAndGet(bytes)
            if (cTotal >= H2_CONN_WINDOW_UPDATE_THRESHOLD) {
                connInc = pendingConnWindowUpdate.getAndSet(0)
            }
            var streamInc = 0
            if (!state.closed.get()) {
                val sTotal = state.pendingStreamWindowUpdate.addAndGet(bytes)
                if (sTotal >= H2_STREAM_WINDOW_UPDATE_THRESHOLD || (emptyAfter && sTotal >= 65536)) {
                    streamInc = state.pendingStreamWindowUpdate.getAndSet(0)
                }
            }
            if (connInc > 0 || streamInc > 0) {
                runCatching {
                    synchronized(writeLock) {
                        if (isHealthy()) {
                            if (connInc > 0) {
                                writeFrameLocked(type = 0x8, flags = 0x0, streamId = 0, payload = intBytes(connInc))
                            }
                            if (streamInc > 0 && !state.closed.get()) {
                                writeFrameLocked(type = 0x8, flags = 0x0, streamId = state.streamId, payload = intBytes(streamInc))
                            }
                            out.flush()
                        }
                    }
                }
            }
        }

        private fun creditConnWindow(bytes: Int) {
            if (bytes <= 0 || !isHealthy()) return
            val cTotal = pendingConnWindowUpdate.addAndGet(bytes)
            if (cTotal >= H2_CONN_WINDOW_UPDATE_THRESHOLD) {
                val inc = pendingConnWindowUpdate.getAndSet(0)
                if (inc > 0) sendWindowUpdate(0, inc)
            }
        }

        private fun pingLoop() {
            val pingPayload = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
            while (alive.get()) {
                try {
                    Thread.sleep(15_000L)
                    if (!alive.get()) break
                    val now = System.currentTimeMillis()
                    val pendingSince = awaitingPingAckSinceMs.get()
                    if (pendingSince > 0L && now - pendingSince > 12_000L) {
                        onLog?.invoke("WARN", "H2 PING timeout on ${endpoint.label}; recycling dead socket")
                        shutdown()
                        break
                    }
                    if (pendingSince == 0L && now - lastInboundAtMs.get() >= 12_000L) {
                        awaitingPingAckSinceMs.set(now)
                        synchronized(writeLock) {
                            if (alive.get()) {
                                writeFrameLocked(type = 0x6, flags = 0x0, streamId = 0, payload = pingPayload)
                                out.flush()
                            }
                        }
                    }
                } catch (_: Throwable) {
                    shutdown()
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
                    val payload = if (length > 0) ByteArray(length).also { input.readFully(it) } else ByteArray(0)
                    lastInboundAtMs.set(System.currentTimeMillis())

                    when (type) {
                        0x0 -> { // DATA
                            val st = streams[streamId]
                            if (st != null && !st.closed.get()) {
                                var offset = 0
                                var dataLen = payload.size
                                if ((flags and 0x8) != 0 && payload.isNotEmpty()) {
                                    val padLen = payload[0].toInt() and 0xFF
                                    offset = 1
                                    dataLen = (payload.size - 1 - padLen).coerceAtLeast(0)
                                }
                                val overhead = payload.size - dataLen
                                if (overhead > 0) creditConnWindow(overhead)
                                if (dataLen > 0) {
                                    st.buffer.push(payload, offset, dataLen)
                                }
                                if ((flags and 0x1) != 0) {
                                    st.serverEnded.set(true)
                                    streams.remove(streamId)
                                    st.buffer.markEof()
                                }
                            } else if (payload.isNotEmpty()) {
                                creditConnWindow(payload.size)
                            }
                        }
                        0x1 -> { // HEADERS
                            val st = streams[streamId]
                            if ((flags and 0x4) != 0) {
                                if (st != null) {
                                    val status = parseHpackStatus(payload, flags)
                                    if (status < 0) {
                                        onLog?.invoke("DEBUG", "Unrecognized H2 :status frame from ${endpoint.label}")
                                    }
                                    st.headersFuture.complete(status)
                                    if ((flags and 0x1) != 0) {
                                        st.serverEnded.set(true)
                                        streams.remove(streamId)
                                        st.buffer.markEof()
                                    }
                                }
                            } else {
                                // Fragmented header block — accumulate until CONTINUATION with END_HEADERS
                                pendingHeaderStreamId = streamId
                                pendingHeaderFlags = flags
                                pendingHeaderBuf = ByteArrayOutputStream(payload.size + 128).apply {
                                    write(payload)
                                }
                            }
                        }
                        0x9 -> { // CONTINUATION
                            val buf = pendingHeaderBuf
                            if (buf != null && streamId == pendingHeaderStreamId) {
                                buf.write(payload)
                                if ((flags and 0x4) != 0) {
                                    val full = buf.toByteArray()
                                    val hFlags = pendingHeaderFlags
                                    pendingHeaderBuf = null
                                    pendingHeaderStreamId = -1
                                    val st = streams[streamId]
                                    if (st != null) {
                                        val status = parseHpackStatus(full, hFlags)
                                        st.headersFuture.complete(status)
                                        if ((hFlags and 0x1) != 0) {
                                            st.serverEnded.set(true)
                                            streams.remove(streamId)
                                            st.buffer.markEof()
                                        }
                                    }
                                }
                            }
                        }
                        0x3 -> { // RST_STREAM
                            val errCode = if (payload.size >= 4) readUInt32(payload, 0).toInt() else -1
                            streams.remove(streamId)?.let { st ->
                                st.headersFuture.complete(if (errCode == 0) 502 else -errCode)
                                st.closed.set(true)
                                st.buffer.markEof()
                                flowLock.withLock { flowAvailable.signalAll() }
                            }
                        }
                        0x4 -> { // SETTINGS
                            if ((flags and 0x1) == 0) {
                                var i = 0
                                while (i + 6 <= payload.size) {
                                    val id = ((payload[i].toInt() and 0xFF) shl 8) or (payload[i + 1].toInt() and 0xFF)
                                    val value = readUInt32(payload, i + 2)
                                    when (id) {
                                        0x04 -> {
                                            flowLock.withLock {
                                                val delta = value - remoteInitialWindowSize
                                                remoteInitialWindowSize = value
                                                streams.values.forEach { it.sendWindow += delta }
                                                flowAvailable.signalAll()
                                            }
                                        }
                                        0x05 -> {
                                            if (value in 16384L..16777215L) {
                                                remoteMaxFrameSize = value.toInt()
                                            }
                                        }
                                    }
                                    i += 6
                                }
                                synchronized(writeLock) {
                                    if (isHealthy()) {
                                        writeFrameLocked(type = 0x4, flags = 0x1, streamId = 0, payload = ByteArray(0))
                                        out.flush()
                                    }
                                }
                            }
                        }
                        0x6 -> { // PING
                            if ((flags and 0x1) == 0) {
                                synchronized(writeLock) {
                                    if (isHealthy()) {
                                        writeFrameLocked(type = 0x6, flags = 0x1, streamId = 0, payload = payload)
                                        out.flush()
                                    }
                                }
                            } else {
                                awaitingPingAckSinceMs.set(0L)
                            }
                        }
                        0x7 -> { // GOAWAY
                            val errCode = if (payload.size >= 8) readUInt32(payload, 4) else 0L
                            onLog?.invoke("DEBUG", "H2 GOAWAY from ${endpoint.label} (err=$errCode)")
                            shutdown()
                            break
                        }
                        0x8 -> { // WINDOW_UPDATE
                            if (payload.size >= 4) {
                                val inc = readUInt32(payload, 0) and 0x7FFFFFFFL
                                if (inc > 0L) {
                                    flowLock.withLock {
                                        if (streamId == 0) {
                                            connSendWindow += inc
                                        } else {
                                            streams[streamId]?.let { it.sendWindow += inc }
                                        }
                                        flowAvailable.signalAll()
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                shutdown()
            }
        }

        private fun readUInt32(buf: ByteArray, off: Int): Long =
            ((buf[off].toLong() and 0xFFL) shl 24) or
                ((buf[off + 1].toLong() and 0xFFL) shl 16) or
                ((buf[off + 2].toLong() and 0xFFL) shl 8) or
                (buf[off + 3].toLong() and 0xFFL)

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

        private fun writeFrameLocked(
            type: Int,
            flags: Int,
            streamId: Int,
            payload: ByteArray,
            payloadOff: Int = 0,
            payloadLen: Int = payload.size - payloadOff,
        ) {
            val frame = ByteArray(9 + payloadLen)
            frame[0] = ((payloadLen ushr 16) and 0xFF).toByte()
            frame[1] = ((payloadLen ushr 8) and 0xFF).toByte()
            frame[2] = (payloadLen and 0xFF).toByte()
            frame[3] = (type and 0xFF).toByte()
            frame[4] = (flags and 0xFF).toByte()
            frame[5] = ((streamId ushr 24) and 0x7F).toByte()
            frame[6] = ((streamId ushr 16) and 0xFF).toByte()
            frame[7] = ((streamId ushr 8) and 0xFF).toByte()
            frame[8] = (streamId and 0xFF).toByte()
            if (payloadLen > 0) {
                System.arraycopy(payload, payloadOff, frame, 9, payloadLen)
            }
            out.write(frame)
        }

        fun shutdown() {
            if (alive.compareAndSet(true, false)) {
                onClosed(this)
                streams.values.forEach { st ->
                    st.headersFuture.complete(503)
                    st.closed.set(true)
                    st.buffer.markEof()
                }
                streams.clear()
                flowLock.withLock { flowAvailable.signalAll() }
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
        writeHpackString(buf, "Mozilla/5.0 (Android 14; Mobile; rv:145.0) Gecko/145.0 Firefox/145.0")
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

    /**
     * Parses HTTP/2 `:status` from an HPACK HEADERS payload without ever fabricating 200 on unknown bytes.
     * Supports static table indices (RFC 7541 Appendix A) and literal `:status` (plain ASCII or Huffman digits).
     */
    private fun parseHpackStatus(payload: ByteArray, flags: Int): Int {
        var i = 0
        val end = if ((flags and 0x8) != 0 && payload.isNotEmpty()) {
            val padLen = payload[0].toInt() and 0xFF
            i++
            (payload.size - padLen).coerceAtLeast(i)
        } else {
            payload.size
        }
        if ((flags and 0x20) != 0) i += 5 // stream dependency (4) + weight (1)

        while (i < end) {
            val b = payload[i].toInt() and 0xFF
            if ((b and 0x80) != 0) {
                // Indexed Header Field (1xxxxxxx)
                val (idx, next) = readHpackInt(payload, i, 7, end)
                i = next
                return when (idx) {
                    8 -> 200
                    9 -> 204
                    10 -> 206
                    11 -> 304
                    12 -> 400
                    13 -> 404
                    14 -> 500
                    else -> continue
                }
            } else if ((b and 0x40) != 0) {
                // Literal Header Field with Incremental Indexing (01xxxxxx)
                val (nameIdx, afterNameIdx) = readHpackInt(payload, i, 6, end)
                i = afterNameIdx
                val name = if (nameIdx == 0) {
                    val (s, next) = readHpackString(payload, i, end)
                    i = next
                    s
                } else {
                    staticHeaderName(nameIdx)
                }
                val (value, afterVal) = readHpackString(payload, i, end)
                i = afterVal
                if (name == ":status" || nameIdx in 8..14) {
                    return value.toIntOrNull() ?: -1
                }
            } else if ((b and 0x20) != 0) {
                // Dynamic Table Size Update (001xxxxx)
                val (_, next) = readHpackInt(payload, i, 5, end)
                i = next
            } else {
                // Literal without Indexing / Never Indexed (0000xxxx / 0001xxxx)
                val (nameIdx, afterNameIdx) = readHpackInt(payload, i, 4, end)
                i = afterNameIdx
                val name = if (nameIdx == 0) {
                    val (s, next) = readHpackString(payload, i, end)
                    i = next
                    s
                } else {
                    staticHeaderName(nameIdx)
                }
                val (value, afterVal) = readHpackString(payload, i, end)
                i = afterVal
                if (name == ":status" || nameIdx in 8..14) {
                    return value.toIntOrNull() ?: -1
                }
            }
        }
        return -1
    }

    private fun staticHeaderName(idx: Int): String = if (idx in 8..14) ":status" else ""

    private fun readHpackInt(buf: ByteArray, start: Int, prefixBits: Int, end: Int): Pair<Int, Int> {
        if (start >= end) return 0 to end
        val mask = (1 shl prefixBits) - 1
        var value = buf[start].toInt() and mask
        var i = start + 1
        if (value < mask) return value to i
        var shift = 0
        while (i < end) {
            val b = buf[i++].toInt() and 0xFF
            value += (b and 0x7F) shl shift
            if ((b and 0x80) == 0) break
            shift += 7
            if (shift > 28) break
        }
        return value to i
    }

    private fun readHpackString(buf: ByteArray, start: Int, end: Int): Pair<String, Int> {
        if (start >= end) return "" to end
        val huffman = (buf[start].toInt() and 0x80) != 0
        val (len, strStart) = readHpackInt(buf, start, 7, end)
        val strEnd = (strStart + len).coerceAtMost(end)
        val raw = buf.copyOfRange(strStart, strEnd)
        val text = if (huffman) decodeHpackDigitsHuffman(raw) else String(raw, Charsets.US_ASCII)
        return text to strEnd
    }

    // RFC 7541 Appendix B Huffman codes for ASCII digits '0'..'9' (sufficient for :status codes)
    private fun decodeHpackDigitsHuffman(bytes: ByteArray): String {
        val codes = mapOf(
            (0x00 to 5) to '0',
            (0x01 to 5) to '1',
            (0x02 to 5) to '2',
            (0x19 to 6) to '3',
            (0x1a to 6) to '4',
            (0x1b to 6) to '5',
            (0x1c to 6) to '6',
            (0x1d to 6) to '7',
            (0x1e to 6) to '8',
            (0x1f to 6) to '9',
        )
        val sb = StringBuilder()
        var acc = 0
        var bits = 0
        for (byte in bytes) {
            val v = byte.toInt() and 0xFF
            for (shift in 7 downTo 0) {
                acc = (acc shl 1) or ((v ushr shift) and 1)
                bits++
                val ch = codes[acc to bits]
                if (ch != null) {
                    sb.append(ch)
                    acc = 0
                    bits = 0
                }
            }
        }
        return sb.toString()
    }

    fun fetchExitIpThroughTunnel(
        countryCode: String,
        proxyPassJwt: String,
        accountEndpoint: String,
        probeHost: String = "",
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
                probeHost = probeHost,
                settings = settings,
                protectSocket = protectSocket,
            )
            conn.use { c ->
                runCatching { c.socket.soTimeout = 8_000 }
                val req = "GET /json HTTP/1.1\r\nHost: ipinfo.io\r\nConnection: close\r\nUser-Agent: FX-VPN/2.5\r\n\r\n"
                c.output.write(req.toByteArray(Charsets.US_ASCII))
                c.output.flush()
                val raw = c.input.readBytes().toString(Charsets.UTF_8)
                val bodyStart = raw.indexOf('{')
                val bodyEnd = raw.lastIndexOf('}')
                if (bodyStart < 0 || bodyEnd <= bodyStart) return null
                val obj = JSONObject(raw.substring(bodyStart, bodyEnd + 1))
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
                runCatching { sock.receiveBufferSize = 1024 * 1024 }
                runCatching { sock.sendBufferSize = 1024 * 1024 }
                sock.connect(InetSocketAddress(addr, port), timeoutMs)
                return sock
            } catch (t: Throwable) {
                lastErr = t
                runCatching { sock.close() }
            }
        }
        throw IOException("Failed to connect to $host:$port (${lastErr?.message ?: "no route"})", lastErr)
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
                    if (splitFirstClientHello.compareAndSet(true, false) && len > 40 && (b[off].toInt() and 0xFF) == 0x16) {
                        when (mode) {
                            "random_multi" -> {
                                var pos = off
                                val end = off + len
                                while (pos < end) {
                                    val chunk = Random.nextInt(6, 29).coerceAtMost(end - pos)
                                    out.write(b, pos, chunk)
                                    out.flush()
                                    pos += chunk
                                    if (pos < end) {
                                        runCatching { Thread.sleep(Random.nextLong(3L, 8L)) }
                                    }
                                }
                                return
                            }
                            "sni_delay" -> {
                                val splitAt = minOf(len / 3, 24).coerceAtLeast(1)
                                if (splitAt in 1 until len) {
                                    out.write(b, off, splitAt)
                                    out.flush()
                                    runCatching { Thread.sleep(6L) }
                                    out.write(b, off + splitAt, len - splitAt)
                                    out.flush()
                                    return
                                }
                            }
                            else -> {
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
            override fun isBound(): Boolean = raw.isBound
            override fun isInputShutdown(): Boolean = raw.isInputShutdown
            override fun isOutputShutdown(): Boolean = raw.isOutputShutdown
            override fun shutdownInput() = raw.shutdownInput()
            override fun shutdownOutput() = raw.shutdownOutput()
            override fun getInetAddress(): InetAddress = raw.inetAddress
            override fun getLocalAddress(): InetAddress = raw.localAddress
            override fun getPort(): Int = raw.port
            override fun getLocalPort(): Int = raw.localPort
            override fun getRemoteSocketAddress(): SocketAddress? = raw.remoteSocketAddress
            override fun getLocalSocketAddress(): SocketAddress? = raw.localSocketAddress
            override fun getChannel(): SocketChannel? = raw.channel
            override fun setSoTimeout(timeout: Int) { raw.soTimeout = timeout }
            override fun getSoTimeout(): Int = raw.soTimeout
            override fun setTcpNoDelay(on: Boolean) { raw.tcpNoDelay = on }
            override fun getTcpNoDelay(): Boolean = raw.tcpNoDelay
            override fun setKeepAlive(on: Boolean) { raw.keepAlive = on }
            override fun getKeepAlive(): Boolean = raw.keepAlive
            override fun setSendBufferSize(size: Int) { raw.sendBufferSize = size }
            override fun getSendBufferSize(): Int = raw.sendBufferSize
            override fun setReceiveBufferSize(size: Int) { raw.receiveBufferSize = size }
            override fun getReceiveBufferSize(): Int = raw.receiveBufferSize
            override fun setSoLinger(on: Boolean, linger: Int) { raw.setSoLinger(on, linger) }
            override fun getSoLinger(): Int = raw.soLinger
            override fun setReuseAddress(on: Boolean) { raw.reuseAddress = on }
            override fun getReuseAddress(): Boolean = raw.reuseAddress
            @Throws(SocketException::class)
            override fun setTrafficClass(tc: Int) { raw.trafficClass = tc }
            override fun getTrafficClass(): Int = raw.trafficClass
            override fun setOOBInline(on: Boolean) { raw.oobInline = on }
            override fun getOOBInline(): Boolean = raw.oobInline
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
