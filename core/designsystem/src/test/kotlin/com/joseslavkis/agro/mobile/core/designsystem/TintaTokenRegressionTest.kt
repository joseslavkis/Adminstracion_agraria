package com.joseslavkis.agro.mobile.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class TintaTokenRegressionTest {
    @Test
    fun `Tinta core color roles match required values`() {
        val scheme = AgroLightColorScheme
        assertEquals(Color(0xFF1E2521), scheme.primary)
        assertEquals(Color(0xFFFBF8F1), scheme.onPrimary)
        assertEquals(Color(0xFFF4F1E8), scheme.background)
        assertEquals(Color(0xFFFBF9F3), scheme.surface)
        assertEquals(Color(0xFF1A1F1C), scheme.onSurface)
        assertEquals(Color(0xFF72786F), scheme.outline)
    }

    @Test
    fun `Tinta spacing tokens match 4dp scale`() {
        assertEquals(4.dp, AgroSpacing.xxs)
        assertEquals(8.dp, AgroSpacing.xs)
        assertEquals(12.dp, AgroSpacing.sm)
        assertEquals(16.dp, AgroSpacing.md)
        assertEquals(24.dp, AgroSpacing.xl)
        assertEquals(32.dp, AgroSpacing.xxl)
        assertEquals(20.dp, AgroSpacing.screenPadding)
        assertEquals(48.dp, AgroSpacing.minTouchTarget)
        assertEquals(56.dp, AgroSpacing.primaryControlHeight)
    }
}
