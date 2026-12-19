package com.arman.firefoxvpn.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arman.firefoxvpn.R

val BrandIndigo = Color(0xFF6366F1)
val FoxEmber = Color(0xFFFF6B35)
val WarpOrange = Color(0xFFF38020)
val DownloadColor = Color(0xFF00C2B8)
val UploadColor = Color(0xFF84CC16)

object StatusColors {
    val Good = Color(0xFF10B981)
    val Busy = Color(0xFFF59E0B)
    val Bad = Color(0xFFEF4444)
    val Idle = Color(0xFF8B93A7)
}

object MidnightPalette {
    val Top = Color(0xFF0B1126)
    val Mid = Color(0xFF090E20)
    val Bottom = Color(0xFF050712)
    val Connected = Color(0xFF10E4A8)
    val Busy = Color(0xFFFFB547)
    val Error = Color(0xFFFF5C7A)
    val Idle = Color(0xFF7B83FF)
    val Muted = Color(0xFF94A3C8)
    val CardGlass = Color(0xFF131A35)
    val CardBorder = Color(0xFF232D52)
}

object DayHomePalette {
    val Top = Color(0xFFEEF2FF)
    val Mid = Color(0xFFF6F8FF)
    val Bottom = Color(0xFFFAFBFF)
    val Idle = Color(0xFF5B56F0)
    val Connected = Color(0xFF059669)
    val Busy = Color(0xFFD97706)
    val Error = Color(0xFFDC2626)
    val CardGlass = Color(0xFFFFFFFF)
    val CardBorder = Color(0xFFE0E5F5)
}

val DisplayFontFamily = FontFamily(
    Font(R.font.space_grotesk, FontWeight.Normal),
)

val BodyFontFamily = FontFamily(
    Font(R.font.plus_jakarta_sans, FontWeight.Normal),
)

val MonoFontFamily = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal),
)

val VazirmatnFontFamily = FontFamily(
    Font(R.font.vazirmatn, FontWeight.Normal),
)

private val LightColors = lightColorScheme(
    primary = BrandIndigo,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0E7FF),
    onPrimaryContainer = Color(0xFF1E1B4B),
    secondary = Color(0xFF4F46E5),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEEF2FF),
    onSecondaryContainer = Color(0xFF1E1B4B),
    tertiary = FoxEmber,
    onTertiary = Color.White,
    surface = Color(0xFFF8FAFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF475569),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF1F5FD),
    surfaceContainer = Color(0xFFEAEFF9),
    surfaceContainerHigh = Color(0xFFE2E8F4),
    surfaceContainerHighest = Color(0xFFD8E0F0),
    outline = Color(0xFF64748B),
    outlineVariant = Color(0xFFCBD5E1),
    error = StatusColors.Bad,
)

private val DarkColors = darkColorScheme(
    primary = MidnightPalette.Idle,
    onPrimary = Color(0xFF080D36),
    primaryContainer = Color(0xFF232B69),
    onPrimaryContainer = Color(0xFFE0E7FF),
    secondary = Color(0xFFA5B4FC),
    onSecondary = Color(0xFF1E224A),
    secondaryContainer = Color(0xFF1D2446),
    onSecondaryContainer = Color(0xFFE0E7FF),
    tertiary = FoxEmber,
    onTertiary = Color(0xFF2A0C00),
    surface = Color(0xFF090D1C),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF1E2642),
    onSurfaceVariant = Color(0xFF94A3C8),
    surfaceContainerLowest = Color(0xFF060914),
    surfaceContainerLow = Color(0xFF11172E),
    surfaceContainer = Color(0xFF161D38),
    surfaceContainerHigh = Color(0xFF1E2645),
    surfaceContainerHighest = Color(0xFF273156),
    outline = Color(0xFF64748B),
    outlineVariant = Color(0xFF283254),
    error = MidnightPalette.Error,
)

fun buildAppTypography(
    displayFamily: FontFamily,
    bodyFamily: FontFamily,
): Typography = Typography(
    displaySmall = TextStyle(
        fontFamily = displayFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineLarge = TextStyle(
        fontFamily = displayFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.4).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = displayFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.25).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = displayFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = displayFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = displayFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = bodyFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = bodyFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = bodyFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = bodyFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = bodyFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = bodyFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = bodyFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
    ),
)

val AppShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
)

@Composable
fun FxVpnTheme(
    darkTheme: Boolean,
    isRtlFont: Boolean = false,
    content: @Composable () -> Unit,
) {
    val display = if (isRtlFont) VazirmatnFontFamily else DisplayFontFamily
    val body = if (isRtlFont) VazirmatnFontFamily else BodyFontFamily
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = buildAppTypography(display, body),
        shapes = AppShapes,
        content = content,
    )
}
