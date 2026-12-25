package com.pocketvps.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val BgObsidian = Color(0xFF0B0F17)
val SurfaceCard = Color(0xFF121826)
val SurfaceElevated = Color(0xFF192235)
val BorderSlate = Color(0xFF25324A)
val TextPrimary = Color(0xFFE6EDF7)
val TextMuted = Color(0xFF8B9BB4)
val AccentCyan = Color(0xFF22D3EE)
val AccentEmerald = Color(0xFF10B981)
val AccentAmber = Color(0xFFF59E0B)
val AccentRose = Color(0xFFF43F5E)
val AccentBlue = Color(0xFF38BDF8)

private val PocketVpsColorScheme = darkColorScheme(
    primary = AccentCyan,
    onPrimary = Color(0xFF04222A),
    secondary = AccentEmerald,
    onSecondary = Color(0xFF04241A),
    tertiary = AccentBlue,
    background = BgObsidian,
    onBackground = TextPrimary,
    surface = SurfaceCard,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceElevated,
    onSurfaceVariant = TextMuted,
    outline = BorderSlate,
    error = AccentRose,
    onError = Color.White,
)

private val PocketVpsTypography = Typography(
    headlineSmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        color = TextPrimary,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        color = TextPrimary,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = TextPrimary,
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = TextMuted,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        color = TextPrimary,
    ),
)

@Composable
fun PocketVpsTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = PocketVpsColorScheme,
        typography = PocketVpsTypography,
        content = content,
    )
}
