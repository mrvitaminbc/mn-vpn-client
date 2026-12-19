package com.arman.firefoxvpn.ui.screens

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.arman.firefoxvpn.R
import com.arman.firefoxvpn.model.*
import com.arman.firefoxvpn.ui.components.StatusPill
import com.arman.firefoxvpn.ui.theme.MonoFontFamily
import com.arman.firefoxvpn.ui.theme.StatusColors
import com.arman.firefoxvpn.ui.util.Formatters

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(
    accounts: List<Account>,
    coreSettings: CoreSettings,
    appSettings: AppSettingsData,
    signInState: SignInState,
    onBack: () -> Unit,
    onResetSignIn: (String) -> Unit,
    onSubmitCredentials: (String, String) -> Unit,
    onSubmitVerificationCode: (String) -> Unit,
    onOpenBrowserSignIn: (String) -> Unit,
    onSetEnabled: (String, Boolean) -> Unit,
    onActivate: (String) -> Unit,
    onMove: (String, Int) -> Unit,
    onRefreshQuota: (String) -> Unit,
    onRemove: (String) -> Unit,
    onExportBackup: () -> ByteArray,
    onInspectBackup: (ByteArray) -> BackupPreview,
    onImportBackup: (ByteArray) -> Int,
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showSignInDialog by remember { mutableStateOf(false) }
    var showAddMethodDialog by remember { mutableStateOf(false) }
    var prefillEmail by remember { mutableStateOf("") }
    var confirmRemoveAccount by remember { mutableStateOf<Account?>(null) }
    var backupPreviewPair by remember { mutableStateOf<Pair<ByteArray, BackupPreview>?>(null) }
    var pendingToast by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(pendingToast) {
        val msg = pendingToast ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        pendingToast = null
    }

    LaunchedEffect(signInState.id, signInState.step, signInState.message) {
        if (!showSignInDialog && signInState.step in setOf("email_code", "totp", "unblock", "email_link")) {
            prefillEmail = signInState.email
            showSignInDialog = true
        } else if (!showSignInDialog && signInState.step == "error" && signInState.message.isNotEmpty()) {
            pendingToast = signInState.message
        }
    }

    val createBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val bytes = onExportBackup()
            context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
            pendingToast = context.getString(R.string.backup_saved, uri.lastPathSegment ?: "fx-vpn-accounts.zip")
        }.onFailure { e ->
            pendingToast = e.message ?: "Export failed"
        }
    }

    val openBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not read file")
            val preview = onInspectBackup(bytes)
            backupPreviewPair = bytes to preview
        }.onFailure { e ->
            pendingToast = e.message ?: "Invalid backup"
        }
    }

    fun startAdd(email: String = "") {
        prefillEmail = email
        showAddMethodDialog = true
    }

    fun startDirectSignIn(email: String = "") {
        showAddMethodDialog = false
        prefillEmail = email
        onResetSignIn(email)
        showSignInDialog = true
    }

    fun startBrowserSignIn(email: String = "") {
        showAddMethodDialog = false
        onOpenBrowserSignIn(email)
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.nav_accounts),
                        fontWeight = FontWeight.Bold,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("accounts_back_button")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.back_cd),
                        )
                    }
                },
                actions = {
                    var menuExpanded by remember { mutableStateOf(false) }
                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.testTag("accounts_more_button")) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.more))
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.backup_export)) },
                            leadingIcon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                createBackupLauncher.launch("fx-vpn-accounts.zip")
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.backup_import)) },
                            leadingIcon = { Icon(Icons.Rounded.UploadFile, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                openBackupLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                            },
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { startAdd() },
                icon = { Icon(Icons.Rounded.PersonAdd, contentDescription = null) },
                text = { Text(stringResource(R.string.add_account)) },
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.testTag("add_account_fab"),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (!showSignInDialog && signInState.step == "working") {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
                    .align(Alignment.CenterHorizontally),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    val threshold = coreSettings.accountsSwitchThresholdPercent
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.accounts_guide, "50 GB"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (accounts.size > 1) {
                                Text(
                                    text = stringResource(R.string.accounts_order_note, threshold),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }

                if (accounts.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(56.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.ManageAccounts,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(28.dp),
                                        )
                                    }
                                }
                                Text(
                                    text = stringResource(R.string.no_accounts),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = stringResource(R.string.no_accounts_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Button(
                                    onClick = { startAdd() },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(stringResource(R.string.add_account))
                                }
                            }
                        }
                    }
                } else {
                    itemsIndexed(accounts, key = { _, a -> a.id }) { index, acc ->
                        AccountCard(
                            account = acc,
                            index = index,
                            total = accounts.size,
                            thresholdPercent = coreSettings.accountsSwitchThresholdPercent,
                            onSetEnabled = { onSetEnabled(acc.id, it) },
                            onActivate = { onActivate(acc.id) },
                            onMoveUp = { onMove(acc.id, -1) },
                            onMoveDown = { onMove(acc.id, 1) },
                            onRefreshQuota = { onRefreshQuota(acc.id) },
                            onSignInAgain = { startAdd(acc.email) },
                            onRemove = { confirmRemoveAccount = acc },
                        )
                    }
                }

                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.create_account_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = stringResource(R.string.create_account_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = {
                                    runCatching {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://accounts.firefox.com/")).apply {
                                            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        context.startActivity(intent)
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = stringResource(R.string.create_account_button),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddMethodDialog) {
        AlertDialog(
            onDismissRequest = { showAddMethodDialog = false },
            icon = { Icon(Icons.Rounded.PersonAdd, contentDescription = null) },
            title = { Text(stringResource(R.string.choose_sign_in_method_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.choose_sign_in_method_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = { startBrowserSignIn(prefillEmail) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("signin_method_browser_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.sign_in_method_browser))
                    }
                    OutlinedButton(
                        onClick = { startDirectSignIn(prefillEmail) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("signin_method_direct_button"),
                    ) {
                        Icon(Icons.Rounded.Password, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.sign_in_method_api))
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showAddMethodDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showSignInDialog) {
        SignInDialog(
            initialEmail = prefillEmail,
            state = signInState,
            onDismiss = {
                onResetSignIn("")
                showSignInDialog = false
            },
            onSubmit = onSubmitCredentials,
            onSubmitCode = onSubmitVerificationCode,
            onSwitchToBrowser = { currentEmail ->
                showSignInDialog = false
                onOpenBrowserSignIn(currentEmail)
            },
        )
    }

    confirmRemoveAccount?.let { acc ->
        AlertDialog(
            onDismissRequest = { confirmRemoveAccount = null },
            icon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(stringResource(R.string.remove_title)) },
            text = { Text(stringResource(R.string.remove_body, acc.email)) },
            confirmButton = {
                Button(
                    onClick = {
                        onRemove(acc.id)
                        confirmRemoveAccount = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(stringResource(R.string.remove))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemoveAccount = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    backupPreviewPair?.let { (bytes, preview) ->
        AlertDialog(
            onDismissRequest = { backupPreviewPair = null },
            title = { Text(stringResource(R.string.backup_import_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (entry in preview.accounts) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                            Column {
                                Text(entry.email, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                if (entry.alreadyAdded) {
                                    Text(
                                        stringResource(R.string.backup_account_exists),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val count = onImportBackup(bytes)
                        backupPreviewPair = null
                        pendingToast = if (count == 1) {
                            context.getString(R.string.backup_imported_one)
                        } else {
                            context.getString(R.string.backup_imported_other, count)
                        }
                    },
                ) {
                    Text(stringResource(R.string.backup_import_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { backupPreviewPair = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun AccountCard(
    account: Account,
    index: Int,
    total: Int,
    thresholdPercent: Int,
    onSetEnabled: (Boolean) -> Unit,
    onActivate: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRefreshQuota: () -> Unit,
    onSignInAgain: () -> Unit,
    onRemove: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val (statusLabel, statusColor) = when {
        account.active -> stringResource(R.string.status_active) to StatusColors.Good
        !account.enabled -> stringResource(R.string.status_disabled) to StatusColors.Idle
        account.state == "needs_signin" -> stringResource(R.string.status_needs_sign_in) to StatusColors.Bad
        account.state == "refused" -> stringResource(R.string.status_refused) to StatusColors.Bad
        account.state == "reserved" -> stringResource(R.string.status_reserved) to StatusColors.Busy
        account.state == "unavailable" -> stringResource(R.string.status_unavailable) to StatusColors.Busy
        else -> stringResource(R.string.status_ready) to scheme.primary
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("account_card_${account.email}"),
        shape = RoundedCornerShape(20.dp),
        color = if (account.active) scheme.primaryContainer.copy(alpha = 0.22f) else scheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (account.active) 1.5.dp else 1.dp,
            color = if (account.active) scheme.primary.copy(alpha = 0.65f) else scheme.outlineVariant.copy(alpha = 0.45f),
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = statusColor.copy(alpha = 0.16f),
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = account.email.firstOrNull()?.uppercase() ?: "?",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = statusColor,
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = account.email,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    StatusPill(text = statusLabel, color = statusColor)
                }

                Switch(
                    checked = account.enabled,
                    onCheckedChange = onSetEnabled,
                )
            }

            // Quota Progress + Threshold Marker
            val quota = account.quota
            if (!quota.unlimited) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(scheme.surfaceVariant),
                    ) {
                        val barColor = when {
                            quota.fraction >= 0.9f -> StatusColors.Bad
                            quota.fraction >= 0.75f -> StatusColors.Busy
                            else -> StatusColors.Good
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(quota.fraction.coerceIn(0.01f, 1f))
                                .background(barColor),
                        )
                        if (thresholdPercent in 5..99) {
                            Box(
                                modifier = Modifier
                                    .offset(x = maxWidth * (thresholdPercent / 100f))
                                    .width(2.dp)
                                    .fillMaxHeight()
                                    .background(scheme.onSurface.copy(alpha = 0.55f)),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(
                                R.string.used_of,
                                Formatters.formatBytes(quota.usedBytes),
                                Formatters.formatBytes(quota.limitBytes),
                            ),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                            color = scheme.onSurfaceVariant,
                        )
                        quota.resetAtMs?.let { reset ->
                            Text(
                                text = stringResource(R.string.resets, Formatters.formatShortDate(reset)),
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                Text(
                    text = stringResource(R.string.unlimited_quota),
                    style = MaterialTheme.typography.bodySmall,
                    color = StatusColors.Good,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row {
                    IconButton(onClick = onMoveUp, enabled = index > 0) {
                        Icon(Icons.Rounded.ArrowUpward, contentDescription = stringResource(R.string.move_up))
                    }
                    IconButton(onClick = onMoveDown, enabled = index < total - 1) {
                        Icon(Icons.Rounded.ArrowDownward, contentDescription = stringResource(R.string.move_down))
                    }
                    IconButton(onClick = onRefreshQuota) {
                        Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.refresh_quota))
                    }
                    IconButton(onClick = onRemove) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.remove),
                            tint = scheme.error,
                        )
                    }
                }

                if (account.state == "needs_signin") {
                    FilledTonalButton(
                        onClick = onSignInAgain,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.sign_in_again))
                    }
                } else if (!account.active && account.enabled) {
                    FilledTonalButton(
                        onClick = onActivate,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.use_now))
                    }
                }
            }
        }
    }
}

@Composable
private fun SignInDialog(
    initialEmail: String,
    state: SignInState,
    onDismiss: () -> Unit,
    onSubmit: (email: String, password: String) -> Unit,
    onSubmitCode: (code: String) -> Unit,
    onSwitchToBrowser: (email: String) -> Unit,
) {
    var email by remember(initialEmail) { mutableStateOf(initialEmail) }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var code by remember(state.step) { mutableStateOf("") }

    LaunchedEffect(state.succeeded) {
        if (state.succeeded) onDismiss()
    }

    val isCodeStep = state.step == "email_code" || state.step == "totp" || state.step == "unblock"
    val isLinkStep = state.step == "email_link"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sign_in_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    isLinkStep -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                            Text(
                                text = stringResource(R.string.step_email_link, state.email),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    isCodeStep -> {
                        val promptText = when (state.step) {
                            "totp" -> stringResource(R.string.step_totp)
                            "unblock" -> stringResource(R.string.step_unblock_code, state.email)
                            else -> stringResource(R.string.step_email_code, state.email)
                        }
                        Text(
                            text = promptText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = it },
                            label = { Text(stringResource(R.string.code_label)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = if (state.step == "unblock") KeyboardType.Text else KeyboardType.Number,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { onSubmitCode(code) }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("signin_code_input"),
                        )
                    }
                    else -> {
                        Text(
                            text = stringResource(R.string.sign_in_intro),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = email,
                            onValueChange = { email = it },
                            label = { Text(stringResource(R.string.email)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Email,
                                imeAction = ImeAction.Next,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("signin_email_input"),
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text(stringResource(R.string.password)) },
                            singleLine = true,
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showPassword = !showPassword }) {
                                    Icon(
                                        imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = stringResource(if (showPassword) R.string.hide else R.string.show),
                                    )
                                }
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { onSubmit(email, password) }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("signin_password_input"),
                        )
                        val isBotBlocked = state.errorCode == FailureCode.REFUSED &&
                            state.message.contains("406")
                        if (isBotBlocked) {
                            FilledTonalButton(
                                onClick = { onSwitchToBrowser(email) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("signin_switch_browser_prominent"),
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.ui_switch_browser_signin))
                            }
                        } else {
                            TextButton(
                                onClick = { onSwitchToBrowser(email) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.ui_switch_browser_signin))
                            }
                        }
                    }
                }
                if (state.message.isNotEmpty()) {
                    Text(
                        text = state.message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            if (!isLinkStep) {
                Button(
                    onClick = {
                        if (isCodeStep) onSubmitCode(code) else onSubmit(email, password)
                    },
                    enabled = state.step != "working",
                    modifier = Modifier.testTag("signin_submit_button"),
                ) {
                    if (state.step == "working") {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        stringResource(
                            when {
                                state.step == "working" -> R.string.signing_in
                                isCodeStep -> R.string.continue_label
                                else -> R.string.sign_in
                            },
                        ),
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
