package ru.moyasemya.familytracker

import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Canonical tokens transcribed from the supplied Google Stitch
 * stitch_familytracker_ui_design_system/familytracker.md.
 *
 * Keep screen styling on these semantic tokens instead of the older forest-green
 * Material palette. The dark theme is the Stitch default.
 */
internal object FamilyDesign {
    // Bundled Google Fonts used by the Stitch design system; supports offline Cyrillic UI.
    // SIL Open Font License notices are stored under app/src/main/assets/font_licenses/.
    private val Nunito = FontFamily(
        Font(R.font.nunito_variable, FontWeight.Bold),
        Font(R.font.nunito_variable, FontWeight.ExtraBold)
    )
    private val Inter = FontFamily(
        Font(R.font.inter_variable, FontWeight.Normal),
        Font(R.font.inter_variable, FontWeight.Medium),
        Font(R.font.inter_variable, FontWeight.SemiBold),
        Font(R.font.inter_variable, FontWeight.Bold),
        Font(R.font.inter_variable, FontWeight.ExtraBold)
    )
    private val JetBrainsMono = FontFamily(
        Font(R.font.jetbrains_mono_variable, FontWeight.Medium)
    )
    // Semantic state colors used by the dove message indicator and safety surfaces.
    val DoveDelivered = Color(0xFF2563EB)
    val DoveRead = Color(0xFF16A34A)
    val DoveSendingBranch = Color(0xFF16A34A)
    val SafeZone = Color(0xFF16A34A)
    val SosAlert = Color(0xFFDC2626)

    val Success = DoveRead
    val OnSuccess = Color(0xFFFFFFFF)
    val Warning = Color(0xFFB86E00)
    val OnWarning = Color(0xFF161D1F)

    // Light palette — Rich Black Teal.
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
    val LightSurfaceDim = Color(0xFFD4DBDE)
    val LightSurfaceBright = Color(0xFFF3FAFD)
    val LightSurfaceContainerLowest = Color(0xFFFFFFFF)
    val LightSurfaceContainerLow = Color(0xFFEEF5F7)
    val LightSurfaceContainer = Color(0xFFE8EFF2)
    val LightSurfaceContainerHigh = Color(0xFFE2E9EC)
    val LightSurfaceContainerHighest = Color(0xFFDDE4E6)
    val LightSurfaceVariant = Color(0xFFD9E5E2)
    val LightOnSurface = Color(0xFF161D1F)
    val LightOnSurfaceVariant = Color(0xFF3E4947)
    val LightOutline = Color(0xFF6E7977)
    val LightOutlineVariant = Color(0xFFBDC9C6)
    val LightInverseSurface = Color(0xFF2A3234)
    val LightInverseOnSurface = Color(0xFFEBF2F4)
    val LightInversePrimary = Color(0xFF80D5CB)

    // Dark palette — default Stitch theme.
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
    val DarkSurfaceDim = Color(0xFF0D1416)
    val DarkSurfaceBright = Color(0xFF333A3D)
    val DarkSurfaceContainerLowest = Color(0xFF080F11)
    val DarkSurfaceContainerLow = Color(0xFF161D1F)
    val DarkSurfaceContainer = Color(0xFF1A2123)
    val DarkSurfaceContainerHigh = Color(0xFF242B2D)
    val DarkSurfaceContainerHighest = Color(0xFF2F3638)
    val DarkSurfaceVariant = Color(0xFF3E4947)
    val DarkOnSurface = Color(0xFFDDE4E6)
    val DarkOnSurfaceVariant = Color(0xFFBDC9C6)
    val DarkOutline = Color(0xFF889391)
    val DarkOutlineVariant = Color(0xFF3E4947)
    val DarkInverseSurface = Color(0xFFDDE4E6)
    val DarkInverseOnSurface = Color(0xFF2A3234)
    val DarkInversePrimary = Color(0xFF006A63)

    const val PageMarginDp = 16
    const val CardRadiusDp = 20
    const val ControlRadiusDp = 16
    const val MessageRadiusDp = 18
    const val SheetRadiusDp = 24
    const val SpacingExtraSmallDp = 4
    const val SpacingSmallDp = 8
    const val SpacingMediumDp = 16
    const val SpacingLargeDp = 24
    const val SpacingSectionDp = 32

    /** Stitch typography scale with bundled Nunito, Inter and JetBrains Mono fonts. */
    val Typography = Typography(
        displayLarge = TextStyle(fontFamily = Nunito, fontSize = 40.sp, lineHeight = 48.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp),
        displayMedium = TextStyle(fontFamily = Nunito, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.25).sp),
        headlineLarge = TextStyle(fontFamily = Nunito, fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.25).sp),
        headlineMedium = TextStyle(fontFamily = Nunito, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.1).sp),
        titleLarge = TextStyle(fontFamily = Inter, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold),
        titleMedium = TextStyle(fontFamily = Inter, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold),
        bodyLarge = TextStyle(fontFamily = Inter, fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold),
        bodyMedium = TextStyle(fontFamily = Inter, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
        bodySmall = TextStyle(fontFamily = Inter, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
        labelLarge = TextStyle(fontFamily = Inter, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.1.sp),
        labelMedium = TextStyle(fontFamily = Inter, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp),
        labelSmall = TextStyle(fontFamily = Inter, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp)
    )
    val TechnicalData = TextStyle(fontFamily = JetBrainsMono, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp)

    const val MinimumSafeZoneRadiusMeters = 25f
    const val DefaultSafeZoneRadiusMeters = 150f
}
