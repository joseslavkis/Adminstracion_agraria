package com.joseslavkis.agro.mobile.core.domain.fields

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@Suppress("LargeClass") // All scenarios share the fixture for coordinated boundary editing.
class SectorSharedBoundaryTest {
    private val time = Instant.parse("2026-12-30T12:00:00Z")
    private val fieldId = assertNotNull(FieldId.parse("field"))

    @Test
    @Suppress("LongMethod")
    fun editsSharedBoundaryCoordinatedPreservingIdentityNeighborsAndCoverage() {
        val field = field(box(0, 0, 12, 4))
        val first =
            sector("first", SectorClassification.AGRICULTURAL, box(0, 0, 4, 4), "Lote 1")
                .copy(createdAt = time.minusSeconds(60), modifiedAt = time.minusSeconds(30))
        val second =
            sector("second", SectorClassification.LIVESTOCK, box(4, 0, 8, 4))
                .copy(createdAt = time.minusSeconds(50), modifiedAt = time.minusSeconds(20))
        val neighbor = sector("third", SectorClassification.NON_PRODUCTIVE, box(8, 0, 12, 4), "Camino")
        val sectors = listOf(first, second, neighbor)
        val selected = listOf(point(4, 0), point(4, 4))
        val replacement = listOf(point(4, 0), point(3, 2), point(4, 4))
        val at = time.plusSeconds(10)
        val preview =
            assertNotNull(
                previewSharedBoundaryEdit(
                    SharedBoundaryEditRequest(field, sectors, first.id, second.id, selected, replacement, at),
                ),
            )
        val expectedFirst = shape(listOf(point(0, 0), point(4, 0), point(3, 2), point(4, 4), point(0, 4)))
        val expectedSecond = shape(listOf(point(4, 0), point(8, 0), point(8, 4), point(4, 4), point(3, 2)))

        assertEquals(first.id, preview.first.id)
        assertEquals(second.id, preview.second.id)
        assertEquals(fieldId, preview.first.fieldId)
        assertEquals(fieldId, preview.second.fieldId)
        assertEquals(first.classification, preview.first.classification)
        assertEquals(second.classification, preview.second.classification)
        assertEquals(first.name, preview.first.name)
        assertEquals(second.name, preview.second.name)
        assertEquals(first.createdAt, preview.first.createdAt)
        assertEquals(second.createdAt, preview.second.createdAt)
        assertEquals(at, preview.first.modifiedAt)
        assertEquals(at, preview.second.modifiedAt)
        assertSame(neighbor, preview.sectors[2])
        assertEquals(listOf(first.id, second.id, neighbor.id), preview.sectors.map { it.id })
        assertEquals(
            expectedFirst.polygons
                .single()
                .shell
                .toSet(),
            preview.first.geometry.polygons
                .single()
                .shell
                .toSet(),
        )
        assertEquals(
            expectedSecond.polygons
                .single()
                .shell
                .toSet(),
            preview.second.geometry.polygons
                .single()
                .shell
                .toSet(),
        )
        assertEquals(expectedFirst.areaSquareMeters, preview.first.areaSquareMeters, absoluteTolerance = 1e-5)
        assertEquals(expectedSecond.areaSquareMeters, preview.second.areaSquareMeters, absoluteTolerance = 1e-5)
        assertEquals(
            first.areaSquareMeters + second.areaSquareMeters,
            preview.first.areaSquareMeters + preview.second.areaSquareMeters,
            absoluteTolerance = 1e-5,
        )
        assertFalse(preview.first.geometry.overlapsAreaWith(preview.second.geometry))
        assertTrue(validateFieldSectors(field, preview.sectors).isEmpty())
    }

    @Test
    fun derivesSharedBoundaryBetweenContiguousSectors() {
        val first = sector("first", SectorClassification.AGRICULTURAL, box(0, 0, 4, 4))
        val second = sector("second", SectorClassification.LIVESTOCK, box(4, 0, 8, 4))
        val boundary = assertNotNull(sharedBoundaryBetween(first, second))
        assertEquals(setOf(point(4, 0), point(4, 4)), boundary.toSet())
        assertEquals(2, boundary.size)
        val far = sector("far", SectorClassification.NON_PRODUCTIVE, box(8, 0, 12, 4))
        assertNull(sharedBoundaryBetween(first, far))
        assertNull(sharedBoundaryBetween(first, first))
        val preview =
            assertNotNull(
                previewSharedBoundaryEdit(
                    SharedBoundaryEditRequest(
                        field(box(0, 0, 8, 4)),
                        listOf(first, second),
                        first.id,
                        second.id,
                        boundary,
                        listOf(point(4, 0), point(3, 2), point(4, 4)),
                        time.plusSeconds(10),
                    ),
                ),
            )
        assertEquals(first.id, preview.first.id)
        assertEquals(second.id, preview.second.id)
    }

