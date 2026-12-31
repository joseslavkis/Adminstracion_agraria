package com.joseslavkis.agro.mobile.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FullscreenChartStateTest {
    @Test
    fun startsCollapsedAndNeverAutoOpens() {
        val state = FullscreenChartState()
        assertFalse(state.expanded)
    }

    @Test
    fun expandAndCollapseToggleState() {
        val state = FullscreenChartState()
        state.expand()
        assertTrue(state.expanded)
        state.collapse()
        assertFalse(state.expanded)
    }
}
