package com.arman.firefoxvpn

import android.app.Application
import android.net.VpnService
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.arman.firefoxvpn.data.FxaLoginResult
import com.arman.firefoxvpn.data.VpnCoreEngine
import com.arman.firefoxvpn.model.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

class MainViewModel(application: Application) : AndroidViewModel(application) {
    init {
        VpnCoreEngine.init(application)
    }

    val status: StateFlow<CoreStatus> = VpnCoreEngine.status
    val coreSettings: StateFlow<CoreSettings> = VpnCoreEngine.coreSettings
    val appSettings: StateFlow<AppSettingsData> = VpnCoreEngine.appSettings
    val appRouting: StateFlow<AppRoutingConfig> = VpnCoreEngine.appRouting
    val accounts: StateFlow<List<Account>> = VpnCoreEngine.accounts
    val locations: StateFlow<List<Location>> = VpnCoreEngine.locations
    val delayProgress: StateFlow<DelayTestProgress> = VpnCoreEngine.delayProgress
    val logs: StateFlow<List<LogEntry>> = VpnCoreEngine.logs
    val connections: StateFlow<List<ConnectionRecord>> = VpnCoreEngine.connections
    val usage: StateFlow<DataUsage> = VpnCoreEngine.usage
    val warpInfo: StateFlow<WarpInfo> = VpnCoreEngine.warpInfo
    val routingInfo: StateFlow<RoutingInfo> = VpnCoreEngine.routingInfo
    val networkAvailable: StateFlow<Boolean> = VpnCoreEngine.networkAvailable
    val firstRunSuggestedRegion: StateFlow<String> = VpnCoreEngine.firstRunSuggestedRegion

    private val _testingConnection = MutableStateFlow(false)
    val testingConnection: StateFlow<Boolean> = _testingConnection.asStateFlow()

    private val _vpnPermissionNeeded = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val vpnPermissionNeeded: SharedFlow<Unit> = _vpnPermissionNeeded.asSharedFlow()

    private val _vpnDeniedBanner = MutableStateFlow(false)
    val vpnDeniedBanner: StateFlow<Boolean> = _vpnDeniedBanner.asStateFlow()

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps.asStateFlow()

    private val _updateState = MutableStateFlow(UpdateCheckState())
    val updateState: StateFlow<UpdateCheckState> = _updateState.asStateFlow()

    private val _signInState = MutableStateFlow(SignInState())
    val signInState: StateFlow<SignInState> = _signInState.asStateFlow()

    private var pendingPassword: String = ""
    private var pendingSessionToken: String = ""
    private var linkPollJob: Job? = null

    fun togglePower() {
        val app = getApplication<Application>()
        _vpnDeniedBanner.value = false
        if (status.value.powerOn) {
            CoreService.turnOff(app)
            return
        }
        if (CoreService.usesVpn(app) && VpnService.prepare(app) != null) {
            _vpnPermissionNeeded.tryEmit(Unit)
            return
        }
        CoreService.turnOn(app)
    }

    fun onVpnPermissionResult(granted: Boolean) {
        val app = getApplication<Application>()
        if (granted) {
            _vpnDeniedBanner.value = false
            CoreService.turnOn(app)
        } else {
            _vpnDeniedBanner.value = true
        }
    }

    fun restartProxy() {
        val app = getApplication<Application>()
        CoreService.turnOff(app)
        viewModelScope.launch {
            delay(200)
            togglePower()
        }
    }

    fun runConnectionTest() {
        if (_testingConnection.value) return
        viewModelScope.launch {
            _testingConnection.value = true
            runCatching { VpnCoreEngine.testConnection() }
            _testingConnection.value = false
        }
    }

    fun selectLocation(code: String, name: String) {
        VpnCoreEngine.selectLocation(code, name)
    }

    fun startDelayTest() = VpnCoreEngine.startDelayTest()
    fun stopDelayTest() = VpnCoreEngine.stopDelayTest()

    fun completeWelcome(language: String, region: String) =
        VpnCoreEngine.completeWelcome(language, region)

    fun updateAppSettings(transform: (AppSettingsData) -> AppSettingsData) =
        VpnCoreEngine.updateAppSettings(transform)

    fun updateCoreSettings(transform: (CoreSettings) -> CoreSettings) =
        VpnCoreEngine.updateCoreSettings(transform)

