package ru.moyasemya.familytracker

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp

/**
 * Semantic colors used by the Stitch design. Message status must be driven by
 * confirmed server state; these tokens define presentation only.
 */
object FamilyTrackerTokens {
    val DoveSending = Color(0xFFFFFFFF)
    val DoveDelivered = Color(0xFF2563EB)
    val DoveRead = Color(0xFF16A34A)
    val DoveBranch = Color(0xFF16A34A)
    val SafeZone = Color(0xFF16A34A)
    val SosAlert = Color(0xFFDC2626)
}

/**
 * Visual foundation ported from the Google Stitch FamilyTracker design system.
 * Keep this file presentation-only: backend, location, chat and SOS behavior
 * remain in their existing feature code.
 */
private val FamilyLightColors = lightColorScheme(
    primary = Color(0xFF005C55),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF0F766E),
    onPrimaryContainer = Color(0xFFA3FAEF),
    secondary = Color(0xFF006B5F),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFF62FAE3),
    onSecondaryContainer = Color(0xFF004D44),
    tertiary = Color(0xFF005683),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFF006FA8),
    onTertiaryContainer = Color(0xFFDBECFF),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD5),
    onErrorContainer = Color(0xFF930009),
    background = Color(0xFFF3FAFD),
    onBackground = Color(0xFF161D1F),
    surface = Color(0xFFF3FAFD),
    surfaceDim = Color(0xFFD4DBDE),
    surfaceBright = Color(0xFFF3FAFD),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEEF5F7),
    surfaceContainer = Color(0xFFE8EFF2),
    surfaceContainerHigh = Color(0xFFE2E9EC),
    surfaceContainerHighest = Color(0xFFDDE4E6),
    onSurface = Color(0xFF161D1F),
    surfaceVariant = Color(0xFFD9E5E2),
    onSurfaceVariant = Color(0xFF3E4947),
    outline = Color(0xFF6E7977),
    outlineVariant = Color(0xFFBDC9C6),
    inverseSurface = Color(0xFF2A3234),
    inverseOnSurface = Color(0xFFEBF2F4),
    inversePrimary = Color(0xFF80D5CB)
)

private val FamilyTypography = Typography(
    displayLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.ExtraBold, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.25).sp),
    displayMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, lineHeight = 32.sp),
    headlineLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 30.sp, letterSpacing = (-0.2).sp),
    headlineMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp),
    headlineSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 24.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.1.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    labelMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.2.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 14.sp, letterSpacing = 0.3.sp)
)

private val FamilyDarkColors = darkColorScheme(
    primary = Color(0xFF80D5CB),
    onPrimary = Color(0xFF003733),
    primaryContainer = Color(0xFF0F766E),
    onPrimaryContainer = Color(0xFFA3FAEF),
    secondary = Color(0xFF44E2CD),
    onSecondary = Color(0xFF003731),
    secondaryContainer = Color(0xFF03C6B2),
    onSecondaryContainer = Color(0xFF004D44),
    tertiary = Color(0xFF93CCFF),
    onTertiary = Color(0xFF003351),
    tertiaryContainer = Color(0xFF006FA8),
    onTertiaryContainer = Color(0xFFDBECFF),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690004),
    errorContainer = Color(0xFF930009),
    onErrorContainer = Color(0xFFFFDAD5),
    background = Color(0xFF0D1416),
    onBackground = Color(0xFFDDE4E6),
    surface = Color(0xFF0D1416),
    surfaceDim = Color(0xFF0D1416),
    surfaceBright = Color(0xFF333A3D),
    surfaceContainerLowest = Color(0xFF080F11),
    surfaceContainerLow = Color(0xFF161D1F),
    surfaceContainer = Color(0xFF1A2123),
    surfaceContainerHigh = Color(0xFF242B2D),
    surfaceContainerHighest = Color(0xFF2F3638),
    onSurface = Color(0xFFDDE4E6),
    surfaceVariant = Color(0xFF3E4947),
    onSurfaceVariant = Color(0xFFBDC9C6),
    outline = Color(0xFF889391),
    outlineVariant = Color(0xFF3E4947),
    inverseSurface = Color(0xFFDDE4E6),
    inverseOnSurface = Color(0xFF2A3234),
    inversePrimary = Color(0xFF006A63)
)

@Composable
fun FamilyTrackerTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) FamilyDarkColors else FamilyLightColors,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(6.dp),
            small = RoundedCornerShape(10.dp),
            medium = RoundedCornerShape(18.dp),
            large = RoundedCornerShape(20.dp),
            extraLarge = RoundedCornerShape(24.dp)
        ),
        typography = FamilyTypography,
        content = content
    )
}
