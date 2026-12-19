package com.arman.firefoxvpn.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arman.firefoxvpn.R
import com.arman.firefoxvpn.model.*
import com.arman.firefoxvpn.ui.components.*
import com.arman.firefoxvpn.ui.theme.*
import com.arman.firefoxvpn.ui.util.Formatters
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun HomeScreen(
    status: CoreStatus,
    usage: DataUsage,
    appSettings: AppSettingsData,
    appRouting: AppRoutingConfig,
    networkAvailable: Boolean,
    testingConnection: Boolean,
    vpnDeniedBanner: Boolean,
    darkTheme: Boolean,
    onTogglePower: () -> Unit,
    onRestartProxy: () -> Unit,
    onTestConnection: () -> Unit,
    onOpenServers: () -> Unit,
    onOpenAccounts: () -> Unit,
    onSelectRecommended: () -> Unit,
    onSetAllApps: () -> Unit,
    onSetSelectedApps: () -> Unit,
    onSetProxyMode: () -> Unit,
    onOpenPerAppRouting: () -> Unit,
    onDismissNotice: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboardManager.current
    val isConnected = status.state.phase == Phase.RUNNING && !status.connectPending
    val isConnecting = status.connectPending || status.state.phase == Phase.STARTING
    val isWaiting = status.state.phase == Phase.WAITING && !status.connectPending
    val isError = (status.state.phase == Phase.ERROR || !networkAvailable || vpnDeniedBanner) && !isConnecting

    val accentColor by animateColorAsState(
        targetValue = when {
            isConnected -> if (darkTheme) MidnightPalette.Connected else DayHomePalette.Connected
            isConnecting -> if (darkTheme) MidnightPalette.Busy else DayHomePalette.Busy
            isError -> if (darkTheme) MidnightPalette.Error else DayHomePalette.Error
            isWaiting -> if (darkTheme) MidnightPalette.Busy else DayHomePalette.Busy
            else -> if (darkTheme) MidnightPalette.Idle else DayHomePalette.Idle
        },
        animationSpec = tween(420),
        label = "orbAccent",
    )

    // Live connection uptime ticker
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(isConnected, status.state.sinceMs) {
        while (isConnected) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }
    val uptimeText = remember(isConnected, status.state.sinceMs, nowMs) {
        val since = status.state.sinceMs
        if (!isConnected || since == null || since <= 0L) {
            "00:00:00"
        } else {
            val totalSec = ((nowMs - since) / 1000L).coerceAtLeast(0L)
            val h = totalSec / 3600L
            val m = (totalSec % 3600L) / 60L
            val s = totalSec % 60L
            String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
        }
    }

    val bgGradient = if (darkTheme) {
        Brush.verticalGradient(listOf(MidnightPalette.Top, MidnightPalette.Mid, MidnightPalette.Bottom))
    } else {
        Brush.verticalGradient(listOf(DayHomePalette.Top, DayHomePalette.Mid, DayHomePalette.Bottom))
    }

    val onBgColor = if (darkTheme) Color.White else MaterialTheme.colorScheme.onSurface
    val mutedBgColor = if (darkTheme) MidnightPalette.Muted else MaterialTheme.colorScheme.onSurfaceVariant
    val cardBg = if (darkTheme) MidnightPalette.CardGlass.copy(alpha = 0.85f) else DayHomePalette.CardGlass
    val cardBorder = if (darkTheme) MidnightPalette.CardBorder else DayHomePalette.CardBorder

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgGradient),
    ) {
        // Atmospheric ambient radial glow layer
        Canvas(modifier = Modifier.fillMaxSize()) {
            val glowCenter = Offset(size.width * 0.5f, size.height * 0.27f)
            val radius = size.minDimension * 0.68f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accentColor.copy(alpha = if (isConnected) 0.22f else 0.13f),
                        accentColor.copy(alpha = 0.04f),
                        Color.Transparent,
                    ),
                    center = glowCenter,
                    radius = radius,
                ),
                center = glowCenter,
                radius = radius,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .widthIn(max = 600.dp)
                .align(Alignment.TopCenter)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Sleek Cockpit Header Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = accentColor.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.28f)),
                        modifier = Modifier.size(38.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Image(
                                painter = painterResource(R.drawable.brand_logo),
                                contentDescription = stringResource(R.string.app_name),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = onBgColor,
                        )
                        Text(
                            text = if (isConnected) {
                                Formatters.ltr(uptimeText)
                            } else {
                                stringResource(R.string.ui_protocol_h2)
                            },
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = if (isConnected) MonoFontFamily else MaterialTheme.typography.labelSmall.fontFamily,
                            ),
                            color = if (isConnected) accentColor else mutedBgColor,
                        )
                    }
                }

                // Live Engine Protocol Pill
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = cardBg,
                    border = BorderStroke(1.dp, cardBorder),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(accentColor),
                        )
                        Text(
                            text = if (status.proxy.viaWarp) {
                                stringResource(R.string.warp)
                            } else {
                                stringResource(R.string.ui_protocol_h2)
                            },
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = MonoFontFamily,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = onBgColor,
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Central Power Orb
            PowerOrb(
                accentColor = accentColor,
                connected = isConnected,
                connecting = isConnecting,
                darkTheme = darkTheme,
                onClick = onTogglePower,
            )

            Spacer(Modifier.height(14.dp))

            // Headline State
            val stateTitle = when {
                status.connectPending || status.state.phase == Phase.STARTING -> stringResource(R.string.state_connecting)
                status.state.phase == Phase.RUNNING -> "Connected"
                !networkAvailable -> stringResource(R.string.state_waiting)
                status.state.phase == Phase.WAITING -> stringResource(R.string.state_waiting)
                status.state.phase == Phase.ERROR -> stringResource(R.string.state_error)
                else -> "Disconnected"
            }
            Text(
                text = stateTitle,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = onBgColor,
            )

            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(
                    if (status.powerOn) R.string.tap_to_disconnect_phone else R.string.tap_to_connect_phone,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = mutedBgColor,
            )

            Spacer(Modifier.height(16.dp))

            // Live Speed & Total Data Card (Download / Upload speed + total received / sent)
            val downSpeed = if (isConnected) status.proxy.rateIn else 0L
            val upSpeed = if (isConnected) status.proxy.rateOut else 0L
            val totalDown = maxOf(usage.vpnDown, status.proxy.bytesIn)
            val totalUp = maxOf(usage.vpnUp, status.proxy.bytesOut)

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = cardBg,
                border = BorderStroke(1.dp, cardBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TelemetryMetric(
                            icon = Icons.Rounded.South,
                            tint = DownloadColor,
                            label = stringResource(R.string.usage_down),
                            speedValue = Formatters.formatRate(downSpeed),
                            totalValue = "${stringResource(R.string.usage_total)}: ${Formatters.formatBytes(totalDown)}",
                            onBg = onBgColor,
                            muted = mutedBgColor,
                            modifier = Modifier.weight(1f),
                        )

                        VerticalDivider(
                            modifier = Modifier
                                .height(44.dp)
                                .padding(horizontal = 10.dp),
                            color = cardBorder,
                        )

                        TelemetryMetric(
                            icon = Icons.Rounded.North,
                            tint = UploadColor,
                            label = stringResource(R.string.usage_up),
                            speedValue = Formatters.formatRate(upSpeed),
                            totalValue = "${stringResource(R.string.usage_total)}: ${Formatters.formatBytes(totalUp)}",
                            onBg = onBgColor,
                            muted = mutedBgColor,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    if (isConnected) {
                        val latency = status.lastTest?.latencyMs ?: status.proxy.locationLatencyMs
                        val pillColor = if (latency > 0) delayColor(latency, status.proxy.viaWarp) else accentColor
                        HorizontalDivider(color = cardBorder.copy(alpha = 0.7f))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.test_connection),
                                style = MaterialTheme.typography.labelMedium,
                                color = mutedBgColor,
                            )
                            Surface(
                                onClick = onTestConnection,
                                shape = RoundedCornerShape(12.dp),
                                color = pillColor.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, pillColor.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("delay_pill_button"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (testingConnection) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp,
                                            color = pillColor,
                                        )
                                        Text(
                                            text = stringResource(R.string.testing),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = pillColor,
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.Speed,
                                            contentDescription = stringResource(R.string.test_connection),
                                            tint = pillColor,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = if (latency > 0) {
                                                stringResource(R.string.milliseconds, latency)
                                            } else {
                                                stringResource(R.string.test_connection)
                                            },
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontFamily = if (latency > 0) MonoFontFamily else MaterialTheme.typography.labelMedium.fontFamily,
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                            color = pillColor,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (isConnected) {

                // Public Exit IP pill
                if (appSettings.showPublicIp && !status.exit?.ip.isNullOrEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    val ip = status.exit!!.ip
                    Surface(
                        onClick = { clipboard.setText(AnnotatedString(ip)) },
                        shape = RoundedCornerShape(999.dp),
                        color = cardBg,
                        border = BorderStroke(1.dp, cardBorder),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Public,
                                contentDescription = stringResource(R.string.public_ip),
                                tint = accentColor,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = Formatters.ltr(ip),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = MonoFontFamily,
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = onBgColor,
                            )
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = stringResource(R.string.ui_tap_to_copy),
                                tint = mutedBgColor,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }

                if (status.proxy.viaWarp) {
                    Spacer(Modifier.height(8.dp))
                    StatusPill(
                        text = stringResource(R.string.warp_helped),
                        color = WarpOrange,
                    )
                }

                status.exitMismatch?.let { mismatch ->
                    Spacer(Modifier.height(8.dp))
                    StatusPill(
                        text = stringResource(
                            R.string.exit_mismatch,
                            countryDisplayName(mismatch.chosenCountryCode, mismatch.chosenCountryName),
                            countryDisplayName(mismatch.exitCountryCode, mismatch.exitCountryName),
                        ),
                        color = StatusColors.Busy,
                    )
                }
            }

            // Problem / Waiting / Permission banners
            if (vpnDeniedBanner) {
                Spacer(Modifier.height(14.dp))
                HomeAlertCard(
                    icon = Icons.Rounded.GppMaybe,
                    color = StatusColors.Bad,
                    message = stringResource(R.string.vpn_not_allowed),
                )
            } else if (!networkAvailable) {
                Spacer(Modifier.height(14.dp))
                HomeAlertCard(
                    icon = Icons.Rounded.WifiOff,
                    color = StatusColors.Bad,
                    message = stringResource(R.string.no_network),
                )
            } else if (isWaiting) {
                Spacer(Modifier.height(14.dp))
                val msg = when {
                    status.totalAccounts == 0 -> stringResource(R.string.waiting_for_account)
                    status.state.code == StateCode.NO_ACCOUNTS -> stringResource(R.string.waiting_for_enabled_account)
                    status.state.code == StateCode.WAITING_FOR_NETWORK -> stringResource(R.string.waiting_for_network)
                    else -> status.state.message.ifEmpty { stringResource(R.string.waiting_for_account) }
                }
                HomeAlertCard(
                    icon = Icons.Rounded.HourglassTop,
                    color = StatusColors.Busy,
                    message = msg,
                    actionLabel = if (status.totalAccounts == 0 || status.state.code == StateCode.NO_ACCOUNTS) {
                        stringResource(R.string.nav_accounts)
                    } else null,
                    onAction = onOpenAccounts,
                )
            } else if (status.state.phase == Phase.ERROR) {
                Spacer(Modifier.height(14.dp))
                HomeAlertCard(
                    icon = Icons.Rounded.ErrorOutline,
                    color = StatusColors.Bad,
                    message = status.state.message.ifEmpty { failureMessageForCode(status.lastTest?.errorCode ?: "") },
                    actionLabel = if (status.lastTest?.errorCode == FailureCode.LOCATION_REFUSED) {
                        stringResource(R.string.use_recommended_location)
                    } else {
                        stringResource(R.string.restart_proxy)
                    },
                    onAction = {
                        if (status.lastTest?.errorCode == FailureCode.LOCATION_REFUSED) {
                            onSelectRecommended()
                        } else {
                            onRestartProxy()
                        }
                    },
                )
            } else if (status.totalAccounts == 0) {
                Spacer(Modifier.height(16.dp))
                QuickSetupCard(
                    darkTheme = darkTheme,
                    onClick = onOpenAccounts,
                )
            }

            // Optional Quick VPN Mode Switch
            if (appSettings.showAppModeSwitch) {
                Spacer(Modifier.height(16.dp))
                QuickModeSwitcher(
                    appRouting = appRouting,
                    proxyListen = status.proxy.listen,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    onAllApps = onSetAllApps,
                    onSelectedApps = onSetSelectedApps,
                    onProxy = onSetProxyMode,
                    onEditApps = onOpenPerAppRouting,
                )
            }

            // Notices
            val visibleNotices = status.notices.filter { it.kind != "port" }
            for (notice in visibleNotices) {
                Spacer(Modifier.height(12.dp))
                HomeAlertCard(
                    icon = Icons.Rounded.Info,
                    color = StatusColors.Busy,
                    message = stringResource(R.string.notice_command),
                    actionLabel = stringResource(R.string.dismiss),
                    onAction = { onDismissNotice(notice.id) },
                )
            }

            Spacer(Modifier.height(16.dp))

            // Vertical Full-Width Cards: Server on TOP, Active Account BELOW
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HomeLocationBentoCard(
                    status = status,
                    connected = isConnected,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    onBg = onBgColor,
                    muted = mutedBgColor,
                    onClick = onOpenServers,
                    modifier = Modifier.fillMaxWidth(),
                )

                HomeQuotaBentoCard(
                    status = status,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    onBg = onBgColor,
                    muted = mutedBgColor,
                    onClick = onOpenAccounts,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(18.dp))
        }
    }
}

@Composable
private fun TelemetryMetric(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    label: String,
    speedValue: String,
    totalValue: String,
    onBg: Color,
    muted: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = tint.copy(alpha = 0.14f),
            modifier = Modifier.size(34.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = tint,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = speedValue,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = MonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                ),
                color = onBg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = totalValue,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = MonoFontFamily,
                    fontSize = 11.sp,
                ),
                color = muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun QuickSetupCard(
    darkTheme: Boolean,
    onClick: () -> Unit,
) {
    val accent = if (darkTheme) MidnightPalette.Idle else BrandIndigo
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = accent.copy(alpha = if (darkTheme) 0.16f else 0.1f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = accent,
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.PersonAdd,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.ui_quick_setup_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.ui_quick_setup_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = stringResource(R.string.ui_setup_account_cta),
                tint = accent,
            )
        }
    }
}