    @Test
    fun movingSharedBoundaryIntoTheSecondSectorTransfersAreaToTheFirst() {
        val field = field(box(0, 0, 8, 4))
        val first = sector("first", SectorClassification.AGRICULTURAL, box(0, 0, 4, 4))
        val second = sector("second", SectorClassification.LIVESTOCK, box(4, 0, 8, 4))
        val selected = listOf(point(4, 0), point(4, 4))
        val replacement = listOf(point(4, 4), point(5, 2), point(4, 0))
        val preview =
            assertNotNull(
                previewSharedBoundaryEdit(
                    SharedBoundaryEditRequest(
                        field,
                        listOf(first, second),
                        first.id,
                        second.id,
                        selected,
                        replacement,
                        time,
                    ),
                ),
            )
        val expectedFirst = shape(listOf(point(0, 0), point(4, 0), point(5, 2), point(4, 4), point(0, 4)))
        val expectedSecond = shape(listOf(point(4, 0), point(8, 0), point(8, 4), point(4, 4), point(5, 2)))

        assertEquals(
            expectedFirst.polygons
                .single()
                .shell
                .toSet(),
            preview.first.geometry.polygons
                .single()
                .shell
                .toSet(),
        )
        assertEquals(
            expectedSecond.polygons
                .single()
                .shell
                .toSet(),
            preview.second.geometry.polygons
                .single()
                .shell
                .toSet(),
        )
        assertEquals(expectedFirst.areaSquareMeters, preview.first.areaSquareMeters, absoluteTolerance = 1e-5)
        assertEquals(expectedSecond.areaSquareMeters, preview.second.areaSquareMeters, absoluteTolerance = 1e-5)
        assertEquals(
            first.areaSquareMeters + second.areaSquareMeters,
            preview.first.areaSquareMeters + preview.second.areaSquareMeters,
            absoluteTolerance = 1e-5,
        )
        assertFalse(preview.first.geometry.overlapsAreaWith(preview.second.geometry))
        assertTrue(validateFieldSectors(field, preview.sectors).isEmpty())
    }

    @Test
    fun obliqueSharedBoundaryUsesExactAnchorsAndNewInteriorVertex() {
        val field = field(box(0, 0, 4, 4))
        val first =
            sector("first", SectorClassification.AGRICULTURAL, listOf(point(0, 0), point(4, 4), point(0, 4)))
        val second =
            sector("second", SectorClassification.LIVESTOCK, listOf(point(0, 0), point(4, 0), point(4, 4)))
        val selected = listOf(point(0, 0), point(4, 4))
        val replacement = listOf(point(0, 0), point(1, 3), point(4, 4))
        val preview =
            assertNotNull(
                previewSharedBoundaryEdit(
                    SharedBoundaryEditRequest(
                        field,
                        listOf(first, second),
                        first.id,
                        second.id,
                        selected,
                        replacement,
                        time,
                    ),
                ),
            )
        val expectedFirst = shape(listOf(point(0, 0), point(1, 3), point(4, 4), point(0, 4)))
        val expectedSecond = shape(listOf(point(0, 0), point(4, 0), point(4, 4), point(1, 3)))

        assertEquals(
            expectedFirst.polygons
                .single()
                .shell
                .toSet(),
            preview.first.geometry.polygons
                .single()
                .shell
                .toSet(),
        )
        assertEquals(
            expectedSecond.polygons
                .single()
                .shell
                .toSet(),
            preview.second.geometry.polygons
                .single()
                .shell
                .toSet(),
        )
        assertEquals(expectedFirst.areaSquareMeters, preview.first.areaSquareMeters, absoluteTolerance = 1e-5)
        assertEquals(expectedSecond.areaSquareMeters, preview.second.areaSquareMeters, absoluteTolerance = 1e-5)
        assertFalse(preview.first.geometry.overlapsAreaWith(preview.second.geometry))
        assertTrue(validateFieldSectors(field, preview.sectors).isEmpty())
    }

