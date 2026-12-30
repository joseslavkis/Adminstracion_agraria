@file:Suppress("MagicNumber", "ktlint:standard:function-naming") // Tinta token literals; Composables are PascalCase.

package com.joseslavkis.agro.mobile.core.designsystem

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Ink = Color(0xFF1E2521)
private val Paper = Color(0xFFF4F1E8)
private val OnInk = Color(0xFFFBF8F1)
private val InkDim = Color(0xFF111613)
private val InkContainer = Color(0xFFE4E1D5)
private val OnInkContainer = Color(0xFF1A211D)
private val SecondaryGreen = Color(0xFF47524B)
private val SecondaryContainerGreen = Color(0xFFEAE6DA)
private val OnBackgroundPaper = Color(0xFF1A1F1C)
private val SurfacePaper = Color(0xFFFBF9F3)
private val SurfaceVariantPaper = Color(0xFFE9E5D9)
private val OnSurfaceVariantGreen = Color(0xFF404841)
private val OutlineGreen = Color(0xFF72786F)
private val OutlineVariantGreen = Color(0xFFA8A496)
private val PlaceholderGreen = Color(0xFF5F665F)
private val SurfaceLowest = Color(0xFFFFFEFB)
private val SurfaceLow = Color(0xFFF8F5EE)
private val SurfaceContainer = Color(0xFFF0EDE4)
private val SurfaceContainerHigh = Color(0xFFE9E6DC)
private val SurfaceContainerHighest = Color(0xFFE2DFD5)
private val SurfaceDim = Color(0xFFDDD9CD)
private val SurfaceBright = Color(0xFFFDFBF6)
private val InversePrimaryGreen = Color(0xFFB9C4BC)
private val ErrorRed = Color(0xFF952A1E)
private val OnError = Color(0xFFFFF9F6)
private val ErrorContainer = Color(0xFFF7DFD9)
private val OnErrorContainer = Color(0xFF5A170F)
private val SuccessGreen = Color(0xFF1D5A3B)
private val OnSuccess = Color(0xFFF8FCF9)
private val SuccessContainer = Color(0xFFDDEEDF)
private val OnSuccessContainer = Color(0xFF103622)
private val WarningOchre = Color(0xFF6B4800)
private val OnWarning = Color(0xFFFFF9EE)
private val WarningContainer = Color(0xFFF6E6BF)
private val OnWarningContainer = Color(0xFF3B2800)
private val DisabledContainer = Color(0xFFE6E3D8)
private val OnDisabled = Color(0xFF586059)
private val DisabledOutline = Color(0xFFBDB9AC)

@Immutable
data class AgroColors(
    val primaryDim: Color,
    val placeholder: Color,
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val focus: Color,
    val disabledContainer: Color,
    val onDisabled: Color,
    val disabledOutline: Color,
    val selectedContainer: Color,
    val onSelectedContainer: Color,
    val selectedIndicator: Color,
    val chartSeries: List<Color>,
)

internal val AgroLightColorScheme =
    lightColorScheme(
        primary = Ink,
        onPrimary = OnInk,
        primaryContainer = InkContainer,
        onPrimaryContainer = OnInkContainer,
        inversePrimary = InversePrimaryGreen,
        secondary = SecondaryGreen,
        onSecondary = OnInk,
        secondaryContainer = SecondaryContainerGreen,
        onSecondaryContainer = Ink,
        tertiary = SecondaryGreen,
        onTertiary = OnInk,
        tertiaryContainer = SecondaryContainerGreen,
        onTertiaryContainer = Ink,
        background = Paper,
        onBackground = OnBackgroundPaper,
        surface = SurfacePaper,
        onSurface = OnBackgroundPaper,
        surfaceVariant = SurfaceVariantPaper,
        onSurfaceVariant = OnSurfaceVariantGreen,
        surfaceTint = Ink,
        inverseSurface = Ink,
        inverseOnSurface = Paper,
        error = ErrorRed,
        onError = OnError,
        errorContainer = ErrorContainer,
        onErrorContainer = OnErrorContainer,
        outline = OutlineGreen,
        outlineVariant = OutlineVariantGreen,
        scrim = Color.Black,
        surfaceBright = SurfaceBright,
        surfaceDim = SurfaceDim,
        surfaceContainer = SurfaceContainer,
        surfaceContainerHigh = SurfaceContainerHigh,
        surfaceContainerHighest = SurfaceContainerHighest,
        surfaceContainerLow = SurfaceLow,
        surfaceContainerLowest = SurfaceLowest,
    )

