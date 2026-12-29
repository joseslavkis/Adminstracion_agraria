package com.joseslavkis.agro.mobile.core.domain.fields

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FieldBoundaryRepositoryTest {
    private val t0 = Instant.parse("2026-12-28T12:00:00Z")
    private val id = requireNotNull(FieldId.parse("field-1"))
    private val boundary =
        requireNotNull(
            FieldBoundary.create(
                listOf(
                    GeoPoint(-37.82, -58.28),
                    GeoPoint(-37.82, -58.27),
                    GeoPoint(-37.81, -58.27),
                    GeoPoint(-37.81, -58.28),
                ),
            ),
        )
    private val manualValues =
        FieldValues(
            requireNotNull(FieldName.parse("Lote Norte")),
            requireNotNull(Hectares.parse("90")),
            requireNotNull(FieldActivities.of(true, false)),
        )

    @Test
    fun createsFieldWithOptionalBoundaryWithoutReplacingDeclaredArea() {
        val withoutBoundary = assertIs<FieldSaveResult.Saved>(createField(null, id, manualValues, t0)).field
        assertNull(withoutBoundary.boundary)
        val withBoundary = assertIs<FieldSaveResult.Saved>(createField(null, id, manualValues, t0, boundary)).field
        assertEquals(boundary, withBoundary.boundary)
        assertEquals(manualValues.area, withBoundary.area)
        assertTrue(withBoundary.boundary?.area != withBoundary.area)
    }

    @Test
    fun editingManualAreaPreservesTheBoundary() {
        val created = assertIs<FieldSaveResult.Saved>(createField(null, id, manualValues, t0, boundary)).field
        val updatedValues = manualValues.copy(area = requireNotNull(Hectares.parse("87.42")))
        val edited = assertIs<FieldSaveResult.Saved>(editField(created, id, updatedValues, t0.plusSeconds(1))).field
        assertEquals(updatedValues.area, edited.area)
        assertEquals(boundary, edited.boundary)
        assertEquals(t0, edited.createdAt)
    }

    @Test
    fun boundaryCanBeReplacedAndClearedIdempotently() {
        val created = assertIs<FieldSaveResult.Saved>(createField(null, id, manualValues, t0, boundary)).field
        val replacement =
            assertNotNull(
                FieldBoundary.create(
                    listOf(GeoPoint(-37.82, -58.28), GeoPoint(-37.82, -58.27), GeoPoint(-37.81, -58.27)),
                ),
            )
        val replaced =
            assertIs<FieldSaveResult.Saved>(
                setFieldBoundary(created, id, replacement, t0.plusSeconds(1)),
            ).field
        assertEquals(replacement, replaced.boundary)
        assertEquals(manualValues.area, replaced.area)
        val retried =
            assertIs<FieldSaveResult.Saved>(
                setFieldBoundary(replaced, id, replacement, t0.plusSeconds(5)),
            ).field
        assertEquals(t0.plusSeconds(1), retried.modifiedAt)

        val cleared = assertIs<FieldSaveResult.Saved>(clearFieldBoundary(retried, id, t0.plusSeconds(6))).field
        assertNull(cleared.boundary)
        assertEquals(manualValues.area, cleared.area)
        assertEquals(id, cleared.id)
        assertEquals(t0, cleared.createdAt)
        val clearedAgain = assertIs<FieldSaveResult.Saved>(clearFieldBoundary(cleared, id, t0.plusSeconds(9))).field
        assertEquals(t0.plusSeconds(6), clearedAgain.modifiedAt)
    }

    @Test
    fun boundaryOperationsRejectUnknownFieldsAndCreateConflict() {
        val notFound = FieldSaveResult.Rejected(FieldSaveRejection.NOT_FOUND)
        assertEquals(notFound, setFieldBoundary(null, id, boundary, t0))
        assertEquals(notFound, clearFieldBoundary(null, id, t0))
        val created = assertIs<FieldSaveResult.Saved>(createField(null, id, manualValues, t0, boundary)).field
        val otherId = requireNotNull(FieldId.parse("field-2"))
        assertEquals(notFound, setFieldBoundary(created, otherId, boundary, t0))
        assertEquals(notFound, clearFieldBoundary(created, otherId, t0))
        val conflict = createField(created, id, manualValues, t0.plusSeconds(60), null)
        assertEquals(FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT), conflict)
    }
}
