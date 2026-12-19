package com.arman.firefoxvpn.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.arman.firefoxvpn.R
import com.arman.firefoxvpn.model.*
import com.arman.firefoxvpn.ui.components.StatusPill
import com.arman.firefoxvpn.ui.components.regionLabel
import com.arman.firefoxvpn.ui.theme.StatusColors
import com.arman.firefoxvpn.ui.theme.WarpOrange
import com.arman.firefoxvpn.ui.util.Formatters
import kotlinx.coroutines.launch

private val routingRegions = listOf("", "ir", "cn", "ru", "af", "tr", "id", "br")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoutingSettingsScreen(
    coreSettings: CoreSettings,
    routingInfo: RoutingInfo,
    onUpdateCoreSettings: ((CoreSettings) -> CoreSettings) -> Unit,
    onUpdateLists: () -> Unit,
    onTestDestination: suspend (String) -> DestinationTest,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var regionExpanded by remember { mutableStateOf(false) }
    var sourceExpanded by remember { mutableStateOf(false) }
    var pendingIranSource by remember { mutableStateOf<RoutingSource?>(null) }

    var directText by remember(coreSettings.routingDirectRules) {
        mutableStateOf(coreSettings.routingDirectRules.joinToString("\n"))
    }
    var blockText by remember(coreSettings.routingBlockRules) {
        mutableStateOf(coreSettings.routingBlockRules.joinToString("\n"))
    }
    var proxyText by remember(coreSettings.routingProxyRules) {
        mutableStateOf(coreSettings.routingProxyRules.joinToString("\n"))
    }

    var testTarget by remember { mutableStateOf("") }
    var testingDest by remember { mutableStateOf(false) }
    var destResult by remember { mutableStateOf<DestinationTest?>(null) }
    var toastMsg by remember { mutableStateOf<String?>(null) }

    val listsUpdatedMsg = stringResource(R.string.lists_updated)

    LaunchedEffect(toastMsg) {
        val m = toastMsg ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(m)
        toastMsg = null
    }

    fun parseLines(raw: String): List<String> =
        raw.lines().map { it.trim() }.filter { it.isNotEmpty() }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.section_routing)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("routing_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.back_cd))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .widthIn(max = 680.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SettingsGroupCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.routing_direct),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.routing_direct_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ExposedDropdownMenuBox(
                        expanded = regionExpanded,
                        onExpandedChange = { regionExpanded = !regionExpanded },
                    ) {
                        OutlinedTextField(
                            value = regionLabel(coreSettings.routingRegion),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.region)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = regionExpanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth()
                                .testTag("routing_region_dropdown"),
                        )
                        ExposedDropdownMenu(
                            expanded = regionExpanded,
                            onDismissRequest = { regionExpanded = false },
                        ) {
                            for (code in routingRegions) {
                                DropdownMenuItem(
                                    text = { Text(regionLabel(code)) },
                                    onClick = {
                                        onUpdateCoreSettings { it.copy(routingRegion = code) }
                                        regionExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                SwitchPreferenceRow(
                    title = stringResource(R.string.block_ads),
                    checked = coreSettings.routingBlockAds,
                    onCheckedChange = { checked -> onUpdateCoreSettings { it.copy(routingBlockAds = checked) } },
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                SwitchPreferenceRow(
                    title = stringResource(R.string.resolve_domains),
                    checked = coreSettings.routingResolveDomains,
                    onCheckedChange = { checked -> onUpdateCoreSettings { it.copy(routingResolveDomains = checked) } },
                )
            }

            if (routingInfo.missingTags.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = StatusColors.Busy.copy(alpha = 0.12f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.routing_missing_tags, routingInfo.missingTags.joinToString(", ")),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            // Custom rules
            SettingsSectionHeader(stringResource(R.string.rules_title))
            SettingsGroupCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.direct_rules_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = directText,
                        onValueChange = {
                            directText = it
                            onUpdateCoreSettings { s -> s.copy(routingDirectRules = parseLines(it)) }
                        },
                        label = { Text(stringResource(R.string.direct_rules)) },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Text(
                        text = stringResource(R.string.block_rules_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = blockText,
                        onValueChange = {
                            blockText = it
                            onUpdateCoreSettings { s -> s.copy(routingBlockRules = parseLines(it)) }
                        },
                        label = { Text(stringResource(R.string.block_rules)) },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Text(
                        text = stringResource(R.string.proxy_rules_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = proxyText,
                        onValueChange = {
                            proxyText = it
                            onUpdateCoreSettings { s -> s.copy(routingProxyRules = parseLines(it)) }
                        },
                        label = { Text(stringResource(R.string.proxy_rules)) },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.rules_syntax_title),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text("domain:example.com — ${stringResource(R.string.rule_domain)}", style = MaterialTheme.typography.bodySmall)
                            Text("full:example.com — ${stringResource(R.string.rule_full)}", style = MaterialTheme.typography.bodySmall)
                            Text("keyword:word — ${stringResource(R.string.rule_keyword)}", style = MaterialTheme.typography.bodySmall)
                            Text("geosite:tag — ${stringResource(R.string.rule_geosite)}", style = MaterialTheme.typography.bodySmall)
                            Text("geoip:ir — ${stringResource(R.string.rule_geoip)}", style = MaterialTheme.typography.bodySmall)
                            Text("1.2.3.4/24 — ${stringResource(R.string.rule_ip)}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            // Geo sources
            SettingsSectionHeader(stringResource(R.string.list_source))
            SettingsGroupCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val activeSource = routingInfo.sources.firstOrNull { it.id == routingInfo.source }
                    ExposedDropdownMenuBox(
                        expanded = sourceExpanded,
                        onExpandedChange = { sourceExpanded = !sourceExpanded },
                    ) {
                        OutlinedTextField(
                            value = activeSource?.name ?: stringResource(R.string.list_source_custom),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.list_source)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = sourceExpanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth(),
                        )
                        ExposedDropdownMenu(
                            expanded = sourceExpanded,
                            onDismissRequest = { sourceExpanded = false },
                        ) {
                            for (src in routingInfo.sources) {
                                DropdownMenuItem(
                                    text = { Text(src.name) },
                                    onClick = {
                                        sourceExpanded = false
                                        if (coreSettings.routingRegion == "ir" && "ir" in src.missingRegions) {
                                            pendingIranSource = src
                                        } else {
                                            onUpdateCoreSettings {
                                                it.copy(routingGeositeUrl = src.geositeUrl, routingGeoipUrl = src.geoipUrl)
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }

                    routingInfo.lists.forEach { file ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(file.name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                            val meta = buildString {
                                append(Formatters.formatBytes(file.sizeBytes))
                                file.updatedAtMs?.let {
                                    append(" · ")
                                    append(Formatters.formatSince(it))
                                }
                            }
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            onUpdateLists()
                            toastMsg = listsUpdatedMsg
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("update_geo_lists_button"),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.update_lists))
                    }
                }
            }

            // Destination test
            SettingsSectionHeader(stringResource(R.string.test_destination))
            SettingsGroupCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = testTarget,
                            onValueChange = { testTarget = it },
                            placeholder = { Text(stringResource(R.string.destination_hint)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                if (testTarget.isBlank() || testingDest) return@Button
                                scope.launch {
                                    testingDest = true
                                    destResult = onTestDestination(testTarget)
                                    testingDest = false
                                }
                            },
                            enabled = !testingDest && testTarget.isNotBlank(),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.check))
                        }
                    }

                    destResult?.let { res ->
                        val (label, color) = when (res.route) {
                            "direct" -> stringResource(R.string.route_direct) to StatusColors.Good
                            "block" -> stringResource(R.string.route_block) to StatusColors.Bad
                            "warp" -> stringResource(R.string.warp) to WarpOrange
                            else -> stringResource(R.string.route_proxy) to MaterialTheme.colorScheme.primary
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = color.copy(alpha = 0.1f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(label, color = color, fontWeight = FontWeight.SemiBold)
                                if (res.rule.isNotEmpty()) {
                                    Text(stringResource(R.string.rule_matched, res.rule), style = MaterialTheme.typography.bodySmall)
                                }
                                if (res.resolved.isNotEmpty()) {
                                    Text(res.resolved, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                }
                                if (res.portRefused) {
                                    Text(
                                        text = stringResource(R.string.port_refused_note),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = StatusColors.Bad,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pendingIranSource?.let { src ->
        AlertDialog(
            onDismissRequest = { pendingIranSource = null },
            title = { Text(stringResource(R.string.list_source_no_iran_title)) },
            text = {
                Text(stringResource(R.string.list_source_no_iran, src.name, "Chocolate4U (Iran & Global)"))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateCoreSettings {
                            it.copy(routingGeositeUrl = src.geositeUrl, routingGeoipUrl = src.geoipUrl)
                        }
                        pendingIranSource = null
                    },
                ) {
                    Text(stringResource(R.string.list_source_no_iran_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingIranSource = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DnsSettingsScreen(
    coreSettings: CoreSettings,
    onUpdateCoreSettings: ((CoreSettings) -> CoreSettings) -> Unit,
    onTestDns: suspend (List<String>) -> List<DnsTestHost>,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var customText by remember(coreSettings.dnsCustom) {
        mutableStateOf(coreSettings.dnsCustom.joinToString("\n"))
    }
    var testing by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<DnsTestHost>>(emptyList()) }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.section_dns)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("dns_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.back_cd))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .widthIn(max = 680.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SettingsSectionHeader(stringResource(R.string.dns_preset))
            SettingsGroupCard {
                listOf(
                    "system" to R.string.dns_system,
                    "auto" to R.string.dns_auto,
                    "custom" to R.string.dns_custom,
                ).forEachIndexed { idx, (key, resId) ->
                    if (idx > 0) HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    Surface(
                        onClick = { onUpdateCoreSettings { it.copy(dnsPreset = key) } },
                        color = androidx.compose.ui.graphics.Color.Transparent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = coreSettings.dnsPreset == key,
                                onClick = { onUpdateCoreSettings { it.copy(dnsPreset = key) } },
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(resId))
                        }
                    }
                }

                if (coreSettings.dnsPreset == "custom") {
                    Column(modifier = Modifier.padding(16.dp)) {
                        OutlinedTextField(
                            value = customText,
                            onValueChange = {
                                customText = it
                                val servers = it.lines().map { line -> line.trim() }.filter { line -> line.isNotEmpty() }
                                onUpdateCoreSettings { s -> s.copy(dnsCustom = servers) }
                            },
                            label = { Text(stringResource(R.string.dns_custom)) },
                            supportingText = { Text(stringResource(R.string.dns_custom_hint)) },
                            minLines = 3,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                SwitchPreferenceRow(
                    title = stringResource(R.string.dns_fallback),
                    checked = coreSettings.dnsFallback,
                    onCheckedChange = { checked -> onUpdateCoreSettings { it.copy(dnsFallback = checked) } },
                )
            }

            Button(
                onClick = {
                    if (testing) return@Button
                    scope.launch {
                        testing = true
                        val list = if (coreSettings.dnsPreset == "custom") {
                            coreSettings.dnsCustom
                        } else {
                            listOf("1.1.1.1", "8.8.8.8", "9.9.9.9")
                        }
                        results = onTestDns(list)
                        testing = false
                    }
                },
                enabled = !testing,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("test_dns_button"),
            ) {
                if (testing) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.testing))
                } else {
                    Icon(Icons.Rounded.Dns, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.test_dns))
                }
            }

            if (results.isNotEmpty()) {
                val failedCount = results.count { it.error.isNotEmpty() || it.addrs.isEmpty() }
                val differsCount = results.count { it.differs }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = (if (failedCount == 0) StatusColors.Good else StatusColors.Busy).copy(alpha = 0.12f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = when (failedCount) {
                                0 -> stringResource(R.string.dns_summary_ok)
                                1 -> stringResource(R.string.dns_summary_failed_one)
                                else -> stringResource(R.string.dns_summary_failed_other, failedCount)
                            },
                            fontWeight = FontWeight.SemiBold,
                            color = if (failedCount == 0) StatusColors.Good else StatusColors.Busy,
                        )
                        if (differsCount > 0) {
                            Text(
                                text = if (differsCount == 1) {
                                    stringResource(R.string.dns_summary_differs_one)
                                } else {
                                    stringResource(R.string.dns_summary_differs_other, differsCount)
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

                SettingsGroupCard {
                    results.forEachIndexed { idx, item ->
                        if (idx > 0) HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.host, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                                    Text(item.role, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (item.filtered) {
                                    StatusPill(text = stringResource(R.string.dns_filtered), color = StatusColors.Bad)
                                } else if (item.error.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.milliseconds, item.ms),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = StatusColors.Good,
                                    )
                                }
                            }
                            if (item.error.isNotEmpty()) {
                                Text(item.error, color = StatusColors.Bad, style = MaterialTheme.typography.bodySmall)
                            } else {
                                Text(
                                    text = "${stringResource(R.string.dns_answer)} ${item.addrs.joinToString(", ")}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TlsFragmentSettingsScreen(
    coreSettings: CoreSettings,
    onUpdateCoreSettings: ((CoreSettings) -> CoreSettings) -> Unit,
    onBack: () -> Unit,
) {
    val options = listOf(
        Triple("auto", R.string.tls_fragment_auto, R.string.tls_fragment_auto_hint),
        Triple("off", R.string.tls_fragment_off, R.string.tls_fragment_off_hint),
        Triple("first_byte", R.string.tls_fragment_first_byte, R.string.tls_fragment_first_byte_hint),
        Triple("sni", R.string.tls_fragment_sni, R.string.tls_fragment_sni_hint),
        Triple("sni_delay", R.string.tls_fragment_sni_delay, R.string.tls_fragment_sni_delay_hint),
        Triple("record", R.string.tls_fragment_record, R.string.tls_fragment_record_hint),
        Triple("random_multi", R.string.tls_fragment_random_multi, R.string.tls_fragment_random_multi_hint),
    )

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tls_fragment)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("tls_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.back_cd))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .widthIn(max = 680.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsGroupCard {
                options.forEachIndexed { idx, (key, titleRes, hintRes) ->
                    if (idx > 0) HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    Surface(
                        onClick = { onUpdateCoreSettings { it.copy(networkTlsFragment = key) } },
                        color = androidx.compose.ui.graphics.Color.Transparent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 60.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = coreSettings.networkTlsFragment == key,
                                onClick = { onUpdateCoreSettings { it.copy(networkTlsFragment = key) } },
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(titleRes), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                                Text(stringResource(hintRes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpstreamProxySettingsScreen(
    coreSettings: CoreSettings,
    onUpdateCoreSettings: ((CoreSettings) -> CoreSettings) -> Unit,
    onTestUpstream: suspend (host: String, port: Int) -> UpstreamTest,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val (initialHost, initialPort) = remember(coreSettings.networkUpstreamProxy) {
        Formatters.splitAddress(coreSettings.networkUpstreamProxy)
    }
    var host by remember(initialHost) { mutableStateOf(initialHost) }
    var port by remember(initialPort) { mutableStateOf(initialPort) }
    var username by remember(coreSettings.networkUpstreamUsername) { mutableStateOf(coreSettings.networkUpstreamUsername) }
    var password by remember(coreSettings.networkUpstreamPassword) { mutableStateOf(coreSettings.networkUpstreamPassword) }

    var validationError by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<UpstreamTest?>(null) }
    var toastMsg by remember { mutableStateOf<String?>(null) }

    val savedText = stringResource(R.string.saved)
    val invalidHostText = stringResource(R.string.upstream_proxy_invalid)
    val invalidPortText = stringResource(R.string.upstream_proxy_invalid_port)
    val ownProxyText = stringResource(R.string.upstream_proxy_own)

    LaunchedEffect(toastMsg) {
        val m = toastMsg ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(m)
        toastMsg = null
    }

    fun validateAndSave(): Pair<String, Int>? {
        val h = host.trim()
        val pStr = port.trim()
        if (h.isEmpty() && pStr.isEmpty()) {
            validationError = null
            onUpdateCoreSettings {
                it.copy(networkUpstreamProxy = "", networkUpstreamUsername = "", networkUpstreamPassword = "")
            }
            toastMsg = savedText
            return null
        }
        if (h.isEmpty()) {
            validationError = invalidHostText
            return null
        }
        val p = pStr.toIntOrNull()
        if (p == null || p !in 1..65535) {
            validationError = invalidPortText
            return null
        }
        val joined = Formatters.joinAddress(h, p.toString())
        val ownPort = Formatters.portOf(coreSettings.proxyListen)
        if ((h == "127.0.0.1" || h.equals("localhost", true)) && p == ownPort) {
            validationError = ownProxyText
            return null
        }
        validationError = null
        onUpdateCoreSettings {
            it.copy(
                networkUpstreamProxy = joined,
                networkUpstreamUsername = username.trim(),
                networkUpstreamPassword = password,
            )
        }
        toastMsg = savedText
        return h to p
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.upstream_proxy)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("upstream_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.back_cd))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .widthIn(max = 680.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.upstream_proxy_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SettingsGroupCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = host,
                            onValueChange = { host = it; validationError = null },
                            label = { Text(stringResource(R.string.upstream_proxy_address)) },
                            singleLine = true,
                            modifier = Modifier.weight(2f),
                        )
                        OutlinedTextField(
                            value = port,
                            onValueChange = { port = it.filter { ch -> ch.isDigit() }.take(5); validationError = null },
                            label = { Text(stringResource(R.string.upstream_proxy_port)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text(stringResource(R.string.proxy_username)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.proxy_password)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    validationError?.let { err ->
                        Text(err, color = StatusColors.Bad, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = { validateAndSave() },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("upstream_save_button"),
                ) {
                    Text(stringResource(R.string.save))
                }
                OutlinedButton(
                    onClick = {
                        val saved = validateAndSave() ?: return@OutlinedButton
                        scope.launch {
                            testing = true
                            testResult = onTestUpstream(saved.first, saved.second)
                            testing = false
                        }
                    },
                    enabled = !testing,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("upstream_test_button"),
                ) {
                    if (testing) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text(stringResource(R.string.upstream_proxy_test))
                    }
                }
            }

            testResult?.let { res ->
                val color = if (res.ok) StatusColors.Good else StatusColors.Bad
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = color.copy(alpha = 0.1f),
                    border = BorderStroke(1.dp, color.copy(alpha = 0.28f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(
                                if (res.ok) R.string.upstream_proxy_works else R.string.upstream_proxy_no_answer,
                            ),
                            fontWeight = FontWeight.SemiBold,
                            color = color,
                        )
                        if (res.ok) {
                            Text(
                                text = "${res.kinds.joinToString(", ").uppercase()} · ${res.ip} · ${stringResource(R.string.milliseconds, res.ms)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else if (res.error.isNotEmpty()) {
                            Text(res.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}
