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

val BrandIndigo = Color(0xFF5B5BD6)
val WarpOrange = Color(0xFFF38020)
val DownloadColor = Color(0xFF00A3A8)
val UploadColor = Color(0xFF9CAF00)

object StatusColors {
    val Good = Color(0xFF22A06B)
    val Busy = Color(0xFFE2A400)
    val Bad = Color(0xFFE5484D)
    val Idle = Color(0xFF8B8D98)
}

object MidnightPalette {
    val Top = Color(0xFF141B3D)
    val Bottom = Color(0xFF070A18)
    val Connected = Color(0xFF10D9A0)
    val Busy = Color(0xFFFFB547)
    val Error = Color(0xFFFF5C7A)
    val Idle = Color(0xFF7C83FF)
    val Muted = Color(0xFF9AA3C7)
}

object DayHomePalette {
    val Top = Color(0xFFE9EEFF)
    val Bottom = Color(0xFFF9FAFF)
    val Idle = Color(0xFF6A5CF0)
    val Connected = Color(0xFF0DB37C)
    val Busy = Color(0xFFF08C00)
    val Error = Color(0xFFE5484D)
}

val InterFontFamily = FontFamily(
    Font(R.font.inter, FontWeight.Normal),
)

val VazirmatnFontFamily = FontFamily(
    Font(R.font.vazirmatn, FontWeight.Normal),
)

private val LightColors = lightColorScheme(
    primary = BrandIndigo,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE4E4FF),
    onPrimaryContainer = Color(0xFF16165C),
    secondary = Color(0xFF5B5D72),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0E0F9),
    onSecondaryContainer = Color(0xFF181A2C),
    surface = Color(0xFFFCF8FF),
    onSurface = Color(0xFF1B1B23),
    surfaceVariant = Color(0xFFE4E1EC),
    onSurfaceVariant = Color(0xFF474651),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF6F2FA),
    surfaceContainer = Color(0xFFF0ECF4),
    surfaceContainerHigh = Color(0xFFEAE7EF),
    surfaceContainerHighest = Color(0xFFE4E1E9),
    outline = Color(0xFF777682),
    outlineVariant = Color(0xFFC8C5D0),
    error = StatusColors.Bad,
)

private val DarkColors = darkColorScheme(
    primary = MidnightPalette.Idle,
    onPrimary = Color(0xFF0E1348),
    primaryContainer = Color(0xFF282E7A),
    onPrimaryContainer = Color(0xFFE4E4FF),
    secondary = Color(0xFFC3C4DD),
    onSecondary = Color(0xFF2C2F42),
    secondaryContainer = Color(0xFF434559),
    onSecondaryContainer = Color(0xFFE0E0F9),
    surface = Color(0xFF11131C),
    onSurface = Color(0xFFE6E6EF),
    surfaceVariant = Color(0xFF454652),
    onSurfaceVariant = Color(0xFFC7C5D3),
    surfaceContainerLowest = Color(0xFF0B0D14),
    surfaceContainerLow = Color(0xFF191B25),
    surfaceContainer = Color(0xFF1D1F2A),
    surfaceContainerHigh = Color(0xFF272A35),
    surfaceContainerHighest = Color(0xFF323541),
    outline = Color(0xFF90909C),
    outlineVariant = Color(0xFF454652),
    error = MidnightPalette.Error,
)

fun buildAppTypography(fontFamily: FontFamily): Typography = Typography(
    headlineLarge = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 36.sp),
    headlineMedium = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 30.sp),
    headlineSmall = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleLarge = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp),
    titleMedium = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp),
)

val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
)

@Composable
fun ArmanVpnTheme(
    darkTheme: Boolean,
    isRtlFont: Boolean = false,
    content: @Composable () -> Unit,
) {
    val fontFamily = if (isRtlFont) VazirmatnFontFamily else InterFontFamily
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = buildAppTypography(fontFamily),
        shapes = AppShapes,
        content = content,
    )
}
