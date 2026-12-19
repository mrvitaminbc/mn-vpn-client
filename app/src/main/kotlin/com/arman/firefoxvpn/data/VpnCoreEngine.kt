package com.arman.firefoxvpn.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.arman.firefoxvpn.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object VpnCoreEngine {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var initialized = false
    private lateinit var storeDir: File

    @Volatile
    private var socketProtectorTcp: (Socket) -> Boolean = { true }

    @Volatile
    private var socketProtectorUdp: (DatagramSocket) -> Boolean = { true }

    private var localProxyServer: LocalProxyServer? = null
    private var connectJob: Job? = null
    private var tickerJob: Job? = null
    private var tokenMaintenanceJob: Job? = null
    private var reconnectJob: Job? = null
    private var delayTestJob: Job? = null

    private val windowInBytes = AtomicLong(0L)
    private val windowOutBytes = AtomicLong(0L)
    private val sessionInBytes = AtomicLong(0L)
    private val sessionOutBytes = AtomicLong(0L)
    private val logSeq = AtomicLong(0L)
    private val reconnectAttempt = AtomicLong(0L)
    private val sessionEpoch = AtomicLong(0L)
    private val lastUsageSaveAtMs = AtomicLong(0L)
    private val authRefreshInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    private val lastAuthRefreshAtMs = AtomicLong(0L)

    private val _coreSettings = MutableStateFlow(CoreSettings())
    val coreSettings: StateFlow<CoreSettings> = _coreSettings.asStateFlow()

    private val _appSettings = MutableStateFlow(AppSettingsData())
    val appSettings: StateFlow<AppSettingsData> = _appSettings.asStateFlow()

    private val _appRouting = MutableStateFlow(AppRoutingConfig())
    val appRouting: StateFlow<AppRoutingConfig> = _appRouting.asStateFlow()

    private val _accounts = MutableStateFlow<List<Account>>(emptyList())
    val accounts: StateFlow<List<Account>> = _accounts.asStateFlow()

    private val _locations = MutableStateFlow(defaultMozillaLocations())
    val locations: StateFlow<List<Location>> = _locations.asStateFlow()

    private val _delayProgress = MutableStateFlow(DelayTestProgress())
    val delayProgress: StateFlow<DelayTestProgress> = _delayProgress.asStateFlow()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    private val _connections = MutableStateFlow<List<ConnectionRecord>>(emptyList())
    val connections: StateFlow<List<ConnectionRecord>> = _connections.asStateFlow()

    private val _usage = MutableStateFlow(DataUsage())
    val usage: StateFlow<DataUsage> = _usage.asStateFlow()

    private val _warpInfo = MutableStateFlow(WarpInfo())
    val warpInfo: StateFlow<WarpInfo> = _warpInfo.asStateFlow()

    private val _routingInfo = MutableStateFlow(RoutingInfo(sources = defaultRoutingSources()))
    val routingInfo: StateFlow<RoutingInfo> = _routingInfo.asStateFlow()

    private val _networkAvailable = MutableStateFlow(true)
    val networkAvailable: StateFlow<Boolean> = _networkAvailable.asStateFlow()

    private val _firstRunSuggestedRegion = MutableStateFlow("ir")
    val firstRunSuggestedRegion: StateFlow<String> = _firstRunSuggestedRegion.asStateFlow()

    private val _status = MutableStateFlow(CoreStatus())
    val status: StateFlow<CoreStatus> = _status.asStateFlow()

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            storeDir = File(context.applicationContext.filesDir, "fxvpn_state").apply { mkdirs() }
            loadPersistedState()
            val country = runCatching { Locale.getDefault().country.lowercase(Locale.US) }.getOrDefault("")
            if (country in setOf("ir", "cn", "ru", "af", "tr", "id", "br")) {
                _firstRunSuggestedRegion.value = country
            }
            syncAccountStatus()
            startRateTicker()
            initialized = true
            appendLog("INFO", "FX VPN core initialized")
            engineScope.launch {
                refreshLocationsFromMozilla()
            }
        }
    }

    fun attachSocketProtector(protectTcp: (Socket) -> Boolean, protectUdp: (DatagramSocket) -> Boolean) {
        socketProtectorTcp = protectTcp
        socketProtectorUdp = protectUdp
    }

    fun detachSocketProtector() {
        socketProtectorTcp = { true }
        socketProtectorUdp = { true }
    }

    fun setNetworkAvailable(available: Boolean) {
        _networkAvailable.value = available
        if (!available && _status.value.powerOn) {
            _status.update {
                it.copy(
                    state = EngineState(
                        phase = Phase.WAITING,
                        code = StateCode.WAITING_FOR_NETWORK,
                        message = "Waiting for network",
                    ),
                )
            }
        } else if (available && _status.value.powerOn && _status.value.state.phase == Phase.WAITING) {
            setPowerOn(true)
        }
    }

    fun setPowerOn(on: Boolean) {
        if (!on) {
            sessionEpoch.incrementAndGet()
            connectJob?.cancel()
            connectJob = null
            reconnectJob?.cancel()
            reconnectJob = null
            tokenMaintenanceJob?.cancel()
            tokenMaintenanceJob = null
            reconnectAttempt.set(0L)
            localProxyServer?.stop()
            localProxyServer = null
            MozillaTunnelClient.closeAllPooledSessions()
            sessionInBytes.set(0L)
            sessionOutBytes.set(0L)
            windowInBytes.set(0L)
            windowOutBytes.set(0L)
            saveUsage(force = true)
            _status.update {
                it.copy(
                    powerOn = false,
                    connectPending = false,
                    connectFailure = "",
                    state = EngineState(phase = Phase.OFF),
                    proxy = it.proxy.copy(
                        running = false,
                        active = false,
                        rateIn = 0L,
                        rateOut = 0L,
                        bytesIn = 0L,
                        bytesOut = 0L,
                    ),
                    exit = null,
                    exitMismatch = null,
                )
            }
            appendLog("INFO", "VPN disconnected")
            return
        }

        val allAccounts = _accounts.value
        if (allAccounts.isEmpty() && !_coreSettings.value.networkWarpOnly) {
            _status.update {
                it.copy(
                    powerOn = true,
                    connectPending = false,
                    state = EngineState(phase = Phase.WAITING, code = StateCode.NO_ACCOUNTS),
                )
            }
            return
        }
        val active = ensureActiveAccount()
        if (active == null && !_coreSettings.value.networkWarpOnly) {
            _status.update {
                it.copy(
                    powerOn = true,
                    connectPending = false,
                    state = EngineState(phase = Phase.WAITING, code = StateCode.NO_USABLE_ACCOUNT),
                )
            }
            return
        }
        if (!_networkAvailable.value) {
            _status.update {
                it.copy(
                    powerOn = true,
                    connectPending = false,
                    state = EngineState(phase = Phase.WAITING, code = StateCode.WAITING_FOR_NETWORK),
                )
            }
            return
        }

        connectJob?.cancel()
        reconnectJob?.cancel()
        reconnectJob = null
        val epoch = sessionEpoch.incrementAndGet()
        _status.update {
            it.copy(
                powerOn = true,
                connectPending = true,
                connectFailure = "",
                state = EngineState(phase = Phase.STARTING),
            )
        }

        connectJob = engineScope.launch {
            startEngineInternal(epoch)
        }
    }

    private suspend fun startEngineInternal(epoch: Long) = withContext(Dispatchers.IO) {
        fun isCurrentSession(): Boolean =
            isActive && sessionEpoch.get() == epoch && _status.value.powerOn

        val settings = _coreSettings.value
        val active = ensureActiveAccount()

        if (active != null && MozillaFpnClient.isJwtExpiringSoon(active.proxyPassJwt, bufferSeconds = 120L)) {
            _status.update {
                it.copy(
                    connectPending = true,
                    state = EngineState(phase = Phase.STARTING, message = "Refreshing credentials…"),
                )
            }
            val result = refreshAccountTokenInternal(active.id)
            if (!isCurrentSession()) return@withContext
            val latestJwt = ensureActiveAccount()?.proxyPassJwt.orEmpty()
            val jwtStillUsable = latestJwt.isNotEmpty() && !MozillaFpnClient.isJwtExpiringSoon(latestJwt, bufferSeconds = 0L)
            if (result == TokenRefreshResult.SESSION_REVOKED && !settings.networkWarpOnly) {
                val msg = "Firefox account session expired. Please sign in again."
                appendLog("ERROR", msg)
                _status.update {
                    it.copy(
                        powerOn = false,
                        connectPending = false,
                        connectFailure = msg,
                        state = EngineState(phase = Phase.ERROR, code = FailureCode.SIGN_IN, message = msg),
                        proxy = it.proxy.copy(running = false, active = false),
                    )
                }
                return@withContext
            }
            if (result != TokenRefreshResult.REFRESHED && !jwtStillUsable && latestJwt.isEmpty() && !settings.networkWarpOnly) {
                val msg = "Could not obtain Mozilla ProxyPass token. Check your connection and try again."
                appendLog("ERROR", msg)
                _status.update {
                    it.copy(
                        powerOn = false,
                        connectPending = false,
                        connectFailure = msg,
                        state = EngineState(phase = Phase.ERROR, code = FailureCode.UNREACHABLE, message = msg),
                        proxy = it.proxy.copy(running = false, active = false),
                    )
                }
                return@withContext
            }
        }

        if (!isCurrentSession()) return@withContext
        val readyAccount = ensureActiveAccount()
        if ((readyAccount == null || readyAccount.proxyPassJwt.isEmpty()) && !settings.networkWarpOnly) {
            val msg = "Missing Mozilla ProxyPass token. Please sign in again."
            appendLog("ERROR", msg)
            _status.update {
                it.copy(
                    powerOn = false,
                    connectPending = false,
                    connectFailure = msg,
                    state = EngineState(phase = Phase.ERROR, code = StateCode.NO_USABLE_ACCOUNT, message = msg),
                    proxy = it.proxy.copy(running = false, active = false),
                )
            }
            return@withContext
        }

        if (localProxyServer == null) {
            val srv = LocalProxyServer(
                listenAddress = settings.proxyListen,
                usernameProvider = { _coreSettings.value.proxyUsername },
                passwordProvider = { _coreSettings.value.proxyPassword },
                settingsProvider = { _coreSettings.value },
                activeTokenProvider = ::activeTunnelCredentials,
                probeHostProvider = ::probeHostFor,
                protectSocket = { socketProtectorTcp(it) },
                onTraffic = ::recordTrafficFromEngine,
                onConnectionEvent = ::recordConnectionEvent,
                onAuthError = ::onTunnelAuthRejected,
                onLog = ::appendLog,
            )
            val res = srv.start()
            if (res.isFailure) {
                val msg = res.exceptionOrNull()?.message ?: "Could not bind ${settings.proxyListen}"
                appendLog("ERROR", "Proxy bind failed: $msg")
                _status.update {
                    it.copy(
                        powerOn = false,
                        connectPending = false,
                        connectFailure = msg,
                        state = EngineState(phase = Phase.ERROR, code = StateCode.PORT_IN_USE, message = msg),
                        proxy = it.proxy.copy(running = false, active = false),
                    )
                }
                return@withContext
            }
            localProxyServer = srv
        }

        if (!isCurrentSession()) return@withContext

        val currentStatus = _status.value
        val selCode = currentStatus.selection.ifEmpty {
            _locations.value.filter { it.latencyMs != null }.minByOrNull { it.latencyMs!! }?.code ?: "us"
        }
        val selName = currentStatus.selectionName.ifEmpty {
            _locations.value.firstOrNull { it.code.equals(selCode, true) }?.name ?: selCode.uppercase(Locale.US)
        }
        val probeTarget = probeHostFor(selCode).ifEmpty { "$selCode.m1.fastly-masque.net:${MozillaFpnClient.DEFAULT_PROXY_PORT}" }

        _status.update {
            it.copy(
                powerOn = true,
                connectPending = true,
                connectFailure = "",
                state = EngineState(phase = Phase.STARTING, message = "Testing $probeTarget…"),
                proxy = it.proxy.copy(
                    running = true,
                    active = false,
                    listen = localProxyServer?.boundListenAddress ?: settings.proxyListen,
                    countryCode = selCode.uppercase(Locale.US),
                    countryName = selName,
                    viaWarp = settings.networkWarpOnly || settings.networkWarpAlways,
                ),
            )
        }
        appendLog("INFO", "Probing Mozilla Fastly edge for ${selCode.uppercase(Locale.US)} ($probeTarget)…")

        // Verify real tunnel reachability BEFORE declaring Phase.RUNNING (Connected)!
        val test = testConnection()
        if (!isCurrentSession()) return@withContext

        if (!test.ok) {
            val errMsg = test.error.ifEmpty { "Could not reach Mozilla Fastly proxy ($probeTarget)" }
            appendLog("ERROR", "Connection failed: $errMsg")
            localProxyServer?.stop()
            localProxyServer = null
            MozillaTunnelClient.closeAllPooledSessions()
            _status.update {
                it.copy(
                    powerOn = false,
                    connectPending = false,
                    connectFailure = errMsg,
                    state = EngineState(
                        phase = Phase.ERROR,
                        code = test.errorCode.ifEmpty { FailureCode.UNREACHABLE },
                        message = errMsg,
                    ),
                    proxy = it.proxy.copy(running = false, active = false, wakeError = errMsg, wakeErrorCode = test.errorCode),
                )
            }
            return@withContext
        }

        val now = System.currentTimeMillis()
        reconnectAttempt.set(0L)
        _status.update {
            it.copy(
                powerOn = true,
                connectPending = false,
                connectFailure = "",
                state = EngineState(phase = Phase.RUNNING, sinceMs = now),
                proxy = it.proxy.copy(
                    running = true,
                    active = true,
                    listen = localProxyServer?.boundListenAddress ?: settings.proxyListen,
                    countryCode = selCode.uppercase(Locale.US),
                    countryName = selName,
                    locationLatencyMs = test.latencyMs,
                    viaWarp = settings.networkWarpOnly || settings.networkWarpAlways,
                    wakeError = "",
                ),
            )
        }
        appendLog("INFO", "Connected to Mozilla edge (${selCode.uppercase(Locale.US)}) — ${test.latencyMs}ms")
        startTokenMaintenanceLoop()

        if (_appSettings.value.showPublicIp) {
            launch {
                val (cc, jwt, endpoint) = activeTunnelCredentials()
                val exit = MozillaTunnelClient.fetchExitIpThroughTunnel(
                    countryCode = cc,
                    proxyPassJwt = jwt,
                    accountEndpoint = endpoint,
                    probeHost = probeHostFor(cc),
                    settings = _coreSettings.value,
                    protectSocket = { socketProtectorTcp(it) },
                )
                if (exit != null && _status.value.state.phase == Phase.RUNNING) {
                    val chosen = _status.value.selection
                    val mismatch = if (chosen.length == 2 && !chosen.equals(exit.countryCode, true)) {
                        ExitMismatch(
                            exitCountryCode = exit.countryCode,
                            exitCountryName = exit.countryName,
                            chosenCountryCode = chosen.uppercase(Locale.US),
                            chosenCountryName = _status.value.selectionName,
                        )
                    } else null
                    _status.update { it.copy(exit = exit, exitMismatch = mismatch) }
                }
            }
        }
    }

    private fun startTokenMaintenanceLoop() {
        tokenMaintenanceJob?.cancel()
        tokenMaintenanceJob = engineScope.launch {
            while (isActive && _status.value.powerOn) {
                delay(14 * 60_000L)
                if (!_status.value.powerOn) break
                val active = _accounts.value.firstOrNull { it.active && it.enabled } ?: continue
                refreshAccountTokenInternal(active.id)
            }
        }
    }

    private fun scheduleAutoReconnect() {
        if (!_status.value.powerOn || !_networkAvailable.value) return
        if (reconnectJob?.isActive == true) return
        val attempt = reconnectAttempt.incrementAndGet().toInt()
        if (attempt > 3) {
            _status.update {
                it.copy(
                    connectPending = false,
                    state = EngineState(phase = Phase.ERROR, code = FailureCode.UNREACHABLE, message = "Reconnect attempts exhausted"),
                )
            }
            return
        }
        val delayMs = (1500L shl (attempt - 1)).coerceAtMost(10_000L)
        appendLog("WARN", "Auto-reconnect attempt #$attempt in ${delayMs}ms")
        _status.update {
            it.copy(
                connectPending = true,
                state = EngineState(phase = Phase.STARTING, message = "Reconnecting…"),
            )
        }
        val epoch = sessionEpoch.get()
        reconnectJob = engineScope.launch {
            delay(delayMs)
            if (sessionEpoch.get() == epoch && _status.value.powerOn && _networkAvailable.value) {
                MozillaTunnelClient.closeAllPooledSessions()
                startEngineInternal(epoch)
            }
        }
    }

    fun activeTunnelCredentials(): Triple<String, String, String> {
        val sel = _status.value.selection.trim().lowercase(Locale.US)
        val cc = when {
            sel.length == 2 -> sel
            sel == "fastest" -> _locations.value.filter { it.latencyMs != null }.minByOrNull { it.latencyMs!! }?.code ?: "us"
            else -> "us"
        }
        val acc = _accounts.value.firstOrNull { it.active && it.enabled }
            ?: _accounts.value.firstOrNull { it.enabled }
        return Triple(cc, acc?.proxyPassJwt.orEmpty(), acc?.proxyEndpoint.orEmpty())
    }

    fun probeHostFor(countryCode: String): String {
        val cc = countryCode.trim().lowercase(Locale.US)
        val loc = _locations.value.firstOrNull { it.code.equals(cc, ignoreCase = true) }
        val raw = loc?.probeHost.orEmpty().trim()
        if (raw.isNotEmpty() && !raw.contains("protected.firefox.com", ignoreCase = true)) {
            return raw
        }
        return if (cc.length == 2) "$cc.m1.fastly-masque.net:${MozillaFpnClient.DEFAULT_PROXY_PORT}"
        else "${MozillaFpnClient.DEFAULT_PROXY_HOST}:${MozillaFpnClient.DEFAULT_PROXY_PORT}"
    }

    private suspend fun refreshLocationsFromMozilla() = withContext(Dispatchers.IO) {
        val fetched = runCatching { MozillaFpnClient.fetchServerList(_coreSettings.value) }.getOrDefault(emptyList())
        if (fetched.isNotEmpty()) {
            val existingByCode = _locations.value.associateBy { it.code.lowercase(Locale.US) }
            val merged = fetched.map { loc ->
                val prev = existingByCode[loc.code.lowercase(Locale.US)]
                if (prev != null) loc.copy(latencyMs = prev.latencyMs, reachable = prev.reachable, testedAtMs = prev.testedAtMs)
                else loc
            }
            _locations.value = merged
            appendLog("INFO", "Loaded ${merged.size} servers from Mozilla Remote Settings")
        }
    }

    fun recordTrafficFromEngine(bytesIn: Long, bytesOut: Long, direct: Boolean) {
        if (bytesIn <= 0L && bytesOut <= 0L) return
        if (!direct) {
            windowInBytes.addAndGet(bytesIn)
            windowOutBytes.addAndGet(bytesOut)
            val sIn = sessionInBytes.addAndGet(bytesIn)
            val sOut = sessionOutBytes.addAndGet(bytesOut)
            _status.update {
                it.copy(proxy = it.proxy.copy(bytesIn = sIn, bytesOut = sOut))
            }
        }

        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        _usage.update { u ->
            val updatedDays = u.days.toMutableList()
            val idx = updatedDays.indexOfFirst { it.date == today }
            val currentDay = if (idx >= 0) updatedDays[idx] else UsageDay(date = today)
            val nextDay = if (direct) {
                currentDay.copy(
                    directDown = currentDay.directDown + bytesIn,
                    directUp = currentDay.directUp + bytesOut,
                )
            } else {
                currentDay.copy(
                    vpnDown = currentDay.vpnDown + bytesIn,
                    vpnUp = currentDay.vpnUp + bytesOut,
                )
            }
            if (idx >= 0) updatedDays[idx] = nextDay else updatedDays.add(0, nextDay)
            if (direct) {
                u.copy(
                    directDown = u.directDown + bytesIn,
                    directUp = u.directUp + bytesOut,
                    days = updatedDays.take(60),
                )
            } else {
                u.copy(
                    vpnDown = u.vpnDown + bytesIn,
                    vpnUp = u.vpnUp + bytesOut,
                    days = updatedDays.take(60),
                )
            }
        }
        saveUsage()
    }

    fun recordConnectionEvent(
        destination: String,
        inbound: String,
        route: String,
        bytesIn: Long,
        bytesOut: Long,
        durationSec: Int,
    ) {
        val rec = ConnectionRecord(
            id = UUID.randomUUID().toString(),
            startedAtMs = System.currentTimeMillis(),
            destination = destination,
            inbound = inbound,
            protocol = "TCP",
            route = route,
            bytesIn = bytesIn,
            bytesOut = bytesOut,
            open = false,
            durationSec = durationSec,
        )
        _connections.update { (listOf(rec) + it).take(200) }
    }

    private enum class TokenRefreshResult {
        REFRESHED,
        TRANSIENT_ERROR,
        SESSION_REVOKED,
    }

    fun onTunnelAuthRejected(httpCode: Int) {
        if (httpCode == 403) {
            // Single-stream 403 can be a destination block from Fastly, not an expired account session
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastAuthRefreshAtMs.get() < 12_000L) return
        if (!authRefreshInFlight.compareAndSet(false, true)) return
        lastAuthRefreshAtMs.set(now)
        appendLog("WARN", "Mozilla edge returned HTTP $httpCode; refreshing credentials")
        engineScope.launch {
            try {
                val active = _accounts.value.firstOrNull { it.active } ?: return@launch
                if (httpCode == 429) {
                    _accounts.update { list ->
                        list.map {
                            if (it.id == active.id) it.copy(state = "unavailable", reason = "quota") else it
                        }
                    }
                    ensureActiveAccount()
                    syncAccountStatus()
                    saveAccounts()
                    scheduleAutoReconnect()
                    return@launch
                }
                when (refreshAccountTokenInternal(active.id)) {
                    TokenRefreshResult.REFRESHED -> {
                        appendLog("INFO", "Refreshed Mozilla credentials successfully")
                        MozillaTunnelClient.closeAllPooledSessions()
                        scheduleAutoReconnect()
                    }
                    TokenRefreshResult.SESSION_REVOKED -> {
                        // Only mark needs_signin when Mozilla explicitly confirms the session/refresh tokens are revoked
                        appendLog("ERROR", "Mozilla explicitly rejected account credentials; sign in again required")
                        _accounts.update { list ->
                            list.map {
                                if (it.id == active.id) it.copy(state = "needs_signin", active = false) else it
                            }
                        }
                        ensureActiveAccount()
                        syncAccountStatus()
                        saveAccounts()
                    }
                    TokenRefreshResult.TRANSIENT_ERROR -> {
                        appendLog("WARN", "Credential refresh hit transient error; keeping account signed in")
                        scheduleAutoReconnect()
                    }
                }
            } finally {
                authRefreshInFlight.set(false)
            }
        }
    }

    fun appendLog(level: String, message: String) {
        if (level == "DEBUG" && !_coreSettings.value.proxyVerboseLogs) return
        val entry = LogEntry(
            seq = logSeq.incrementAndGet(),
            timestampMs = System.currentTimeMillis(),
            level = level,
            message = message,
        )
        _logs.update { (it + entry).takeLast(400) }
    }

    private fun startRateTicker() {
        tickerJob?.cancel()
        tickerJob = engineScope.launch {
            while (isActive) {
                delay(1000L)
                val rIn = windowInBytes.getAndSet(0L)
                val rOut = windowOutBytes.getAndSet(0L)
                if (_status.value.proxy.rateIn != rIn || _status.value.proxy.rateOut != rOut) {
                    _status.update {
                        it.copy(proxy = it.proxy.copy(rateIn = rIn, rateOut = rOut))
                    }
                }
            }
        }
    }

    suspend fun testConnection(): ConnectionTest = withContext(Dispatchers.IO) {
        val (cc, jwt, endpoint) = activeTunnelCredentials()
        val probeHost = probeHostFor(cc)
        val t0 = System.currentTimeMillis()
        var proxyLabel = probeHost
        val res = runCatching {
            val conn = MozillaTunnelClient.openConnection(
                targetHost = "detectportal.firefox.com",
                targetPort = 80,
                countryCode = cc,
                proxyPassJwt = jwt,
                accountEndpoint = endpoint,
                probeHost = probeHost,
                settings = _coreSettings.value,
                protectSocket = { socketProtectorTcp(it) },
                onAuthError = ::onTunnelAuthRejected,
                onLog = ::appendLog,
            )
            proxyLabel = conn.proxyLabel.ifEmpty { probeHost }
            conn.use { c ->
                runCatching { c.socket.soTimeout = 10_000 }
                c.output.write("GET /success.txt HTTP/1.1\r\nHost: detectportal.firefox.com\r\nConnection: close\r\n\r\n".toByteArray())
                c.output.flush()
                val reply = ByteArray(256)
                val n = c.input.read(reply)
                if (n <= 0) error("Empty response from detectportal.firefox.com")
                val head = String(reply, 0, n, Charsets.US_ASCII)
                if (!head.contains("200") && !head.contains("success")) {
                    error("Unexpected tunnel reply: ${head.lineSequence().firstOrNull().orEmpty()}")
                }
            }
        }
        val latency = (System.currentTimeMillis() - t0).toInt().coerceAtLeast(1)
        val test = if (res.isSuccess) {
            appendLog("INFO", "Tunnel check OK via $proxyLabel (${latency}ms)")
            ConnectionTest(ok = true, latencyMs = latency, atMs = System.currentTimeMillis())
        } else {
            val msg = res.exceptionOrNull()?.message ?: "Connection failed"
            appendLog("ERROR", "Tunnel check failed ($proxyLabel): $msg")
            ConnectionTest(ok = false, latencyMs = 0, error = msg, errorCode = FailureCode.UNREACHABLE, atMs = System.currentTimeMillis())
        }
        if (test.ok) {
            val now = System.currentTimeMillis()
            _locations.update { list ->
                list.map {
                    if (it.code.equals(cc, ignoreCase = true)) it.copy(latencyMs = latency, reachable = true, testedAtMs = now)
                    else it
                }
            }
        }
        _status.update {
            it.copy(
                lastTest = test,
                proxy = it.proxy.copy(locationLatencyMs = if (test.ok) latency else it.proxy.locationLatencyMs),
            )
        }
        test
    }

    fun selectLocation(code: String, name: String) {
        MozillaTunnelClient.closeAllPooledSessions()
        _status.update {
            it.copy(
                selection = code,
                selectionName = name,
                proxy = it.proxy.copy(
                    countryCode = code.uppercase(Locale.US),
                    countryName = name,
                ),
            )
        }
        saveSelection(code, name)
        if (_status.value.powerOn) {
            engineScope.launch {
                runCatching { testConnection() }
            }
        }
    }

    fun startDelayTest() {
        if (_delayProgress.value.running) return
        delayTestJob?.cancel()
        delayTestJob = engineScope.launch {
            refreshLocationsFromMozilla()
            val list = _locations.value
            _delayProgress.value = DelayTestProgress(running = true, done = 0, total = list.size, answered = 0)
            var answered = 0
            var firstErr = ""
            list.forEachIndexed { idx, loc ->
                if (!isActive) return@launch
                val primary = MozillaTunnelClient.parseEndpoint(loc.probeHost)
                    ?: ProxyEndpoint("${loc.code.lowercase(Locale.US)}.m1.fastly-masque.net", MozillaFpnClient.DEFAULT_PROXY_PORT)
                val fallback = if (primary.port != 443) ProxyEndpoint(primary.host, 443) else null
                var ms: Int? = MozillaTunnelClient.probeEndpoint(primary, _coreSettings.value, { socketProtectorTcp(it) }, timeoutMs = 4_000)
                if (ms == null && fallback != null) {
                    ms = MozillaTunnelClient.probeEndpoint(fallback, _coreSettings.value, { socketProtectorTcp(it) }, timeoutMs = 4_000)
                }
                if (ms == null && firstErr.isEmpty()) {
                    firstErr = runCatching {
                        MozillaTunnelClient.openProtectedTcp(primary.host, primary.port, _coreSettings.value, { socketProtectorTcp(it) }, timeoutMs = 2_500).close()
                        ""
                    }.getOrElse { it.message ?: it.javaClass.simpleName }
                }
                if (ms != null) answered++
                val now = System.currentTimeMillis()
                _locations.update { cur ->
                    cur.map {
                        if (it.code == loc.code) it.copy(latencyMs = ms, reachable = ms != null, testedAtMs = now) else it
                    }
                }
                _delayProgress.value = DelayTestProgress(
                    running = true,
                    done = idx + 1,
                    total = list.size,
                    answered = answered,
                    lastTestedAtMs = now,
                )
            }
            if (answered == 0) {
                appendLog("WARN", "Ping test: 0/${list.size} Fastly MASQUE servers answered (${firstErr.ifEmpty { "timeout" }})")
            } else {
                appendLog("INFO", "Ping test: $answered/${list.size} servers answered")
            }
            _delayProgress.update {
                it.copy(
                    running = false,
                    noAnswerReason = if (answered == 0) "plain" else "",
                )
            }
        }
    }

    fun stopDelayTest() {
        delayTestJob?.cancel()
        _delayProgress.update { it.copy(running = false) }
    }

    fun completeWelcome(language: String, region: String) {
        updateAppSettings { it.copy(language = language, welcomeDone = true) }
        updateCoreSettings { it.copy(routingRegion = region) }
    }

    fun updateAppSettings(transform: (AppSettingsData) -> AppSettingsData) {
        _appSettings.update(transform)
        saveAppSettings()
    }

    fun updateCoreSettings(transform: (CoreSettings) -> CoreSettings) {
        val before = _coreSettings.value
        val after = transform(before)
        _coreSettings.value = after
        saveCoreSettings()
        if (before.networkTransport != after.networkTransport ||
            before.networkMuxEnabled != after.networkMuxEnabled ||
            before.networkTlsVersion != after.networkTlsVersion ||
            before.networkTlsFragment != after.networkTlsFragment ||
            before.networkUpstreamProxy != after.networkUpstreamProxy
        ) {
            MozillaTunnelClient.closeAllPooledSessions()
        }
        _status.update {
            it.copy(
                warpOnly = after.networkWarpOnly,
                switchThresholdPercent = after.accountsSwitchThresholdPercent,
            )
        }
        _warpInfo.update {
            it.copy(
                on = after.networkWarpEnabled,
                always = after.networkWarpAlways,
                only = after.networkWarpOnly,
                activeSni = after.networkWarpSni,
            )
        }
    }

    fun resetConnectionSettings() {
        _coreSettings.value = CoreSettings()
        saveCoreSettings()
    }

    fun setConnectionMode(mode: String) {
        updateAppRouting { it.copy(connectionMode = mode) }
    }

    fun setRoutingEnabled(enabled: Boolean) {
        updateAppRouting { it.copy(routingEnabled = enabled) }
    }

    fun setShowSpeedInNotification(on: Boolean) {
        updateAppRouting { it.copy(showSpeed = on) }
    }

    fun updateAppRouting(transform: (AppRoutingConfig) -> AppRoutingConfig) {
        _appRouting.update(transform)
        saveAppRouting()
    }

    suspend fun loadInstalledApps(context: Context): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val pkgs = pm.getInstalledApplications(PackageManager.GET_META_DATA)
        pkgs.filter { it.packageName != context.packageName }
            .map { info ->
                val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val label = runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(info.packageName)
                InstalledAppInfo(
                    packageName = info.packageName,
                    label = label,
                    launcher = !isSystem || pm.getLaunchIntentForPackage(info.packageName) != null,
                )
            }
            .sortedBy { it.label.lowercase(Locale.getDefault()) }
    }

    suspend fun loginFxAccount(
        email: String,
        password: String,
        unblockCode: String = "",
    ): FxaLoginResult = withContext(Dispatchers.IO) {
        val res = MozillaFpnClient.loginWithPassword(email, password, unblockCode, _coreSettings.value)
        if (res is FxaLoginResult.Authenticated) {
            upsertAuthenticatedAccount(res)
        }
        res
    }

    suspend fun verifyFxAccountCode(
        email: String,
        sessionToken: String,
        method: String,
        code: String,
    ): FxaLoginResult = withContext(Dispatchers.IO) {
        val res = if (method == "totp") {
            MozillaFpnClient.verifyTotpCode(email, sessionToken, code, _coreSettings.value)
        } else {
            MozillaFpnClient.verifyEmailCode(email, sessionToken, code, _coreSettings.value)
        }
        if (res is FxaLoginResult.Authenticated) {
            upsertAuthenticatedAccount(res)
        }
        res
    }

    suspend fun pollFxAccountLink(email: String, sessionToken: String): FxaLoginResult? = withContext(Dispatchers.IO) {
        val res = MozillaFpnClient.pollSessionVerification(email, sessionToken, _coreSettings.value)
        if (res is FxaLoginResult.Authenticated) {
            upsertAuthenticatedAccount(res)
        }
        res
    }

    suspend fun completeBrowserSession(email: String, sessionToken: String): FxaLoginResult = withContext(Dispatchers.IO) {
        val res = MozillaFpnClient.completeWithSessionToken(email, sessionToken, _coreSettings.value)
        if (res is FxaLoginResult.Authenticated) {
            upsertAuthenticatedAccount(res)
        }
        res
    }

    private fun upsertAuthenticatedAccount(res: FxaLoginResult.Authenticated) {
        val now = System.currentTimeMillis()
        _accounts.update { current ->
            val existingIdx = current.indexOfFirst { it.email.equals(res.email, ignoreCase = true) }
            val existing = if (existingIdx >= 0) current[existingIdx] else null
            val hasActive = current.any { it.active && it.enabled }
            val nextAcc = Account(
                id = existing?.id ?: UUID.randomUUID().toString(),
                email = res.email,
                enabled = true,
                active = existing?.active ?: !hasActive,
                state = if (!hasActive || (existing?.active == true)) "active" else "ready",
                quota = res.quota,
                sessionToken = res.sessionToken.ifEmpty { existing?.sessionToken.orEmpty() },
                oauthAccessToken = res.accessToken,
                oauthRefreshToken = res.refreshToken.ifEmpty { existing?.oauthRefreshToken.orEmpty() },
                proxyPassJwt = res.proxyPassJwt,
                proxyPassUpdatedAtMs = now,
                proxyEndpoint = res.proxyEndpoint.ifEmpty { existing?.proxyEndpoint.orEmpty() },
            )
            if (existingIdx >= 0) {
                current.toMutableList().apply { set(existingIdx, nextAcc) }
            } else {
                current + nextAcc
            }
        }
        ensureActiveAccount()
        syncAccountStatus()
        saveAccounts()
    }

    private fun refreshAccountTokenInternal(accountId: String): TokenRefreshResult {
        val acc = _accounts.value.firstOrNull { it.id == accountId } ?: return TokenRefreshResult.TRANSIENT_ERROR
        val settings = _coreSettings.value
        var accessRejected = false
        var refreshRejected = false

        // 1. Try existing OAuth access token first
        if (acc.oauthAccessToken.isNotEmpty()) {
            val fpn = MozillaFpnClient.fetchFpnToken(acc.oauthAccessToken, settings)
            if (fpn.ok) {
                applyFreshFpnToken(accountId, acc.oauthAccessToken, acc.oauthRefreshToken, fpn)
                return TokenRefreshResult.REFRESHED
            }
            if (fpn.authInvalid) accessRejected = true
        }

        // 2. Try OAuth refresh token (offline grant) without touching FxA password/session endpoints
        if (acc.oauthRefreshToken.isNotEmpty()) {
            val refreshedPair = MozillaFpnClient.refreshOAuthAccessToken(acc.oauthRefreshToken, settings)
            if (refreshedPair != null) {
                val (newAccess, newRefresh) = refreshedPair
                if (newAccess.isEmpty()) {
                    refreshRejected = true
                } else {
                    val fpn = MozillaFpnClient.fetchFpnToken(newAccess, settings)
                    if (fpn.ok) {
                        applyFreshFpnToken(accountId, newAccess, newRefresh, fpn)
                        return TokenRefreshResult.REFRESHED
                    }
                    // Save rotated access/refresh tokens even if Guardian had a transient issue
                    _accounts.update { list ->
                        list.map {
                            if (it.id == accountId) it.copy(oauthAccessToken = newAccess, oauthRefreshToken = newRefresh) else it
                        }
                    }
                    saveAccounts()
                }
            }
        }

        // 3. Fallback to persisted FxA sessionToken
        if (acc.sessionToken.isNotEmpty()) {
            val res = MozillaFpnClient.completeWithSessionToken(acc.email, acc.sessionToken, settings)
            if (res is FxaLoginResult.Authenticated) {
                upsertAuthenticatedAccount(res)
                return TokenRefreshResult.REFRESHED
            }
            if (res is FxaLoginResult.Error && res.failureCode == FailureCode.SIGN_IN) {
                if (MozillaFpnClient.isSessionTokenDefinitivelyRevoked(acc.sessionToken, settings)) {
                    return TokenRefreshResult.SESSION_REVOKED
                }
            }
            return TokenRefreshResult.TRANSIENT_ERROR
        }

        // Only revoke if we had no sessionToken AND every stored OAuth credential was explicitly rejected by Mozilla
        return if (accessRejected && (acc.oauthRefreshToken.isEmpty() || refreshRejected)) {
            TokenRefreshResult.SESSION_REVOKED
        } else {
            TokenRefreshResult.TRANSIENT_ERROR
        }
    }

    private fun applyFreshFpnToken(
        accountId: String,
        accessToken: String,
        refreshToken: String,
        fpn: FpnTokenResponse,
    ) {
        _accounts.update { list ->
            list.map {
                if (it.id == accountId) {
                    it.copy(
                        oauthAccessToken = accessToken,
                        oauthRefreshToken = refreshToken,
                        proxyPassJwt = fpn.jwt,
                        proxyEndpoint = fpn.endpoint.ifEmpty { it.proxyEndpoint },
                        proxyPassUpdatedAtMs = System.currentTimeMillis(),
                        quota = fpn.quota,
                        state = if (it.active) "active" else "ready",
                        reason = "",
                    )
                } else it
            }
        }
        syncAccountStatus()
        saveAccounts()
    }

    fun setAccountEnabled(id: String, enabled: Boolean) {
        _accounts.update { list ->
            list.map { acc ->
                if (acc.id == id) {
                    acc.copy(enabled = enabled, active = if (!enabled) false else acc.active, state = if (enabled) "ready" else "disabled")
                } else acc
            }
        }
        ensureActiveAccount()
        syncAccountStatus()
        saveAccounts()
    }

    fun activateAccount(id: String) {
        _accounts.update { list ->
            list.map { acc ->
                when {
                    acc.id == id -> acc.copy(enabled = true, active = true, state = "active")
                    acc.active -> acc.copy(active = false, state = if (acc.enabled) "ready" else "disabled")
                    else -> acc
                }
            }
        }
        MozillaTunnelClient.closeAllPooledSessions()
        syncAccountStatus()
        saveAccounts()
    }

    fun moveAccount(id: String, delta: Int) {
        _accounts.update { list ->
            val idx = list.indexOfFirst { it.id == id }
            if (idx < 0) return@update list
            val target = (idx + delta).coerceIn(0, list.lastIndex)
            if (target == idx) return@update list
            list.toMutableList().apply {
                val item = removeAt(idx)
                add(target, item)
            }
        }
        saveAccounts()
    }

    fun refreshAccountQuota(id: String) {
        engineScope.launch {
            val acc = _accounts.value.firstOrNull { it.id == id } ?: return@launch
            if (acc.oauthAccessToken.isNotEmpty()) {
                val quota = MozillaFpnClient.fetchFpnStatus(acc.oauthAccessToken, _coreSettings.value)
                if (quota != null) {
                    _accounts.update { list ->
                        list.map { if (it.id == id) it.copy(quota = quota) else it }
                    }
                    syncAccountStatus()
                    saveAccounts()
                    return@launch
                }
            }
            refreshAccountTokenInternal(id)
        }
    }

    fun removeAccount(id: String) {
        _accounts.update { list -> list.filterNot { it.id == id } }
        ensureActiveAccount()
        syncAccountStatus()
        saveAccounts()
    }

    private fun ensureActiveAccount(): Account? {
        val current = _accounts.value
        val canUse: (Account) -> Boolean = { a ->
            a.enabled && (a.state != "needs_signin" || a.sessionToken.isNotEmpty() || a.oauthRefreshToken.isNotEmpty())
        }
        val active = current.firstOrNull { it.active && canUse(it) }
        if (active != null) return active
        val candidate = current.firstOrNull { canUse(it) }
        if (candidate != null) {
            _accounts.update { list ->
                list.map {
                    if (it.id == candidate.id) it.copy(active = true, state = "active")
                    else it.copy(active = false, state = if (it.enabled && it.state == "active") "ready" else it.state)
                }
            }
            return _accounts.value.firstOrNull { it.id == candidate.id }
        }
        return null
    }

    private fun syncAccountStatus() {
        val list = _accounts.value
        val active = list.firstOrNull { it.active && it.enabled } ?: list.firstOrNull { it.enabled }
        _status.update {
            it.copy(
                activeAccount = active,
                totalAccounts = list.size,
                enabledAccounts = list.count { a -> a.enabled },
                switchThresholdPercent = _coreSettings.value.accountsSwitchThresholdPercent,
            )
        }
    }

    fun exportBackupZip(): ByteArray {
        val payload = json.encodeToString(_accounts.value)
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("accounts.json"))
            zos.write(payload.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    fun inspectBackupZip(bytes: ByteArray): BackupPreview {
        val existingEmails = _accounts.value.map { it.email.lowercase(Locale.US) }.toSet()
        val parsedAccounts = decodeAccountsFromZip(bytes)
        return BackupPreview(
            version = 1,
            exportedAtMs = System.currentTimeMillis(),
            accounts = parsedAccounts.map {
                BackupAccountEntry(
                    email = it.email,
                    sessionToken = it.sessionToken,
                    alreadyAdded = it.email.lowercase(Locale.US) in existingEmails,
                    enabled = it.enabled,
                )
            },
        )
    }

    fun importBackupZip(bytes: ByteArray): Int {
        val incoming = decodeAccountsFromZip(bytes)
        var added = 0
        _accounts.update { current ->
            val map = current.associateBy { it.email.lowercase(Locale.US) }.toMutableMap()
            for (acc in incoming) {
                val key = acc.email.lowercase(Locale.US)
                if (!map.containsKey(key)) added++
                map[key] = acc.copy(id = map[key]?.id ?: UUID.randomUUID().toString(), active = false)
            }
            map.values.toList()
        }
        ensureActiveAccount()
        syncAccountStatus()
        saveAccounts()
        return added
    }

    private fun decodeAccountsFromZip(bytes: ByteArray): List<Account> {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name.endsWith("accounts.json")) {
                    val content = zis.readBytes().toString(Charsets.UTF_8)
                    return json.decodeFromString(content)
                }
                entry = zis.nextEntry
            }
        }
        error("accounts.json not found in zip")
    }

    suspend fun testDestination(target: String): DestinationTest = withContext(Dispatchers.IO) {
        val host = target.trim().removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore(':')
        val decision = MozillaTunnelClient.decideRoute(host, 443, _coreSettings.value)
        val resolved = runCatching { InetAddress.getByName(host).hostAddress.orEmpty() }.getOrDefault("")
        DestinationTest(
            route = when (decision) {
                RouteDecision.DIRECT -> "direct"
                RouteDecision.BLOCK -> "block"
                RouteDecision.PROXY -> "proxy"
            },
            resolved = resolved,
        )
    }

    suspend fun testDns(servers: List<String>): List<DnsTestHost> = withContext(Dispatchers.IO) {
        val targets = listOf("mozilla.org" to "Mozilla", "google.com" to "Web", "detectportal.firefox.com" to "Portal")
        targets.map { (host, role) ->
            val t0 = System.currentTimeMillis()
            val addrs = runCatching {
                InetAddress.getAllByName(host).mapNotNull { it.hostAddress }.distinct()
            }.getOrDefault(emptyList())
            val ms = (System.currentTimeMillis() - t0).toInt().coerceAtLeast(1)
            DnsTestHost(
                host = host,
                role = role,
                addrs = addrs,
                systemAddrs = addrs,
                source = servers.firstOrNull() ?: "auto",
                ms = ms,
                error = if (addrs.isEmpty()) "No answer" else "",
            )
        }
    }

    suspend fun testUpstreamProxy(host: String, port: Int): UpstreamTest = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        return@withContext runCatching {
            val s = Socket()
            socketProtectorTcp(s)
            s.connect(InetSocketAddress(host, port), 5_000)
            s.close()
            UpstreamTest(ok = true, stage = "connect", kinds = listOf("SOCKS5"), ms = (System.currentTimeMillis() - t0).toInt())
        }.getOrElse { e ->
            UpstreamTest(ok = false, stage = "connect", ms = (System.currentTimeMillis() - t0).toInt(), error = e.message ?: "Failed")
        }
    }

    suspend fun testRelay(url: String, onStep: (RelayTestStep) -> Unit): RelayTestResult = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        val steps = mutableListOf<RelayTestStep>()
        val host = url.removePrefix("https://").substringBefore('/').substringBefore(':')
        val s1 = RelayTestStep("validate", if (url.startsWith("https://")) "ok" else "error", detail = url, elapsedMs = 2)
        steps.add(s1)
        onStep(s1)
        val (ok, detail) = MozillaFpnClient.testRelayHealth(url, _coreSettings.value)
        val total = (System.currentTimeMillis() - t0).toInt()
        val s2 = RelayTestStep("health", if (ok) "ok" else "error", detail = detail, elapsedMs = total)
        steps.add(s2)
        onStep(s2)
        RelayTestResult(ok = ok, host = host, totalMs = total, steps = steps)
    }

    suspend fun testWarp(): WarpTest = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        return@withContext runCatching {
            val conn = (URL("https://www.cloudflare.com/cdn-cgi/trace").openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 6_000
            }
            val body = conn.inputStream.bufferedReader().readText()
            val map = body.lines().mapNotNull {
                val idx = it.indexOf('=')
                if (idx > 0) it.substring(0, idx) to it.substring(idx + 1) else null
            }.toMap()
            WarpTest(
                ok = true,
                colo = map["colo"].orEmpty(),
                country = map["loc"].orEmpty(),
                ip = map["ip"].orEmpty(),
                ms = (System.currentTimeMillis() - t0).toInt(),
            )
        }.getOrElse { e ->
            WarpTest(ok = false, ms = (System.currentTimeMillis() - t0).toInt(), error = e.message ?: "Failed")
        }
    }

    fun clearWarpLog() {
        _warpInfo.update { it.copy(lines = emptyList()) }
    }

    fun updateRoutingLists() {
        engineScope.launch {
            _routingInfo.update {
                it.copy(
                    error = "",
                    lists = listOf(
                        RoutingListFile("geosite.dat", 1024 * 1024L, System.currentTimeMillis()),
                        RoutingListFile("geoip.dat", 768 * 1024L, System.currentTimeMillis()),
                    ),
                )
            }
        }
    }

    fun resetDataUsage() {
        _usage.value = DataUsage()
        saveUsage(force = true)
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun dismissNotice(id: String) {
        _status.update { s -> s.copy(notices = s.notices.filterNot { it.id == id }) }
    }

    suspend fun checkForUpdates(): UpdateCheckState = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL("https://api.github.com/repos/mrvitaminbc/mn-vpn-client/releases/latest").openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 6_000
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            val code = conn.responseCode
            if (code in 200..299) {
                val obj = JSONObject(conn.inputStream.bufferedReader().readText())
                val tag = obj.optString("tag_name").removePrefix("v")
                val htmlUrl = obj.optString("html_url")
                if (tag.isNotEmpty() && tag != _status.value.version) {
                    UpdateCheckState(checking = false, availableVersion = tag, availableUrl = htmlUrl)
                } else {
                    UpdateCheckState(checking = false, upToDate = true)
                }
            } else {
                UpdateCheckState(checking = false, error = "HTTP $code")
            }
        }.getOrElse { e ->
            UpdateCheckState(checking = false, error = e.message ?: "Network error")
        }
    }

    private fun loadPersistedState() {
        runCatching {
            val f = File(storeDir, "core_settings.json")
            if (f.exists()) _coreSettings.value = json.decodeFromString(f.readText())
        }
        runCatching {
            val f = File(storeDir, "app_settings.json")
            if (f.exists()) _appSettings.value = json.decodeFromString(f.readText())
        }
        runCatching {
            val f = File(storeDir, "app_routing.json")
            if (f.exists()) _appRouting.value = json.decodeFromString(f.readText())
        }
        runCatching {
            val f = File(storeDir, "accounts.json")
            if (f.exists()) _accounts.value = json.decodeFromString(f.readText())
        }
        runCatching {
            val f = File(storeDir, "usage.json")
            if (f.exists()) _usage.value = json.decodeFromString(f.readText())
        }
        runCatching {
            val f = File(storeDir, "selection.json")
            if (f.exists()) {
                val obj = JSONObject(f.readText())
                _status.update {
                    it.copy(
                        selection = obj.optString("code"),
                        selectionName = obj.optString("name"),
                    )
                }
            }
        }
    }

    private fun saveCoreSettings() = writeJsonAsync("core_settings.json", json.encodeToString(_coreSettings.value))
    private fun saveAppSettings() = writeJsonAsync("app_settings.json", json.encodeToString(_appSettings.value))
    private fun saveAppRouting() = writeJsonAsync("app_routing.json", json.encodeToString(_appRouting.value))
    private fun saveAccounts() = writeJsonAsync("accounts.json", json.encodeToString(_accounts.value))
    private fun saveUsage(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force) {
            val prev = lastUsageSaveAtMs.get()
            if (now - prev < 5_000L) return
            if (!lastUsageSaveAtMs.compareAndSet(prev, now)) return
        } else {
            lastUsageSaveAtMs.set(now)
        }
        writeJsonAsync("usage.json", json.encodeToString(_usage.value))
    }
    private fun saveSelection(code: String, name: String) {
        val obj = JSONObject().put("code", code).put("name", name)
        writeJsonAsync("selection.json", obj.toString())
    }

    private fun writeJsonAsync(fileName: String, content: String) {
        engineScope.launch {
            runCatching {
                File(storeDir, fileName).writeText(content)
            }
        }
    }

    private fun defaultMozillaLocations(): List<Location> = listOf(
        "us" to "United States",
        "gb" to "United Kingdom",
        "de" to "Germany",
        "nl" to "Netherlands",
        "fr" to "France",
        "ca" to "Canada",
        "ch" to "Switzerland",
        "se" to "Sweden",
        "fi" to "Finland",
        "no" to "Norway",
        "dk" to "Denmark",
        "at" to "Austria",
        "be" to "Belgium",
        "ie" to "Ireland",
        "es" to "Spain",
        "it" to "Italy",
        "pl" to "Poland",
        "cz" to "Czechia",
        "ro" to "Romania",
        "bg" to "Bulgaria",
        "au" to "Australia",
        "nz" to "New Zealand",
        "jp" to "Japan",
        "sg" to "Singapore",
        "hk" to "Hong Kong",
        "kr" to "South Korea",
        "br" to "Brazil",
        "mx" to "Mexico",
    ).map { (code, name) ->
        Location(
            code = code,
            name = name,
            probeHost = "$code.m1.fastly-masque.net:${MozillaFpnClient.DEFAULT_PROXY_PORT}",
        )
    }

    private fun defaultRoutingSources(): List<RoutingSource> = listOf(
        RoutingSource(
            id = "chocolate4u",
            name = "Chocolate4U (Iran-v2ray-rules)",
            geositeUrl = "https://cdn.jsdelivr.net/gh/Chocolate4U/Iran-v2ray-rules@release/geosite.dat",
            geoipUrl = "https://cdn.jsdelivr.net/gh/Chocolate4U/Iran-v2ray-rules@release/geoip.dat",
        ),
        RoutingSource(
            id = "v2fly",
            name = "v2fly / Loyalsoldier",
            geositeUrl = "https://cdn.jsdelivr.net/gh/Loyalsoldier/v2ray-rules-dat@release/geosite.dat",
            geoipUrl = "https://cdn.jsdelivr.net/gh/Loyalsoldier/v2ray-rules-dat@release/geoip.dat",
            missingRegions = listOf("ir"),
        ),
    )
}
