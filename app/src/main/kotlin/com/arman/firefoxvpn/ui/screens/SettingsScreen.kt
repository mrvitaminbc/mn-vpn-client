package com.arman.firefoxvpn.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.arman.firefoxvpn.R
import com.arman.firefoxvpn.model.*
import com.arman.firefoxvpn.ui.components.regionLabel
import com.arman.firefoxvpn.ui.theme.StatusColors
import com.arman.firefoxvpn.ui.theme.WarpOrange
import com.arman.firefoxvpn.ui.util.Formatters

enum class SettingsSection {
    GENERAL,
    CONNECTION,
    ROUTING,
    DNS,
    WARP,
    RELAY,
    TLS_FRAGMENT,
    UPSTREAM_PROXY,
    DATA_USAGE,
    ABOUT,
}

private sealed class SettingsSearchTarget {
    data class Section(val section: SettingsSection) : SettingsSearchTarget()
    data object Servers : SettingsSearchTarget()
    data object Accounts : SettingsSearchTarget()
    data object Logs : SettingsSearchTarget()
    data object BypassApps : SettingsSearchTarget()
    data object Reset : SettingsSearchTarget()
}

private data class SettingsSearchEntry(
    val title: String,
    val subtitle: String,
    val group: String,
    val icon: ImageVector,
    val target: SettingsSearchTarget,
    val keywords: String = "",
)