internal val AgroExtendedColors =
    AgroColors(
        primaryDim = InkDim,
        placeholder = PlaceholderGreen,
        success = SuccessGreen,
        onSuccess = OnSuccess,
        successContainer = SuccessContainer,
        onSuccessContainer = OnSuccessContainer,
        warning = WarningOchre,
        onWarning = OnWarning,
        warningContainer = WarningContainer,
        onWarningContainer = OnWarningContainer,
        focus = Ink,
        disabledContainer = DisabledContainer,
        onDisabled = OnDisabled,
        disabledOutline = DisabledOutline,
        selectedContainer = SecondaryContainerGreen,
        onSelectedContainer = Ink,
        selectedIndicator = Ink,
        chartSeries = listOf(Ink, SuccessGreen, WarningOchre, Color(0xFF2D5663)),
    )

private fun style(
    family: FontFamily,
    weight: FontWeight,
    fontSize: Int,
    lineHeight: Int,
): TextStyle =
    TextStyle(
        fontFamily = family,
        fontWeight = weight,
        fontSize = fontSize.sp,
        lineHeight = lineHeight.sp,
        fontFeatureSettings = "tnum",
    )

private val AgroTypography =
    Typography(
        displayLarge = style(FontFamily.Serif, FontWeight.Bold, 44, 50),
        displayMedium = style(FontFamily.Serif, FontWeight.Bold, 36, 42),
        displaySmall = style(FontFamily.Serif, FontWeight.Bold, 30, 36),
        headlineLarge = style(FontFamily.Serif, FontWeight.Bold, 32, 38),
        headlineMedium = style(FontFamily.Serif, FontWeight.Bold, 28, 34),
        headlineSmall = style(FontFamily.Serif, FontWeight.Bold, 22, 28),
        titleLarge = style(FontFamily.SansSerif, FontWeight.Bold, 18, 24),
        titleMedium = style(FontFamily.SansSerif, FontWeight.Bold, 17, 22),
        titleSmall = style(FontFamily.SansSerif, FontWeight.Bold, 15, 20),
        bodyLarge = style(FontFamily.SansSerif, FontWeight.Normal, 16, 24),
        bodyMedium = style(FontFamily.SansSerif, FontWeight.Normal, 14, 20),
        bodySmall = style(FontFamily.SansSerif, FontWeight.Normal, 13, 18),
        labelLarge = style(FontFamily.SansSerif, FontWeight.Bold, 16, 22),
        labelMedium = style(FontFamily.SansSerif, FontWeight.Bold, 14, 18),
        labelSmall = style(FontFamily.SansSerif, FontWeight.Bold, 12, 16),
    )

private val AgroShapes =
    Shapes(
        extraSmall = RoundedCornerShape(2.dp),
        small = RoundedCornerShape(4.dp),
        medium = RoundedCornerShape(6.dp),
        large = RoundedCornerShape(8.dp),
        extraLarge = RoundedCornerShape(12.dp),
    )

object AgroSpacing {
    val xxs = 4.dp
    val xs = 8.dp
    val sm = 12.dp
    val md = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val screenPadding = 20.dp
    val minTouchTarget = 48.dp
    val primaryControlHeight = 56.dp
}

private val LocalAgroColors = staticCompositionLocalOf { AgroExtendedColors }

object AgroTheme {
    val colors: AgroColors
        @Composable
        @ReadOnlyComposable
        get() = LocalAgroColors.current
}

@Composable
fun AgroTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalAgroColors provides AgroExtendedColors) {
        MaterialExpressiveTheme(
            colorScheme = AgroLightColorScheme,
            motionScheme = MotionScheme.standard(),
            typography = AgroTypography,
            shapes = AgroShapes,
            content = content,
        )
    }
}
