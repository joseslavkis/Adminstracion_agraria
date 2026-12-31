package com.joseslavkis.agro.mobile.fields

import kotlin.test.Test
import kotlin.test.assertEquals

class SectorDistributionFormattingTest {
    @Test
    fun formatsAreasRoundedToOneSquareMeterWithoutForcingTotals() {
        assertEquals("0,0045", formatSectorArea(45.0))
        assertEquals("12,3456", formatSectorArea(123_456.4))
        assertEquals("90", formatSectorArea(900_000.0))
        assertEquals("0", formatSectorArea(0.0))
        assertEquals("0", formatSectorArea(Double.NaN))
        assertEquals("12,3457", formatSectorArea(123_456.5))
    }

    @Test
    fun formatsPercentagesToOneDecimalWithoutClamping() {
        assertEquals("45", formatSectorPercent(45.0))
        assertEquals("45,5", formatSectorPercent(45.46))
        assertEquals("0,1", formatSectorPercent(0.05))
        assertEquals("0", formatSectorPercent(0.04))
        assertEquals("99,9", formatSectorPercent(99.94))
        assertEquals("0", formatSectorPercent(Double.NaN))
    }
}
