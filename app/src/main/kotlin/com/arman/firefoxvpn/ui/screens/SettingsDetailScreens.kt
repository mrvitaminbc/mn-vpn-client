package com.arman.firefoxvpn.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.arman.firefoxvpn.R
import com.arman.firefoxvpn.model.*
import com.arman.firefoxvpn.ui.theme.StatusColors
import com.arman.firefoxvpn.ui.util.Formatters

private val generalLanguageChoices = listOf(
    "" to "System default",
    "en" to "English",
    "fa" to "فارسی",
    "zh" to "简体中文",
    "zh_Hant" to "繁體中文",
    "ru" to "Русский",
    "tr" to "Türkçe",
    "ar" to "العربية",
    "az" to "Azərbaycan",
    "id" to "Bahasa Indonesia",
    "es" to "Español",
    "fr" to "Français",
    "hu" to "Magyar",
    "pt" to "Português",
    "vi" to "Tiếng Việt",
    "bn" to "বাংলা",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GeneralSettingsScreen(
    coreSettings: CoreSettings,
    appSettings: AppSettingsData,
    appRouting: AppRoutingConfig,
    onUpdateAppSettings: ((AppSettingsData) -> AppSettingsData) -> Unit,
    onUpdateCoreSettings: ((CoreSettings) -> CoreSettings) -> Unit,
    onToggleSpeedInNotification: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    var langExpanded by remember { mutableStateOf(false) }
    var themeExpanded by remember { mutableStateOf(false) }
    var signInExpanded by remember { mutableStateOf(false) }
    var thresholdText by remember(coreSettings.accountsSwitchThresholdPercent) {
        mutableStateOf(coreSettings.accountsSwitchThresholdPercent.toString())
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.section_general)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("general_back_button")) {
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
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ExposedDropdownMenuBox(
                        expanded = langExpanded,
                        onExpandedChange = { langExpanded = !langExpanded },
                    ) {
                        OutlinedTextField(
                            value = generalLanguageChoices.firstOrNull { it.first == appSettings.language }?.second
                                ?: stringResource(R.string.language_system),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.language)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = langExpanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth()
                                .testTag("general_language_dropdown"),
                        )
                        ExposedDropdownMenu(
                            expanded = langExpanded,
                            onDismissRequest = { langExpanded = false },
                        ) {
                            for ((code, label) in generalLanguageChoices) {
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    onClick = {
                                        onUpdateAppSettings { it.copy(language = code) }
                                        langExpanded = false
                                    },
                                )
                            }
                        }
                    }

                    val themeLabel = when (appSettings.themeMode) {
                        "light" -> stringResource(R.string.theme_light)
                        "dark" -> stringResource(R.string.theme_dark)
                        else -> stringResource(R.string.theme_system)
                    }
                    ExposedDropdownMenuBox(
                        expanded = themeExpanded,
                        onExpandedChange = { themeExpanded = !themeExpanded },
                    ) {
                        OutlinedTextField(
                            value = themeLabel,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.theme)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = themeExpanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth()
                                .testTag("general_theme_dropdown"),
                        )
                        ExposedDropdownMenu(
                            expanded = themeExpanded,
                            onDismissRequest = { themeExpanded = false },
                        ) {
                            listOf(
                                "system" to R.string.theme_system,
                                "light" to R.string.theme_light,
                                "dark" to R.string.theme_dark,
                            ).forEach { (key, resId) ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(resId)) },
                                    onClick = {
                                        onUpdateAppSettings { it.copy(themeMode = key) }
                                        themeExpanded = false
                                    },
                                )
                            }
                        }
                    }

                    val signInLabel = if (appSettings.signInMethod == "browser") {
                        stringResource(R.string.sign_in_method_browser)
                    } else {
                        stringResource(R.string.sign_in_method_api)
                    }
                    ExposedDropdownMenuBox(
                        expanded = signInExpanded,
                        onExpandedChange = { signInExpanded = !signInExpanded },
                    ) {
                        OutlinedTextField(
                            value = signInLabel,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.sign_in_method)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = signInExpanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth()
                                .testTag("general_signin_method_dropdown"),
                        )
                        ExposedDropdownMenu(
                            expanded = signInExpanded,
                            onDismissRequest = { signInExpanded = false },
                        ) {
                            listOf(
                                "api" to R.string.sign_in_method_api,
                                "browser" to R.string.sign_in_method_browser,
                            ).forEach { (key, resId) ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(resId)) },
                                    onClick = {
                                        onUpdateAppSettings { it.copy(signInMethod = key) }
                                        signInExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
            }

            SettingsGroupCard {
                SwitchPreferenceRow(
                    title = stringResource(R.string.show_public_ip),
                    checked = appSettings.showPublicIp,
                    onCheckedChange = { checked -> onUpdateAppSettings { it.copy(showPublicIp = checked) } },
                    testTag = "switch_public_ip",
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                SwitchPreferenceRow(
                    title = stringResource(R.string.speed_in_notification),
                    checked = appRouting.showSpeed,
                    onCheckedChange = onToggleSpeedInNotification,
                    testTag = "switch_speed_notification",
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                SwitchPreferenceRow(
                    title = stringResource(R.string.show_app_mode_switch),
                    checked = appSettings.showAppModeSwitch,
                    onCheckedChange = { checked -> onUpdateAppSettings { it.copy(showAppModeSwitch = checked) } },
                    testTag = "switch_app_mode_quick",
                )
            }

            SettingsSectionHeader(stringResource(R.string.section_accounts))
            SettingsGroupCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.switch_threshold),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(R.string.switch_threshold_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = thresholdText,
                        onValueChange = { raw ->
                            thresholdText = raw.filter { it.isDigit() }.take(3)
                            val n = thresholdText.toIntOrNull()
                            if (n != null && n in 50..100) {
                                onUpdateCoreSettings { it.copy(accountsSwitchThresholdPercent = n) }
                            }
                        },
                        suffix = { Text("%") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("switch_threshold_input"),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionSettingsScreen(
    coreSettings: CoreSettings,
    appRouting: AppRoutingConfig,
    onSetConnectionMode: (String) -> Unit,
    onUpdateCoreSettings: ((CoreSettings) -> CoreSettings) -> Unit,
    onBack: () -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var showPortDialog by remember { mutableStateOf(false) }
    var showLoginDialog by remember { mutableStateOf(false) }
    var listenExpanded by remember { mutableStateOf(false) }
    var transportExpanded by remember { mutableStateOf(false) }
    var tlsVersionExpanded by remember { mutableStateOf(false) }
    var ipVersionExpanded by remember { mutableStateOf(false) }
    var sleepExpanded by remember { mutableStateOf(false) }
    var mtuText by remember(coreSettings.tunMtu) {
        mutableStateOf(if (coreSettings.tunMtu > 0) coreSettings.tunMtu.toString() else "")
    }
    var mtuError by remember { mutableStateOf(false) }

    val listenHost = coreSettings.proxyListen.substringBeforeLast(":", "127.0.0.1")
    val port = Formatters.portOf(coreSettings.proxyListen) ?: 10810

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.section_connection)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("connection_back_button")) {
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
            // 1. Connection Protocol at the TOP
            SettingsSectionHeader(stringResource(R.string.connection_protocol))
            SettingsGroupCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val transportLabel = when (coreSettings.networkTransport) {
                        "h3_443" -> stringResource(R.string.transport_h3_443)
                        "race" -> stringResource(R.string.transport_race)
                        "h2" -> stringResource(R.string.transport_h2)
                        "h2_443" -> stringResource(R.string.transport_h2_443)
                        "h2_dedicated" -> stringResource(R.string.transport_h2_dedicated)
                        "h2_dedicated_443" -> stringResource(R.string.transport_h2_dedicated_443)
                        "h1" -> stringResource(R.string.transport_h1)
                        "h1_443" -> stringResource(R.string.transport_h1_443)
                        else -> stringResource(R.string.transport_h3)
                    }
                    ExposedDropdownMenuBox(
                        expanded = transportExpanded,
                        onExpandedChange = { transportExpanded = !transportExpanded },
                    ) {
                        OutlinedTextField(
                            value = transportLabel,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.transport)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = transportExpanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth()
                                .testTag("connection_protocol_dropdown"),
                        )
                        ExposedDropdownMenu(
                            expanded = transportExpanded,
                            onDismissRequest = { transportExpanded = false },
                        ) {
                            listOf(
                                "h3" to R.string.transport_h3,
                                "h3_443" to R.string.transport_h3_443,
                                "race" to R.string.transport_race,
                                "h2" to R.string.transport_h2,
                                "h2_443" to R.string.transport_h2_443,
                                "h2_dedicated" to R.string.transport_h2_dedicated,
                                "h2_dedicated_443" to R.string.transport_h2_dedicated_443,
                                "h1" to R.string.transport_h1,
                                "h1_443" to R.string.transport_h1_443,
                            ).forEach { (key, resId) ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(resId)) },
                                    onClick = {
                                        onUpdateCoreSettings { it.copy(networkTransport = key) }
                                        transportExpanded = false
                                    },
                                )
                            }
                        }
                    }

                    val muxSupported = coreSettings.networkTransport in setOf("h3", "h3_443", "race", "h2", "h2_443")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = stringResource(R.string.mux_enabled),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = stringResource(R.string.mux_enabled_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = coreSettings.networkMuxEnabled && muxSupported,
                            onCheckedChange = { enabled ->
                                onUpdateCoreSettings { it.copy(networkMuxEnabled = enabled) }
                            },
                            enabled = muxSupported,
                            modifier = Modifier.testTag("mux_enabled_switch"),
                        )
                    }

                    val tlsVersionLabel = when (coreSettings.networkTlsVersion) {
                        "tls13" -> stringResource(R.string.tls_version_13)
                        "tls12" -> stringResource(R.string.tls_version_12)
                        else -> stringResource(R.string.tls_version_auto)
                    }
                    ExposedDropdownMenuBox(
                        expanded = tlsVersionExpanded,
                        onExpandedChange = { tlsVersionExpanded = !tlsVersionExpanded },
                    ) {
                        OutlinedTextField(
                            value = tlsVersionLabel,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.tls_version)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = tlsVersionExpanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth()
                                .testTag("tls_version_dropdown"),
                        )
                        ExposedDropdownMenu(
                            expanded = tlsVersionExpanded,
                            onDismissRequest = { tlsVersionExpanded = false },
                        ) {
                            listOf(
                                "auto" to R.string.tls_version_auto,
                                "tls13" to R.string.tls_version_13,
                                "tls12" to R.string.tls_version_12,
                            ).forEach { (key, resId) ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(resId)) },
                                    onClick = {
                                        onUpdateCoreSettings { it.copy(networkTlsVersion = key) }
                                        tlsVersionExpanded = false
                                    },
                                )
                            }
                        }
                    }

                    val ipLabel = when (coreSettings.networkIpVersion) {
                        "dual" -> stringResource(R.string.ip_version_dual)
                        "v6_first" -> stringResource(R.string.ip_version_v6_first)
                        "v4" -> stringResource(R.string.ip_version_v4)
                        "v6" -> stringResource(R.string.ip_version_v6)
                        else -> stringResource(R.string.ip_version_auto)
                    }
                    ExposedDropdownMenuBox(
                        expanded = ipVersionExpanded,
                        onExpandedChange = { ipVersionExpanded = !ipVersionExpanded },
                    ) {
                        OutlinedTextField(
                            value = ipLabel,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.ip_version)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = ipVersionExpanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth(),
                        )
                        ExposedDropdownMenu(
                            expanded = ipVersionExpanded,
                            onDismissRequest = { ipVersionExpanded = false },
                        ) {
                            listOf(
                                "auto" to R.string.ip_version_auto,
                                "dual" to R.string.ip_version_dual,
                                "v6_first" to R.string.ip_version_v6_first,
                                "v4" to R.string.ip_version_v4,
                                "v6" to R.string.ip_version_v6,
                            ).forEach { (key, resId) ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(resId)) },
                                    onClick = {
                                        onUpdateCoreSettings { it.copy(networkIpVersion = key) }
                                        ipVersionExpanded = false
                                    },
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = mtuText,
                        onValueChange = { raw ->
                            val clean = raw.filter { it.isDigit() }.take(4)
                            mtuText = clean
                            if (clean.isEmpty()) {
                                mtuError = false
                                onUpdateCoreSettings { it.copy(tunMtu = 0) }
                            } else {
                                val parsed = clean.toIntOrNull()
                                if (parsed != null && parsed in 1280..9000) {
                                    mtuError = false
                                    onUpdateCoreSettings { it.copy(tunMtu = parsed) }
                                } else {
                                    mtuError = true
                                }
                            }
                        },
                        label = { Text(stringResource(R.string.tun_mtu)) },
                        supportingText = {
                            Text(stringResource(if (mtuError) R.string.tun_mtu_invalid else R.string.tun_mtu_hint))
                        },
                        isError = mtuError,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    val sleepLabel = when (coreSettings.proxyIdleSleepMinutes) {
                        0 -> stringResource(R.string.sleep_never)
                        60 -> stringResource(R.string.sleep_hour)
                        else -> stringResource(R.string.sleep_minutes, coreSettings.proxyIdleSleepMinutes)
                    }
                    ExposedDropdownMenuBox(
                        expanded = sleepExpanded,
                        onExpandedChange = { sleepExpanded = !sleepExpanded },
                    ) {
                        OutlinedTextField(
                            value = sleepLabel,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.idle_sleep)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = sleepExpanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth(),
                        )
                        ExposedDropdownMenu(
                            expanded = sleepExpanded,
                            onDismissRequest = { sleepExpanded = false },
                        ) {
                            listOf(0, 5, 10, 15, 30, 60).forEach { mins ->
                                val itemLabel = when (mins) {
                                    0 -> stringResource(R.string.sleep_never)
                                    60 -> stringResource(R.string.sleep_hour)
                                    else -> stringResource(R.string.sleep_minutes, mins)
                                }
                                DropdownMenuItem(
                                    text = { Text(itemLabel) },
                                    onClick = {
                                        onUpdateCoreSettings { it.copy(proxyIdleSleepMinutes = mins) }
                                        sleepExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // 2. Connection Mode
            SettingsSectionHeader(stringResource(R.string.connection_mode))
            SettingsGroupCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = appRouting.connectionMode == "vpn",
                            onClick = { onSetConnectionMode("vpn") },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            modifier = Modifier.testTag("mode_vpn_segment"),
                        ) {
                            Text(stringResource(R.string.mode_vpn))
                        }
                        SegmentedButton(
                            selected = appRouting.connectionMode == "proxy",
                            onClick = { onSetConnectionMode("proxy") },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            modifier = Modifier.testTag("mode_proxy_segment"),
                        ) {
                            Text(stringResource(R.string.mode_proxy_only))
                        }
                    }

                    Text(
                        text = stringResource(
                            if (appRouting.connectionMode == "proxy") R.string.mode_proxy_hint else R.string.all_traffic_through_vpn,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 3. Local Proxy
            SettingsSectionHeader(stringResource(R.string.local_proxy))
            SettingsGroupCard {
                SettingsRow(
                    icon = Icons.Rounded.SettingsEthernet,
                    title = stringResource(R.string.proxy_port),
                    subtitle = Formatters.ltr(port.toString()),
                    onClick = { showPortDialog = true },
                    testTag = "proxy_port_row",
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ExposedDropdownMenuBox(
                        expanded = listenExpanded,
                        onExpandedChange = { listenExpanded = !listenExpanded },
                    ) {
                        OutlinedTextField(
                            value = if (listenHost == "0.0.0.0") stringResource(R.string.listen_all) else stringResource(R.string.listen_local),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.listen_address)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = listenExpanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth(),
                        )
                        ExposedDropdownMenu(
                            expanded = listenExpanded,
                            onDismissRequest = { listenExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.listen_local)) },
                                onClick = {
                                    onUpdateCoreSettings { it.copy(proxyListen = "127.0.0.1:$port") }
                                    listenExpanded = false
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.listen_all)) },
                                onClick = {
                                    onUpdateCoreSettings { it.copy(proxyListen = "0.0.0.0:$port") }
                                    listenExpanded = false
                                },
                            )
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                SettingsRow(
                    icon = Icons.Rounded.Lock,
                    title = stringResource(R.string.proxy_login),
                    subtitle = if (coreSettings.proxyUsername.isNotEmpty()) {
                        coreSettings.proxyUsername
                    } else {
                        stringResource(R.string.warp_mode_off)
                    },
                    onClick = { showLoginDialog = true },
                    testTag = "proxy_login_row",
                )
            }
        }
    }

    if (showPortDialog) {
        var portInput by remember { mutableStateOf(port.toString()) }
        var portInvalid by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showPortDialog = false },
            title = { Text(stringResource(R.string.port_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.port_change_body))
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = {
                            portInput = it.filter { ch -> ch.isDigit() }.take(5)
                            portInvalid = false
                        },
                        label = { Text(stringResource(R.string.port_label)) },
                        isError = portInvalid,
                        supportingText = if (portInvalid) {
                            { Text(stringResource(R.string.port_invalid)) }
                        } else null,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val p = portInput.toIntOrNull()
                        if (p == null || p !in 1024..65535) {
                            portInvalid = true
                        } else {
                            onUpdateCoreSettings { it.copy(proxyListen = Formatters.withPort(it.proxyListen, p)) }
                            showPortDialog = false
                        }
                    },
                ) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showPortDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showLoginDialog) {
        var user by remember { mutableStateOf(coreSettings.proxyUsername) }
        var pass by remember { mutableStateOf(coreSettings.proxyPassword) }
        var loginError by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showLoginDialog = false },
            title = { Text(stringResource(R.string.proxy_login)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.proxy_login_hint), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = user,
                        onValueChange = { user = it; loginError = false },
                        label = { Text(stringResource(R.string.proxy_username)) },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it; loginError = false },
                        label = { Text(stringResource(R.string.proxy_password)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                    )
                    if (loginError) {
                        Text(
                            text = stringResource(R.string.login_both_or_none),
                            style = MaterialTheme.typography.bodySmall,
                            color = StatusColors.Bad,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val u = user.trim()
                        val p = pass.trim()
                        if ((u.isEmpty()) != (p.isEmpty())) {
                            loginError = true
                        } else {
                            onUpdateCoreSettings { it.copy(proxyUsername = u, proxyPassword = p) }
                            showLoginDialog = false
                        }
                    },
                ) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showLoginDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutSettingsScreen(
    coreVersion: String,
    updateState: UpdateCheckState,
    onCheckUpdates: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.nav_about)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("about_back_button")) {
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(stringResource(R.string.app_version_label))
                        Text("1.0.0", fontWeight = FontWeight.SemiBold)
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(stringResource(R.string.core_version_label))
                        Text(coreVersion, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Button(
                onClick = onCheckUpdates,
                enabled = !updateState.checking,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("check_updates_button"),
            ) {
                if (updateState.checking) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.checking_updates))
                } else {
                    Icon(Icons.Rounded.SystemUpdate, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.check_updates))
                }
            }

            if (updateState.upToDate) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = StatusColors.Good.copy(alpha = 0.12f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.up_to_date),
                        color = StatusColors.Good,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            } else if (updateState.availableVersion != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.update_available, updateState.availableVersion),
                            modifier = Modifier.weight(1f),
                        )
                        updateState.availableUrl?.let { url ->
                            TextButton(
                                onClick = {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                },
                            ) {
                                Text(stringResource(R.string.download))
                            }
                        }
                    }
                }
            } else if (updateState.error != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = StatusColors.Bad.copy(alpha = 0.12f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.update_check_failed, updateState.error),
                        color = StatusColors.Bad,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }

            SettingsGroupCard {
                SettingsRow(
                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                    title = stringResource(R.string.source_code),
                    subtitle = "github.com/mrvitaminbc/mn-vpn-client",
                    onClick = {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/mrvitaminbc/mn-vpn-client")),
                        )
                    },
                )
            }

            Text(
                text = stringResource(R.string.unofficial_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
internal fun SwitchPreferenceRow(
    title: String,
    subtitle: String = "",
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String = "",
) {
    Surface(
        onClick = { onCheckedChange(!checked) },
        color = androidx.compose.ui.graphics.Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .let { if (testTag.isNotEmpty()) it.testTag(testTag) else it },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                )
                if (subtitle.isNotEmpty()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}