    fun resetConnectionSettings() = VpnCoreEngine.resetConnectionSettings()

    fun setConnectionMode(mode: String) {
        val app = getApplication<Application>()
        if (mode == "vpn" && status.value.powerOn && VpnService.prepare(app) != null) {
            VpnCoreEngine.setConnectionMode(mode)
            CoreService.turnOff(app)
            _vpnPermissionNeeded.tryEmit(Unit)
        } else {
            VpnCoreEngine.setConnectionMode(mode)
        }
    }

    fun onlySelectedApps() {
        VpnCoreEngine.updateAppRouting { current ->
            current.copy(
                connectionMode = "vpn",
                routingEnabled = true,
                onlyChosen = true,
            )
        }
    }

    fun setAllAppsMode() {
        VpnCoreEngine.setConnectionMode("vpn")
        VpnCoreEngine.setRoutingEnabled(false)
    }

    fun setShowSpeedInNotification(on: Boolean) = VpnCoreEngine.setShowSpeedInNotification(on)

    fun loadInstalledApps() {
        val app = getApplication<Application>()
        viewModelScope.launch {
            _installedApps.value = VpnCoreEngine.loadInstalledApps(app)
        }
    }

    fun updateAppRouting(transform: (AppRoutingConfig) -> AppRoutingConfig) =
        VpnCoreEngine.updateAppRouting(transform)

    // Accounts & Sign-in
    fun resetSignIn(email: String = "") {
        linkPollJob?.cancel()
        linkPollJob = null
        pendingPassword = ""
        pendingSessionToken = ""
        _signInState.value = SignInState(
            id = UUID.randomUUID().toString(),
            email = email,
            step = "form",
        )
    }

    fun submitCredentials(email: String, password: String) {
        val cleanEmail = email.trim()
        val app = getApplication<Application>()
        if (cleanEmail.isEmpty() || !cleanEmail.contains("@")) {
            _signInState.update { it.copy(message = app.getString(R.string.email_invalid)) }
            return
        }
        if (password.isEmpty()) {
            _signInState.update { it.copy(message = app.getString(R.string.password_empty)) }
            return
        }
        linkPollJob?.cancel()
        linkPollJob = null
        pendingPassword = password
        pendingSessionToken = ""
        _signInState.update { it.copy(email = cleanEmail, step = "working", message = "", errorCode = "") }
        viewModelScope.launch {
            val res = VpnCoreEngine.loginFxAccount(cleanEmail, password)
            handleFxaResult(prevStep = "form", res = res)
        }
    }

    fun submitVerificationCode(code: String) {
        val cleanCode = code.trim()
        if (cleanCode.isEmpty()) {
            _signInState.update { it.copy(message = "Enter the code") }
            return
        }
        val current = _signInState.value
        val prevStep = current.step
        val email = current.email
        _signInState.update { it.copy(step = "working", message = "", errorCode = "") }
        viewModelScope.launch {
            val res = if (prevStep == "unblock") {
                VpnCoreEngine.loginFxAccount(email, pendingPassword, unblockCode = cleanCode)
            } else {
                VpnCoreEngine.verifyFxAccountCode(email, pendingSessionToken, prevStep, cleanCode)
            }
            handleFxaResult(prevStep = prevStep, res = res)
        }
    }

    private fun handleFxaResult(prevStep: String, res: FxaLoginResult) {
        when (res) {
            is FxaLoginResult.Authenticated -> {
                linkPollJob?.cancel()
                linkPollJob = null
                pendingPassword = ""
                pendingSessionToken = ""
                _signInState.update {
                    it.copy(
                        email = res.email,
                        step = "done",
                        finished = true,
                        succeeded = true,
                        message = "",
                        errorCode = "",
                    )
                }
            }
            is FxaLoginResult.NeedsVerification -> {
                pendingSessionToken = res.sessionToken
                _signInState.update {
                    it.copy(
                        email = res.email,
                        step = res.method,
                        message = "",
                        errorCode = "",
                    )
                }
                if (res.method == "email_link") {
                    startEmailLinkPolling(res.email, res.sessionToken)
                }
            }
            is FxaLoginResult.NeedsUnblock -> {
                _signInState.update {
                    it.copy(
                        email = res.email,
                        step = "unblock",
                        message = "",
                        errorCode = "",
                    )
                }
            }
            is FxaLoginResult.Error -> {
                val nextStep = if (prevStep in setOf("email_code", "totp", "unblock") &&
                    res.failureCode == FailureCode.SIGN_IN
                ) {
                    prevStep
                } else {
                    "form"
                }
                _signInState.update {
                    it.copy(
                        step = nextStep,
                        message = res.message,
                        errorCode = res.failureCode,
                    )
                }
            }
        }
    }