@Composable
private fun PowerOrb(
    accentColor: Color,
    connected: Boolean,
    connecting: Boolean,
    darkTheme: Boolean,
    onClick: () -> Unit,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "orbSpin")
    val spinAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
        ),
        label = "spinAngle",
    )
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulseScale",
    )

    Box(
        modifier = Modifier.size(204.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val contourRadii = listOf(size.minDimension * 0.37f, size.minDimension * 0.43f, size.minDimension * 0.48f)
            val factor = if (connected) pulseScale else 1f
            contourRadii.forEachIndexed { idx, baseR ->
                val scaledR = baseR * (1f + (factor - 1f) * (1f + idx * 0.25f))
                val path = Path()
                val steps = 72
                val amp = scaledR * 0.024f
                val lobes = 5 + idx
                for (i in 0..steps) {
                    val theta = (i.toDouble() / steps) * 2.0 * PI
                    val r = scaledR + amp * sin(theta * lobes + idx).toFloat()
                    val x = center.x + r * cos(theta).toFloat()
                    val y = center.y + r * sin(theta).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                drawPath(
                    path = path,
                    color = accentColor.copy(alpha = (0.28f - idx * 0.07f).coerceAtLeast(0.05f)),
                    style = Stroke(width = 1.4.dp.toPx()),
                )
            }

            if (connecting) {
                val ringRadius = size.minDimension * 0.38f
                rotate(spinAngle, pivot = center) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            0.0f to Color.Transparent,
                            0.65f to accentColor.copy(alpha = 0.85f),
                            1.0f to accentColor,
                            center = center,
                        ),
                        startAngle = 0f,
                        sweepAngle = 240f,
                        useCenter = false,
                        topLeft = Offset(center.x - ringRadius, center.y - ringRadius),
                        size = Size(ringRadius * 2f, ringRadius * 2f),
                        style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }
        }

        val discTop = accentColor.copy(alpha = if (darkTheme) 0.98f else 0.94f)
        val discBottom = Color(
            red = (accentColor.red * 0.58f).coerceIn(0f, 1f),
            green = (accentColor.green * 0.60f).coerceIn(0f, 1f),
            blue = (accentColor.blue * 0.78f).coerceIn(0f, 1f),
            alpha = 1f,
        )

        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = Color.Transparent,
            border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.25f)),
            shadowElevation = if (connected) 18.dp else 10.dp,
            modifier = Modifier
                .size(132.dp)
                .testTag("power_orb_button"),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.linearGradient(listOf(discTop, discBottom))),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PowerSettingsNew,
                    contentDescription = stringResource(
                        if (connected) R.string.tap_to_disconnect_phone else R.string.tap_to_connect_phone,
                    ),
                    tint = Color.White,
                    modifier = Modifier.size(52.dp),
                )
            }
        }
    }
}