    @Test
    fun unchangedBoundaryReturnsTheSameSectorsWithoutMovingModifiedAt() {
        val field = field(box(0, 0, 8, 4))
        val first = sector("first", SectorClassification.AGRICULTURAL, box(0, 0, 4, 4))
        val second = sector("second", SectorClassification.LIVESTOCK, box(4, 0, 8, 4))
        val selected = listOf(point(4, 0), point(4, 4))
        val preview =
            assertNotNull(
                previewSharedBoundaryEdit(
                    SharedBoundaryEditRequest(
                        field,
                        listOf(first, second),
                        first.id,
                        second.id,
                        selected,
                        selected.reversed(),
                        time.plusSeconds(5),
                    ),
                ),
            )

        assertSame(first, preview.first)
        assertSame(second, preview.second)
    }

    @Test
    fun rejectsSameMissingNonAdjacentAndPointContactSelections() {
        val field = field(box(0, 0, 8, 8))
        val first = sector("first", SectorClassification.AGRICULTURAL, box(0, 0, 4, 4))
        val second = sector("second", SectorClassification.LIVESTOCK, box(4, 0, 8, 4))
        val corner = sector("corner", SectorClassification.LIVESTOCK, box(4, 4, 8, 8))
        val sectors = listOf(first, second, corner)
        val selected = listOf(point(4, 0), point(4, 4))
        val replacement = listOf(point(4, 0), point(3, 2), point(4, 4))
        val missing = assertNotNull(SectorId.parse("missing"))

        assertNull(
            previewSharedBoundaryEdit(
                SharedBoundaryEditRequest(field, sectors, first.id, first.id, selected, replacement, time),
            ),
        )
        assertNull(
            previewSharedBoundaryEdit(
                SharedBoundaryEditRequest(field, sectors, first.id, missing, selected, replacement, time),
            ),
        )
        assertNull(
            previewSharedBoundaryEdit(
                SharedBoundaryEditRequest(
                    field,
                    sectors,
                    first.id,
                    corner.id,
                    listOf(point(4, 4), point(8, 4)),
                    replacement,
                    time,
                ),
            ),
        )
        assertNull(
            previewSharedBoundaryEdit(
                SharedBoundaryEditRequest(
                    field,
                    sectors,
                    first.id,
                    corner.id,
                    listOf(point(4, 4), point(4, 4)),
                    replacement,
                    time,
                ),
            ),
        )
    }

    @Test
    fun rejectsStaleSelectedBoundaryAndStaleRetry() {
        val field = field(box(0, 0, 8, 4))
        val first = sector("first", SectorClassification.AGRICULTURAL, box(0, 0, 4, 4))
        val second = sector("second", SectorClassification.LIVESTOCK, box(4, 0, 8, 4))
        val sectors = listOf(first, second)
        val selected = listOf(point(4, 0), point(4, 4))
        val replacement = listOf(point(4, 0), point(3, 2), point(4, 4))

        assertNull(
            previewSharedBoundaryEdit(
                SharedBoundaryEditRequest(
                    field,
                    sectors,
                    first.id,
                    second.id,
                    listOf(point(3, 0), point(3, 4)),
                    replacement,
                    time,
                ),
            ),
        )
        val moved =
            assertNotNull(
                previewSharedBoundaryEdit(
                    SharedBoundaryEditRequest(field, sectors, first.id, second.id, selected, replacement, time),
                ),
            )
        val retryReplacement = listOf(point(4, 0), point(3, 1), point(4, 4))
        assertNull(
            previewSharedBoundaryEdit(
                SharedBoundaryEditRequest(
                    field,
                    moved.sectors,
                    first.id,
                    second.id,
                    selected,
                    retryReplacement,
                    time.plusSeconds(1),
                ),
            ),
        )
    }

