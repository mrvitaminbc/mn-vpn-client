package com.arman.firefoxvpn.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.arman.firefoxvpn.R
import com.arman.firefoxvpn.model.DataUsage
import com.arman.firefoxvpn.model.UsageDay
import com.arman.firefoxvpn.ui.theme.DownloadColor
import com.arman.firefoxvpn.ui.theme.StatusColors
import com.arman.firefoxvpn.ui.theme.UploadColor
import com.arman.firefoxvpn.ui.util.Formatters
import java.text.SimpleDateFormat
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataUsageScreen(
    usage: DataUsage,
    onResetUsage: () -> Unit,
    onBack: () -> Unit,
) {
    var rangeDays by remember { mutableIntStateOf(7) } // 7 | 30 | 0 (all)
    var page by remember { mutableIntStateOf(0) }
    var showResetDialog by remember { mutableStateOf(false) }

    val filteredDays = remember(usage.days, rangeDays) {
        if (rangeDays <= 0) usage.days else usage.days.take(rangeDays)
    }

    val rangeTotals = remember(filteredDays, rangeDays, usage) {
        if (rangeDays <= 0) {
            usage
        } else {
            DataUsage(
                vpnDown = filteredDays.sumOf { it.vpnDown },
                vpnUp = filteredDays.sumOf { it.vpnUp },
                directDown = filteredDays.sumOf { it.directDown },
                directUp = filteredDays.sumOf { it.directUp },
                days = filteredDays,
            )
        }
    }

    val pageSize = 10
    val totalPages = ((filteredDays.size + pageSize - 1) / pageSize).coerceAtLeast(1)
    val safePage = page.coerceIn(0, totalPages - 1)
    val pageItems = filteredDays.drop(safePage * pageSize).take(pageSize)

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.data_usage)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("data_usage_back")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.back_cd))
                    }
                },
                actions = {
                    if (usage.total > 0L) {
                        IconButton(
                            onClick = { showResetDialog = true },
                            modifier = Modifier.testTag("reset_usage_button"),
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.usage_reset))
                        }
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    listOf(
                        7 to R.string.usage_week,
                        30 to R.string.usage_month,
                        0 to R.string.usage_all,
                    ).forEachIndexed { idx, (days, resId) ->
                        SegmentedButton(
                            selected = rangeDays == days,
                            onClick = {
                                rangeDays = days
                                page = 0
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = idx, count = 3),
                        ) {
                            Text(stringResource(resId))
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    UsageSummaryTile(
                        label = stringResource(R.string.usage_down),
                        value = Formatters.formatBytes(rangeTotals.vpnDown + rangeTotals.directDown),
                        color = DownloadColor,
                        modifier = Modifier.weight(1f),
                    )
                    UsageSummaryTile(
                        label = stringResource(R.string.usage_up),
                        value = Formatters.formatBytes(rangeTotals.vpnUp + rangeTotals.directUp),
                        color = UploadColor,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    UsageSummaryTile(
                        label = stringResource(R.string.usage_vpn),
                        value = Formatters.formatBytes(rangeTotals.vpnDown + rangeTotals.vpnUp),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    UsageSummaryTile(
                        label = stringResource(R.string.usage_direct),
                        value = Formatters.formatBytes(rangeTotals.directDown + rangeTotals.directUp),
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (filteredDays.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.usage_none),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                item {
                    UsageBarChart(days = filteredDays.take(14).reversed())
                }

                items(pageItems, key = { it.date }) { day ->
                    UsageDayRow(day = day)
                }

                if (totalPages > 1) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = { if (safePage > 0) page = safePage - 1 },
                                enabled = safePage > 0,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.usage_newer))
                            }
                            Text(
                                text = stringResource(R.string.usage_page, safePage + 1, totalPages),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(
                                onClick = { if (safePage < totalPages - 1) page = safePage + 1 },
                                enabled = safePage < totalPages - 1,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.usage_older))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text(stringResource(R.string.usage_reset_title)) },
            text = { Text(stringResource(R.string.usage_reset_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetDialog = false
                        onResetUsage()
                    },
                ) {
                    Text(stringResource(R.string.usage_reset_confirm), color = StatusColors.Bad)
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
private fun UsageSummaryTile(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(color, RoundedCornerShape(999.dp)),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun UsageBarChart(days: List<UsageDay>) {
    val maxBytes = days.maxOfOrNull { it.total }?.coerceAtLeast(1L) ?: 1L
    val vpnColor = MaterialTheme.colorScheme.primary
    val directColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)
    val trackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp),
            ) {
                val count = days.size.coerceAtLeast(1)
                val slotWidth = size.width / count
                val barWidth = (slotWidth * 0.56f).coerceAtMost(24.dp.toPx())
                val radius = CornerRadius(4.dp.toPx(), 4.dp.toPx())

                days.forEachIndexed { i, day ->
                    val x = i * slotWidth + (slotWidth - barWidth) / 2f
                    drawRoundRect(
                        color = trackColor,
                        topLeft = Offset(x, 0f),
                        size = Size(barWidth, size.height),
                        cornerRadius = radius,
                    )
                    val totalH = (day.total.toFloat() / maxBytes.toFloat()) * size.height
                    val vpnH = (day.vpnTotal.toFloat() / maxBytes.toFloat()) * size.height
                    if (totalH > 0f) {
                        drawRoundRect(
                            color = directColor,
                            topLeft = Offset(x, size.height - totalH),
                            size = Size(barWidth, totalH),
                            cornerRadius = radius,
                        )
                    }
                    if (vpnH > 0f) {
                        drawRoundRect(
                            color = vpnColor,
                            topLeft = Offset(x, size.height - vpnH),
                            size = Size(barWidth, vpnH),
                            cornerRadius = radius,
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = days.firstOrNull()?.date.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = days.lastOrNull()?.date.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun UsageDayRow(day: UsageDay) {
    val label = remember(day.date) {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())
        if (day.date == today) null else day.date
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = label ?: stringResource(R.string.usage_today),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = "${stringResource(R.string.usage_vpn)}: ${Formatters.formatBytes(day.vpnTotal)} · ${stringResource(R.string.usage_direct)}: ${Formatters.formatBytes(day.directTotal)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = Formatters.formatBytes(day.total),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
