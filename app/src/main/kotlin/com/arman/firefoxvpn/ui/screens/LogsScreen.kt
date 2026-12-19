package com.arman.firefoxvpn.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.dp
import com.arman.firefoxvpn.R
import com.arman.firefoxvpn.model.*
import com.arman.firefoxvpn.ui.components.StatusPill
import com.arman.firefoxvpn.ui.theme.StatusColors
import com.arman.firefoxvpn.ui.theme.WarpOrange
import com.arman.firefoxvpn.ui.util.Formatters

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogsScreen(
    logs: List<LogEntry>,
    connections: List<ConnectionRecord>,
    verboseLogs: Boolean,
    hiddenColumns: Set<String>,
    onToggleVerbose: (Boolean) -> Unit,
    onUpdateHiddenColumns: (Set<String>) -> Unit,
    onClearLogs: () -> Unit,
    onBack: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val snackbarHostState = remember { SnackbarHostState() }
    var tabIndex by remember { mutableIntStateOf(0) }
    var levelFilter by remember { mutableStateOf("ALL") }
    var textFilter by remember { mutableStateOf("") }
    var autoScroll by remember { mutableStateOf(true) }
    var showColumnsDialog by remember { mutableStateOf(false) }
    var toastMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(toastMsg) {
        val m = toastMsg ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(m)
        toastMsg = null
    }

    val filteredLogs = remember(logs, levelFilter, textFilter, verboseLogs) {
        val q = textFilter.trim().lowercase()
        logs.filter { entry ->
            (verboseLogs || entry.level != "DEBUG") &&
                (levelFilter == "ALL" || entry.level == levelFilter) &&
                (q.isEmpty() || entry.message.lowercase().contains(q) || entry.level.lowercase().contains(q))
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(filteredLogs.size, autoScroll, tabIndex) {
        if (autoScroll && tabIndex == 0 && filteredLogs.isNotEmpty()) {
            listState.scrollToItem(filteredLogs.lastIndex)
        }
    }

    val copiedText = stringResource(R.string.logs_copied)

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.nav_logs)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("logs_back_button")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.back_cd),
                        )
                    }
                },
                actions = {
                    if (tabIndex == 0) {
                        IconButton(
                            onClick = {
                                val text = filteredLogs.joinToString("\n") {
                                    "${Formatters.formatTime(it.timestampMs)} [${it.level}] ${it.message}"
                                }
                                clipboard.setText(AnnotatedString(text))
                                toastMsg = copiedText
                            },
                            modifier = Modifier.testTag("copy_logs_button"),
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = stringResource(R.string.copy_all))
                        }
                        IconButton(
                            onClick = onClearLogs,
                            modifier = Modifier.testTag("clear_logs_button"),
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.clear))
                        }
                    } else {
                        TextButton(onClick = { showColumnsDialog = true }) {
                            Text(stringResource(R.string.conn_columns))
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .widthIn(max = 760.dp),
        ) {
            PrimaryTabRow(selectedTabIndex = tabIndex) {
                Tab(
                    selected = tabIndex == 0,
                    onClick = { tabIndex = 0 },
                    text = { Text(stringResource(R.string.tab_log)) },
                )
                Tab(
                    selected = tabIndex == 1,
                    onClick = { tabIndex = 1 },
                    text = { Text(stringResource(R.string.tab_connections)) },
                )
            }

            if (tabIndex == 0) {
                OutlinedTextField(
                    value = textFilter,
                    onValueChange = { textFilter = it },
                    placeholder = { Text(stringResource(R.string.filter)) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )

                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val levels = listOf("ALL" to R.string.level_all, "INFO" to null, "WARN" to null, "ERROR" to null, "DEBUG" to null)
                    items(levels) { (lvl, resId) ->
                        FilterChip(
                            selected = levelFilter == lvl,
                            onClick = { levelFilter = lvl },
                            label = { Text(if (resId != null) stringResource(resId) else lvl) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                    item {
                        FilterChip(
                            selected = autoScroll,
                            onClick = { autoScroll = !autoScroll },
                            label = { Text(stringResource(R.string.follow)) },
                            leadingIcon = { Icon(Icons.Rounded.VerticalAlignBottom, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                    item {
                        FilterChip(
                            selected = verboseLogs,
                            onClick = { onToggleVerbose(!verboseLogs) },
                            label = { Text(stringResource(R.string.verbose_logs)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }

                if (filteredLogs.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.no_logs),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(filteredLogs, key = { it.seq }) { entry ->
                            val lvlColor = when (entry.level) {
                                "ERROR" -> StatusColors.Bad
                                "WARN" -> StatusColors.Busy
                                "DEBUG" -> StatusColors.Idle
                                else -> MaterialTheme.colorScheme.primary
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = Formatters.formatTime(entry.timestampMs),
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = entry.level,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    fontWeight = FontWeight.Bold,
                                    color = lvlColor,
                                )
                                Text(
                                    text = entry.message,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            } else {
                val openCount = connections.count { it.open }
                if (openCount > 0) {
                    Text(
                        text = stringResource(R.string.connections_open, openCount),
                        style = MaterialTheme.typography.labelMedium,
                        color = StatusColors.Good,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                if (connections.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.connections_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(connections, key = { it.id }) { conn ->
                            ConnectionItemCard(conn = conn, hiddenColumns = hiddenColumns)
                        }
                    }
                }
            }
        }
    }

    if (showColumnsDialog) {
        val allCols = listOf(
            "inbound" to R.string.conn_inbound,
            "traffic" to R.string.conn_traffic,
            "duration" to R.string.conn_duration,
        )
        AlertDialog(
            onDismissRequest = { showColumnsDialog = false },
            title = { Text(stringResource(R.string.conn_columns)) },
            text = {
                Column {
                    for ((key, labelRes) in allCols) {
                        val visible = key !in hiddenColumns
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Checkbox(
                                checked = visible,
                                onCheckedChange = { checked ->
                                    val next = if (checked) hiddenColumns - key else hiddenColumns + key
                                    onUpdateHiddenColumns(next)
                                },
                            )
                            Text(stringResource(labelRes))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showColumnsDialog = false }) {
                    Text(stringResource(R.string.done))
                }
            },
        )
    }
}

@Composable
private fun ConnectionItemCard(
    conn: ConnectionRecord,
    hiddenColumns: Set<String>,
) {
    val (routeLabel, routeColor) = when (conn.route) {
        "direct" -> stringResource(R.string.conn_route_direct) to StatusColors.Good
        "blocked" -> stringResource(R.string.conn_route_blocked) to StatusColors.Bad
        "port" -> stringResource(R.string.conn_route_port) to StatusColors.Bad
        "failed" -> stringResource(R.string.conn_route_failed) to StatusColors.Bad
        "warp" -> stringResource(R.string.conn_route_warp) to WarpOrange
        else -> stringResource(R.string.conn_route_vpn) to MaterialTheme.colorScheme.primary
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = conn.destination,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                StatusPill(text = routeLabel, color = routeColor)
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "${Formatters.formatTime(conn.startedAtMs)} · ${conn.protocol}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if ("inbound" !in hiddenColumns) {
                    Text(
                        text = conn.inbound,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if ("traffic" !in hiddenColumns) {
                    Text(
                        text = "↓${Formatters.formatBytes(conn.bytesIn)} ↑${Formatters.formatBytes(conn.bytesOut)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if ("duration" !in hiddenColumns) {
                    Text(
                        text = Formatters.formatDuration(conn.durationSec),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
