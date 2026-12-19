package com.arman.firefoxvpn

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.arman.firefoxvpn.ui.screens.*
import com.arman.firefoxvpn.ui.theme.FxVpnTheme
import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
private sealed interface AppRoute {
    @Serializable data object Home : AppRoute
    @Serializable data object Servers : AppRoute
    @Serializable data object Accounts : AppRoute
    @Serializable data object Settings : AppRoute
    @Serializable data object Logs : AppRoute
    @Serializable data object BypassApps : AppRoute
    @Serializable data class SettingsDetail(val section: String) : AppRoute
    @Serializable data class BrowserSignIn(val email: String = "") : AppRoute
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: MainViewModel = viewModel()
            FxVpnApp(vm = vm)
        }
    }
}

@Composable
private fun FxVpnApp(vm: MainViewModel) {
    val context = LocalContext.current
    val status by vm.status.collectAsStateWithLifecycle()
    val coreSettings by vm.coreSettings.collectAsStateWithLifecycle()
    val appSettings by vm.appSettings.collectAsStateWithLifecycle()
    val appRouting by vm.appRouting.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val locations by vm.locations.collectAsStateWithLifecycle()
    val delayProgress by vm.delayProgress.collectAsStateWithLifecycle()
    val logs by vm.logs.collectAsStateWithLifecycle()
    val connections by vm.connections.collectAsStateWithLifecycle()
    val usage by vm.usage.collectAsStateWithLifecycle()
    val warpInfo by vm.warpInfo.collectAsStateWithLifecycle()
    val routingInfo by vm.routingInfo.collectAsStateWithLifecycle()
    val networkAvailable by vm.networkAvailable.collectAsStateWithLifecycle()
    val testingConnection by vm.testingConnection.collectAsStateWithLifecycle()
    val vpnDeniedBanner by vm.vpnDeniedBanner.collectAsStateWithLifecycle()
    val installedApps by vm.installedApps.collectAsStateWithLifecycle()
    val updateState by vm.updateState.collectAsStateWithLifecycle()
    val signInState by vm.signInState.collectAsStateWithLifecycle()
    val firstRunSuggestedRegion by vm.firstRunSuggestedRegion.collectAsStateWithLifecycle()

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        vm.onVpnPermissionResult(result.resultCode == Activity.RESULT_OK)
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* Best-effort notification permission on Android 13+ */ }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(Unit) {
        vm.vpnPermissionNeeded.collect {
            val prep = VpnService.prepare(context)
            if (prep != null) {
                vpnPermissionLauncher.launch(prep)
            } else {
                vm.onVpnPermissionResult(true)
            }
        }
    }

    val systemDark = isSystemInDarkTheme()
    val darkTheme = when (appSettings.themeMode) {
        "dark" -> true
        "light" -> false
        else -> systemDark
    }

    val langCode = appSettings.language
    val isRtl = langCode == "fa" || langCode == "ar" ||
        (langCode.isEmpty() && Locale.getDefault().language in setOf("fa", "ar"))

    val localizedContext = remember(context, langCode) {
        if (langCode.isEmpty()) context else context.withAppLocale(langCode)
    }
    val registryOwner = remember(context) { context.findActivityResultRegistryOwner() }

    val providedLocals = buildList {
        add(LocalContext provides localizedContext)
        add(LocalLayoutDirection provides if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr)
        if (registryOwner != null) {
            add(LocalActivityResultRegistryOwner provides registryOwner)
        }
    }

    CompositionLocalProvider(*providedLocals.toTypedArray()) {
        FxVpnTheme(darkTheme = darkTheme, isRtlFont = isRtl) {
            if (!appSettings.welcomeDone) {
                WelcomeScreen(
                    initialLanguage = appSettings.language,
                    suggestedRegion = firstRunSuggestedRegion,
                    darkTheme = darkTheme,
                    onStart = { lang, region -> vm.completeWelcome(lang, region) },
                )
            } else {
                MainNavHost(
                    vm = vm,
                    status = status,
                    coreSettings = coreSettings,
                    appSettings = appSettings,
                    appRouting = appRouting,
                    accounts = accounts,
                    locations = locations,
                    delayProgress = delayProgress,
                    logs = logs,
                    connections = connections,
                    usage = usage,
                    warpInfo = warpInfo,
                    routingInfo = routingInfo,
                    networkAvailable = networkAvailable,
                    testingConnection = testingConnection,
                    vpnDeniedBanner = vpnDeniedBanner,
                    installedApps = installedApps,
                    updateState = updateState,
                    signInState = signInState,
                    darkTheme = darkTheme,
                )
            }
        }
    }
}

