package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.designsystem.AgroMapColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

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
}