    @Test
    fun rejectsDisconnectedInvalidBoundaryAndAreaRemovingRequests() {
        val field = field(box(0, 0, 8, 4))
        val first = sector("first", SectorClassification.AGRICULTURAL, box(0, 0, 4, 4))
        val second = sector("second", SectorClassification.LIVESTOCK, box(4, 0, 8, 4))
        val sectors = listOf(first, second)
        val selected = listOf(point(4, 0), point(4, 4))

        fun request(replacement: List<GeoPoint>) =
            SharedBoundaryEditRequest(field, sectors, first.id, second.id, selected, replacement, time)

        assertNull(previewSharedBoundaryEdit(request(listOf(point(4, 1), point(4, 4)))))
        assertNull(previewSharedBoundaryEdit(request(listOf(point(4, 0), point(3, 0)))))
        assertNull(previewSharedBoundaryEdit(request(listOf(point(4, 0), point(4, 0)))))
        assertNull(
            previewSharedBoundaryEdit(
                SharedBoundaryEditRequest(
                    field,
                    sectors,
                    first.id,
                    second.id,
                    emptyList(),
                    listOf(point(4, 0), point(3, 2), point(4, 4)),
                    time,
                ),
            ),
        )
        assertNull(
            previewSharedBoundaryEdit(
                request(listOf(point(4, 0), point(2, 3), point(6, 3), point(2, 1), point(4, 4))),
            ),
        )
        assertNull(
            previewSharedBoundaryEdit(
                request(listOf(point(4, 0), point(4, 4), point(4, 0), point(4, 4))),
            ),
        )
        assertNull(
            previewSharedBoundaryEdit(
                request(listOf(point(4, 0), GeoPoint(Double.NaN, 0.0), point(4, 4))),
            ),
        )
        assertNull(
            previewSharedBoundaryEdit(
                request(listOf(point(4, 0), point(0, 0), point(0, 4), point(4, 4))),
            ),
        )
        assertNull(
            previewSharedBoundaryEdit(
                request(listOf(point(4, 0), point(2, -1), point(4, 4))),
            ),
        )
    }

    @Test
    fun rejectsAmbiguousCrossingAndInterferenceWithOtherSectors() {
        val field = field(box(0, 0, 12, 4))
        val first = sector("first", SectorClassification.AGRICULTURAL, box(0, 0, 4, 4))
        val second = sector("second", SectorClassification.LIVESTOCK, box(4, 0, 8, 4))
        val neighbor = sector("third", SectorClassification.NON_PRODUCTIVE, box(8, 0, 12, 4))
        val sectors = listOf(first, second, neighbor)
        val selected = listOf(point(4, 0), point(4, 4))

        assertNull(
            previewSharedBoundaryEdit(
                SharedBoundaryEditRequest(
                    field,
                    sectors,
                    first.id,
                    second.id,
                    selected,
                    listOf(point(4, 0), point(2, 1), point(6, 3), point(4, 4)),
                    time,
                ),
            ),
        )
        assertNull(
            previewSharedBoundaryEdit(
                SharedBoundaryEditRequest(
                    field,
                    sectors,
                    first.id,
                    second.id,
                    selected,
                    listOf(point(4, 0), point(9, 2), point(4, 4)),
                    time,
                ),
            ),
        )
        assertNull(
            previewSharedBoundaryEdit(
                SharedBoundaryEditRequest(
                    field,
                    sectors,
                    first.id,
                    second.id,
                    selected,
                    listOf(point(4, 0), point(8, 0), point(8, 4), point(4, 4)),
                    time,
                ),
            ),
        )
    }