private data class NavTabItem(
    val route: AppRoute,
    val suffix: String,
    val labelRes: Int,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
)

private val topLevelTabs = listOf(
    NavTabItem(AppRoute.Home, "Home", R.string.nav_home, Icons.Rounded.Home),
    NavTabItem(AppRoute.Servers, "Servers", R.string.nav_servers, Icons.Rounded.Public),
    NavTabItem(AppRoute.Accounts, "Accounts", R.string.nav_accounts, Icons.Rounded.Person),
    NavTabItem(AppRoute.Settings, "Settings", R.string.nav_settings, Icons.Rounded.Settings),
)

@Composable
private fun MainNavHost(
    vm: MainViewModel,
    status: com.arman.firefoxvpn.model.CoreStatus,
    coreSettings: com.arman.firefoxvpn.model.CoreSettings,
    appSettings: com.arman.firefoxvpn.model.AppSettingsData,
    appRouting: com.arman.firefoxvpn.model.AppRoutingConfig,
    accounts: List<com.arman.firefoxvpn.model.Account>,
    locations: List<com.arman.firefoxvpn.model.Location>,
    delayProgress: com.arman.firefoxvpn.model.DelayTestProgress,
    logs: List<com.arman.firefoxvpn.model.LogEntry>,
    connections: List<com.arman.firefoxvpn.model.ConnectionRecord>,
    usage: com.arman.firefoxvpn.model.DataUsage,
    warpInfo: com.arman.firefoxvpn.model.WarpInfo,
    routingInfo: com.arman.firefoxvpn.model.RoutingInfo,
    networkAvailable: Boolean,
    testingConnection: Boolean,
    vpnDeniedBanner: Boolean,
    installedApps: List<com.arman.firefoxvpn.model.InstalledAppInfo>,
    updateState: com.arman.firefoxvpn.model.UpdateCheckState,
    signInState: com.arman.firefoxvpn.model.SignInState,
    darkTheme: Boolean,
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route.orEmpty()
    val isTopLevel = currentRoute.isEmpty() || topLevelTabs.any { currentRoute.endsWith(it.suffix) }

    fun navigateTopLevel(route: AppRoute) {
        navController.navigate(route) {
            launchSingleTop = true
            popUpTo(AppRoute.Home) { inclusive = false }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 700.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (useRail && isTopLevel) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Spacer(Modifier.height(16.dp))
                    for (tab in topLevelTabs) {
                        val selected = if (tab.suffix == "Home") {
                            currentRoute.endsWith("Home") || currentRoute.isEmpty()
                        } else {
                            currentRoute.endsWith(tab.suffix)
                        }
                        NavigationRailItem(
                            selected = selected,
                            onClick = { navigateTopLevel(tab.route) },
                            icon = { Icon(tab.icon, contentDescription = stringResource(tab.labelRes)) },
                            label = {
                                Text(
                                    text = stringResource(tab.labelRes),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
            }

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                bottomBar = {
                    if (!useRail && isTopLevel) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                        ) {
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                                tonalElevation = 0.dp,
                                windowInsets = WindowInsets.navigationBars,
                            ) {
                                for (tab in topLevelTabs) {
                                    val selected = if (tab.suffix == "Home") {
                                        currentRoute.endsWith("Home") || currentRoute.isEmpty()
                                    } else {
                                        currentRoute.endsWith(tab.suffix)
                                    }
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { navigateTopLevel(tab.route) },
                                        icon = {
                                            Icon(
                                                imageVector = tab.icon,
                                                contentDescription = stringResource(tab.labelRes),
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = stringResource(tab.labelRes),
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
            ) { innerPadding ->
                NavHost(
                    navController = navController,
                    startDestination = AppRoute.Home,
                    modifier = if (isTopLevel) Modifier.padding(innerPadding) else Modifier,
                ) {
                    composable<AppRoute.Home> {
                        HomeScreen(
                            status = status,
                            usage = usage,
                            appSettings = appSettings,
                            appRouting = appRouting,
                            networkAvailable = networkAvailable,
                            testingConnection = testingConnection,
                            vpnDeniedBanner = vpnDeniedBanner,
                            darkTheme = darkTheme,
                            onTogglePower = vm::togglePower,
                            onRestartProxy = vm::restartProxy,
                            onTestConnection = vm::runConnectionTest,
                            onOpenServers = { navigateTopLevel(AppRoute.Servers) },
                            onOpenAccounts = { navigateTopLevel(AppRoute.Accounts) },
                            onSelectRecommended = { vm.selectLocation("", "") },
                            onSetAllApps = vm::setAllAppsMode,
                            onSetSelectedApps = vm::onlySelectedApps,
                            onSetProxyMode = { vm.setConnectionMode("proxy") },
                            onOpenPerAppRouting = { navController.navigate(AppRoute.BypassApps) },
                            onDismissNotice = vm::dismissNotice,
                        )
                    }

                    composable<AppRoute.Settings> {
                        SettingsScreen(
                            status = status,
                            coreSettings = coreSettings,
                            appSettings = appSettings,
                            appRouting = appRouting,
                            warpInfo = warpInfo,
                            updateState = updateState,
                            onOpenSection = { section ->
                                navController.navigate(AppRoute.SettingsDetail(section.name))
                            },
                            onOpenServers = { navigateTopLevel(AppRoute.Servers) },
                            onOpenAccounts = { navigateTopLevel(AppRoute.Accounts) },
                            onOpenLogs = { navController.navigate(AppRoute.Logs) },
                            onOpenBypassApps = { navController.navigate(AppRoute.BypassApps) },
                            onResetSettings = vm::resetConnectionSettings,
                        )
                    }

                    composable<AppRoute.Servers> {
                        ServersScreen(
                            status = status,
                            coreSettings = coreSettings,
                            locations = locations,
                            delayProgress = delayProgress,
                            onSelectLocation = { code, name ->
                                vm.updateCoreSettings { it.copy(networkWarpOnly = false) }
                                vm.selectLocation(code, name)
                            },
                            onEnableWarpOnly = {
                                vm.updateCoreSettings { it.copy(networkWarpEnabled = true, networkWarpOnly = true) }
                            },
                            onStartDelayTest = vm::startDelayTest,
                            onStopDelayTest = vm::stopDelayTest,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable<AppRoute.Accounts> {
                        AccountsScreen(
                            accounts = accounts,
                            coreSettings = coreSettings,
                            appSettings = appSettings,
                            signInState = signInState,
                            onBack = { navController.popBackStack() },
                            onResetSignIn = vm::resetSignIn,
                            onSubmitCredentials = vm::submitCredentials,
                            onSubmitVerificationCode = vm::submitVerificationCode,
                            onOpenBrowserSignIn = { email ->
                                navController.navigate(AppRoute.BrowserSignIn(email))
                            },
                            onSetEnabled = vm::setAccountEnabled,
                            onActivate = vm::activateAccount,
                            onMove = vm::moveAccount,
                            onRefreshQuota = vm::refreshAccountQuota,
                            onRemove = vm::removeAccount,
                            onExportBackup = vm::exportBackupZip,
                            onInspectBackup = vm::inspectBackupZip,
                            onImportBackup = vm::importBackupZip,
                        )
                    }

                    composable<AppRoute.BrowserSignIn> { entry ->
                        val args = entry.toRoute<AppRoute.BrowserSignIn>()
                        BrowserSignInScreen(
                            initialEmail = args.email,
                            onSessionCaptured = { email, token ->
                                vm.submitBrowserSession(email, token)
                                navController.popBackStack()
                            },
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable<AppRoute.Logs> {
                        LogsScreen(
                            logs = logs,
                            connections = connections,
                            verboseLogs = coreSettings.proxyVerboseLogs,
                            hiddenColumns = appSettings.hiddenConnectionColumns,
                            onToggleVerbose = { verbose ->
                                vm.updateCoreSettings { it.copy(proxyVerboseLogs = verbose) }
                            },
                            onUpdateHiddenColumns = { hidden ->
                                vm.updateAppSettings { it.copy(hiddenConnectionColumns = hidden) }
                            },
                            onClearLogs = vm::clearLogs,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable<AppRoute.BypassApps> {
                        BypassAppsScreen(
                            appRouting = appRouting,
                            routingRegion = coreSettings.routingRegion,
                            installedApps = installedApps,
                            onLoadApps = vm::loadInstalledApps,
                            onUpdateRouting = vm::updateAppRouting,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable<AppRoute.SettingsDetail> { entry ->
                        val args = entry.toRoute<AppRoute.SettingsDetail>()
                        val section = runCatching { SettingsSection.valueOf(args.section) }
                            .getOrDefault(SettingsSection.GENERAL)
                        when (section) {
                            SettingsSection.GENERAL -> GeneralSettingsScreen(
                                coreSettings = coreSettings,
                                appSettings = appSettings,
                                appRouting = appRouting,
                                onUpdateAppSettings = vm::updateAppSettings,
                                onUpdateCoreSettings = vm::updateCoreSettings,
                                onToggleSpeedInNotification = vm::setShowSpeedInNotification,
                                onBack = { navController.popBackStack() },
                            )
                            SettingsSection.CONNECTION -> ConnectionSettingsScreen(
                                coreSettings = coreSettings,
                                appRouting = appRouting,
                                onSetConnectionMode = vm::setConnectionMode,
                                onOpenBypassApps = { navController.navigate(AppRoute.BypassApps) },
                                onUpdateCoreSettings = vm::updateCoreSettings,
                                onBack = { navController.popBackStack() },
                            )
                            SettingsSection.ROUTING -> RoutingSettingsScreen(
                                coreSettings = coreSettings,
                                routingInfo = routingInfo,
                                onUpdateCoreSettings = vm::updateCoreSettings,
                                onUpdateLists = vm::updateRoutingLists,
                                onTestDestination = vm::testDestination,
                                onBack = { navController.popBackStack() },
                            )
                            SettingsSection.DNS -> DnsSettingsScreen(
                                coreSettings = coreSettings,
                                onUpdateCoreSettings = vm::updateCoreSettings,
                                onTestDns = vm::testDns,
                                onBack = { navController.popBackStack() },
                            )
                            SettingsSection.WARP -> WarpSettingsScreen(
                                coreSettings = coreSettings,
                                warpInfo = warpInfo,
                                onUpdateCoreSettings = vm::updateCoreSettings,
                                onTestWarp = vm::testWarp,
                                onClearWarpLog = vm::clearWarpLog,
                                onBack = { navController.popBackStack() },
                            )
                            SettingsSection.RELAY -> RelaySettingsScreen(
                                coreSettings = coreSettings,
                                onUpdateCoreSettings = vm::updateCoreSettings,
                                onTestRelay = vm::testRelay,
                                onBack = { navController.popBackStack() },
                            )
                            SettingsSection.TLS_FRAGMENT -> TlsFragmentSettingsScreen(
                                coreSettings = coreSettings,
                                onUpdateCoreSettings = vm::updateCoreSettings,
                                onBack = { navController.popBackStack() },
                            )
                            SettingsSection.UPSTREAM_PROXY -> UpstreamProxySettingsScreen(
                                coreSettings = coreSettings,
                                onUpdateCoreSettings = vm::updateCoreSettings,
                                onTestUpstream = vm::testUpstreamProxy,
                                onBack = { navController.popBackStack() },
                            )
                            SettingsSection.DATA_USAGE -> DataUsageScreen(
                                usage = usage,
                                onResetUsage = vm::resetDataUsage,
                                onBack = { navController.popBackStack() },
                            )
                            SettingsSection.ABOUT -> AboutSettingsScreen(
                                coreVersion = status.version,
                                updateState = updateState,
                                onCheckUpdates = vm::checkUpdates,
                                onBack = { navController.popBackStack() },
                            )
                        }
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findActivityResultRegistryOwner(): ActivityResultRegistryOwner? =
    when (this) {
        is ActivityResultRegistryOwner -> this
        is ContextWrapper -> baseContext?.findActivityResultRegistryOwner()
        else -> null
    }

private fun Context.withAppLocale(code: String): Context {
    val parts = code.split("_")
    val locale = if (parts.size >= 2) Locale(parts[0], parts[1]) else Locale(parts[0])
    val config = Configuration(resources.configuration)
    config.setLocale(locale)
    config.setLayoutDirection(locale)
    val resContext = createConfigurationContext(config)
    return object : ContextWrapper(this) {
        override fun getResources(): Resources = resContext.resources
        override fun getAssets(): AssetManager = resContext.assets
    }
}
