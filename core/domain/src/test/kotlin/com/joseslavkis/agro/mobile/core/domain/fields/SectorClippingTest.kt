package com.joseslavkis.agro.mobile.core.domain.fields

import org.locationtech.jts.geom.Dimension
import org.locationtech.jts.geom.Location
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SectorClippingTest {
    private val perimeter = assertNotNull(FieldBoundary.create(box(0, 0, 10, 10)))
    private val field =
        Field.create(
            id = assertNotNull(FieldId.parse("test-field")),
            values =
                FieldValues(
                    name = assertNotNull(FieldName.parse("Test field")),
                    area = assertNotNull(Hectares.parse("100")),
                    activities = FieldActivities(agriculture = true, livestock = true),
                ),
            at = Instant.EPOCH,
            boundary = perimeter,
        )

    @Test
    fun clipsAcrossOuterAndOccupiedBoundariesWithoutFillingUnselectedLand() {
        val obstacle = sector("obstacle", box(4, 0, 6, 10))
        val rough = box(-2, -1, 8, 5)
        val result = assertNotNull(field.clipSectorDraft(listOf(SectorPolygon(rough)), listOf(obstacle)))

        assertEquals(
            setOf(box(0, 0, 4, 5).toSet(), box(6, 0, 8, 5).toSet()),
            result.polygons.map { it.shell.toSet() }.toSet(),
        )
        assertTrue(result.isWithin(perimeter))
        assertFalse(result.overlapsAreaWith(obstacle.geometry))
        assertFalse(result.contains(point(2, 8)))
        val obstaclePart = obstacle.geometry.polygons.single()
        assertEquals(box(4, 0, 6, 10), obstaclePart.shell)
    }

    @Test
    fun preservesHolesAndExcludesOnlyOtherActiveSectorsWhenEditing() {
        val edited = sector("edited", box(0, 0, 2, 2))
        val island = sector("island", box(4, 4, 6, 6))
        val archived = sector("archived", box(8, 8, 10, 10)).copy(archived = true)
        val rough = listOf(SectorPolygon(box(-1, -1, 11, 11)))
        val result = assertNotNull(field.clipSectorDraft(rough, listOf(edited, island, archived), edited.id))
        val part = result.polygons.single()

        assertEquals(perimeter.vertices.toSet(), part.shell.toSet())
        assertEquals(box(4, 4, 6, 6).toSet(), part.holes.single().toSet())
        assertTrue(result.contains(point(1, 1)))
        assertTrue(result.contains(point(9, 9)))
        assertFalse(result.overlapsAreaWith(island.geometry))
    }

    @Test
    fun clipsToTheSameObliqueEdgeWithoutRoundingCoordinates() {
        val diagonal = assertNotNull(FieldBoundary.create(listOf(point(0, 0), point(10, 0), point(0, 10))))
        val sketch = listOf(SectorPolygon(box(5, -2, 12, 8)))
        val result = assertNotNull(field.copy(boundary = diagonal).clipSectorDraft(sketch, emptyList()))
        val expected = setOf(point(5, 0), point(10, 0), point(5, 5))
        val part = result.polygons.single()

        assertEquals(expected, part.shell.toSet())
        assertTrue(result.isWithin(diagonal))
    }

    @Test
    fun clipsAgainstNonRepresentableObliqueIntersections() {
        val ring =
            listOf(
                GeoPoint(-37.8125, -58.28125),
                GeoPoint(-37.8125, -58.2783203125),
                GeoPoint(-37.810546875, -58.28125),
            )
        val boundary = assertNotNull(FieldBoundary.create(ring))
        val sketch =
            SectorPolygon(
                listOf(
                    GeoPoint(-37.812, -58.2802734375),
                    GeoPoint(-37.812, -58.279296875),
                    GeoPoint(-37.810, -58.279296875),
                    GeoPoint(-37.810, -58.2802734375),
                ),
            )
        val result = assertNotNull(field.copy(boundary = boundary).clipSectorDraft(listOf(sketch), emptyList()))

        assertTrue(result.isWithin(boundary))
        val relation = relate(listOf(SectorPolygon(ring)), result.polygons)
        assertEquals(Dimension.L, relation.get(Location.BOUNDARY, Location.BOUNDARY))
        val shell = result.polygons.single().shell
        val shared = shell.maxBy { it.latitude }
        val apart = shared.copy(latitude = Math.nextUp(shared.latitude))
        val polygon = SectorPolygon(ring)
        val noded = listOf(polygon).nodeAt(listOf(shared, apart)).single()
        assertTrue(shared in noded.shell)
        assertFalse(apart in noded.shell)
    }

    @Test
    fun rejectsEmptyBoundaryOnlyAndInvalidResults() {
        val occupied = sector("occupied", box(0, 0, 10, 10))
        val rough = listOf(SectorPolygon(box(1, 1, 2, 2)))
        val tangential = listOf(SectorPolygon(box(-5, 2, 0, 8)))
        val crossed = listOf(SectorPolygon(listOf(point(1, 1), point(4, 4), point(1, 4), point(4, 1))))

        assertNull(field.clipSectorDraft(rough, listOf(occupied)))
        assertNull(field.clipSectorDraft(tangential, emptyList()))
        assertNull(field.clipSectorDraft(crossed, emptyList()))
    }

    private fun sector(
        name: String,
        ring: List<GeoPoint>,
    ) = FieldSector(
        id = assertNotNull(SectorId.parse(name)),
        fieldId = field.id,
        classification = SectorClassification.AGRICULTURAL,
        name = null,
        geometry = assertNotNull(SectorGeometry.create(listOf(SectorPolygon(ring)))),
        createdAt = Instant.EPOCH,
        modifiedAt = Instant.EPOCH,
    )

    private fun box(
        west: Int,
        south: Int,
        east: Int,
        north: Int,
    ) = listOf(point(west, south), point(east, south), point(east, north), point(west, north))

    private fun point(
        x: Int,
        y: Int,
    ) = GeoPoint(y * 0.001, x * 0.001)
}
