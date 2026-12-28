package com.joseslavkis.agro.mobile.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class AgroThemeContrastTest {
    @Test
    fun `Tinta text and state tokens meet contrast thresholds`() {
        val scheme = AgroLightColorScheme
        val extended = AgroExtendedColors
        val pairs =
            listOf(
                Triple("onBackground / background", scheme.onBackground to scheme.background, 7.0),
                Triple("onSurface / surface", scheme.onSurface to scheme.surface, 7.0),
                Triple("onPrimary / primary", scheme.onPrimary to scheme.primary, 7.0),
                Triple("onSurfaceVariant / background", scheme.onSurfaceVariant to scheme.background, 4.5),
                Triple(
                    "onSurfaceVariant / surfaceContainerHigh",
                    scheme.onSurfaceVariant to scheme.surfaceContainerHigh,
                    4.5,
                ),
                Triple("onBackground / surfaceContainerHigh", scheme.onBackground to scheme.surfaceContainerHigh, 7.0),
                Triple("error / background", scheme.error to scheme.background, 7.0),
                Triple("onError / error", scheme.onError to scheme.error, 4.5),
                Triple("success / background", extended.success to scheme.background, 7.0),
                Triple("onSuccess / success", extended.onSuccess to extended.success, 4.5),
                Triple("warning / background", extended.warning to scheme.background, 7.0),
                Triple("onWarning / warning", extended.onWarning to extended.warning, 4.5),
                Triple("outline / background", scheme.outline to scheme.background, 3.0),
                Triple("focus / background", extended.focus to scheme.background, 3.0),
            )

        pairs.forEach { (name, colors, minimum) ->
            val ratio = contrast(colors.first, colors.second)
            assertTrue("$name expected at least $minimum:1 but was $ratio:1", ratio >= minimum)
        }
    }

    private fun contrast(
        foreground: Color,
        background: Color,
    ): Double {
        val lighter = maxOf(foreground.luminance(), background.luminance()).toDouble() + 0.05
        val darker = minOf(foreground.luminance(), background.luminance()).toDouble() + 0.05
        return lighter / darker
    }
}