    @Test
    fun rejectsMultipartUnionAndClosedSharedLoop() {
        val field = field(box(0, 0, 12, 4))
        val firstGeometry =
            assertNotNull(
                SectorGeometry.create(
                    listOf(SectorPolygon(box(0, 0, 4, 4)), SectorPolygon(box(10, 0, 12, 2))),
                ),
            )
        val first = sectorGeometry("first", SectorClassification.AGRICULTURAL, firstGeometry)
        val second = sector("second", SectorClassification.LIVESTOCK, box(4, 0, 8, 4))
        val selected = listOf(point(4, 0), point(4, 4))
        val replacement = listOf(point(4, 0), point(3, 2), point(4, 4))

        assertNull(
            previewSharedBoundaryEdit(
                SharedBoundaryEditRequest(
                    field,
                    listOf(first, second),
                    first.id,
                    second.id,
                    selected,
                    replacement,
                    time,
                ),
            ),
        )

        val enclosingField = field(box(0, 0, 12, 12))
        val enclosingGeometry =
            assertNotNull(
                SectorGeometry.create(listOf(SectorPolygon(box(0, 0, 12, 12), listOf(box(2, 2, 10, 10))))),
            )
        val enclosing = sectorGeometry("enclosing", SectorClassification.AGRICULTURAL, enclosingGeometry)
        val enclosed = sector("enclosed", SectorClassification.LIVESTOCK, box(2, 2, 10, 10))
        val loopSegment = listOf(point(2, 2), point(10, 2), point(10, 10), point(2, 10))
        assertNull(
            previewSharedBoundaryEdit(
                SharedBoundaryEditRequest(
                    enclosingField,
                    listOf(enclosing, enclosed),
                    enclosing.id,
                    enclosed.id,
                    loopSegment,
                    listOf(point(2, 2), point(6, 6), point(2, 10)),
                    time,
                ),
            ),
        )
    }

    @Test
    fun rejectsRequestsWhenTheFixedFieldOrCurrentSectorsAreInvalid() {
        val field = field(box(0, 0, 8, 4))
        val first = sector("first", SectorClassification.AGRICULTURAL, box(0, 0, 4, 4))
        val second = sector("second", SectorClassification.LIVESTOCK, box(4, 0, 8, 4))
        val sectors = listOf(first, second)
        val selected = listOf(point(4, 0), point(4, 4))
        val replacement = listOf(point(4, 0), point(3, 2), point(4, 4))

        assertNull(
            previewSharedBoundaryEdit(
                SharedBoundaryEditRequest(
                    field.copy(boundary = null),
                    sectors,
                    first.id,
                    second.id,
                    selected,
                    replacement,
                    time,
                ),
            ),
        )
        val agriculturalOnly = field.copy(activities = FieldActivities(agriculture = true, livestock = false))
        assertNull(
            previewSharedBoundaryEdit(
                SharedBoundaryEditRequest(
                    agriculturalOnly,
                    sectors,
                    first.id,
                    second.id,
                    selected,
                    replacement,
                    time,
                ),
            ),
        )
        val overlapping = sectors + sector("overlap", SectorClassification.NON_PRODUCTIVE, box(2, 0, 6, 4))
        assertNull(
            previewSharedBoundaryEdit(
                SharedBoundaryEditRequest(
                    field,
                    overlapping,
                    first.id,
                    second.id,
                    selected,
                    replacement,
                    time,
                ),
            ),
        )
    }

    @Test
    fun sharedBoundaryWithIntermediateVertexOnOneSideStillEdits() {
        val field = field(box(0, 0, 8, 4))
        val first =
            sector(
                "first",
                SectorClassification.AGRICULTURAL,
                listOf(point(0, 0), point(4, 0), point(4, 2), point(4, 4), point(0, 4)),
            )
        val second = sector("second", SectorClassification.LIVESTOCK, box(4, 0, 8, 4))
        val selected = listOf(point(4, 0), point(4, 2), point(4, 4))
        val replacement = listOf(point(4, 0), point(3, 2), point(4, 4))
        val preview =
            assertNotNull(
                previewSharedBoundaryEdit(
                    SharedBoundaryEditRequest(
                        field,
                        listOf(first, second),
                        first.id,
                        second.id,
                        selected,
                        replacement,
                        time,
                    ),
                ),
            )
        val expectedFirst = shape(listOf(point(0, 0), point(4, 0), point(3, 2), point(4, 4), point(0, 4)))
        val expectedSecond = shape(listOf(point(4, 0), point(8, 0), point(8, 4), point(4, 4), point(3, 2)))

        assertEquals(
            expectedFirst.polygons
                .single()
                .shell
                .toSet(),
            preview.first.geometry.polygons
                .single()
                .shell
                .toSet(),
        )
        assertEquals(
            expectedSecond.polygons
                .single()
                .shell
                .toSet(),
            preview.second.geometry.polygons
                .single()
                .shell
                .toSet(),
        )
        assertEquals(
            first.areaSquareMeters + second.areaSquareMeters,
            preview.first.areaSquareMeters + preview.second.areaSquareMeters,
            absoluteTolerance = 1e-5,
        )
        assertFalse(preview.first.geometry.overlapsAreaWith(preview.second.geometry))
        assertTrue(validateFieldSectors(field, preview.sectors).isEmpty())
    }

