package com.arman.firefoxvpn.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class Phase {
    @SerialName("off") OFF,
    @SerialName("starting") STARTING,
    @SerialName("running") RUNNING,
    @SerialName("waiting") WAITING,
    @SerialName("error") ERROR,
    @SerialName("unknown") UNKNOWN,
}

object StateCode {
    const val WAITING_FOR_NETWORK = "waiting_for_network"
    const val NO_ACCOUNTS = "no_accounts"
    const val NO_USABLE_ACCOUNT = "no_usable_account"
    const val START_FAILED = "start_failed"
    const val PORT_IN_USE = "port_in_use"
    const val NO_LOCATION = "no_location"
}

object FailureCode {
    const val NO_NETWORK = "no_network"
    const val UNREACHABLE = "unreachable"
    const val UPSTREAM_PROXY = "upstream_proxy"
    const val WARP = "warp"
    const val INSIDE_VPN = "inside_vpn"
    const val REFUSED = "refused"
    const val LOCATION_REFUSED = "location_refused"
    const val SIGN_IN = "sign_in"
    const val QUOTA = "quota"
    const val NOT_ENTITLED = "not_entitled"
    const val REGION = "region"
    const val SERVER = "server"
    const val NO_ACCOUNT = "no_account"
    const val TEST_SITE = "test_site"
    const val OTHER = "other"
}

@Serializable
data class EngineState(
    val phase: Phase = Phase.OFF,
    val code: String = "",
    val message: String = "",
    val address: String = "",
    val sinceMs: Long? = null,
) {
    val proxyPortInUse: Boolean get() = code == StateCode.PORT_IN_USE
}

@Serializable
data class ProxyInfo(
    val running: Boolean = false,
    val listen: String = "127.0.0.1:10810",
    val active: Boolean = false,
    val loginRequired: Boolean = false,
    val countryCode: String = "",
    val countryName: String = "",
    val locationLatencyMs: Int = 0,
    val bytesIn: Long = 0L,
    val bytesOut: Long = 0L,
    val rateIn: Long = 0L,
    val rateOut: Long = 0L,
    val wakeError: String = "",
    val wakeErrorCode: String = "",
    val wakeFailedAtMs: Long? = null,
    val viaWarp: Boolean = false,
    val upstreamProxy: String = "",
)

@Serializable
data class AccountQuota(
    val usedBytes: Long = 0L,
    val limitBytes: Long = 53687091200L, // 50 GiB default
    val resetAtMs: Long? = null,
    val unlimited: Boolean = false,
    val updatedAtMs: Long? = null,
) {
    val fraction: Float
        get() = if (unlimited || limitBytes <= 0L) 0f else (usedBytes.toFloat() / limitBytes.toFloat()).coerceIn(0f, 1f)
    val percent: Int get() = (fraction * 100f).toInt()
}

@Serializable
data class Account(
    val id: String,
    val email: String,
    val enabled: Boolean = true,
    val active: Boolean = false,
    val state: String = "ready", // ready | active | needs_signin | refused | reserved | unavailable | disabled
    val reason: String = "",
    val detail: String = "",
    val quota: AccountQuota = AccountQuota(),
    val unavailableUntilMs: Long? = null,
    val nextRetryAtMs: Long? = null,
    val needsConfirm: Boolean = false,
    val sessionToken: String = "",
    val oauthAccessToken: String = "",
    val oauthRefreshToken: String = "",
    val proxyPassJwt: String = "",
    val proxyPassUpdatedAtMs: Long? = null,
    val proxyEndpoint: String = "",
)

@Serializable
data class ExitInfo(
    val ip: String = "",
    val countryCode: String = "",
    val countryName: String = "",
    val city: String = "",
)

@Serializable
data class ExitMismatch(
    val exitCountryCode: String,
    val exitCountryName: String,
    val chosenCountryCode: String,
    val chosenCountryName: String,
)

@Serializable
data class ConnectionTest(
    val ok: Boolean = true,
    val latencyMs: Int = 0,
    val error: String = "",
    val errorCode: String = "",
    val atMs: Long? = null,
)

@Serializable
data class Notice(
    val id: String,
    val kind: String, // "port", "command", "low_quota", etc.
    val port: Int = 0,
    val count: Int = 1,
    val lastAtMs: Long = 0L,
)

@Serializable
data class CoreStatus(
    val version: String = "2.4.0-kt",
    val powerOn: Boolean = false,
    val connectPending: Boolean = false,
    val connectFailure: String = "",
    val state: EngineState = EngineState(),
    val proxy: ProxyInfo = ProxyInfo(),
    val exit: ExitInfo? = null,
    val exitMismatch: ExitMismatch? = null,
    val lastTest: ConnectionTest? = null,
    val selection: String = "",
    val selectionName: String = "",
    val warpOnly: Boolean = false,
    val activeAccount: Account? = null,
    val totalAccounts: Int = 0,
    val enabledAccounts: Int = 0,
    val switchThresholdPercent: Int = 95,
    val notices: List<Notice> = emptyList(),
)

