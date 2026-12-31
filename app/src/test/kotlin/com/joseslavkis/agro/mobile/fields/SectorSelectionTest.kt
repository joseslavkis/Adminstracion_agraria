package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class SectorSelectionTest {
    private val at = Instant.parse("2026-12-30T12:00:00Z")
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
    private val fieldId = requireNotNull(FieldId.parse("field-1"))
    private val west =
        sector(
            "west",
            requireNotNull(
                SectorGeometry.create(
                    listOf(
                        SectorPolygon(
                            listOf(
                                GeoPoint(-37.82, -58.28),
                                GeoPoint(-37.82, -58.275),
                                GeoPoint(-37.81, -58.275),
                                GeoPoint(-37.81, -58.28),
                            ),
                        ),
                    ),
                ),
            ),
        )
    private val east =
        sector(
            "east",
            requireNotNull(
                SectorGeometry.create(
                    listOf(
                        SectorPolygon(
                            listOf(
                                GeoPoint(-37.82, -58.275),
                                GeoPoint(-37.82, -58.27),
                                GeoPoint(-37.81, -58.27),
                                GeoPoint(-37.81, -58.275),
                            ),
                        ),
                    ),
                ),
            ),
        )

    @Test
    fun allowedClassificationsFollowFieldClassification() {
        assertEquals(
            listOf(SectorClassification.AGRICULTURAL, SectorClassification.NON_PRODUCTIVE),
            allowedSectorClassifications(FieldClassification.AGRICULTURAL),
        )
        assertEquals(
            listOf(SectorClassification.LIVESTOCK, SectorClassification.NON_PRODUCTIVE),
            allowedSectorClassifications(FieldClassification.LIVESTOCK),
        )
        assertEquals(SectorClassification.entries, allowedSectorClassifications(FieldClassification.MIXED))
    }

    @Test
    fun resolvesExteriorInteriorAndUnclassifiedPoints() {
        assertEquals(SectorSelection.Field, resolveSectorTap(boundary, listOf(west), GeoPoint(-37.9, -58.275)))
        assertEquals(
            SectorSelection.Sector(west.id),
            resolveSectorTap(boundary, listOf(west), GeoPoint(-37.815, -58.2775)),
        )
        assertEquals(
            SectorSelection.Unclassified,
            resolveSectorTap(boundary, listOf(west), GeoPoint(-37.815, -58.272)),
        )
        assertEquals(SectorSelection.Unclassified, resolveSectorTap(boundary, emptyList(), GeoPoint(-37.815, -58.275)))
    }

    @Test
    fun sharedBoundaryReturnsAmbiguousInsteadOfPickingArbitrarily() {
        assertEquals(
            SectorSelection.Ambiguous,
            resolveSectorTap(boundary, listOf(west, east), GeoPoint(-37.815, -58.275)),
        )
        assertEquals(
            SectorSelection.Sector(east.id),
            resolveSectorTap(boundary, listOf(west, east), GeoPoint(-37.815, -58.272)),
        )
    }

    @Test
    fun interiorHoleIsUnclassifiedRatherThanTheSurroundingSector() {
        val shell =
            listOf(
                GeoPoint(-37.82, -58.28),
                GeoPoint(-37.82, -58.27),
                GeoPoint(-37.81, -58.27),
                GeoPoint(-37.81, -58.28),
            )
        val hole =
            listOf(
                GeoPoint(-37.818, -58.278),
                GeoPoint(-37.817, -58.278),
                GeoPoint(-37.817, -58.277),
                GeoPoint(-37.818, -58.277),
            )
        val withHole =
            sector(
                "with-hole",
                requireNotNull(SectorGeometry.create(listOf(SectorPolygon(shell, listOf(hole))))),
            )
        assertEquals(
            SectorSelection.Sector(withHole.id),
            resolveSectorTap(boundary, listOf(withHole), GeoPoint(-37.819, -58.279)),
        )
        assertEquals(
            SectorSelection.Unclassified,
            resolveSectorTap(boundary, listOf(withHole), GeoPoint(-37.8175, -58.2775)),
        )
    }

    private fun sector(
        id: String,
        geometry: SectorGeometry,
    ): FieldSector =
        FieldSector(
            id = requireNotNull(SectorId.parse(id)),
            fieldId = fieldId,
            classification = SectorClassification.AGRICULTURAL,
            name = null,
            geometry = geometry,
            createdAt = at,
            modifiedAt = at,
        )
}
