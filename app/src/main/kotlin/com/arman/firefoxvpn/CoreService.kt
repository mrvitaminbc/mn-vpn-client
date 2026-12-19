package com.arman.firefoxvpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.arman.firefoxvpn.data.TunForwarder
import com.arman.firefoxvpn.data.VpnCoreEngine
import com.arman.firefoxvpn.model.Phase
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream

/**
 * Foreground Android VpnService for FX VPN.
 *
 * Manages the VPN TUN interface (honoring per-app routing include/exclude lists and MTU),
 * runs TunForwarder to tunnel device packets via Mozilla IP Protection / Fastly,
 * monitors network connectivity, and keeps QuickTile and ConnectWidget synchronized.
 */
class CoreService : VpnService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tunInterface: ParcelFileDescriptor? = null
    private var tunForwarder: TunForwarder? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        VpnCoreEngine.init(applicationContext)
        VpnCoreEngine.attachSocketProtector(
            protectTcp = { protect(it) },
            protectUdp = { protect(it) },
        )
        ensureChannel(this)
        observeStatus()
        registerNetworkMonitor()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                turnOff(this)
                return START_NOT_STICKY
            }
            ACTION_RESTART -> {
                VpnCoreEngine.setPowerOn(false)
                closeTun()
                VpnCoreEngine.setPowerOn(true)
            }
            ACTION_RECONNECT -> {
                if (on) {
                    closeTun()
                    setupVpnInterface()
                }
                updateNotification()
                return START_STICKY
            }
            else -> {
                on = true
                VpnCoreEngine.setPowerOn(true)
            }
        }

        promoteForeground()
        if (usesVpn(this)) {
            setupVpnInterface()
        } else {
            closeTun()
        }
        QuickTile.refresh(this)
        ConnectWidget.updateAll(this)
        return START_STICKY
    }

    private fun promoteForeground() {
        val notification = buildNotification(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun observeStatus() {
        serviceScope.launch {
            VpnCoreEngine.status.collect { s ->
                val isRunning = s.state.phase == Phase.RUNNING
                connected = isRunning
                if (s.state.phase == Phase.ERROR && !s.powerOn) {
                    closeTun()
                }
                if (on) {
                    updateNotification()
                }
                QuickTile.refresh(this@CoreService)
                ConnectWidget.updateAll(this@CoreService)
            }
        }
    }

    private fun setupVpnInterface() {
        if (prepare(this) != null) {
            Log.w(TAG, "VPN permission not granted yet; keeping proxy-only mode")
            return
        }
        closeTun()
        val settings = VpnCoreEngine.coreSettings.value
        val routing = VpnCoreEngine.appRouting.value
        val mtu = if (settings.tunMtu in 1280..9000) settings.tunMtu else 1500

        runCatching {
            val builder = Builder()
                .setSession(getString(R.string.app_name))
                .setMtu(mtu)
                .addAddress("10.0.0.2", 32)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("1.1.1.1")
                .addDnsServer("8.8.8.8")

            if (routing.routingEnabled) {
                if (routing.onlyChosen && routing.only.isNotEmpty()) {
                    for (pkg in routing.only) {
                        runCatching { builder.addAllowedApplication(pkg) }
                    }
                } else if (!routing.onlyChosen) {
                    runCatching { builder.addDisallowedApplication(packageName) }
                    for (pkg in routing.bypass) {
                        runCatching { builder.addDisallowedApplication(pkg) }
                    }
                }
            } else {
                runCatching { builder.addDisallowedApplication(packageName) }
            }

            val established = builder.establish()
            tunInterface = established
            if (established != null) {
                VpnCoreEngine.appendLog("INFO", "VPN TUN interface established (MTU=$mtu)")
                val forwarder = TunForwarder(
                    tunFd = established,
                    mtu = mtu,
                    scope = serviceScope,
                    settingsProvider = { VpnCoreEngine.coreSettings.value },
                    activeTokenProvider = { VpnCoreEngine.activeTunnelCredentials() },
                    probeHostProvider = { VpnCoreEngine.probeHostFor(it) },
                    protectSocket = { protect(it) },
                    protectDatagram = { protect(it) },
                    onTraffic = VpnCoreEngine::recordTrafficFromEngine,
                    onConnectionEvent = VpnCoreEngine::recordConnectionEvent,
                    onAuthError = VpnCoreEngine::onTunnelAuthRejected,
                    onLog = VpnCoreEngine::appendLog,
                )
                tunForwarder = forwarder
                forwarder.start()
            } else {
                VpnCoreEngine.appendLog("ERROR", "VpnService.Builder.establish() returned null")
            }
        }.onFailure { e ->
            Log.e(TAG, "Failed to establish VPN interface", e)
            VpnCoreEngine.appendLog("ERROR", "VPN interface error: ${e.message}")
        }
    }

    private fun closeTun() {
        tunForwarder?.stop()
        tunForwarder = null
        runCatching { tunInterface?.close() }
        tunInterface = null
    }

    private fun registerNetworkMonitor() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                VpnCoreEngine.setNetworkAvailable(true)
            }

            override fun onLost(network: Network) {
                val active = cm.activeNetwork
                val caps = active?.let { cm.getNetworkCapabilities(it) }
                val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
                VpnCoreEngine.setNetworkAvailable(hasInternet)
            }
        }
        networkCallback = callback
        runCatching {
            cm.registerNetworkCallback(NetworkRequest.Builder().build(), callback)
        }
    }

    private fun updateNotification() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIFICATION_ID, buildNotification(this))
    }

    override fun onRevoke() {
        turnOff(this)
        super.onRevoke()
    }

    override fun onDestroy() {
        on = false
        connected = false
        closeTun()
        VpnCoreEngine.detachSocketProtector()
        networkCallback?.let { cb ->
            runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
        }
        serviceScope.cancel()
        QuickTile.refresh(this)
        ConnectWidget.updateAll(this)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "CoreService"
        private const val CHANNEL_ID = "vpn_status"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_STOP = "com.arman.firefoxvpn.ACTION_STOP"
        private const val ACTION_RESTART = "com.arman.firefoxvpn.ACTION_RESTART"
        private const val ACTION_RECONNECT = "com.arman.firefoxvpn.ACTION_RECONNECT"

        @Volatile
        var on: Boolean = false
            private set

        @Volatile
        var connected: Boolean = false
            private set

        fun usesVpn(context: Context): Boolean {
            VpnCoreEngine.init(context)
            return VpnCoreEngine.appRouting.value.connectionMode != "proxy"
        }

        fun turnOn(context: Context) {
            VpnCoreEngine.init(context)
            val intent = Intent(context, CoreService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun turnOff(context: Context) {
            on = false
            connected = false
            VpnCoreEngine.setPowerOn(false)
            context.stopService(Intent(context, CoreService::class.java))
            QuickTile.refresh(context)
            ConnectWidget.updateAll(context)
        }

        fun reconnect(context: Context) {
            if (!on) return
            val intent = Intent(context, CoreService::class.java).setAction(ACTION_RECONNECT)
            context.startService(intent)
        }

        fun notifyStateChanged(context: Context) {
            QuickTile.refresh(context)
            ConnectWidget.updateAll(context)
            if (on) {
                val nm = context.getSystemService(NotificationManager::class.java)
                nm?.notify(NOTIFICATION_ID, buildNotification(context))
            }
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notification_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }

        private fun buildNotification(context: Context): Notification {
            val status = VpnCoreEngine.status.value
            val routing = VpnCoreEngine.appRouting.value
            val isProxy = routing.connectionMode == "proxy"

            val title = when {
                !VpnCoreEngine.networkAvailable.value -> context.getString(R.string.notification_no_network)
                status.state.phase == Phase.ERROR -> status.state.message.ifEmpty { context.getString(R.string.state_error) }
                status.state.phase != Phase.RUNNING -> context.getString(R.string.notification_connecting)
                isProxy -> context.getString(R.string.notification_proxy, status.proxy.listen)
                status.warpOnly -> context.getString(R.string.warp)
                else -> status.exit?.countryName?.ifEmpty { null }
                    ?: status.proxy.countryName.ifEmpty { context.getString(R.string.state_connected) }
            }

            val body = if (status.state.phase == Phase.RUNNING && routing.showSpeed) {
                "↓ ${formatRateShort(status.proxy.rateIn)}  ↑ ${formatRateShort(status.proxy.rateOut)}"
            } else if (status.state.phase == Phase.RUNNING) {
                context.getString(R.string.state_connected)
            } else if (status.state.phase == Phase.ERROR) {
                status.connectFailure.take(80)
            } else {
                status.state.message
            }

            val openIntent = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val stopIntent = PendingIntent.getService(
                context,
                1,
                Intent(context, CoreService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val restartIntent = PendingIntent.getService(
                context,
                2,
                Intent(context, CoreService::class.java).setAction(ACTION_RESTART),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(context, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(context)
            }

            return builder
                .setSmallIcon(R.drawable.ic_stat_logo)
                .setContentTitle(title)
                .apply { if (body.isNotEmpty()) setContentText(body) }
                .setContentIntent(openIntent)
                .setOngoing(true)
                .addAction(
                    Notification.Action.Builder(
                        null,
                        context.getString(R.string.notification_stop),
                        stopIntent,
                    ).build(),
                )
                .addAction(
                    Notification.Action.Builder(
                        null,
                        context.getString(R.string.notification_restart),
                        restartIntent,
                    ).build(),
                )
                .build()
        }

        private fun formatRateShort(bytesPerSec: Long): String {
            if (bytesPerSec < 1024) return "$bytesPerSec B/s"
            val kb = bytesPerSec / 1024.0
            if (kb < 1024) return String.format(java.util.Locale.US, "%.0f KB/s", kb)
            val mb = kb / 1024.0
            return String.format(java.util.Locale.US, "%.1f MB/s", mb)
        }
    }
}