@Composable
private fun HomeAlertCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    color: Color,
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = color.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.3f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(icon, contentDescription = null, tint = color)
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null && onAction != null) {
                TextButton(
                    onClick = onAction,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(actionLabel, color = color, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun QuickModeSwitcher(
    appRouting: AppRoutingConfig,
    proxyListen: String,
    cardBg: Color,
    cardBorder: Color,
    onAllApps: () -> Unit,
    onSelectedApps: () -> Unit,
    onProxy: () -> Unit,
    onEditApps: () -> Unit,
) {
    val activeKey = when {
        appRouting.connectionMode == "proxy" -> "proxy"
        appRouting.routingEnabled && appRouting.onlyChosen -> "selected"
        else -> "all"
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = cardBg,
            border = BorderStroke(1.dp, cardBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(modifier = Modifier.padding(4.dp)) {
                listOf(
                    Triple("all", stringResource(R.string.mode_all_apps), onAllApps),
                    Triple("selected", stringResource(R.string.mode_selected_apps), onSelectedApps),
                    Triple("proxy", stringResource(R.string.mode_proxy), onProxy),
                ).forEach { (key, label, action) ->
                    val selected = activeKey == key
                    Surface(
                        onClick = action,
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        if (activeKey == "selected") {
            val count = appRouting.only.size
            TextButton(onClick = onEditApps, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(
                    if (count == 1) stringResource(R.string.selected_apps_count_one)
                    else stringResource(R.string.selected_apps_count_other, count),
                )
            }
        } else if (activeKey == "proxy") {
            Text(
                text = "${stringResource(R.string.mode_proxy_only)} · ${Formatters.ltr(proxyListen)}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HomeLocationBentoCard(
    status: CoreStatus,
    connected: Boolean,
    cardBg: Color,
    cardBorder: Color,
    onBg: Color,
    muted: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val flagCode: String
    val name: String
    val caption: String

    val selectionLower = status.selection.lowercase()
    when {
        status.warpOnly -> {
            val exit = status.exit
            if (connected && exit != null && exit.countryCode.length == 2) {
                flagCode = exit.countryCode
                name = countryDisplayName(exit.countryCode, exit.countryName)
                caption = stringResource(R.string.warp)
            } else {
                flagCode = "WARP"
                name = stringResource(R.string.warp)
                caption = stringResource(R.string.home_location)
            }
        }
        connected && status.proxy.countryCode.isNotEmpty() -> {
            val code = if (!status.proxy.countryCode.equals("REC", true)) {
                status.proxy.countryCode
            } else {
                status.exit?.countryCode?.takeIf { it.length == 2 } ?: "REC"
            }
            flagCode = code
            name = countryDisplayName(code, status.proxy.countryName)
            caption = when (selectionLower) {
                "" -> stringResource(R.string.recommended_location)
                "fastest" -> stringResource(R.string.mode_fastest)
                else -> stringResource(R.string.connected_to)
            }
        }
        selectionLower == "fastest" -> {
            flagCode = "REC"
            name = stringResource(R.string.mode_fastest)
            caption = stringResource(R.string.home_location)
        }
        selectionLower.isEmpty() || selectionLower == "rec" -> {
            flagCode = "REC"
            name = stringResource(R.string.recommended_location)
            caption = stringResource(R.string.home_location)
        }
        else -> {
            flagCode = status.selection.uppercase()
            name = countryDisplayName(status.selection, status.selectionName)
            caption = stringResource(R.string.home_location)
        }
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = cardBg,
        border = BorderStroke(1.dp, cardBorder),
        modifier = modifier
            .heightIn(min = 76.dp)
            .testTag("location_card"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            CountryFlag(code = flagCode, width = 38.dp)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelSmall,
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = onBg,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = stringResource(R.string.nav_servers),
                tint = muted,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun HomeQuotaBentoCard(
    status: CoreStatus,
    cardBg: Color,
    cardBorder: Color,
    onBg: Color,
    muted: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val account = status.activeAccount
    val quota = account?.quota

    val fraction = quota?.fraction ?: 0f
    val ringColor = when {
        quota == null || quota.unlimited -> MaterialTheme.colorScheme.primary
        fraction >= 0.9f -> StatusColors.Bad
        fraction >= 0.75f -> StatusColors.Busy
        else -> StatusColors.Good
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = cardBg,
        border = BorderStroke(1.dp, cardBorder),
        modifier = modifier
            .heightIn(min = 76.dp)
            .testTag("data_used_card"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier.size(40.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val stroke = 3.5.dp.toPx()
                    drawArc(
                        color = ringColor.copy(alpha = 0.2f),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = Stroke(width = stroke),
                    )
                    if (quota != null && !quota.unlimited) {
                        drawArc(
                            color = ringColor,
                            startAngle = -90f,
                            sweepAngle = (fraction * 360f).coerceIn(6f, 360f),
                            useCenter = false,
                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                        )
                    }
                }
                Text(
                    text = if (account == null) "—" else if (quota?.unlimited == true) "∞" else "${quota?.percent ?: 0}%",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = MonoFontFamily,
                        fontSize = 11.sp,
                    ),
                    fontWeight = FontWeight.Bold,
                    color = onBg,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = account?.let { "${stringResource(R.string.active_account)} · ${Formatters.maskEmail(it.email)}" }
                        ?: stringResource(R.string.no_active_account),
                    style = MaterialTheme.typography.labelSmall,
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val mainText = when {
                    account == null -> stringResource(R.string.nav_accounts)
                    quota == null -> stringResource(R.string.quota_not_read)
                    quota.unlimited -> stringResource(R.string.unlimited)
                    else -> stringResource(
                        R.string.used_of,
                        Formatters.formatBytes(quota.usedBytes),
                        Formatters.formatBytes(quota.limitBytes),
                    )
                }
                Text(
                    text = mainText,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = onBg,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = stringResource(R.string.nav_accounts),
                tint = muted,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}
