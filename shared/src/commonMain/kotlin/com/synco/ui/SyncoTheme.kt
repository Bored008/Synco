package com.synco.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object SyncoPalette {
    val Canvas = Color(0xFFF6F3EA)
    val Surface = Color(0xFFFCFBF7)
    val PureWhite = Color(0xFFFFFFFF)
    val SurfaceSubtle = Color(0xFFEFECE2)
    val Ink = Color(0xFF1B1F27)
    val MutedInk = Color(0xFF5C616B)
    val Border = Ink
    val Hairline = Color(0xFFD7D3C7)

    val HostCoral = Color(0xFFFF715B)
    val HostCoralSoft = Color(0xFFFFE0DA)
    val HostCobalt = Color(0xFF2D55D6)
    val HostCobaltSoft = Color(0xFFDCE4FB)

    val JoinMint = Color(0xFFA6EAD9)
    val JoinLavender = Color(0xFFBDB4F8)

    val StickerYellow = Color(0xFFFAF03E)
    val StickerPink = Color(0xFFFF6B9E)
    val DangerRed = Color(0xFFE5484D)

    val BorderWidth = 1.5.dp
    val DividerWidth = 1.25.dp
    val InkBorder = BorderStroke(BorderWidth, Border)
    val InkDividerBorder = BorderStroke(DividerWidth, Border)
}

object SyncoShapes {
    val Card = RoundedCornerShape(20.dp)
    val InnerTile = RoundedCornerShape(14.dp)
    val Sticker = RoundedCornerShape(8.dp)
    val Pill = RoundedCornerShape(percent = 50)
}

private val SyncoLightColors = lightColorScheme(
    primary = SyncoPalette.HostCobalt,
    onPrimary = SyncoPalette.PureWhite,
    primaryContainer = SyncoPalette.HostCobaltSoft,
    onPrimaryContainer = SyncoPalette.Ink,
    secondary = SyncoPalette.HostCoral,
    onSecondary = SyncoPalette.Ink,
    secondaryContainer = SyncoPalette.HostCoralSoft,
    onSecondaryContainer = SyncoPalette.Ink,
    tertiary = SyncoPalette.JoinMint,
    onTertiary = SyncoPalette.Ink,
    tertiaryContainer = SyncoPalette.JoinLavender,
    onTertiaryContainer = SyncoPalette.Ink,
    background = SyncoPalette.Canvas,
    onBackground = SyncoPalette.Ink,
    surface = SyncoPalette.Surface,
    onSurface = SyncoPalette.Ink,
    surfaceVariant = SyncoPalette.SurfaceSubtle,
    onSurfaceVariant = SyncoPalette.MutedInk,
    outline = SyncoPalette.Border,
    outlineVariant = SyncoPalette.Hairline,
    error = SyncoPalette.DangerRed,
    onError = SyncoPalette.PureWhite,
)

val SyncoMonoStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.SemiBold,
    fontSize = 13.sp,
    lineHeight = 16.sp,
    color = SyncoPalette.Ink,
)

private val SyncoTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 17.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.1.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 13.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 11.sp,
        lineHeight = 12.sp,
        letterSpacing = 0.7.sp,
    ),
)

private val SyncoMaterialShapes = Shapes(
    small = SyncoShapes.Sticker,
    medium = SyncoShapes.InnerTile,
    large = SyncoShapes.Card,
)

@Composable
fun SyncoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SyncoLightColors,
        typography = SyncoTypography,
        shapes = SyncoMaterialShapes,
        content = content,
    )
}
