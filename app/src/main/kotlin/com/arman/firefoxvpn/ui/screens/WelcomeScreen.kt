package com.arman.firefoxvpn.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.arman.firefoxvpn.R
import com.arman.firefoxvpn.ui.components.regionLabel
import com.arman.firefoxvpn.ui.theme.BrandIndigo
import com.arman.firefoxvpn.ui.theme.DayHomePalette
import com.arman.firefoxvpn.ui.theme.FoxEmber
import com.arman.firefoxvpn.ui.theme.MidnightPalette

private val supportedLanguageOptions = listOf(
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

private val regionOptions = listOf("ir", "cn", "ru", "af", "tr", "id", "br", "")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WelcomeScreen(
    initialLanguage: String,
    suggestedRegion: String,
    darkTheme: Boolean = true,
    onStart: (language: String, region: String) -> Unit,
) {
    var language by remember { mutableStateOf(initialLanguage) }
    var region by remember(suggestedRegion) { mutableStateOf(suggestedRegion) }
    var langMenuExpanded by remember { mutableStateOf(false) }
    var regionMenuExpanded by remember { mutableStateOf(false) }

    val bgGradient = if (darkTheme) {
        Brush.verticalGradient(listOf(MidnightPalette.Top, MidnightPalette.Mid, MidnightPalette.Bottom))
    } else {
        Brush.verticalGradient(listOf(DayHomePalette.Top, DayHomePalette.Mid, DayHomePalette.Bottom))
    }
    val cardBg = if (darkTheme) MidnightPalette.CardGlass.copy(alpha = 0.9f) else DayHomePalette.CardGlass
    val cardBorder = if (darkTheme) MidnightPalette.CardBorder else DayHomePalette.CardBorder

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(bgGradient)
                .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val c1 = Offset(size.width * 0.25f, size.height * 0.2f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(BrandIndigo.copy(alpha = 0.22f), Color.Transparent),
                        center = c1,
                        radius = size.minDimension * 0.65f,
                    ),
                    center = c1,
                    radius = size.minDimension * 0.65f,
                )
                val c2 = Offset(size.width * 0.85f, size.height * 0.8f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(FoxEmber.copy(alpha = 0.14f), Color.Transparent),
                        center = c2,
                        radius = size.minDimension * 0.55f,
                    ),
                    center = c2,
                    radius = size.minDimension * 0.55f,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = BrandIndigo.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, BrandIndigo.copy(alpha = 0.35f)),
                    modifier = Modifier.size(72.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Image(
                            painter = painterResource(R.drawable.brand_logo),
                            contentDescription = stringResource(R.string.app_name),
                            modifier = Modifier.size(44.dp),
                        )
                    }
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = stringResource(R.string.ui_welcome_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = cardBg,
                    border = BorderStroke(1.dp, cardBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(22.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.welcome_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.welcome_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        // Quick Persian / English chips for fast ergonomic choice
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            listOf("fa" to "فارسی", "en" to "English").forEach { (code, label) ->
                                val selected = language == code
                                FilterChip(
                                    selected = selected,
                                    onClick = { language = code },
                                    label = { Text(label, fontWeight = FontWeight.SemiBold) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp),
                                )
                            }
                        }

                        ExposedDropdownMenuBox(
                            expanded = langMenuExpanded,
                            onExpandedChange = { langMenuExpanded = !langMenuExpanded },
                        ) {
                            OutlinedTextField(
                                value = supportedLanguageOptions.firstOrNull { it.first == language }?.second ?: "English",
                                onValueChange = {},
                                readOnly = true,
                                label = { Text(stringResource(R.string.language)) },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = langMenuExpanded) },
                                modifier = Modifier
                                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                    .fillMaxWidth()
                                    .testTag("welcome_language_dropdown"),
                            )
                            ExposedDropdownMenu(
                                expanded = langMenuExpanded,
                                onDismissRequest = { langMenuExpanded = false },
                            ) {
                                for ((code, label) in supportedLanguageOptions) {
                                    DropdownMenuItem(
                                        text = { Text(label) },
                                        onClick = {
                                            language = code
                                            langMenuExpanded = false
                                        },
                                    )
                                }
                            }
                        }

                        ExposedDropdownMenuBox(
                            expanded = regionMenuExpanded,
                            onExpandedChange = { regionMenuExpanded = !regionMenuExpanded },
                        ) {
                            OutlinedTextField(
                                value = regionLabel(region),
                                onValueChange = {},
                                readOnly = true,
                                label = { Text(stringResource(R.string.region)) },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = regionMenuExpanded) },
                                modifier = Modifier
                                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                    .fillMaxWidth()
                                    .testTag("welcome_region_dropdown"),
                            )
                            ExposedDropdownMenu(
                                expanded = regionMenuExpanded,
                                onDismissRequest = { regionMenuExpanded = false },
                            ) {
                                for (code in regionOptions) {
                                    DropdownMenuItem(
                                        text = { Text(regionLabel(code)) },
                                        onClick = {
                                            region = code
                                            regionMenuExpanded = false
                                        },
                                    )
                                }
                            }
                        }

                        Button(
                            onClick = { onStart(language, region) },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .testTag("welcome_start_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.start),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}
