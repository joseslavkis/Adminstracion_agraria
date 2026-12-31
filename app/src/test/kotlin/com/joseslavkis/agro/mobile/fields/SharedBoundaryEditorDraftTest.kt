package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.SharedBoundaryEditPreview
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SharedBoundaryEditorDraftTest {
    private val boundary = listOf(GeoPoint(-37.82, -58.275), GeoPoint(-37.81, -58.275))

    @Test
    fun enablesConfirmOnlyForAValidChangedDraft() {
        val unchanged = SharedBoundaryEditorUiState()
        assertFalse(unchanged.changed)
        assertFalse(unchanged.canConfirm)
        assertFalse(unchanged.isDirty)

        val edited =
            SharedBoundaryEditorUiState(
                loadStatus = SharedBoundaryLoadStatus.READY,
                selectedBoundary = boundary,
                vertices = listOf(GeoPoint(-37.82, -58.275), GeoPoint(-37.815, -58.273), GeoPoint(-37.81, -58.275)),
            )
        assertTrue(edited.changed)
        assertFalse(edited.canConfirm)
        val ready = edited.copy(preview = previewFixture())
        assertTrue(ready.canConfirm)
        assertTrue(ready.isDirty)
        assertFalse(ready.copy(saving = true).canConfirm)
        val dragging = BoundaryDragPreview(BoundaryHit.Vertex(1), edited.vertices, null, true, 1)
        assertFalse(ready.copy(drag = dragging).canConfirm)
    }

    private fun previewFixture(): SharedBoundaryEditPreview {
        val at = Instant.parse("2026-12-30T12:00:00Z")
        val sector =
            FieldSector(
                id = requireNotNull(SectorId.parse("sector")),
                fieldId = requireNotNull(FieldId.parse("field")),
                classification = SectorClassification.AGRICULTURAL,
                name = null,
                geometry =
                    requireNotNull(
                        SectorGeometry.create(
                            listOf(
                                SectorPolygon(
                                    listOf(
                                        GeoPoint(-37.82, -58.28),
                                        GeoPoint(-37.82, -58.27),
                                        GeoPoint(-37.81, -58.27),
                                        GeoPoint(-37.81, -58.28),
                                    ),
                                ),
                            ),
                        ),
                    ),
                createdAt = at,
                modifiedAt = at,
            )
        return SharedBoundaryEditPreview(sector, sector, listOf(sector))
    }
}
