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

    val LightPrimary = Color(0xFF0F5238)
    val LightOnPrimary = Color(0xFFFFFFFF)
    val LightPrimaryContainer = Color(0xFF2D6A4F)
    val LightOnPrimaryContainer = Color(0xFFA8E7C5)
    val LightSecondary = Color(0xFF3F665C)
    val LightOnSecondary = Color(0xFFFFFFFF)
    val LightSecondaryContainer = Color(0xFFBEE8DC)
    val LightOnSecondaryContainer = Color(0xFF436A60)
    val LightTertiary = Color(0xFF7C2E19)
    val LightOnTertiary = Color(0xFFFFFFFF)
    val LightTertiaryContainer = Color(0xFF9B452E)
    val LightOnTertiaryContainer = Color(0xFFFFCFC3)
    val LightError = Color(0xFFBA1A1A)
    val LightOnError = Color(0xFFFFFFFF)
    val LightErrorContainer = Color(0xFFFFDAD6)
    val LightOnErrorContainer = Color(0xFF93000A)
    val LightBackground = Color(0xFFF5FBF4)
    val LightOnBackground = Color(0xFF171D19)
    val LightSurface = Color(0xFFF5FBF4)
    val LightSurfaceVariant = Color(0xFFDBE5DD)
    val LightOnSurface = Color(0xFF171D19)
    val LightOnSurfaceVariant = Color(0xFF404943)
    val LightOutline = Color(0xFF707973)
    val LightOutlineVariant = Color(0xFFBFC9C1)
    val LightSurfaceContainerLow = Color(0xFFF0F5EF)
    val LightSurfaceContainer = Color(0xFFEAEFE9)
    val LightSurfaceContainerHigh = Color(0xFFE4EAE3)
    val LightSurfaceContainerHighest = Color(0xFFDEE4DE)

    val DarkPrimary = Color(0xFF95D4B3)
    val DarkOnPrimary = Color(0xFF003824)
    val DarkPrimaryContainer = Color(0xFF2D6A4F)
    val DarkOnPrimaryContainer = Color(0xFFA8E7C5)
    val DarkSecondary = Color(0xFFA6CFC3)
    val DarkOnSecondary = Color(0xFF0D372F)
    val DarkSecondaryContainer = Color(0xFF274E45)
    val DarkOnSecondaryContainer = Color(0xFF95BDB2)
    val DarkTertiary = Color(0xFFFFB4A1)
    val DarkOnTertiary = Color(0xFF5D1805)
    val DarkTertiaryContainer = Color(0xFF9B452E)
    val DarkOnTertiaryContainer = Color(0xFFFFCFC3)
    val DarkError = Color(0xFFFFB4AB)
    val DarkOnError = Color(0xFF690005)
    val DarkErrorContainer = Color(0xFF93000A)
    val DarkOnErrorContainer = Color(0xFFFFDAD6)
    val DarkBackground = Color(0xFF0F1511)
    val DarkOnBackground = Color(0xFFDEE4DE)
    val DarkSurface = Color(0xFF0F1511)
    val DarkSurfaceVariant = Color(0xFF404943)
    val DarkOnSurface = Color(0xFFDEE4DE)
    val DarkOnSurfaceVariant = Color(0xFFBFC9C1)
    val DarkOutline = Color(0xFF8A938C)
    val DarkOutlineVariant = Color(0xFF404943)
    val DarkSurfaceContainerLow = Color(0xFF171D19)
    val DarkSurfaceContainer = Color(0xFF1B211D)
    val DarkSurfaceContainerHigh = Color(0xFF262B27)
    val DarkSurfaceContainerHighest = Color(0xFF303632)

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
