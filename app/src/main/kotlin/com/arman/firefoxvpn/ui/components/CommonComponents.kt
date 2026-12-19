package com.arman.firefoxvpn.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import com.arman.firefoxvpn.model.*
import com.arman.firefoxvpn.ui.theme.StatusColors
import com.arman.firefoxvpn.ui.theme.WarpOrange
import java.util.Locale

private val bundledFlags = setOf(
    "ar", "at", "au", "az", "bd", "be", "bg", "br", "ca", "cl", "cn", "co",
    "de", "dk", "es", "fi", "fr", "gb", "gh", "hu", "id", "ie", "ir", "it",
    "jp", "kr", "mx", "my", "nl", "no", "nz", "pe", "ph", "pt", "ru", "sa",
    "se", "sg", "th", "tr", "tw", "us", "vn", "za",
)

@Composable
fun CountryFlag(
    code: String,
    width: Dp = 28.dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val height = width * 0.75f
    val upper = code.uppercase(Locale.US)
    val lower = code.lowercase(Locale.US)
    val scheme = MaterialTheme.colorScheme

    val svgLoader = remember(context) {
        ImageLoader.Builder(context)
            .components { add(SvgDecoder.Factory()) }
            .build()
    }

    Box(
        modifier = modifier
            .width(width)
            .height(height)
            .clip(RoundedCornerShape(4.dp))
            .border(0.5.dp, scheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center,
    ) {
        when {
            upper == "WARP" -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(WarpOrange)
                        .padding(horizontal = width * 0.12f),
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data("file:///android_asset/brand/cloudflare.svg")
                            .build(),
                        imageLoader = svgLoader,
                        contentDescription = "Cloudflare WARP",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                }
            }
            upper == "REC" -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(scheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = scheme.onPrimaryContainer,
                        modifier = Modifier.size(height * 0.7f),
                    )
                }
            }
            lower in bundledFlags -> {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data("file:///android_asset/flags/$lower.svg")
                        .build(),
                    imageLoader = svgLoader,
                    contentDescription = "$upper flag",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(scheme.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = upper.take(3),
                        color = scheme.onSecondaryContainer,
                        fontWeight = FontWeight.Bold,
                        fontSize = (height.value * 0.42f).sp,
                    )
                }
            }
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = color.copy(alpha = 0.12f),
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, color.copy(alpha = 0.25f)),
    ) {
        Text(
            text = text,
            color = color,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

fun delayColor(ms: Int, throughWarp: Boolean = false): Color = when {
    ms < 300 -> StatusColors.Good
    ms < (if (throughWarp) 2000 else 1000) -> StatusColors.Busy
    else -> StatusColors.Bad
}

fun countryDisplayName(code: String, fallback: String = ""): String {
    val upper = code.uppercase(Locale.US)
    if (upper == "REC") return "Recommended location"
    if (upper == "FASTEST") return "Fastest"
    if (upper == "WARP") return "WARP"
    if (fallback.isNotBlank() && !fallback.equals(upper, ignoreCase = true)) return fallback
    return runCatching { Locale("", upper).displayCountry }.getOrNull()?.takeIf { it.isNotBlank() } ?: upper
}

fun regionLabel(region: String): String = when (region) {
    "ir" -> "Iran"
    "cn" -> "China"
    "ru" -> "Russia"
    "af" -> "Afghanistan"
    "tr" -> "Turkey"
    "id" -> "Indonesia"
    "br" -> "Brazil"
    else -> "None"
}

fun failureMessageForCode(code: String): String = when (code) {
    FailureCode.NO_NETWORK -> "No internet. Check Wi-Fi or mobile data."
    FailureCode.UNREACHABLE -> "Couldn't reach Mozilla's servers. Try another internet connection."
    FailureCode.UPSTREAM_PROXY -> "Couldn't reach Mozilla through your upstream proxy. Check that it's running."
    FailureCode.WARP -> "WARP is finding a way through. Please wait."
    FailureCode.INSIDE_VPN -> "This internet already goes through a VPN. Turn it off."
    FailureCode.REFUSED -> "Mozilla's server refused the connection. Try again in a few minutes."
    FailureCode.LOCATION_REFUSED -> "This country isn't open to your account. Choose another country."
    FailureCode.SIGN_IN -> "This account's sign-in has expired. Sign in again on the Accounts page."
    FailureCode.QUOTA -> "This month's data is used up. Add another account."
    FailureCode.NOT_ENTITLED -> "Mozilla doesn't let this account use the VPN. Add another account."
    FailureCode.REGION -> "Mozilla doesn't offer its service in your country."
    FailureCode.SERVER -> "Mozilla's service has a temporary problem. The app tries again by itself."
    FailureCode.NO_ACCOUNT -> "No account is ready. Open the Accounts page."
    FailureCode.TEST_SITE -> "Connected to the server, but sites don't open. Try another country."
    FailureCode.OTHER -> "Couldn't connect. Try again."
    else -> "Couldn't connect. Check your internet."
}
