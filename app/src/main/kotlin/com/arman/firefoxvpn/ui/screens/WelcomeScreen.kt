package com.arman.firefoxvpn.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.arman.firefoxvpn.R
import com.arman.firefoxvpn.ui.components.regionLabel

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
    onStart: (language: String, region: String) -> Unit,
) {
    var language by remember { mutableStateOf(initialLanguage) }
    var region by remember(suggestedRegion) { mutableStateOf(suggestedRegion) }
    var langMenuExpanded by remember { mutableStateOf(false) }
    var regionMenuExpanded by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            ElevatedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                shape = MaterialTheme.shapes.large,
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Image(
                            painter = painterResource(R.drawable.brand_logo),
                            contentDescription = stringResource(R.string.app_name),
                            modifier = Modifier.size(36.dp),
                        )
                        Text(
                            text = stringResource(R.string.welcome_title),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    Text(
                        text = stringResource(R.string.welcome_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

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
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("welcome_start_button"),
                    ) {
                        Text(stringResource(R.string.start))
                    }
                }
            }
        }
    }
}
