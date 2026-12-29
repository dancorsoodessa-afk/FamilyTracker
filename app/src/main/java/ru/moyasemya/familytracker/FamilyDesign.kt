package ru.moyasemya.familytracker

import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Цветовые токены из дизайн-системы Google Stitch для приложения «Моя семья».
 * Значения централизованы, чтобы светлая и тёмная темы не расходились между экранами.
 */
internal object FamilyDesign {
    val Success = Color(0xFF1E7D4B)
    val OnSuccess = Color(0xFFFFFFFF)
    val Warning = Color(0xFFB86E00)
    val OnWarning = Color(0xFF161616)

    val LightPrimary = Color(0xFF005C55)
    val LightOnPrimary = Color(0xFFFFFFFF)
    val LightPrimaryContainer = Color(0xFF0F766E)
    val LightOnPrimaryContainer = Color(0xFFA3FAEF)
    val LightSecondary = Color(0xFF006B5F)
    val LightOnSecondary = Color(0xFFFFFFFF)
    val LightSecondaryContainer = Color(0xFF62FAE3)
    val LightOnSecondaryContainer = Color(0xFF004D44)
    val LightTertiary = Color(0xFF005683)
    val LightOnTertiary = Color(0xFFFFFFFF)
    val LightTertiaryContainer = Color(0xFF006FA8)
    val LightOnTertiaryContainer = Color(0xFFDBECFF)
    val LightError = Color(0xFFBA1A1A)
    val LightOnError = Color(0xFFFFFFFF)
    val LightErrorContainer = Color(0xFFFFDAD5)
    val LightOnErrorContainer = Color(0xFF930009)
    val LightBackground = Color(0xFFF3FAFD)
    val LightOnBackground = Color(0xFF161D1F)
    val LightSurface = Color(0xFFF3FAFD)
    val LightSurfaceVariant = Color(0xFFD9E5E2)
    val LightOnSurface = Color(0xFF161D1F)
    val LightOnSurfaceVariant = Color(0xFF3E4947)
    val LightOutline = Color(0xFF6E7977)
    val LightOutlineVariant = Color(0xFFBDC9C6)
    val LightSurfaceContainerLow = Color(0xFFEEF5F7)
    val LightSurfaceContainer = Color(0xFFE8EFF2)
    val LightSurfaceContainerHigh = Color(0xFFE2E9EC)
    val LightSurfaceContainerHighest = Color(0xFFDDE4E6)

    val DarkPrimary = Color(0xFF80D5CB)
    val DarkOnPrimary = Color(0xFF003733)
    val DarkPrimaryContainer = Color(0xFF0F766E)
    val DarkOnPrimaryContainer = Color(0xFFA3FAEF)
    val DarkSecondary = Color(0xFF44E2CD)
    val DarkOnSecondary = Color(0xFF003731)
    val DarkSecondaryContainer = Color(0xFF03C6B2)
    val DarkOnSecondaryContainer = Color(0xFF004D44)
    val DarkTertiary = Color(0xFF93CCFF)
    val DarkOnTertiary = Color(0xFF003351)
    val DarkTertiaryContainer = Color(0xFF006FA8)
    val DarkOnTertiaryContainer = Color(0xFFDBECFF)
    val DarkError = Color(0xFFFFB4AB)
    val DarkOnError = Color(0xFF690004)
    val DarkErrorContainer = Color(0xFF930009)
    val DarkOnErrorContainer = Color(0xFFFFDAD5)
    val DarkBackground = Color(0xFF0D1416)
    val DarkOnBackground = Color(0xFFDDE4E6)
    val DarkSurface = Color(0xFF0D1416)
    val DarkSurfaceVariant = Color(0xFF3E4947)
    val DarkOnSurface = Color(0xFFDDE4E6)
    val DarkOnSurfaceVariant = Color(0xFFBDC9C6)
    val DarkOutline = Color(0xFF889391)
    val DarkOutlineVariant = Color(0xFF3E4947)
    val DarkSurfaceContainerLow = Color(0xFF161D1F)
    val DarkSurfaceContainer = Color(0xFF1A2123)
    val DarkSurfaceContainerHigh = Color(0xFF242B2D)
    val DarkSurfaceContainerHighest = Color(0xFF2F3638)

    const val PageMarginDp = 16
    const val CardRadiusDp = 20
    const val ControlRadiusDp = 12
    const val SheetRadiusDp = 28
    const val SpacingSmallDp = 8
    const val SpacingMediumDp = 16
    const val SpacingSectionDp = 24

    /** Typography scale transcribed from stitch_ui/1.md. */
    val Typography = Typography(
        displayLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 36.sp, lineHeight = 44.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        displayMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.25).sp),
        headlineLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
        headlineMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
        titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
        bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 15.sp, lineHeight = 22.sp),
        bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.1.sp),
        labelLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp),
        labelMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp),
        labelSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp)
    )
    val TechnicalData = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)

    const val MinimumSafeZoneRadiusMeters = 25f
    const val DefaultSafeZoneRadiusMeters = 150f
}
