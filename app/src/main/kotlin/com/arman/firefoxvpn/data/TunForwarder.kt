package com.arman.firefoxvpn.data

import android.os.ParcelFileDescriptor
import com.arman.firefoxvpn.model.CoreSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

class TunForwarder(
    private val tunFd: ParcelFileDescriptor,
    private val mtu: Int,
    private val scope: CoroutineScope,
    private val settingsProvider: () -> CoreSettings,
    private val activeTokenProvider: () -> Triple<String, String, String>,
    private val probeHostProvider: (String) -> String = { "" },
    private val protectSocket: (Socket) -> Boolean,
    private val protectDatagram: (DatagramSocket) -> Boolean,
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
    private var readerJob: Job? = null
    private val workerPool: ExecutorService = Executors.newCachedThreadPool()
    private val tunWriteLock = Any()
    private var tunIn: FileInputStream? = null
    private var tunOut: FileOutputStream? = null

    private data class DnsCacheKey(val name: String, val qType: Int)
    private data class DnsCacheEntry(val responsePayload: ByteArray, val expiresAtMs: Long)

    private val dnsCache = ConcurrentHashMap<DnsCacheKey, DnsCacheEntry>()
    private val ipToDomainCache = ConcurrentHashMap<String, String>()

    private data class TcpFlowKey(
        val srcIp: Int,
        val srcPort: Int,
        val dstIp: Int,
        val dstPort: Int,
    )

    private class TcpSession(
        val key: TcpFlowKey,
        val dstHost: String,
        val dstPort: Int,
        val startedAtMs: Long = System.currentTimeMillis(),
    ) {
        val stateLock = Object()
        @Volatile var clientSeq: Long = 0L
        @Volatile var clientAck: Long = 1000L
        @Volatile var clientWindow: Int = 65535
        @Volatile var clientWindowScale: Int = 0
        @Volatile var serverSeq: Long = 1000L
        @Volatile var closed: Boolean = false
        @Volatile var clientFin: Boolean = false
        @Volatile var tunnel: TunnelConnection? = null
        val uplinkQueue = LinkedBlockingQueue<ByteArray>(512)
        val bytesIn = AtomicLong(0L)
        val bytesOut = AtomicLong(0L)
        val connected = AtomicBoolean(false)
        @Volatile var writerThread: Thread? = null
    }

    private val tcpSessions = ConcurrentHashMap<TcpFlowKey, TcpSession>()
    private val ipIdCounter = AtomicInteger(1)
    private val lastTunnelErrLogAtMs = AtomicLong(0L)
    private val protectWarned = AtomicBoolean(false)

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val fd = tunFd.fileDescriptor
        val input = FileInputStream(fd)
        tunIn = input
        tunOut = FileOutputStream(fd)

        readerJob = scope.launch(Dispatchers.IO) {
            val packet = ByteArray(maxOf(mtu, 4096))
            onLog("INFO", "TUN forwarder started (MTU=$mtu)")
            while (isActive && running.get()) {
                val len = runCatching { input.read(packet) }.getOrDefault(-1)
                if (len <= 0) {
                    if (!running.get()) break
                    continue
                }
                if (len < 20) continue
                val version = (packet[0].toInt() ushr 4) and 0x0F
                if (version != 4) continue

                val ihl = (packet[0].toInt() and 0x0F) * 4
                if (ihl < 20 || len < ihl) continue

                val copy = packet.copyOf(len)
                val proto = copy[9].toInt() and 0xFF
                when (proto) {
                    17 -> handleUdpPacket(copy, ihl, len)
                    6 -> handleTcpPacket(copy, ihl, len)
                }
            }
        }
    }

    fun stop() {
        running.set(false)
        readerJob?.cancel()
        readerJob = null
        tcpSessions.values.forEach { closeTcpSession(it, sendRst = false) }
        tcpSessions.clear()
        runCatching { tunIn?.close() }
        tunIn = null
        runCatching { tunOut?.close() }
        tunOut = null
        runCatching { workerPool.shutdownNow() }
    }

    private fun handleUdpPacket(pkt: ByteArray, ihl: Int, totalLen: Int) {
        if (totalLen < ihl + 8) return
        val srcIp = readInt(pkt, 12)
        val dstIp = readInt(pkt, 16)
        val srcPort = readUShort(pkt, ihl)
        val dstPort = readUShort(pkt, ihl + 2)
        val udpLen = readUShort(pkt, ihl + 4)
        val payloadOffset = ihl + 8
        val payloadLen = minOf(totalLen - payloadOffset, (udpLen - 8).coerceAtLeast(0))
        if (payloadLen <= 0) return
        val payload = pkt.copyOfRange(payloadOffset, payloadOffset + payloadLen)

        if (dstPort == 53) {
            workerPool.execute {
                val response = resolveDnsQuery(payload)
                if (response != null && running.get()) {
                    val replyPkt = buildUdpIpv4Packet(
                        srcIp = dstIp,
                        dstIp = srcIp,
                        srcPort = dstPort,
                        dstPort = srcPort,
                        payload = response,
                    )
                    writeToTun(replyPkt)
                    onTraffic(response.size.toLong(), payload.size.toLong(), true)
                }
            }
        } else if (dstPort == 443) {
            // Reject QUIC/HTTP3 (UDP 443) immediately with ICMP Port Unreachable so browsers
            // fall back cleanly to HTTPS/TCP through the Mozilla proxy tunnel without stalling.
            val icmp = buildIcmpPortUnreachable(srcIp, dstIp, pkt, ihl, totalLen)
            writeToTun(icmp)
        } else {
            workerPool.execute {
                forwardDirectUdp(srcIp, dstIp, srcPort, dstPort, payload)
            }
        }
    }

    private fun forwardDirectUdp(
        srcIp: Int,
        dstIp: Int,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray,
    ) {
        val sock = DatagramSocket()
        try {
            protectDatagram(sock)
            sock.soTimeout = 4_000
            val dstAddr = InetAddress.getByAddress(intToBytes(dstIp))
            sock.send(DatagramPacket(payload, payload.size, dstAddr, dstPort))
            onTraffic(0L, payload.size.toLong(), true)

            val buf = ByteArray(4096)
            val respPkt = DatagramPacket(buf, buf.size)
            runCatching {
                sock.receive(respPkt)
                if (respPkt.length > 0 && running.get()) {
                    val data = buf.copyOf(respPkt.length)
                    writeToTun(buildUdpIpv4Packet(dstIp, srcIp, dstPort, srcPort, data))
                    onTraffic(data.size.toLong(), 0L, true)
                }
            }
        } catch (_: Throwable) {
        } finally {
            runCatching { sock.close() }
        }
    }

    private fun resolveDnsQuery(query: ByteArray): ByteArray? {
        if (query.size < 12) return null
        val parsed = parseDnsQuestion(query)
        val now = System.currentTimeMillis()
        if (parsed != null) {
            val cached = dnsCache[parsed]
            if (cached != null && cached.expiresAtMs > now) {
                val resp = cached.responsePayload.copyOf()
                resp[0] = query[0]
                resp[1] = query[1]
                return resp
            }
        }

        val settings = settingsProvider()
        val rawResp = if (settings.dnsPreset == "system") {
            queryUdpDns("8.8.8.8", query)
        } else {
            val endpoints = when (settings.dnsPreset) {
                "custom" -> settings.dnsCustom.ifEmpty { listOf("https://1.1.1.1/dns-query") }
                else -> listOf("https://1.1.1.1/dns-query", "https://dns.google/dns-query")
            }
            var ans: ByteArray? = null
            for (ep in endpoints) {
                ans = when {
                    ep.startsWith("https://") -> queryDoh(ep, query, settings)
                    ep.startsWith("tls://") -> queryUdpDns("1.1.1.1", query)
                    else -> queryUdpDns(ep.substringBefore(':'), query)
                }
                if (ans != null) break
            }
            if (ans == null && settings.dnsFallback) {
                ans = queryUdpDns("8.8.8.8", query)
            }
            ans
        }

        if (rawResp != null && parsed != null) {
            val minTtlSec = extractDnsTtlAndCacheIp(rawResp, parsed.name)
            dnsCache[parsed] = DnsCacheEntry(rawResp.copyOf(), now + (minTtlSec.coerceIn(15, 600) * 1000L))
            if (dnsCache.size > 512) {
                dnsCache.entries.removeIf { it.value.expiresAtMs <= now }
            }
        }
        return rawResp
    }

    private fun queryDoh(urlStr: String, dnsWire: ByteArray, settings: CoreSettings): ByteArray? {
        return runCatching {
            val host = urlStr.removePrefix("https://").substringBefore('/').substringBefore(':')
            val path = "/" + urlStr.removePrefix("https://").substringAfter('/', "dns-query")
            val raw = MozillaTunnelClient.openProtectedTcp(host, 443, settings, protectSocket, timeoutMs = 4_000)
            val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(raw, host, 443, true) as SSLSocket
            ssl.soTimeout = 4_000
            ssl.startHandshake()
            ssl.use { s ->
                val out = s.outputStream
                val req = buildString {
                    append("POST ").append(path).append(" HTTP/1.1\r\n")
                    append("Host: ").append(host).append("\r\n")
                    append("Content-Type: application/dns-message\r\n")
                    append("Accept: application/dns-message\r\n")
                    append("Content-Length: ").append(dnsWire.size).append("\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(req.toByteArray(Charsets.US_ASCII))
                out.write(dnsWire)
                out.flush()

                val input = s.inputStream
                val headerBytes = ByteArrayOutputStream()
                var sepFound = false
                while (true) {
                    val b = input.read()
                    if (b < 0) break
                    headerBytes.write(b)
                    if (b == '\n'.code && headerBytes.toString("US-ASCII").endsWith("\r\n\r\n")) {
                        sepFound = true
                        break
                    }
                }
                if (!sepFound) return null
                val headersText = headerBytes.toString("US-ASCII")
                if (!headersText.startsWith("HTTP/1.1 200") && !headersText.startsWith("HTTP/1.0 200")) return null
                val contentLength = Regex("Content-Length:\\s*(\\d+)", RegexOption.IGNORE_CASE)
                    .find(headersText)?.groupValues?.get(1)?.toIntOrNull()
                if (contentLength != null && contentLength > 0) {
                    val buf = ByteArray(contentLength)
                    DataInputStream(input).readFully(buf)
                    buf
                } else {
                    input.readBytes().takeIf { it.size >= 12 }
                }
            }
        }.getOrNull()
    }

    private fun queryUdpDns(serverIp: String, query: ByteArray): ByteArray? {
        val sock = DatagramSocket()
        return try {
            protectDatagram(sock)
            sock.soTimeout = 3_000
            sock.send(DatagramPacket(query, query.size, InetAddress.getByName(serverIp), 53))
            val buf = ByteArray(2048)
            val resp = DatagramPacket(buf, buf.size)
            sock.receive(resp)
            if (resp.length >= 12) buf.copyOf(resp.length) else null
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { sock.close() }
        }
    }

    private fun parseDnsQuestion(wire: ByteArray): DnsCacheKey? {
        val qdCount = readUShort(wire, 4)
        if (qdCount <= 0) return null
        var idx = 12
        val sb = StringBuilder()
        while (idx < wire.size) {
            val len = wire[idx++].toInt() and 0xFF
            if (len == 0) break
            if ((len and 0xC0) != 0 || idx + len > wire.size) return null
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(wire, idx, len, Charsets.US_ASCII))
            idx += len
        }
        if (idx + 4 > wire.size) return null
        val qType = readUShort(wire, idx)
        return DnsCacheKey(sb.toString().lowercase(), qType)
    }

    private fun extractDnsTtlAndCacheIp(wire: ByteArray, host: String): Int {
        if (wire.size < 12) return 60
        val qdCount = readUShort(wire, 4)
        val anCount = readUShort(wire, 6)
        var idx = 12
        repeat(qdCount) {
            idx = skipDnsName(wire, idx) + 4
            if (idx > wire.size) return 60
        }
        var minTtl = 120
        repeat(anCount) {
            if (idx >= wire.size) return minTtl
            idx = skipDnsName(wire, idx)
            if (idx + 10 > wire.size) return minTtl
            val rType = readUShort(wire, idx)
            val ttl = readInt(wire, idx + 4).coerceIn(10, 3600)
            val rdLen = readUShort(wire, idx + 8)
            idx += 10
            if (idx + rdLen > wire.size) return minTtl
            if (rType == 1 && rdLen == 4) {
                val ip = "${wire[idx].toInt() and 0xFF}.${wire[idx + 1].toInt() and 0xFF}.${wire[idx + 2].toInt() and 0xFF}.${wire[idx + 3].toInt() and 0xFF}"
                ipToDomainCache[ip] = host
                if (ipToDomainCache.size > 1024) ipToDomainCache.clear()
            }
            if (ttl < minTtl) minTtl = ttl
            idx += rdLen
        }
        return minTtl
    }

    private fun skipDnsName(wire: ByteArray, start: Int): Int {
        var idx = start
        while (idx < wire.size) {
            val len = wire[idx].toInt() and 0xFF
            if (len == 0) return idx + 1
            if ((len and 0xC0) == 0xC0) return idx + 2
            idx += 1 + len
        }
        return idx
    }

    private fun handleTcpPacket(pkt: ByteArray, ihl: Int, totalLen: Int) {
        if (totalLen < ihl + 20) return
        val srcIp = readInt(pkt, 12)
        val dstIp = readInt(pkt, 16)
        val srcPort = readUShort(pkt, ihl)
        val dstPort = readUShort(pkt, ihl + 2)
        val seq = readUInt(pkt, ihl + 4)
        val dataOffset = ((pkt[ihl + 12].toInt() ushr 4) and 0x0F) * 4
        val flags = pkt[ihl + 13].toInt() and 0xFF
        val payloadOffset = ihl + dataOffset
        val payloadLen = (totalLen - payloadOffset).coerceAtLeast(0)

        val syn = (flags and 0x02) != 0
        val fin = (flags and 0x01) != 0
        val rst = (flags and 0x04) != 0
        val key = TcpFlowKey(srcIp, srcPort, dstIp, dstPort)

        if (rst) {
            tcpSessions.remove(key)?.let { closeTcpSession(it, sendRst = false) }
            return
        }

        if (syn && (flags and 0x10) == 0) {
            tcpSessions.remove(key)?.let { closeTcpSession(it, sendRst = false) }
            val dstIpStr = formatIp(dstIp)
            val dstHost = ipToDomainCache[dstIpStr] ?: dstIpStr
            val winScale = parseTcpWindowScale(pkt, ihl + 20, ihl + dataOffset)
            val initWin = readUShort(pkt, ihl + 14)
            val session = TcpSession(key, dstHost, dstPort).apply {
                clientSeq = (seq + 1L) and 0xFFFFFFFFL
                clientWindowScale = winScale
                clientWindow = if (initWin > 0) (initWin shl winScale).coerceAtMost(4 * 1024 * 1024) else 65535
            }
            tcpSessions[key] = session
            workerPool.execute { startTcpTunnel(session) }
            return
        }

        val session = tcpSessions[key] ?: return
        val ackNum = readUInt(pkt, ihl + 8)
        val rawWin = readUShort(pkt, ihl + 14)
        synchronized(session.stateLock) {
            if (session.closed) return
            if ((flags and 0x10) != 0) {
                val ackDelta = ((ackNum - session.clientAck) and 0xFFFFFFFFL)
                if (ackDelta in 1L..0x7FFFFFFFL) {
                    session.clientAck = ackNum
                }
                val scaledWin = (rawWin shl session.clientWindowScale).coerceIn(1400, 4 * 1024 * 1024)
                session.clientWindow = scaledWin
                session.stateLock.notifyAll()
            }
            if (payloadLen > 0) {
                val expected = session.clientSeq
                if (seq == expected) {
                    val payload = pkt.copyOfRange(payloadOffset, payloadOffset + payloadLen)
                    session.clientSeq = (expected + payloadLen.toLong()) and 0xFFFFFFFFL
                    if (!session.uplinkQueue.offer(payload)) {
                        // Backpressure: don't ACK unqueued data so client retries cleanly
                        session.clientSeq = expected
                        return
                    }
                    sendTcpControl(session, flags = 0x10, payload = ByteArray(0))
                } else {
                    // Duplicate or out-of-order segment: re-ACK current expected sequence
                    sendTcpControl(session, flags = 0x10, payload = ByteArray(0))
                    return
                }
            }
            if (fin && !session.clientFin) {
                val expected = session.clientSeq
                val finSeq = (seq + payloadLen.toLong()) and 0xFFFFFFFFL
                if (finSeq == expected) {
                    session.clientFin = true
                    session.clientSeq = (expected + 1L) and 0xFFFFFFFFL
                    // Signal EOF sentinel to uplink writer so buffered writes flush before half-close
                    session.uplinkQueue.offer(ByteArray(0))
                    sendTcpControl(session, flags = 0x10, payload = ByteArray(0))
                }
            }
        }
    }

    private fun parseTcpWindowScale(pkt: ByteArray, optStart: Int, optEnd: Int): Int {
        var i = optStart
        val limit = minOf(optEnd, pkt.size)
        while (i < limit) {
            val kind = pkt[i].toInt() and 0xFF
            if (kind == 0) break // EOL
            if (kind == 1) { // NOP
                i++
                continue
            }
            if (i + 1 >= limit) break
            val len = pkt[i + 1].toInt() and 0xFF
            if (len < 2 || i + len > limit) break
            if (kind == 3 && len == 3) {
                return (pkt[i + 2].toInt() and 0xFF).coerceIn(0, 14)
            }
            i += len
        }
        return 0
    }

    private fun startTcpTunnel(session: TcpSession) {
        val settings = settingsProvider()
        val (countryCode, jwt, endpoint) = activeTokenProvider()
        val probeHost = probeHostProvider(countryCode)
        val trackedProtect: (Socket) -> Boolean = { sock ->
            val ok = protectSocket(sock)
            if (!ok && protectWarned.compareAndSet(false, true)) {
                onLog("ERROR", "VpnService.protect() returned false; tunnel sockets may loop")
            }
            ok
        }
        try {
            val conn = MozillaTunnelClient.openConnection(
                targetHost = session.dstHost,
                targetPort = session.dstPort,
                countryCode = countryCode,
                proxyPassJwt = jwt,
                accountEndpoint = endpoint,
                probeHost = probeHost,
                settings = settings,
                protectSocket = trackedProtect,
                onAuthError = onAuthError,
                onLog = onLog,
            )
            if (session.closed || !running.get()) {
                conn.closeQuietly()
                return
            }
            session.tunnel = conn
            session.connected.set(true)
            synchronized(session.stateLock) {
                val mss = (mtu - 40).coerceIn(512, 1400)
                session.clientAck = session.serverSeq
                sendTcpSynAck(session, mss)
                session.serverSeq = (session.serverSeq + 1L) and 0xFFFFFFFFL
            }

            // Dedicated ordered uplink writer preserves exact TCP byte ordering inside TLS streams
            // and batches immediately queued segments to cut TLS record overhead.
            val writer = Thread({
                try {
                    while (running.get() && !session.closed) {
                        var chunk = session.uplinkQueue.poll(1, TimeUnit.SECONDS) ?: continue
                        var eof = false
                        var sentBatch = 0L
                        while (true) {
                            if (chunk.isEmpty()) {
                                eof = true
                                break
                            }
                            conn.output.write(chunk)
                            sentBatch += chunk.size.toLong()
                            if (sentBatch >= 65536L) break
                            val next = session.uplinkQueue.poll() ?: break
                            chunk = next
                        }
                        if (sentBatch > 0L) {
                            conn.output.flush()
                            session.bytesOut.addAndGet(sentBatch)
                            onTraffic(0L, sentBatch, conn.direct)
                        }
                        if (eof) {
                            // Half-close marker from client FIN
                            if (conn.isMultiplexed) {
                                runCatching { conn.output.close() }
                            } else if (conn.direct) {
                                runCatching { conn.socket.shutdownOutput() }
                            }
                            break
                        }
                    }
                } catch (_: Throwable) {
                    closeTcpSession(session, sendRst = true)
                }
            }, "fxvpn-tun-up-${session.key.srcPort}").apply {
                isDaemon = true
                start()
            }
            session.writerThread = writer

            val mss = (mtu - 40).coerceIn(512, 1400)
            val buf = ByteArray(32768)
            while (running.get() && !session.closed) {
                val read = conn.input.read(buf)
                if (read <= 0) break
                var offset = 0
                while (offset < read && running.get() && !session.closed) {
                    synchronized(session.stateLock) {
                        if (session.closed) break
                        // Light pacing against client's advertised TCP receive window so kernel TUN queue never drops segments
                        val inFlight = ((session.serverSeq - session.clientAck) and 0xFFFFFFFFL)
                        val maxWindow = maxOf(session.clientWindow, 65535).toLong()
                        if (inFlight >= maxWindow * 2L) {
                            runCatching { session.stateLock.wait(12L) }
                        }
                        var burst = 0
                        while (offset < read && burst < 8 && !session.closed) {
                            val segLen = minOf(mss, read - offset)
                            val seg = buf.copyOfRange(offset, offset + segLen)
                            val flags = if (offset + segLen >= read) 0x18 else 0x10
                            sendTcpControl(session, flags = flags, payload = seg)
                            session.serverSeq = (session.serverSeq + segLen.toLong()) and 0xFFFFFFFFL
                            offset += segLen
                            burst++
                        }
                    }
                }
                session.bytesIn.addAndGet(read.toLong())
                onTraffic(read.toLong(), 0L, conn.direct)
            }
            if (!session.closed && running.get()) {
                synchronized(session.stateLock) {
                    if (!session.closed) {
                        sendTcpControl(session, flags = 0x11, payload = ByteArray(0))
                        session.serverSeq = (session.serverSeq + 1L) and 0xFFFFFFFFL
                    }
                }
            }
            val dur = ((System.currentTimeMillis() - session.startedAtMs) / 1000L).toInt().coerceAtLeast(0)
            onConnectionEvent(
                "${session.dstHost}:${session.dstPort}",
                "TUN",
                if (conn.direct) "direct" else "proxy",
                session.bytesIn.get(),
                session.bytesOut.get(),
                dur,
            )
            closeTcpSession(session, sendRst = false)
        } catch (t: Throwable) {
            val now = System.currentTimeMillis()
            if (now - lastTunnelErrLogAtMs.get() > 2_500L) {
                lastTunnelErrLogAtMs.set(now)
                onLog("ERROR", "TUN ${session.dstHost}:${session.dstPort} failed: ${t.message ?: t.javaClass.simpleName}")
            }
            closeTcpSession(session, sendRst = true)
            val dur = ((System.currentTimeMillis() - session.startedAtMs) / 1000L).toInt().coerceAtLeast(0)
            onConnectionEvent(
                "${session.dstHost}:${session.dstPort}",
                "TUN",
                "failed",
                session.bytesIn.get(),
                session.bytesOut.get(),
                dur,
            )
        }
    }

    private fun closeTcpSession(session: TcpSession, sendRst: Boolean) {
        synchronized(session.stateLock) {
            if (session.closed) return
            session.closed = true
            session.stateLock.notifyAll()
        }
        tcpSessions.remove(session.key)
        session.uplinkQueue.offer(ByteArray(0))
        if (sendRst && running.get()) {
            sendTcpControl(session, flags = 0x04, payload = ByteArray(0))
        }
        session.tunnel?.closeQuietly()
        session.tunnel = null
        session.writerThread?.interrupt()
        session.writerThread = null
    }

    private fun buildIcmpPortUnreachable(
        clientIp: Int,
        origDstIp: Int,
        origPkt: ByteArray,
        ihl: Int,
        totalLen: Int,
    ): ByteArray {
        val quotedLen = minOf(totalLen, ihl + 8)
        val icmpLen = 8 + quotedLen
        val outLen = 20 + icmpLen
        val pkt = ByteArray(outLen)
        writeIpv4Header(pkt, outLen, protocol = 1, srcIp = origDstIp, dstIp = clientIp)
        pkt[20] = 3 // Destination Unreachable
        pkt[21] = 3 // Port Unreachable
        writeUShort(pkt, 22, 0)
        writeInt(pkt, 24, 0)
        System.arraycopy(origPkt, 0, pkt, 28, quotedLen)
        val csum = ipChecksum(pkt, 20, icmpLen)
        writeUShort(pkt, 22, csum)
        return pkt
    }

    private fun sendTcpSynAck(session: TcpSession, mss: Int) {
        val options = byteArrayOf(
            0x02, 0x04,
            ((mss ushr 8) and 0xFF).toByte(),
            (mss and 0xFF).toByte(),
        )
        val tcpLen = 20 + options.size
        val totalLen = 20 + tcpLen
        val pkt = ByteArray(totalLen)
        writeIpv4Header(pkt, totalLen, protocol = 6, srcIp = session.key.dstIp, dstIp = session.key.srcIp)
        writeUShort(pkt, 20, session.key.dstPort)
        writeUShort(pkt, 22, session.key.srcPort)
        writeUInt(pkt, 24, session.serverSeq)
        writeUInt(pkt, 28, session.clientSeq)
        pkt[32] = ((tcpLen / 4) shl 4).toByte()
        pkt[33] = 0x12.toByte()
        writeUShort(pkt, 34, 65535)
        writeUShort(pkt, 36, 0)
        writeUShort(pkt, 38, 0)
        System.arraycopy(options, 0, pkt, 40, options.size)
        val csum = transportChecksum(session.key.dstIp, session.key.srcIp, 6, pkt, 20, tcpLen)
        writeUShort(pkt, 36, csum)
        writeToTun(pkt)
    }

    private fun sendTcpControl(session: TcpSession, flags: Int, payload: ByteArray) {
        val pkt = buildTcpIpv4Packet(
            srcIp = session.key.dstIp,
            dstIp = session.key.srcIp,
            srcPort = session.key.dstPort,
            dstPort = session.key.srcPort,
            seq = session.serverSeq,
            ack = session.clientSeq,
            flags = flags,
            payload = payload,
        )
        writeToTun(pkt)
    }

    private fun writeToTun(pkt: ByteArray) {
        if (!running.get()) return
        val out = tunOut ?: return
        synchronized(tunWriteLock) {
            runCatching {
                out.write(pkt)
            }
        }
    }

    private fun buildUdpIpv4Packet(
        srcIp: Int,
        dstIp: Int,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray,
    ): ByteArray {
        val udpLen = 8 + payload.size
        val totalLen = 20 + udpLen
        val pkt = ByteArray(totalLen)
        writeIpv4Header(pkt, totalLen, protocol = 17, srcIp = srcIp, dstIp = dstIp)
        writeUShort(pkt, 20, srcPort)
        writeUShort(pkt, 22, dstPort)
        writeUShort(pkt, 24, udpLen)
        writeUShort(pkt, 26, 0)
        System.arraycopy(payload, 0, pkt, 28, payload.size)
        val csum = transportChecksum(srcIp, dstIp, 17, pkt, 20, udpLen)
        writeUShort(pkt, 26, if (csum == 0) 0xFFFF else csum)
        return pkt
    }

    private fun buildTcpIpv4Packet(
        srcIp: Int,
        dstIp: Int,
        srcPort: Int,
        dstPort: Int,
        seq: Long,
        ack: Long,
        flags: Int,
        payload: ByteArray,
    ): ByteArray {
        val tcpLen = 20 + payload.size
        val totalLen = 20 + tcpLen
        val pkt = ByteArray(totalLen)
        writeIpv4Header(pkt, totalLen, protocol = 6, srcIp = srcIp, dstIp = dstIp)
        writeUShort(pkt, 20, srcPort)
        writeUShort(pkt, 22, dstPort)
        writeUInt(pkt, 24, seq)
        writeUInt(pkt, 28, ack)
        pkt[32] = 0x50.toByte()
        pkt[33] = (flags and 0xFF).toByte()
        writeUShort(pkt, 34, 65535)
        writeUShort(pkt, 36, 0)
        writeUShort(pkt, 38, 0)
        if (payload.isNotEmpty()) {
            System.arraycopy(payload, 0, pkt, 40, payload.size)
        }
        val csum = transportChecksum(srcIp, dstIp, 6, pkt, 20, tcpLen)
        writeUShort(pkt, 36, csum)
        return pkt
    }

    private fun writeIpv4Header(pkt: ByteArray, totalLen: Int, protocol: Int, srcIp: Int, dstIp: Int) {
        pkt[0] = 0x45.toByte()
        pkt[1] = 0x00
        writeUShort(pkt, 2, totalLen)
        writeUShort(pkt, 4, ipIdCounter.getAndIncrement() and 0xFFFF)
        writeUShort(pkt, 6, 0x4000)
        pkt[8] = 64.toByte()
        pkt[9] = protocol.toByte()
        writeUShort(pkt, 10, 0)
        writeInt(pkt, 12, srcIp)
        writeInt(pkt, 16, dstIp)
        val csum = ipChecksum(pkt, 0, 20)
        writeUShort(pkt, 10, csum)
    }

    private fun ipChecksum(buf: ByteArray, offset: Int, len: Int): Int {
        var sum = 0L
        var i = offset
        while (i < offset + len - 1) {
            sum += ((buf[i].toInt() and 0xFF) shl 8) or (buf[i + 1].toInt() and 0xFF)
            i += 2
        }
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFFL) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFFL).toInt()
    }

    private fun transportChecksum(
        srcIp: Int,
        dstIp: Int,
        protocol: Int,
        buf: ByteArray,
        offset: Int,
        len: Int,
    ): Int {
        var sum = 0L
        sum += (srcIp ushr 16) and 0xFFFF
        sum += srcIp and 0xFFFF
        sum += (dstIp ushr 16) and 0xFFFF
        sum += dstIp and 0xFFFF
        sum += protocol and 0xFF
        sum += len and 0xFFFF

        var i = offset
        var rem = len
        while (rem > 1) {
            sum += ((buf[i].toInt() and 0xFF) shl 8) or (buf[i + 1].toInt() and 0xFF)
            i += 2
            rem -= 2
        }
        if (rem > 0) {
            sum += (buf[i].toInt() and 0xFF) shl 8
        }
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFFL) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFFL).toInt()
    }

    private fun readUShort(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    private fun writeUShort(b: ByteArray, off: Int, v: Int) {
        b[off] = ((v ushr 8) and 0xFF).toByte()
        b[off + 1] = (v and 0xFF).toByte()
    }

    private fun readInt(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or
            ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or
            (b[off + 3].toInt() and 0xFF)

    private fun readUInt(b: ByteArray, off: Int): Long = readInt(b, off).toLong() and 0xFFFFFFFFL

    private fun writeInt(b: ByteArray, off: Int, v: Int) {
        b[off] = ((v ushr 24) and 0xFF).toByte()
        b[off + 1] = ((v ushr 16) and 0xFF).toByte()
        b[off + 2] = ((v ushr 8) and 0xFF).toByte()
        b[off + 3] = (v and 0xFF).toByte()
    }

    private fun writeUInt(b: ByteArray, off: Int, v: Long) = writeInt(b, off, v.toInt())

    private fun intToBytes(v: Int): ByteArray = byteArrayOf(
        ((v ushr 24) and 0xFF).toByte(),
        ((v ushr 16) and 0xFF).toByte(),
        ((v ushr 8) and 0xFF).toByte(),
        (v and 0xFF).toByte(),
    )

    private fun formatIp(ip: Int): String =
        "${(ip ushr 24) and 0xFF}.${(ip ushr 16) and 0xFF}.${(ip ushr 8) and 0xFF}.${ip and 0xFF}"
}
