package com.arman.firefoxvpn.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.arman.firefoxvpn.R
import com.arman.firefoxvpn.model.*
import com.arman.firefoxvpn.ui.components.CountryFlag
import com.arman.firefoxvpn.ui.components.delayColor
import com.arman.firefoxvpn.ui.theme.MonoFontFamily
import com.arman.firefoxvpn.ui.theme.StatusColors
import com.arman.firefoxvpn.ui.theme.WarpOrange
import com.arman.firefoxvpn.ui.util.Formatters

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServersScreen(
    status: CoreStatus,
    coreSettings: CoreSettings,
    locations: List<Location>,
    delayProgress: DelayTestProgress,
    onSelectLocation: (code: String, name: String) -> Unit,
    onEnableWarpOnly: () -> Unit,
    onStartDelayTest: () -> Unit,
    onStopDelayTest: () -> Unit,
    onBack: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(locations, query) {
        val folded = Formatters.foldForSearch(query)
        if (folded.isEmpty()) {
            locations
        } else {
            locations.filter { loc ->
                Formatters.foldForSearch(loc.name).contains(folded) ||
                    Formatters.foldForSearch(loc.city).contains(folded) ||
                    loc.code.lowercase().contains(folded)
            }
        }
    }

    val selectionLower = status.selection.trim().lowercase()
    val warpOnly = coreSettings.networkWarpOnly
    val scheme = MaterialTheme.colorScheme

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.nav_servers),
                        fontWeight = FontWeight.Bold,
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("servers_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.back_cd),
                        )
                    }
                },
                actions = {
                    if (delayProgress.running) {
                        FilledTonalButton(
                            onClick = onStopDelayTest,
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .heightIn(min = 48.dp)
                                .testTag("stop_delay_button"),
                        ) {
                            Text(stringResource(R.string.stop_delay_test))
                        }
                    } else {
                        FilledTonalButton(
                            onClick = onStartDelayTest,
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .heightIn(min = 48.dp)
                                .testTag("test_delay_button"),
                        ) {
                            Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.test_delay))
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
                .widthIn(max = 680.dp),
        ) {
            TextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.search)) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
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
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("servers_search_input"),
            )

            if (delayProgress.running) {
                LinearProgressIndicator(
                    progress = {
                        if (delayProgress.total > 0) delayProgress.done.toFloat() / delayProgress.total else 0f
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                )
                Text(
                    text = stringResource(R.string.delay_progress, delayProgress.done, delayProgress.total),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            } else if (delayProgress.lastTestedAtMs != null) {
                val summaryText = "${stringResource(R.string.delay_summary, delayProgress.answered, delayProgress.total)} · ${
                    stringResource(R.string.tested_ago, Formatters.formatSince(delayProgress.lastTestedAtMs))
                }"
                Text(
                    text = summaryText,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            if (delayProgress.noAnswerReason.isNotEmpty()) {
                val reasonMsg = when (delayProgress.noAnswerReason) {
                    "use_warp" -> stringResource(R.string.no_location_answered)
                    "warp_unavailable" -> stringResource(R.string.no_location_answered_warp)
                    "warp_later" -> stringResource(R.string.no_location_answered_warp_later)
                    else -> stringResource(R.string.no_location_answered_plain)
                }
                Surface(
                    color = StatusColors.Busy.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, StatusColors.Busy.copy(alpha = 0.3f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = reasonMsg,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (query.isBlank()) {
                    item {
                        Text(
                            text = stringResource(R.string.auto_section),
                            style = MaterialTheme.typography.labelLarge,
                            color = scheme.primary,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                    item {
                        ServerOptionCard(
                            flagCode = "REC",
                            title = stringResource(R.string.mode_recommended),
                            subtitle = stringResource(R.string.mode_recommended_hint),
                            selected = !warpOnly && (selectionLower.isEmpty() || selectionLower == "rec"),
                            latencyText = null,
                            latencyColor = null,
                            onClick = {
                                onSelectLocation("", "")
                                onBack()
                            },
                            modifier = Modifier.testTag("server_recommended_card"),
                        )
                    }
                    item {
                        ServerOptionCard(
                            flagCode = "REC",
                            title = stringResource(R.string.mode_fastest),
                            subtitle = stringResource(R.string.mode_fastest_hint),
                            selected = !warpOnly && selectionLower == "fastest",
                            latencyText = null,
                            latencyColor = null,
                            onClick = {
                                onSelectLocation("fastest", "")
                                onBack()
                            },
                            modifier = Modifier.testTag("server_fastest_card"),
                        )
                    }
                    item {
                        ServerOptionCard(
                            flagCode = "WARP",
                            title = stringResource(R.string.warp),
                            subtitle = stringResource(R.string.warp_mode_only_hint),
                            selected = warpOnly,
                            latencyText = null,
                            latencyColor = WarpOrange,
                            onClick = {
                                onEnableWarpOnly()
                                onBack()
                            },
                            modifier = Modifier.testTag("server_warp_card"),
                        )
                    }
                    item {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.locations_section),
                            style = MaterialTheme.typography.labelLarge,
                            color = scheme.primary,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                }

                items(filtered, key = { it.code }) { loc ->
                    val selected = !warpOnly && selectionLower == loc.code.lowercase()
                    val latencyText = when {
                        loc.latencyMs != null -> stringResource(R.string.milliseconds, loc.latencyMs)
                        !loc.reachable -> stringResource(R.string.no_answer)
                        else -> null
                    }
                    val latColor = when {
                        loc.latencyMs != null -> delayColor(loc.latencyMs, coreSettings.networkWarpEnabled)
                        !loc.reachable -> StatusColors.Bad
                        else -> null
                    }
                    ServerOptionCard(
                        flagCode = loc.code,
                        title = loc.name,
                        subtitle = loc.city.takeIf { it.isNotEmpty() },
                        selected = selected,
                        latencyText = latencyText,
                        latencyColor = latColor,
                        onClick = {
                            onSelectLocation(loc.code, loc.name)
                            onBack()
                        },
                        modifier = Modifier.testTag("server_row_${loc.code.lowercase()}"),
                    )
                }
            }
        }
    }
}

@Composable
private fun ServerOptionCard(
    flagCode: String,
    title: String,
    subtitle: String?,
    selected: Boolean,
    latencyText: String?,
    latencyColor: Color?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = if (selected) scheme.primaryContainer.copy(alpha = 0.48f) else scheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) scheme.primary else scheme.outlineVariant.copy(alpha = 0.45f),
        ),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            CountryFlag(code = flagCode, width = 36.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                if (!subtitle.isNullOrEmpty()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
            if (latencyText != null && latencyColor != null) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = latencyColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, latencyColor.copy(alpha = 0.3f)),
                ) {
                    Text(
                        text = latencyText,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = latencyColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = scheme.primary,
                )
            }
        }
    }
}