@Serializable
data class Location(
    val code: String,
    val name: String,
    val latencyMs: Int? = null,
    val reachable: Boolean = true,
    val testedAtMs: Long? = null,
    val city: String = "",
    val probeHost: String = "",
)

@Serializable
data class DelayTestProgress(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val answered: Int = 0,
    val lastTestedAtMs: Long? = null,
    val noAnswerReason: String = "", // "", "use_warp", "warp_unavailable", "plain", "warp_later"
)

@Serializable
data class UsageDay(
    val date: String, // yyyy-MM-dd
    val vpnDown: Long = 0L,
    val vpnUp: Long = 0L,
    val directDown: Long = 0L,
    val directUp: Long = 0L,
) {
    val vpnTotal: Long get() = vpnDown + vpnUp
    val directTotal: Long get() = directDown + directUp
    val total: Long get() = vpnTotal + directTotal
}

@Serializable
data class DataUsage(
    val vpnDown: Long = 0L,
    val vpnUp: Long = 0L,
    val directDown: Long = 0L,
    val directUp: Long = 0L,
    val days: List<UsageDay> = emptyList(),
) {
    val total: Long get() = vpnDown + vpnUp + directDown + directUp
}

@Serializable
data class LogEntry(
    val seq: Long,
    val timestampMs: Long,
    val level: String, // DEBUG | INFO | WARN | ERROR
    val message: String,
)

@Serializable
data class ConnectionRecord(
    val id: String,
    val startedAtMs: Long,
    val destination: String,
    val inbound: String, // TUN | SOCKS5 | HTTP
    val protocol: String, // TCP | UDP
    val route: String, // proxy | direct | blocked | port | failed | warp
    val bytesIn: Long,
    val bytesOut: Long,
    val open: Boolean = true,
    val durationSec: Int = 0,
)

@Serializable
data class RoutingListFile(
    val name: String,
    val sizeBytes: Long,
    val updatedAtMs: Long?,
)

@Serializable
data class RoutingSource(
    val id: String,
    val name: String,
    val geositeUrl: String,
    val geoipUrl: String,
    val missingRegions: List<String> = emptyList(),
)

@Serializable
data class RoutingInfo(
    val region: String = "",
    val source: String = "chocolate4u",
    val error: String = "",
    val missingTags: List<String> = emptyList(),
    val lists: List<RoutingListFile> = emptyList(),
    val sources: List<RoutingSource> = emptyList(),
)

@Serializable
data class DestinationTest(
    val route: String, // direct | proxy | block | warp
    val rule: String = "",
    val resolved: String = "",
    val portRefused: Boolean = false,
)

@Serializable
data class DnsTestHost(
    val host: String,
    val role: String,
    val addrs: List<String> = emptyList(),
    val systemAddrs: List<String> = emptyList(),
    val source: String = "",
    val ms: Int = 0,
    val differs: Boolean = false,
    val filtered: Boolean = false,
    val error: String = "",
)

@Serializable
data class WarpInfo(
    val available: Boolean = true,
    val on: Boolean = false,
    val always: Boolean = false,
    val only: Boolean = false,
    val active: Boolean = false,
    val colo: String = "FRA",
    val coloName: String = "Frankfurt",
    val latency: String = "48 ms",
    val network: String = "Local ISP (AS680)",
    val networkCountry: String = "DE",
    val activeSni: String = "chatgpt.com",
    val lines: List<String> = emptyList(),
)

@Serializable
data class WarpTest(
    val ok: Boolean = false,
    val colo: String = "",
    val coloCity: String = "",
    val country: String = "",
    val ip: String = "",
    val ms: Int = 0,
    val error: String = "",
)

@Serializable
data class UpstreamTest(
    val ok: Boolean = false,
    val stage: String = "",
    val kinds: List<String> = emptyList(),
    val country: String = "",
    val ip: String = "",
    val ms: Int = 0,
    val error: String = "",
)

@Serializable
data class RelayTestStep(
    val stage: String,
    val status: String, // info | ok | warning | error
    val code: String = "",
    val detail: String = "",
    val elapsedMs: Int = 0,
) {
    val logLine: String
        get() {
            val sec = String.format(java.util.Locale.US, "%.2fs", elapsedMs / 1000.0)
            val st = status.uppercase().padEnd(7)
            val tag = if (code.isEmpty()) stage else "$stage: $code"
            return "$sec  $st  [$tag] $detail"
        }
}

@Serializable
data class RelayTestResult(
    val ok: Boolean,
    val host: String,
    val totalMs: Int,
    val steps: List<RelayTestStep>,
)

