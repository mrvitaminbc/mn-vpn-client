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
import com.arman.firefoxvpn.R
import com.arman.firefoxvpn.model.*
import com.arman.firefoxvpn.ui.components.*
import com.arman.firefoxvpn.ui.theme.*
import com.arman.firefoxvpn.ui.util.Formatters
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun HomeScreen(
    status: CoreStatus,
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
        animationSpec = tween(350),
        label = "orbAccent",
    )

    val bgGradient = if (darkTheme) {
        Brush.verticalGradient(listOf(MidnightPalette.Top, MidnightPalette.Bottom))
    } else {
        Brush.verticalGradient(listOf(DayHomePalette.Top, DayHomePalette.Bottom))
    }

    val onBgColor = if (darkTheme) Color.White else MaterialTheme.colorScheme.onSurface
    val mutedBgColor = if (darkTheme) MidnightPalette.Muted else MaterialTheme.colorScheme.onSurfaceVariant

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgGradient),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .widthIn(max = 600.dp)
                .align(Alignment.TopCenter)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Brand header row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Image(
                    painter = painterResource(R.drawable.brand_logo),
                    contentDescription = null,
                    modifier = Modifier.size(26.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = onBgColor,
                )
            }

            Spacer(Modifier.height(12.dp))

            // Central Power Orb
            PowerOrb(
                accentColor = accentColor,
                connected = isConnected,
                connecting = isConnecting,
                darkTheme = darkTheme,
                onClick = onTogglePower,
            )

            Spacer(Modifier.height(18.dp))

            // Headline State
            val stateTitle = when {
                !networkAvailable -> stringResource(R.string.state_waiting)
                status.connectPending || status.state.phase == Phase.STARTING -> stringResource(R.string.state_connecting)
                status.state.phase == Phase.RUNNING -> stringResource(R.string.state_connected)
                status.state.phase == Phase.WAITING -> stringResource(R.string.state_waiting)
                status.state.phase == Phase.ERROR -> stringResource(R.string.state_error)
                else -> stringResource(R.string.state_off)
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

            // Connected Status Pills
            if (isConnected) {
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val latency = status.lastTest?.latencyMs ?: status.proxy.locationLatencyMs
                    val pillColor = if (latency > 0) delayColor(latency, status.proxy.viaWarp) else accentColor
                    Surface(
                        onClick = onTestConnection,
                        shape = RoundedCornerShape(999.dp),
                        color = pillColor.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, pillColor.copy(alpha = 0.3f)),
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .testTag("delay_pill_button"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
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
                                    contentDescription = null,
                                    tint = pillColor,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = if (latency > 0) {
                                        stringResource(R.string.milliseconds, latency)
                                    } else {
                                        stringResource(R.string.test_connection)
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = pillColor,
                                )
                            }
                        }
                    }

                    if (appSettings.showPublicIp && !status.exit?.ip.isNullOrEmpty()) {
                        val ip = status.exit!!.ip
                        Surface(
                            onClick = { clipboard.setText(AnnotatedString(ip)) },
                            shape = RoundedCornerShape(999.dp),
                            color = (if (darkTheme) Color.White else MaterialTheme.colorScheme.surfaceVariant).copy(alpha = if (darkTheme) 0.1f else 0.7f),
                            modifier = Modifier.heightIn(min = 36.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Public,
                                    contentDescription = stringResource(R.string.public_ip),
                                    tint = mutedBgColor,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = ip,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = onBgColor,
                                )
                            }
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
            }

            // Optional Quick VPN Mode Switch
            if (appSettings.showAppModeSwitch) {
                Spacer(Modifier.height(16.dp))
                QuickModeSwitcher(
                    appRouting = appRouting,
                    proxyListen = status.proxy.listen,
                    darkTheme = darkTheme,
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

            Spacer(Modifier.height(22.dp))

            // Location Card
            HomeLocationCard(
                status = status,
                connected = isConnected,
                darkTheme = darkTheme,
                onClick = onOpenServers,
            )

            Spacer(Modifier.height(12.dp))

            // Data Used Card
            HomeQuotaCard(
                status = status,
                darkTheme = darkTheme,
                onClick = onOpenAccounts,
            )

            Spacer(Modifier.height(16.dp))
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
            animation = tween(1400, easing = LinearEasing),
        ),
        label = "spinAngle",
    )

    Box(
        modifier = Modifier.size(210.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val contourRadii = listOf(size.minDimension * 0.37f, size.minDimension * 0.43f, size.minDimension * 0.48f)
            contourRadii.forEachIndexed { idx, baseR ->
                val path = Path()
                val steps = 72
                val amp = baseR * 0.028f
                val lobes = 5 + idx
                for (i in 0..steps) {
                    val theta = (i.toDouble() / steps) * 2.0 * PI
                    val r = baseR + amp * sin(theta * lobes + idx).toFloat()
                    val x = center.x + r * cos(theta).toFloat()
                    val y = center.y + r * sin(theta).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                drawPath(
                    path = path,
                    color = accentColor.copy(alpha = (0.24f - idx * 0.06f).coerceAtLeast(0.05f)),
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

        val discTop = accentColor.copy(alpha = if (darkTheme) 0.95f else 0.92f)
        val discBottom = Color(
            red = (accentColor.red * 0.68f).coerceIn(0f, 1f),
            green = (accentColor.green * 0.68f).coerceIn(0f, 1f),
            blue = (accentColor.blue * 0.78f).coerceIn(0f, 1f),
            alpha = 1f,
        )

        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = Color.Transparent,
            shadowElevation = if (connected) 14.dp else 8.dp,
            modifier = Modifier
                .size(134.dp)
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
                    modifier = Modifier.size(54.dp),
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
        shape = RoundedCornerShape(16.dp),
        color = color.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.28f)),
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
    darkTheme: Boolean,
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
    val containerColor = if (darkTheme) Color.White.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceContainerHigh

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = containerColor,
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
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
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
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HomeLocationCard(
    status: CoreStatus,
    connected: Boolean,
    darkTheme: Boolean,
    onClick: () -> Unit,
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

    val cardColor = if (darkTheme) Color.White.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surface
    val borderColor = if (darkTheme) Color.White.copy(alpha = 0.12f) else MaterialTheme.colorScheme.outlineVariant

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = cardColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .testTag("location_card"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            CountryFlag(code = flagCode, width = 38.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (darkTheme) MidnightPalette.Muted else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (darkTheme) Color.White else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = if (darkTheme) MidnightPalette.Muted else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HomeQuotaCard(
    status: CoreStatus,
    darkTheme: Boolean,
    onClick: () -> Unit,
) {
    val account = status.activeAccount
    val quota = account?.quota
    val cardColor = if (darkTheme) Color.White.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surface
    val borderColor = if (darkTheme) Color.White.copy(alpha = 0.12f) else MaterialTheme.colorScheme.outlineVariant
    val onBg = if (darkTheme) Color.White else MaterialTheme.colorScheme.onSurface
    val muted = if (darkTheme) MidnightPalette.Muted else MaterialTheme.colorScheme.onSurfaceVariant

    val fraction = quota?.fraction ?: 0f
    val ringColor = when {
        quota == null || quota.unlimited -> MaterialTheme.colorScheme.primary
        fraction >= 0.9f -> StatusColors.Bad
        fraction >= 0.75f -> StatusColors.Busy
        else -> StatusColors.Good
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = cardColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .testTag("data_used_card"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier.size(38.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val stroke = 4.dp.toPx()
                    drawArc(
                        color = ringColor.copy(alpha = 0.18f),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = Stroke(width = stroke),
                    )
                    if (quota != null && !quota.unlimited) {
                        drawArc(
                            color = ringColor,
                            startAngle = -90f,
                            sweepAngle = (fraction * 360f).coerceIn(4f, 360f),
                            useCenter = false,
                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                        )
                    }
                }
                Text(
                    text = if (account == null) "—" else if (quota?.unlimited == true) "∞" else "${quota?.percent ?: 0}%",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = onBg,
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = account?.let { Formatters.maskEmail(it.email) }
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
                    fontWeight = FontWeight.SemiBold,
                    color = onBg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = muted,
            )
        }
    }
}
