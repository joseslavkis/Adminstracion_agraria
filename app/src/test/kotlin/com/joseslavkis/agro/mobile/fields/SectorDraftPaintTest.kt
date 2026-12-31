package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.designsystem.AgroMapColors
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SectorDraftPaintTest {
    @Test
    fun sectorDraftHasItsOwnColorWithoutChangingPerimeterOrErrorFeedback() {
        val perimeter = draftOutlineColor(sectorDraft = false, invalid = false)
        val draft = draftOutlineColor(sectorDraft = true, invalid = false)

        assertEquals("#FBF9F3", perimeter)
        assertEquals(AgroMapColors.SECTOR_DRAFT, draft)
        assertNotEquals(perimeter, draft)
        assertNotEquals(draft, AgroMapColors.SELECTION)
        assertEquals("#FF7A6B", draftOutlineColor(sectorDraft = true, invalid = true))
        assertEquals("#FF7A6B", draftOutlineColor(sectorDraft = false, invalid = true))
    }

    @Test
    fun draftStrokeAndCasingAreLegibleAgainstEachOther() {
        val draft = luminance(draftOutlineColor(sectorDraft = true, invalid = false))
        val casing = luminance(AgroMapColors.DRAFT_CASING)
        val contrast = (draft + 0.05) / (casing + 0.05)
        assertTrue(contrast >= 9.0, "Draft stroke against dark casing: $contrast:1")
    }

    private fun luminance(color: String): Double {
        val (red, green, blue) =
            color.removePrefix("#").chunked(2).map {
                val srgb = it.toInt(16) / 255.0
                if (srgb <= 0.04045) srgb / 12.92 else ((srgb + 0.055) / 1.055).pow(2.4)
            }
        return 0.2126 * red + 0.7152 * green + 0.0722 * blue
    }
}