    private fun startEmailLinkPolling(email: String, sessionToken: String) {
        linkPollJob?.cancel()
        linkPollJob = viewModelScope.launch {
            while (isActive && _signInState.value.step == "email_link") {
                delay(2500)
                val res = VpnCoreEngine.pollFxAccountLink(email, sessionToken)
                if (res != null) {
                    handleFxaResult("email_link", res)
                    break
                }
            }
        }
    }

    fun submitBrowserSession(email: String, sessionToken: String) {
        val cleanEmail = email.trim()
        if (cleanEmail.isEmpty() || sessionToken.isEmpty()) return
        _signInState.value = SignInState(
            id = UUID.randomUUID().toString(),
            email = cleanEmail,
            step = "working",
        )
        viewModelScope.launch {
            val res = VpnCoreEngine.completeBrowserSession(cleanEmail, sessionToken)
            when (res) {
                is FxaLoginResult.Authenticated -> {
                    _signInState.update {
                        it.copy(
                            email = res.email,
                            step = "done",
                            finished = true,
                            succeeded = true,
                            message = "",
                        )
                    }
                }
                is FxaLoginResult.NeedsVerification -> {
                    pendingSessionToken = res.sessionToken
                    _signInState.update {
                        it.copy(
                            email = res.email,
                            step = res.method,
                            message = "",
                            errorCode = "",
                        )
                    }
                    if (res.method == "email_link") {
                        startEmailLinkPolling(res.email, res.sessionToken)
                    }
                }
                is FxaLoginResult.NeedsUnblock -> {
                    _signInState.update {
                        it.copy(step = "error", message = res.message, finished = true, succeeded = false)
                    }
                }
                is FxaLoginResult.Error -> {
                    _signInState.update {
                        it.copy(
                            step = "error",
                            message = res.message,
                            errorCode = res.failureCode,
                            finished = true,
                            succeeded = false,
                        )
                    }
                }
            }
        }
    }

    fun setAccountEnabled(id: String, enabled: Boolean) = VpnCoreEngine.setAccountEnabled(id, enabled)
    fun activateAccount(id: String) = VpnCoreEngine.activateAccount(id)
    fun moveAccount(id: String, delta: Int) = VpnCoreEngine.moveAccount(id, delta)
    fun refreshAccountQuota(id: String) = VpnCoreEngine.refreshAccountQuota(id)
    fun removeAccount(id: String) = VpnCoreEngine.removeAccount(id)

    fun exportBackupZip(): ByteArray = VpnCoreEngine.exportBackupZip()
    fun inspectBackupZip(bytes: ByteArray): BackupPreview = VpnCoreEngine.inspectBackupZip(bytes)
    fun importBackupZip(bytes: ByteArray): Int = VpnCoreEngine.importBackupZip(bytes)

    // Diagnostics & Maintenance
    suspend fun testDestination(target: String) = VpnCoreEngine.testDestination(target)
    suspend fun testDns(servers: List<String>) = VpnCoreEngine.testDns(servers)
    suspend fun testUpstreamProxy(host: String, port: Int) = VpnCoreEngine.testUpstreamProxy(host, port)
    suspend fun testRelay(url: String, onStep: (RelayTestStep) -> Unit) = VpnCoreEngine.testRelay(url, onStep)
    suspend fun testWarp() = VpnCoreEngine.testWarp()
    fun clearWarpLog() = VpnCoreEngine.clearWarpLog()
    fun updateRoutingLists() = VpnCoreEngine.updateRoutingLists()
    fun resetDataUsage() = VpnCoreEngine.resetDataUsage()
    fun clearLogs() = VpnCoreEngine.clearLogs()
    fun dismissNotice(id: String) = VpnCoreEngine.dismissNotice(id)

    fun checkUpdates() {
        if (_updateState.value.checking) return
        _updateState.value = UpdateCheckState(checking = true)
        viewModelScope.launch {
            _updateState.value = VpnCoreEngine.checkForUpdates()
        }
    }
}
