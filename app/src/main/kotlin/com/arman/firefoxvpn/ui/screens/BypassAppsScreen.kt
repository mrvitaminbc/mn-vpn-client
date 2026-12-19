package com.arman.firefoxvpn.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.arman.firefoxvpn.R
import com.arman.firefoxvpn.model.AppRoutingConfig
import com.arman.firefoxvpn.model.InstalledAppInfo
import com.arman.firefoxvpn.ui.components.regionLabel
import com.arman.firefoxvpn.ui.util.Formatters

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BypassAppsScreen(
    appRouting: AppRoutingConfig,
    routingRegion: String,
    installedApps: List<InstalledAppInfo>,
    onLoadApps: () -> Unit,
    onUpdateRouting: ((AppRoutingConfig) -> AppRoutingConfig) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        onLoadApps()
    }

    var query by remember { mutableStateOf("") }
    var showSystem by remember { mutableStateOf(false) }
    var clipboardMatches by remember { mutableStateOf<Set<String>?>(null) }
    var toastMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(toastMsg) {
        val m = toastMsg ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(m)
        toastMsg = null
    }

    val chosenSet = if (appRouting.onlyChosen) appRouting.only else appRouting.bypass
    val filtered = remember(installedApps, query, showSystem, chosenSet) {
        val q = Formatters.foldForSearch(query)
        installedApps.filter { app ->
            (showSystem || app.launcher || app.packageName in chosenSet) &&
                (q.isEmpty() ||
                    Formatters.foldForSearch(app.label).contains(q) ||
                    app.packageName.lowercase().contains(q))
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.bypass_apps)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("bypass_apps_back")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.back_cd),
                        )
                    }
                },
                actions = {
                    var menuOpen by remember { mutableStateOf(false) }
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.more))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (appRouting.regionSuggested.isNotEmpty() && !appRouting.onlyChosen) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.suggested_apps)) },
                                onClick = {
                                    menuOpen = false
                                    val installedPkgs = installedApps.map { it.packageName }.toSet()
                                    val suggestedInstalled = appRouting.regionSuggested.intersect(installedPkgs)
                                    val added = (suggestedInstalled - appRouting.bypass).size
                                    onUpdateRouting { cur ->
                                        cur.copy(
                                            routingEnabled = true,
                                            bypass = cur.bypass + suggestedInstalled,
                                            declined = cur.declined - suggestedInstalled,
                                        )
                                    }
                                    toastMsg = when (added) {
                                        0 -> context.getString(R.string.suggested_added_zero)
                                        1 -> context.getString(R.string.suggested_added_one)
                                        else -> context.getString(R.string.suggested_added_other, added)
                                    }
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.app_clipboard_import)) },
                            onClick = {
                                menuOpen = false
                                val raw = clipboard.getText()?.text
                                if (raw.isNullOrBlank()) {
                                    toastMsg = context.getString(R.string.app_clipboard_unavailable)
                                    return@DropdownMenuItem
                                }
                                val tokens = raw.split(Regex("[\\s,;]+")).map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                                val installedPkgs = installedApps.map { it.packageName }.toSet()
                                val matches = tokens.intersect(installedPkgs)
                                if (matches.isEmpty()) {
                                    toastMsg = context.getString(R.string.app_clipboard_no_matches)
                                } else {
                                    clipboardMatches = matches
                                }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.app_clipboard_export)) },
                            onClick = {
                                menuOpen = false
                                val sorted = chosenSet.sorted()
                                clipboard.setText(AnnotatedString(sorted.joinToString("\n")))
                                toastMsg = if (sorted.size == 1) {
                                    context.getString(R.string.app_clipboard_exported_one)
                                } else {
                                    context.getString(R.string.app_clipboard_exported_other, sorted.size)
                                }
                            },
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .widthIn(max = 680.dp),
        ) {
            // Mode selection (Exclude / Include)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = !appRouting.onlyChosen,
                            onClick = { onUpdateRouting { it.copy(routingEnabled = true, onlyChosen = false) } },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        ) {
                            Text(stringResource(R.string.app_mode_exclude), maxLines = 1)
                        }
                        SegmentedButton(
                            selected = appRouting.onlyChosen,
                            onClick = { onUpdateRouting { it.copy(routingEnabled = true, onlyChosen = true) } },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        ) {
                            Text(stringResource(R.string.app_mode_include), maxLines = 1)
                        }
                    }
                    Text(
                        text = stringResource(
                            if (appRouting.onlyChosen) R.string.app_mode_include_hint else R.string.app_mode_exclude_hint,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.search)) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                FilterChip(
                    selected = showSystem,
                    onClick = { showSystem = !showSystem },
                    label = { Text(stringResource(R.string.show_system_apps)) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }

            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(filtered, key = { it.packageName }) { app ->
                    val checked = app.packageName in chosenSet
                    val iconBitmap = remember(app.packageName) {
                        runCatching {
                            val d = context.packageManager.getApplicationIcon(app.packageName)
                            val bmp = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
                            d.setBounds(0, 0, 72, 72)
                            d.draw(Canvas(bmp))
                            bmp.asImageBitmap()
                        }.getOrNull()
                    }
                    Surface(
                        onClick = {
                            onUpdateRouting { cur ->
                                if (cur.onlyChosen) {
                                    val next = if (checked) cur.only - app.packageName else cur.only + app.packageName
                                    cur.copy(routingEnabled = true, only = next)
                                } else {
                                    val next = if (checked) cur.bypass - app.packageName else cur.bypass + app.packageName
                                    val nextDeclined = if (app.packageName in cur.regionSuggested) {
                                        if (checked) cur.declined + app.packageName else cur.declined - app.packageName
                                    } else cur.declined
                                    cur.copy(routingEnabled = true, bypass = next, declined = nextDeclined)
                                }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (iconBitmap != null) {
                                Image(
                                    bitmap = iconBitmap,
                                    contentDescription = app.label,
                                    modifier = Modifier.size(34.dp),
                                )
                            } else {
                                Icon(Icons.Rounded.Android, contentDescription = null, modifier = Modifier.size(34.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    text = app.packageName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (!appRouting.onlyChosen && app.packageName in appRouting.regionSuggested && routingRegion.isNotEmpty()) {
                                    Text(
                                        text = stringResource(R.string.from_region_list, regionLabel(routingRegion)),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            Checkbox(
                                checked = checked,
                                onCheckedChange = null,
                            )
                        }
                    }
                }
            }
        }
    }

    clipboardMatches?.let { matches ->
        AlertDialog(
            onDismissRequest = { clipboardMatches = null },
            title = { Text(stringResource(R.string.app_clipboard_import)) },
            text = {
                Text(
                    if (matches.size == 1) stringResource(R.string.app_clipboard_import_one)
                    else stringResource(R.string.app_clipboard_import_other, matches.size),
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            onUpdateRouting { cur ->
                                if (cur.onlyChosen) cur.copy(routingEnabled = true, only = matches)
                                else cur.copy(routingEnabled = true, bypass = matches)
                            }
                            clipboardMatches = null
                            toastMsg = if (matches.size == 1) context.getString(R.string.app_clipboard_imported_one)
                            else context.getString(R.string.app_clipboard_imported_other, matches.size)
                        },
                    ) {
                        Text(stringResource(R.string.app_clipboard_replace))
                    }
                    Button(
                        onClick = {
                            onUpdateRouting { cur ->
                                if (cur.onlyChosen) cur.copy(routingEnabled = true, only = cur.only + matches)
                                else cur.copy(routingEnabled = true, bypass = cur.bypass + matches)
                            }
                            clipboardMatches = null
                            toastMsg = if (matches.size == 1) context.getString(R.string.app_clipboard_imported_one)
                            else context.getString(R.string.app_clipboard_imported_other, matches.size)
                        },
                    ) {
                        Text(stringResource(R.string.app_clipboard_merge))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { clipboardMatches = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}
