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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.arman.firefoxvpn.R
import com.arman.firefoxvpn.model.*
import com.arman.firefoxvpn.ui.components.StatusPill
import com.arman.firefoxvpn.ui.theme.StatusColors
import com.arman.firefoxvpn.ui.theme.WarpOrange
import com.arman.firefoxvpn.ui.util.Formatters
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WarpSettingsScreen(
    coreSettings: CoreSettings,
    warpInfo: WarpInfo,
    onUpdateCoreSettings: ((CoreSettings) -> CoreSettings) -> Unit,
    onTestWarp: suspend () -> WarpTest,
    onClearWarpLog: () -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showWarpOnlyConfirm by remember { mutableStateOf(false) }
    var testingWarp by remember { mutableStateOf(false) }
    var warpTest by remember { mutableStateOf<WarpTest?>(null) }
    var advancedExpanded by remember { mutableStateOf(false) }
    var toastMsg by remember { mutableStateOf<String?>(null) }

    var sniText by remember(coreSettings.networkWarpSni) { mutableStateOf(coreSettings.networkWarpSni) }
    var endpointText by remember(coreSettings.networkWarpEndpoint) { mutableStateOf(coreSettings.networkWarpEndpoint) }
    var mtuText by remember(coreSettings.networkWarpMtu) { mutableStateOf(coreSettings.networkWarpMtu.toString()) }
    var rulesText by remember(coreSettings.networkWarpRules) { mutableStateOf(coreSettings.networkWarpRules.joinToString("\n")) }

    var wayExpanded by remember { mutableStateOf(false) }
    var fpExpanded by remember { mutableStateOf(false) }
    var transportExpanded by remember { mutableStateOf(false) }

    val copiedText = stringResource(R.string.logs_copied)

    LaunchedEffect(toastMsg) {
        val m = toastMsg ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(m)
        toastMsg = null
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.warp)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("warp_back_button")) {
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
                text = stringResource(R.string.warp_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SettingsSectionHeader(stringResource(R.string.warp_mode))
            SettingsGroupCard {
                val modes = listOf(
                    Triple("off", R.string.warp_mode_off, R.string.warp_mode_off_hint),
                    Triple("auto", R.string.warp_mode_auto, R.string.warp_mode_auto_hint),
                    Triple("always", R.string.warp_mode_always, R.string.warp_mode_always_hint),
                    Triple("only", R.string.warp_mode_only, R.string.warp_mode_only_hint),
                )
                modes.forEachIndexed { idx, (key, titleRes, hintRes) ->
                    if (idx > 0) HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    val onSelect = {
                        if (key == "only" && coreSettings.warpModeKey != "only") {
                            showWarpOnlyConfirm = true
                        } else {
                            onUpdateCoreSettings { s ->
                                when (key) {
                                    "off" -> s.copy(networkWarpEnabled = false, networkWarpAlways = false, networkWarpOnly = false)
                                    "auto" -> s.copy(networkWarpEnabled = true, networkWarpAlways = false, networkWarpOnly = false)
                                    "always" -> s.copy(networkWarpEnabled = true, networkWarpAlways = true, networkWarpOnly = false)
                                    else -> s.copy(networkWarpEnabled = true, networkWarpAlways = false, networkWarpOnly = true)
                                }
                            }
                        }
                    }
                    Surface(
                        onClick = onSelect,
                        color = androidx.compose.ui.graphics.Color.Transparent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 60.dp)
                            .testTag("warp_mode_$key"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = coreSettings.warpModeKey == key, onClick = onSelect)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(titleRes), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                                Text(stringResource(hintRes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            Button(
                onClick = {
                    if (testingWarp) return@Button
                    scope.launch {
                        testingWarp = true
                        warpTest = onTestWarp()
                        testingWarp = false
                    }
                },
                enabled = !testingWarp,
                colors = ButtonDefaults.buttonColors(containerColor = WarpOrange),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("test_warp_button"),
            ) {
                if (testingWarp) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = androidx.compose.ui.graphics.Color.White)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.warp_testing))
                } else {
                    Icon(Icons.Rounded.Shield, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.warp_test))
                }
            }

            warpTest?.let { res ->
                val color = if (res.ok) WarpOrange else StatusColors.Bad
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = color.copy(alpha = 0.1f),
                    border = BorderStroke(1.dp, color.copy(alpha = 0.28f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(stringResource(R.string.warp_path), fontWeight = FontWeight.SemiBold, color = color)
                            if (res.ok) {
                                Text(stringResource(R.string.milliseconds, res.ms), color = color, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (res.ok) {
                            Text("${stringResource(R.string.warp_network)}: ${warpInfo.network}", style = MaterialTheme.typography.bodySmall)
                            Text("${stringResource(R.string.warp_exit)}: ${res.coloCity} (${res.colo})", style = MaterialTheme.typography.bodySmall)
                            Text("${stringResource(R.string.warp_sites_see)}: ${res.ip} (${res.country})", style = MaterialTheme.typography.bodySmall)
                        } else {
                            Text(res.error.ifEmpty { stringResource(R.string.warp_test_failed) }, color = StatusColors.Bad, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            if (warpInfo.lines.isNotEmpty()) {
                SettingsGroupCard {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(stringResource(R.string.warp_log), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Row {
                                IconButton(
                                    onClick = {
                                        clipboard.setText(AnnotatedString(warpInfo.lines.joinToString("\n")))
                                        toastMsg = copiedText
                                    },
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = stringResource(R.string.warp_log_copy))
                                }
                                IconButton(onClick = onClearWarpLog) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.warp_log_clear))
                                }
                            }
                        }
                        warpInfo.lines.forEach { line ->
                            Text(
                                text = line,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            )
                        }
                    }
                }
            }

            // Advanced WARP settings collapsible card
            SettingsGroupCard {
                Surface(
                    onClick = { advancedExpanded = !advancedExpanded },
                    color = androidx.compose.ui.graphics.Color.Transparent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.warp_advanced),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = if (advancedExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                        )
                    }
                }

                if (advancedExpanded) {
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val sniInvalid = sniText.isNotBlank() && !Formatters.isHostName(sniText.trim())
                        OutlinedTextField(
                            value = sniText,
                            onValueChange = {
                                sniText = it
                                val clean = it.trim()
                                if (clean.isEmpty() || Formatters.isHostName(clean)) {
                                    onUpdateCoreSettings { s -> s.copy(networkWarpSni = clean.ifEmpty { "chatgpt.com" }) }
                                }
                            },
                            label = { Text(stringResource(R.string.warp_sni)) },
                            isError = sniInvalid,
                            supportingText = if (sniInvalid) {
                                { Text(stringResource(R.string.warp_sni_invalid)) }
                            } else null,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Text(
                            text = stringResource(R.string.warp_sni_suggested),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf("chatgpt.com", "cloudflare.com", "speed.cloudflare.com", "discord.com").forEach { host ->
                                FilterChip(
                                    selected = coreSettings.networkWarpSni == host,
                                    onClick = {
                                        sniText = host
                                        onUpdateCoreSettings { s -> s.copy(networkWarpSni = host) }
                                    },
                                    label = { Text(host) },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                )
                            }
                        }

                        val epInvalid = endpointText.isNotBlank() && !Formatters.isIpPort(endpointText.trim())
                        OutlinedTextField(
                            value = endpointText,
                            onValueChange = {
                                endpointText = it
                                val clean = it.trim()
                                if (clean.isEmpty() || Formatters.isIpPort(clean)) {
                                    onUpdateCoreSettings { s -> s.copy(networkWarpEndpoint = clean) }
                                }
                            },
                            label = { Text(stringResource(R.string.warp_endpoint)) },
                            placeholder = { Text("162.159.198.1:443") },
                            isError = epInvalid,
                            supportingText = if (epInvalid) {
                                { Text(stringResource(R.string.warp_endpoint_invalid)) }
                            } else null,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        ExposedDropdownMenuBox(
                            expanded = wayExpanded,
                            onExpandedChange = { wayExpanded = !wayExpanded },
                        ) {
                            OutlinedTextField(
                                value = coreSettings.networkWarpWay,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text(stringResource(R.string.warp_way)) },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = wayExpanded) },
                                modifier = Modifier
                                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                    .fillMaxWidth(),
                            )
                            ExposedDropdownMenu(
                                expanded = wayExpanded,
                                onDismissRequest = { wayExpanded = false },
                            ) {
                                listOf("fragment", "fragment-fine", "sni", "plain").forEach { w ->
                                    DropdownMenuItem(
                                        text = { Text(w) },
                                        onClick = {
                                            onUpdateCoreSettings { s -> s.copy(networkWarpWay = w) }
                                            wayExpanded = false
                                        },
                                    )
                                }
                            }
                        }

                        val mtuParsed = mtuText.toIntOrNull()
                        val mtuInvalid = mtuParsed == null || mtuParsed !in 576..1500
                        OutlinedTextField(
                            value = mtuText,
                            onValueChange = {
                                mtuText = it.filter { ch -> ch.isDigit() }.take(4)
                                val parsed = mtuText.toIntOrNull()
                                if (parsed != null && parsed in 576..1500) {
                                    onUpdateCoreSettings { s -> s.copy(networkWarpMtu = parsed) }
                                }
                            },
                            label = { Text(stringResource(R.string.warp_mtu)) },
                            isError = mtuInvalid,
                            supportingText = if (mtuInvalid) {
                                { Text(stringResource(R.string.warp_mtu_invalid)) }
                            } else null,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        ExposedDropdownMenuBox(
                            expanded = fpExpanded,
                            onExpandedChange = { fpExpanded = !fpExpanded },
                        ) {
                            OutlinedTextField(
                                value = coreSettings.networkWarpFingerprint,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text(stringResource(R.string.warp_fingerprint)) },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = fpExpanded) },
                                modifier = Modifier
                                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                    .fillMaxWidth(),
                            )
                            ExposedDropdownMenu(
                                expanded = fpExpanded,
                                onDismissRequest = { fpExpanded = false },
                            ) {
                                listOf("chrome", "firefox", "safari", "ios", "random").forEach { fp ->
                                    DropdownMenuItem(
                                        text = { Text(fp) },
                                        onClick = {
                                            onUpdateCoreSettings { s -> s.copy(networkWarpFingerprint = fp) }
                                            fpExpanded = false
                                        },
                                    )
                                }
                            }
                        }

                        ExposedDropdownMenuBox(
                            expanded = transportExpanded,
                            onExpandedChange = { transportExpanded = !transportExpanded },
                        ) {
                            OutlinedTextField(
                                value = coreSettings.networkWarpTransport,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text(stringResource(R.string.warp_transport)) },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = transportExpanded) },
                                modifier = Modifier
                                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                    .fillMaxWidth(),
                            )
                            ExposedDropdownMenu(
                                expanded = transportExpanded,
                                onDismissRequest = { transportExpanded = false },
                            ) {
                                listOf("masque", "wireguard").forEach { tr ->
                                    DropdownMenuItem(
                                        text = { Text(tr) },
                                        onClick = {
                                            onUpdateCoreSettings { s -> s.copy(networkWarpTransport = tr) }
                                            transportExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    SwitchPreferenceRow(
                        title = stringResource(R.string.warp_scan),
                        checked = coreSettings.networkWarpScan,
                        onCheckedChange = { checked -> onUpdateCoreSettings { it.copy(networkWarpScan = checked) } },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    SwitchPreferenceRow(
                        title = stringResource(R.string.warp_other_ports),
                        subtitle = stringResource(R.string.warp_other_ports_hint),
                        checked = coreSettings.networkWarpOtherPorts,
                        onCheckedChange = { checked -> onUpdateCoreSettings { it.copy(networkWarpOtherPorts = checked) } },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(stringResource(R.string.warp_services), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.warp_services_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        listOf(
                            "telegram" to R.string.service_telegram,
                            "instagram" to R.string.service_instagram,
                            "whatsapp" to R.string.service_whatsapp,
                            "youtube" to R.string.service_youtube,
                        ).forEach { (svcKey, labelRes) ->
                            val checked = svcKey in coreSettings.networkWarpServices
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { on ->
                                        onUpdateCoreSettings { s ->
                                            val next = if (on) (s.networkWarpServices + svcKey).distinct() else s.networkWarpServices - svcKey
                                            s.copy(networkWarpServices = next)
                                        }
                                    },
                                )
                                Text(stringResource(labelRes))
                            }
                        }

                        OutlinedTextField(
                            value = rulesText,
                            onValueChange = {
                                rulesText = it
                                val lines = it.lines().map { l -> l.trim() }.filter { l -> l.isNotEmpty() }
                                onUpdateCoreSettings { s -> s.copy(networkWarpRules = lines) }
                            },
                            label = { Text(stringResource(R.string.warp_rules)) },
                            supportingText = { Text(stringResource(R.string.warp_rules_hint)) },
                            minLines = 3,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }

    if (showWarpOnlyConfirm) {
        AlertDialog(
            onDismissRequest = { showWarpOnlyConfirm = false },
            title = { Text(stringResource(R.string.warp_only_warn_title)) },
            text = { Text(stringResource(R.string.warp_only_warn)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateCoreSettings {
                            it.copy(networkWarpEnabled = true, networkWarpAlways = false, networkWarpOnly = true)
                        }
                        showWarpOnlyConfirm = false
                    },
                ) {
                    Text(stringResource(R.string.warp_only_confirm), color = WarpOrange)
                }
            },
            dismissButton = {
                TextButton(onClick = { showWarpOnlyConfirm = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RelaySettingsScreen(
    coreSettings: CoreSettings,
    onUpdateCoreSettings: ((CoreSettings) -> CoreSettings) -> Unit,
    onTestRelay: suspend (String, (RelayTestStep) -> Unit) -> RelayTestResult,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var relayUrl by remember(coreSettings.networkApiRelayUrl) { mutableStateOf(coreSettings.networkApiRelayUrl) }
    var showTestDialog by remember { mutableStateOf(false) }
    var testRunning by remember { mutableStateOf(false) }
    var testSteps by remember { mutableStateOf<List<RelayTestStep>>(emptyList()) }
    var testResult by remember { mutableStateOf<RelayTestResult?>(null) }

    val urlInvalid = relayUrl.isNotBlank() && !relayUrl.trim().startsWith("https://", ignoreCase = true)

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.api_relay)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("relay_back_button")) {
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
                SwitchPreferenceRow(
                    title = stringResource(R.string.shared_relay),
                    subtitle = stringResource(R.string.shared_relay_hint),
                    checked = coreSettings.networkSharedRelay,
                    onCheckedChange = { checked -> onUpdateCoreSettings { it.copy(networkSharedRelay = checked) } },
                )
            }

            SettingsSectionHeader(stringResource(R.string.personal_relay))
            SettingsGroupCard {
                SwitchPreferenceRow(
                    title = stringResource(R.string.api_relay_use),
                    subtitle = stringResource(R.string.api_relay_hint),
                    checked = coreSettings.networkApiRelayEnabled,
                    onCheckedChange = { checked -> onUpdateCoreSettings { it.copy(networkApiRelayEnabled = checked) } },
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = relayUrl,
                        onValueChange = {
                            relayUrl = it
                            val clean = it.trim()
                            if (clean.isEmpty() || clean.startsWith("https://", ignoreCase = true)) {
                                onUpdateCoreSettings { s -> s.copy(networkApiRelayUrl = clean) }
                            }
                        },
                        label = { Text(stringResource(R.string.api_relay)) },
                        placeholder = { Text("https://relay.example.workers.dev") },
                        isError = urlInvalid,
                        supportingText = if (urlInvalid) {
                            { Text(stringResource(R.string.api_relay_invalid)) }
                        } else null,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedButton(
                        onClick = {
                            if (relayUrl.isBlank() || urlInvalid) return@OutlinedButton
                            showTestDialog = true
                            testSteps = emptyList()
                            testResult = null
                            scope.launch {
                                testRunning = true
                                testResult = onTestRelay(relayUrl.trim()) { step ->
                                    testSteps = testSteps + step
                                }
                                testRunning = false
                            }
                        },
                        enabled = relayUrl.isNotBlank() && !urlInvalid,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("test_relay_button"),
                    ) {
                        Icon(Icons.Rounded.HealthAndSafety, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.test_relay))
                    }
                }
            }
        }
    }

    if (showTestDialog) {
        AlertDialog(
            onDismissRequest = { if (!testRunning) showTestDialog = false },
            title = { Text(stringResource(R.string.relay_test_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.relay_test_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (testRunning) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    testResult?.let { res ->
                        StatusPill(
                            text = stringResource(if (res.ok) R.string.relay_test_passed else R.string.relay_test_failed),
                            color = if (res.ok) StatusColors.Good else StatusColors.Bad,
                        )
                    }
                    testSteps.forEach { step ->
                        Text(
                            text = step.logLine,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { showTestDialog = false },
                    enabled = !testRunning,
                ) {
                    Text(stringResource(R.string.close))
                }
            },
            dismissButton = {
                if (testSteps.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(testSteps.joinToString("\n") { it.logLine }))
                        },
                    ) {
                        Text(stringResource(R.string.relay_test_copy))
                    }
                }
            },
        )
    }
}