@Serializable
data class CoreSettings(
    val proxyListen: String = "127.0.0.1:10810",
    val proxyUsername: String = "",
    val proxyPassword: String = "",
    val proxyIdleSleepMinutes: Int = 0,
    val proxyVerboseLogs: Boolean = false,
    val accountsSwitchThresholdPercent: Int = 95,
    val networkTransport: String = "h3", // h3 | h3_443 | race | h2 | h2_443 | h2_dedicated | h2_dedicated_443 | h1 | h1_443
    val networkMuxEnabled: Boolean = true, // HTTP/2 multiplexing toggle
    val networkTlsVersion: String = "auto", // auto | tls13 | tls12
    val networkIpVersion: String = "auto", // auto | dual | v6_first | v4 | v6
    val networkWarpEnabled: Boolean = false,
    val networkWarpAlways: Boolean = false,
    val networkWarpOnly: Boolean = false,
    val networkWarpSni: String = "chatgpt.com",
    val networkWarpEndpoint: String = "",
    val networkWarpWay: String = "fragment", // sni | plain | fragment | fragment-fine
    val networkWarpScan: Boolean = false,
    val networkWarpMtu: Int = 1280,
    val networkWarpFingerprint: String = "chrome",
    val networkWarpTransport: String = "masque", // masque | wireguard
    val networkWarpNoize: String = "auto",
    val networkWarpServices: List<String> = emptyList(),
    val networkWarpRules: List<String> = emptyList(),
    val networkWarpOtherPorts: Boolean = false,
    val networkSharedRelay: Boolean = true,
    val networkApiRelayEnabled: Boolean = false,
    val networkApiRelayUrl: String = "",
    val networkTlsFragment: String = "auto", // auto | off | first_byte | sni | sni_delay | record | random_multi
    val networkUpstreamProxy: String = "",
    val networkUpstreamUsername: String = "",
    val networkUpstreamPassword: String = "",
    val dnsPreset: String = "auto", // system | auto | custom
    val dnsCustom: List<String> = emptyList(),
    val dnsFallback: Boolean = true,
    val routingRegion: String = "",
    val routingBlockAds: Boolean = false,
    val routingResolveDomains: Boolean = false,
    val routingDirectRules: List<String> = emptyList(),
    val routingBlockRules: List<String> = emptyList(),
    val routingProxyRules: List<String> = emptyList(),
    val routingGeositeUrl: String = "https://cdn.jsdelivr.net/gh/Chocolate4U/Iran-v2ray-rules@release/geosite.dat",
    val routingGeoipUrl: String = "https://cdn.jsdelivr.net/gh/Chocolate4U/Iran-v2ray-rules@release/geoip.dat",
    val tunMtu: Int = 0, // 0 = automatic (1500)
) {
    val warpModeKey: String
        get() = when {
            networkWarpOnly -> "only"
            networkWarpEnabled && networkWarpAlways -> "always"
            networkWarpEnabled -> "auto"
            else -> "off"
        }
}

@Serializable
data class AppSettingsData(
    val language: String = "", // "" = system, else "en", "fa", "zh", "zh_Hant", "ru", "tr", "ar", etc.
    val themeMode: String = "system", // system | light | dark
    val welcomeDone: Boolean = false,
    val showPublicIp: Boolean = false,
    val showAppModeSwitch: Boolean = false,
    val signInMethod: String = "browser", // api | browser
    val lowQuotaDismissedAtMs: Long? = null,
    val dismissedUpdate: String = "",
    val dismissedUpdateAtMs: Long? = null,
    val updateVersion: String = "",
    val updateUrl: String = "",
    val udpNotice: Boolean = true,
    val hiddenConnectionColumns: Set<String> = setOf("inbound", "traffic", "duration"),
)

@Serializable
data class AppRoutingConfig(
    val routingEnabled: Boolean = false,
    val connectionMode: String = "vpn", // vpn | proxy
    val onlyChosen: Boolean = false,
    val bypass: Set<String> = emptySet(),
    val only: Set<String> = emptySet(),
    val declined: Set<String> = emptySet(),
    val regionSuggested: Set<String> = emptySet(),
    val showSpeed: Boolean = false,
) {
    fun homeMode(missing: Set<String> = emptySet()): String {
        if (!routingEnabled) return "all"
        if (onlyChosen) return "selected"
        val count = bypass.count { it !in missing }
        return if (count > 0) "bypass" else "all"
    }

    fun chosenCount(missing: Set<String> = emptySet()): Int {
        val set = if (onlyChosen) only else bypass
        return set.count { it !in missing }
    }
}

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val launcher: Boolean = true,
)

@Serializable
data class BackupAccountEntry(
    val email: String,
    val sessionToken: String = "",
    val alreadyAdded: Boolean = false,
    val enabled: Boolean = true,
)

@Serializable
data class BackupPreview(
    val version: Int = 1,
    val exportedAtMs: Long = 0L,
    val accounts: List<BackupAccountEntry> = emptyList(),
)

data class SignInState(
    val id: String = "",
    val email: String = "",
    val step: String = "form", // form | email_code | totp | unblock | email_link | working | done | error
    val message: String = "",
    val errorCode: String = "",
    val finished: Boolean = false,
    val succeeded: Boolean = false,
)

data class UpdateCheckState(
    val checking: Boolean = false,
    val upToDate: Boolean = false,
    val availableVersion: String? = null,
    val availableUrl: String? = null,
    val mandatory: Boolean = false,
    val error: String? = null,
)
