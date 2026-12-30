package com.joseslavkis.agro.mobile

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AgroDrawerTest {
    @Test
    fun hamburgerToCrossMapperIsReversibleAcrossTheDrawerTravel() {
        fun progress(
            offset: Float,
            open: Boolean,
            reduce: Boolean,
        ): Float {
            val result = inlineDrawerMenuProgress(offset, 300, open, reduce)
            return result
        }

        assertEquals(0f, progress(-300f, false, false))
        assertEquals(0.5f, progress(-150f, true, false))
        assertEquals(1f, progress(0f, true, false))
        assertEquals(0.25f, progress(-225f, false, false))
        assertEquals(0f, progress(Float.NaN, false, false))
        assertEquals(1f, progress(0f, true, true))
        assertEquals(0f, progress(-150f, false, true))
    }

    @Test
    fun primaryMenuContainsOnlyRealBusinessAndSettingsDestinations() {
        assertEquals(
            listOf(AgroDestination.Inicio, AgroDestination.Fields, AgroDestination.Rainfall, AgroDestination.Settings),
            primaryDestinations.map { it.destination },
        )
        assertTrue(primaryDestinations.all { it.label != 0 && it.icon != 0 })
    }
}