    @Test
    @Suppress("LongMethod")
    fun holeInsideMovedSectorIsPreserved() {
        val field = field(box(0, 0, 8, 4))
        val hole = box(1, 1, 2, 2)
        val firstGeometry =
            assertNotNull(
                SectorGeometry.create(listOf(SectorPolygon(box(0, 0, 4, 4), listOf(hole)))),
            )
        val first = sectorGeometry("first", SectorClassification.AGRICULTURAL, firstGeometry)
        val second = sector("second", SectorClassification.LIVESTOCK, box(4, 0, 8, 4))
        val selected = listOf(point(4, 0), point(4, 4))
        val replacement = listOf(point(4, 0), point(3, 2), point(4, 4))
        val preview =
            assertNotNull(
                previewSharedBoundaryEdit(
                    SharedBoundaryEditRequest(
                        field,
                        listOf(first, second),
                        first.id,
                        second.id,
                        selected,
                        replacement,
                        time,
                    ),
                ),
            )
        val expectedFirst =
            assertNotNull(
                SectorGeometry.create(
                    listOf(
                        SectorPolygon(
                            listOf(point(0, 0), point(4, 0), point(3, 2), point(4, 4), point(0, 4)),
                            listOf(hole),
                        ),
                    ),
                ),
            )
        val expectedSecond = shape(listOf(point(4, 0), point(8, 0), point(8, 4), point(4, 4), point(3, 2)))

        assertEquals(
            expectedFirst.polygons
                .single()
                .shell
                .toSet(),
            preview.first.geometry.polygons
                .single()
                .shell
                .toSet(),
        )
        assertEquals(
            listOf(hole.toSet()),
            preview.first.geometry.polygons
                .single()
                .holes
                .map { it.toSet() },
        )
        assertEquals(
            expectedSecond.polygons
                .single()
                .shell
                .toSet(),
            preview.second.geometry.polygons
                .single()
                .shell
                .toSet(),
        )
        assertEquals(expectedFirst.areaSquareMeters, preview.first.areaSquareMeters, absoluteTolerance = 1e-5)
        assertEquals(expectedSecond.areaSquareMeters, preview.second.areaSquareMeters, absoluteTolerance = 1e-5)
        assertEquals(
            first.areaSquareMeters + second.areaSquareMeters,
            preview.first.areaSquareMeters + preview.second.areaSquareMeters,
            absoluteTolerance = 1e-5,
        )
        assertFalse(preview.first.geometry.overlapsAreaWith(preview.second.geometry))
        assertTrue(validateFieldSectors(field, preview.sectors).isEmpty())
    }

    private fun field(ring: List<GeoPoint>): Field =
        Field.create(
            fieldId,
            FieldValues(
                assertNotNull(FieldName.parse("Campo")),
                assertNotNull(Hectares.parse("100")),
                FieldActivities(agriculture = true, livestock = true),
            ),
            time,
            assertNotNull(FieldBoundary.create(ring)),
        )

    private fun sector(
        id: String,
        classification: SectorClassification,
        ring: List<GeoPoint>,
        name: String? = null,
    ): FieldSector = sectorGeometry(id, classification, shape(ring), name)

    private fun sectorGeometry(
        id: String,
        classification: SectorClassification,
        geometry: SectorGeometry,
        name: String? = null,
    ): FieldSector =
        FieldSector(
            assertNotNull(SectorId.parse(id)),
            fieldId,
            classification,
            name?.let { assertNotNull(SectorName.parse(it)) },
            geometry,
            time,
            time,
        )

    private fun shape(ring: List<GeoPoint>): SectorGeometry {
        val polygons = listOf(SectorPolygon(ring))
        return assertNotNull(SectorGeometry.create(polygons))
    }

    private fun box(
        left: Int,
        bottom: Int,
        right: Int,
        top: Int,
    ): List<GeoPoint> =
        listOf(
            point(left, bottom),
            point(right, bottom),
            point(right, top),
            point(left, top),
        )

    private fun point(
        x: Int,
        y: Int,
    ): GeoPoint = GeoPoint(y * 0.001, x * 0.001)
}
