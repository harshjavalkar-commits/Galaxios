package com.watchbridge.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Typography
import com.watchbridge.R

/** The dark-mode system colors of iOS and watchOS, shared in spirit with the iPhone app. */
object SystemColors {
    val Blue = Color(0xFF0A84FF)
    val Green = Color(0xFF30D158)
    val Red = Color(0xFFFF453A)
    val Orange = Color(0xFFFF9F0A)
    val Yellow = Color(0xFFFFD60A)
    val Pink = Color(0xFFFF375F)
    val Indigo = Color(0xFF5E5CE6)
    val Teal = Color(0xFF40C8E0)
    /** The rings of Activity; the third one, Move, is pink. */
    val Exercise = Color(0xFFA6F51A)
    val Stand = Color(0xFF1AE6ED)
    val Gray = Color(0xFF8E8E93)
    /** A list row or card: lighter than what is behind it, whatever its color. */
    val Platter = Color(0x26FFFFFF)
    /** The off state of switches and progress. */
    val Track = Color(0xFF39393D)
    val SecondaryLabel = Color(0x99EBEBF5)
}

/** Inter: the open typeface closest to Apple's San Francisco. */
val AppFont = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_semibold, FontWeight.SemiBold)
)

private val WatchBridgeColors = Colors(
    primary = SystemColors.Blue,
    primaryVariant = SystemColors.Blue,
    secondary = SystemColors.Green,
    secondaryVariant = SystemColors.Green,
    error = SystemColors.Red,
    onPrimary = Color.White,
    onSecondary = Color.White,
    onError = Color.White,
    surface = SystemColors.Platter,
    onSurface = Color.White,
    onSurfaceVariant = SystemColors.SecondaryLabel,
    background = Color.Black,
    onBackground = Color.White
)

private fun style(size: TextUnit, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = AppFont, fontWeight = weight, fontSize = size, letterSpacing = (-0.015).em)

/** The text sizes of watchOS: large title, title, headline, body, footnote. */
private val WatchBridgeTypography = Typography(
    defaultFontFamily = AppFont,
    display1 = style(40.sp, FontWeight.SemiBold),
    display2 = style(34.sp, FontWeight.SemiBold),
    display3 = style(30.sp, FontWeight.SemiBold),
    title1 = style(26.sp, FontWeight.SemiBold),
    title2 = style(20.sp, FontWeight.SemiBold),
    title3 = style(16.sp, FontWeight.SemiBold),
    body1 = style(16.sp),
    body2 = style(15.sp),
    button = style(16.sp, FontWeight.SemiBold),
    caption1 = style(13.sp),
    caption2 = style(13.sp),
    caption3 = style(12.sp)
)

/** Digits of equal width, so running numbers don't jump. */
val NumberStyle = TextStyle(
    fontFamily = AppFont, fontWeight = FontWeight.SemiBold, fontSize = 27.sp,
    fontFeatureSettings = "tnum", letterSpacing = (-0.03).em, lineHeight = 1.12.em,
    platformStyle = PlatformTextStyle(includeFontPadding = false)
)

/** The 40 mm watches have less room. */
val isSmallWatch: Boolean @Composable get() = LocalConfiguration.current.screenWidthDp < 215

@Composable
fun WatchBridgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(colors = WatchBridgeColors, typography = WatchBridgeTypography, content = content)
}