@Composable
fun SettingsScreen(
    status: CoreStatus,
    coreSettings: CoreSettings,
    appSettings: AppSettingsData,
    appRouting: AppRoutingConfig,
    warpInfo: WarpInfo,
    updateState: UpdateCheckState,
    onOpenSection: (SettingsSection) -> Unit,
    onOpenServers: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenBypassApps: () -> Unit,
    onResetSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var search by remember { mutableStateOf("") }
    var showResetDialog by remember { mutableStateOf(false) }
    var toastMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(toastMsg) {
        val m = toastMsg ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(m)
        toastMsg = null
    }

    val resetDoneText = stringResource(R.string.reset_settings_done)
    val scheme = MaterialTheme.colorScheme

    val warpSub = when (coreSettings.warpModeKey) {
        "only" -> stringResource(R.string.warp_mode_only)
        "always" -> stringResource(R.string.warp_mode_always)
        "auto" -> stringResource(R.string.warp_mode_auto)
        else -> stringResource(R.string.warp_mode_off)
    }
    val dnsSub = when (coreSettings.dnsPreset) {
        "system" -> stringResource(R.string.dns_system)
        "custom" -> stringResource(R.string.dns_custom)
        else -> stringResource(R.string.dns_auto)
    }
    val routingSub = if (coreSettings.routingRegion.isNotEmpty()) {
        regionLabel(coreSettings.routingRegion)
    } else {
        stringResource(R.string.region_none)
    }
    val tlsSub = when (coreSettings.networkTlsFragment) {
        "off" -> stringResource(R.string.tls_fragment_off)
        "first_byte" -> stringResource(R.string.tls_fragment_first_byte)
        "sni" -> stringResource(R.string.tls_fragment_sni)
        "sni_delay" -> stringResource(R.string.tls_fragment_sni_delay)
        "record" -> stringResource(R.string.tls_fragment_record)
        "random_multi" -> stringResource(R.string.tls_fragment_random_multi)
        else -> stringResource(R.string.tls_fragment_auto)
    }
    val relaySub = when {
        coreSettings.networkApiRelayEnabled && coreSettings.networkApiRelayUrl.isNotEmpty() ->
            stringResource(R.string.personal_relay)
        coreSettings.networkSharedRelay -> stringResource(R.string.shared_relay)
        else -> stringResource(R.string.warp_mode_off)
    }
    val upstreamSub = coreSettings.networkUpstreamProxy.ifEmpty { stringResource(R.string.warp_mode_off) }
    val connModeSub = when {
        appRouting.connectionMode == "proxy" -> "${stringResource(R.string.mode_proxy_only)} · ${coreSettings.proxyListen}"
        appRouting.routingEnabled && appRouting.onlyChosen -> stringResource(R.string.mode_selected_apps)
        appRouting.routingEnabled && appRouting.bypass.isNotEmpty() -> stringResource(R.string.app_mode_exclude)
        else -> stringResource(R.string.mode_vpn)
    }
    val bypassSub = when {
        !appRouting.routingEnabled -> stringResource(R.string.mode_all_apps_hint)
        appRouting.onlyChosen -> stringResource(R.string.selected_apps_count_other, appRouting.only.size)
        else -> stringResource(R.string.bypass_apps_count_other, appRouting.bypass.size)
    }
    val accountsSub = if (status.totalAccounts == 0) {
        stringResource(R.string.no_accounts)
    } else {
        "${status.enabledAccounts}/${status.totalAccounts}"
    }
    val serversSub = when (status.selection.lowercase()) {
        "", "rec" -> stringResource(R.string.mode_recommended)
        "fastest" -> stringResource(R.string.mode_fastest)
        else -> status.selectionName.ifEmpty { status.selection.uppercase() }
    }

    val allSearchEntries = listOf(
        SettingsSearchEntry(
            title = stringResource(R.string.section_general),
            subtitle = "${stringResource(R.string.language)}, ${stringResource(R.string.theme)}, ${stringResource(R.string.sign_in_method)}",
            group = stringResource(R.string.section_general),
            icon = Icons.Rounded.Tune,
            target = SettingsSearchTarget.Section(SettingsSection.GENERAL),
            keywords = "language theme public ip notification speed mode switch account threshold",
        ),
        SettingsSearchEntry(
            title = stringResource(R.string.nav_servers),
            subtitle = serversSub,
            group = stringResource(R.string.section_general),
            icon = Icons.Rounded.Public,
            target = SettingsSearchTarget.Servers,
            keywords = "country location delay ping",
        ),
        SettingsSearchEntry(
            title = stringResource(R.string.nav_accounts),
            subtitle = accountsSub,
            group = stringResource(R.string.section_general),
            icon = Icons.Rounded.Person,
            target = SettingsSearchTarget.Accounts,
            keywords = "firefox quota sign in backup",
        ),
        SettingsSearchEntry(
            title = stringResource(R.string.section_connection),
            subtitle = connModeSub,
            group = stringResource(R.string.group_network),
            icon = Icons.Rounded.Cable,
            target = SettingsSearchTarget.Section(SettingsSection.CONNECTION),
            keywords = "vpn proxy port listen mtu protocol http3 quic ipv6 sleep",
        ),
        SettingsSearchEntry(
            title = stringResource(R.string.bypass_apps),
            subtitle = bypassSub,
            group = stringResource(R.string.group_network),
            icon = Icons.Rounded.Apps,
            target = SettingsSearchTarget.BypassApps,
            keywords = "per-app split tunnel exclude include",
        ),
        SettingsSearchEntry(
            title = stringResource(R.string.section_routing),
            subtitle = routingSub,
            group = stringResource(R.string.group_network),
            icon = Icons.Rounded.AltRoute,
            target = SettingsSearchTarget.Section(SettingsSection.ROUTING),
            keywords = "region rules geosite geoip ads direct block",
        ),
        SettingsSearchEntry(
            title = stringResource(R.string.section_dns),
            subtitle = dnsSub,
            group = stringResource(R.string.group_network),
            icon = Icons.Rounded.Dns,
            target = SettingsSearchTarget.Section(SettingsSection.DNS),
            keywords = "doh dot resolver fallback test",
        ),
        SettingsSearchEntry(
            title = stringResource(R.string.warp),
            subtitle = warpSub,
            group = stringResource(R.string.section_bypass),
            icon = Icons.Rounded.Shield,
            target = SettingsSearchTarget.Section(SettingsSection.WARP),
            keywords = "cloudflare sni endpoint fragment scan mtu masque wireguard",
        ),
        SettingsSearchEntry(
            title = stringResource(R.string.api_relay),
            subtitle = relaySub,
            group = stringResource(R.string.section_bypass),
            icon = Icons.Rounded.SwapCalls,
            target = SettingsSearchTarget.Section(SettingsSection.RELAY),
            keywords = "worker relay health shared personal",
        ),
        SettingsSearchEntry(
            title = stringResource(R.string.tls_fragment),
            subtitle = tlsSub,
            group = stringResource(R.string.section_bypass),
            icon = Icons.Rounded.Splitscreen,
            target = SettingsSearchTarget.Section(SettingsSection.TLS_FRAGMENT),
            keywords = "sni first byte record dpi",
        ),
        SettingsSearchEntry(
            title = stringResource(R.string.upstream_proxy),
            subtitle = upstreamSub,
            group = stringResource(R.string.section_bypass),
            icon = Icons.Rounded.Hub,
            target = SettingsSearchTarget.Section(SettingsSection.UPSTREAM_PROXY),
            keywords = "socks5 http chain proxy",
        ),
        SettingsSearchEntry(
            title = stringResource(R.string.data_usage),
            subtitle = stringResource(R.string.total_traffic),
            group = stringResource(R.string.group_app),
            icon = Icons.Rounded.DataUsage,
            target = SettingsSearchTarget.Section(SettingsSection.DATA_USAGE),
            keywords = "traffic bandwidth history chart",
        ),
        SettingsSearchEntry(
            title = stringResource(R.string.nav_logs),
            subtitle = stringResource(R.string.tab_connections),
            group = stringResource(R.string.group_app),
            icon = Icons.Rounded.ReceiptLong,
            target = SettingsSearchTarget.Logs,
            keywords = "debug log connections",
        ),
        SettingsSearchEntry(
            title = stringResource(R.string.nav_about),
            subtitle = "v${status.version}",
            group = stringResource(R.string.group_app),
            icon = Icons.Rounded.Info,
            target = SettingsSearchTarget.Section(SettingsSection.ABOUT),
            keywords = "version update github source",
        ),
        SettingsSearchEntry(
            title = stringResource(R.string.reset_settings),
            subtitle = "",
            group = stringResource(R.string.group_app),
            icon = Icons.Rounded.RestartAlt,
            target = SettingsSearchTarget.Reset,
            keywords = "default restore",
        ),
    )

    fun handleTarget(target: SettingsSearchTarget) {
        when (target) {
            is SettingsSearchTarget.Section -> onOpenSection(target.section)
            SettingsSearchTarget.Servers -> onOpenServers()
            SettingsSearchTarget.Accounts -> onOpenAccounts()
            SettingsSearchTarget.Logs -> onOpenLogs()
            SettingsSearchTarget.BypassApps -> onOpenBypassApps()
            SettingsSearchTarget.Reset -> showResetDialog = true
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .widthIn(max = 680.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )

            TextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text(stringResource(R.string.search)) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (search.isNotEmpty()) {
                        IconButton(onClick = { search = "" }) {
                            Icon(Icons.Rounded.Clear, contentDescription = stringResource(R.string.clear))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = scheme.surfaceContainerHigh,
                    unfocusedContainerColor = scheme.surfaceContainerLow,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_search_input"),
            )

            val folded = Formatters.foldForSearch(search)
            if (folded.isNotEmpty()) {
                val hits = allSearchEntries.filter {
                    Formatters.foldForSearch(it.title).contains(folded) ||
                        Formatters.foldForSearch(it.subtitle).contains(folded) ||
                        Formatters.foldForSearch(it.keywords).contains(folded)
                }
                if (hits.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.settings_no_match),
                            color = scheme.onSurfaceVariant,
                        )
                    }
                } else {
                    SettingsGroupCard {
                        hits.forEachIndexed { idx, entry ->
                            if (idx > 0) HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = scheme.outlineVariant.copy(alpha = 0.35f))
                            SettingsRow(
                                icon = entry.icon,
                                title = entry.title,
                                subtitle = entry.subtitle.ifEmpty { entry.group },
                                onClick = { handleTarget(entry.target) },
                                testTag = "settings_hit_$idx",
                            )
                        }
                    }
                }
            } else {
                // General group
                SettingsSectionHeader(stringResource(R.string.section_general))
                SettingsGroupCard {
                    SettingsRow(
                        icon = Icons.Rounded.Tune,
                        title = stringResource(R.string.section_general),
                        subtitle = "${stringResource(R.string.language)}, ${stringResource(R.string.theme)}",
                        onClick = { onOpenSection(SettingsSection.GENERAL) },
                        testTag = "settings_general_row",
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = scheme.outlineVariant.copy(alpha = 0.35f))
                    SettingsRow(
                        icon = Icons.Rounded.Public,
                        title = stringResource(R.string.nav_servers),
                        subtitle = serversSub,
                        onClick = onOpenServers,
                        testTag = "settings_servers_row",
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = scheme.outlineVariant.copy(alpha = 0.35f))
                    SettingsRow(
                        icon = Icons.Rounded.Person,
                        title = stringResource(R.string.nav_accounts),
                        subtitle = accountsSub,
                        onClick = onOpenAccounts,
                        testTag = "settings_accounts_row",
                    )
                }

                // Network group
                SettingsSectionHeader(stringResource(R.string.group_network))
                SettingsGroupCard {
                    SettingsRow(
                        icon = Icons.Rounded.Cable,
                        title = stringResource(R.string.section_connection),
                        subtitle = connModeSub,
                        onClick = { onOpenSection(SettingsSection.CONNECTION) },
                        testTag = "settings_connection_row",
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = scheme.outlineVariant.copy(alpha = 0.35f))
                    SettingsRow(
                        icon = Icons.Rounded.Apps,
                        title = stringResource(R.string.bypass_apps),
                        subtitle = bypassSub,
                        onClick = onOpenBypassApps,
                        testTag = "settings_per_app_row",
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = scheme.outlineVariant.copy(alpha = 0.35f))
                    SettingsRow(
                        icon = Icons.Rounded.AltRoute,
                        title = stringResource(R.string.section_routing),
                        subtitle = routingSub,
                        onClick = { onOpenSection(SettingsSection.ROUTING) },
                        testTag = "settings_routing_row",
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = scheme.outlineVariant.copy(alpha = 0.35f))
                    SettingsRow(
                        icon = Icons.Rounded.Dns,
                        title = stringResource(R.string.section_dns),
                        subtitle = dnsSub,
                        onClick = { onOpenSection(SettingsSection.DNS) },
                        testTag = "settings_dns_row",
                    )
                }

                // Bypass group
                SettingsSectionHeader(stringResource(R.string.section_bypass))
                SettingsGroupCard {
                    SettingsRow(
                        icon = Icons.Rounded.Shield,
                        title = stringResource(R.string.warp),
                        subtitle = warpSub,
                        accent = if (warpInfo.active) WarpOrange else null,
                        onClick = { onOpenSection(SettingsSection.WARP) },
                        testTag = "settings_warp_row",
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = scheme.outlineVariant.copy(alpha = 0.35f))
                    SettingsRow(
                        icon = Icons.Rounded.SwapCalls,
                        title = stringResource(R.string.api_relay),
                        subtitle = relaySub,
                        onClick = { onOpenSection(SettingsSection.RELAY) },
                        testTag = "settings_relay_row",
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = scheme.outlineVariant.copy(alpha = 0.35f))
                    SettingsRow(
                        icon = Icons.Rounded.Splitscreen,
                        title = stringResource(R.string.tls_fragment),
                        subtitle = tlsSub,
                        onClick = { onOpenSection(SettingsSection.TLS_FRAGMENT) },
                        testTag = "settings_tls_row",
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = scheme.outlineVariant.copy(alpha = 0.35f))
                    SettingsRow(
                        icon = Icons.Rounded.Hub,
                        title = stringResource(R.string.upstream_proxy),
                        subtitle = upstreamSub,
                        onClick = { onOpenSection(SettingsSection.UPSTREAM_PROXY) },
                        testTag = "settings_upstream_row",
                    )
                }

                // App group
                SettingsSectionHeader(stringResource(R.string.group_app))
                SettingsGroupCard {
                    SettingsRow(
                        icon = Icons.Rounded.DataUsage,
                        title = stringResource(R.string.data_usage),
                        subtitle = stringResource(R.string.total_traffic),
                        onClick = { onOpenSection(SettingsSection.DATA_USAGE) },
                        testTag = "settings_data_usage_row",
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = scheme.outlineVariant.copy(alpha = 0.35f))
                    SettingsRow(
                        icon = Icons.Rounded.ReceiptLong,
                        title = stringResource(R.string.nav_logs),
                        subtitle = stringResource(R.string.tab_connections),
                        onClick = onOpenLogs,
                        testTag = "settings_logs_row",
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = scheme.outlineVariant.copy(alpha = 0.35f))
                    SettingsRow(
                        icon = Icons.Rounded.Info,
                        title = stringResource(R.string.nav_about),
                        subtitle = if (updateState.availableVersion != null) {
                            stringResource(R.string.update_available, updateState.availableVersion)
                        } else {
                            "v${status.version}"
                        },
                        accent = if (updateState.availableVersion != null) scheme.primary else null,
                        onClick = { onOpenSection(SettingsSection.ABOUT) },
                        testTag = "settings_about_row",
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = scheme.outlineVariant.copy(alpha = 0.35f))
                    SettingsRow(
                        icon = Icons.Rounded.RestartAlt,
                        title = stringResource(R.string.reset_settings),
                        subtitle = "",
                        accent = StatusColors.Bad,
                        onClick = { showResetDialog = true },
                        testTag = "settings_reset_row",
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text(stringResource(R.string.reset_settings)) },
            text = { Text(stringResource(R.string.reset_settings_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetDialog = false
                        onResetSettings()
                        toastMsg = resetDoneText
                    },
                    modifier = Modifier.testTag("confirm_reset_settings_button"),
                ) {
                    Text(stringResource(R.string.reset), color = StatusColors.Bad)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
internal fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
internal fun SettingsGroupCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(content = content)
    }
}

@Composable
internal fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color? = null,
    onClick: () -> Unit,
    testTag: String = "",
) {
    val scheme = MaterialTheme.colorScheme
    val tint = accent ?: scheme.primary
    Surface(
        onClick = onClick,
        color = Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .let { if (testTag.isNotEmpty()) it.testTag(testTag) else it },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(11.dp),
                color = tint.copy(alpha = 0.13f),
                modifier = Modifier.size(38.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = accent ?: scheme.onSurface,
                )
                if (subtitle.isNotEmpty()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
            )
        }
    }
}
