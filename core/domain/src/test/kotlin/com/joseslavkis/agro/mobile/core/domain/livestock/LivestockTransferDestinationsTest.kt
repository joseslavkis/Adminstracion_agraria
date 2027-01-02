package com.joseslavkis.agro.mobile.core.domain.livestock

import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LivestockTransferDestinationsTest {
    private val time = Instant.parse("2026-12-30T12:00:00Z")
    private val livestockOnly = FieldActivities(agriculture = false, livestock = true)
    private val mixed = FieldActivities(agriculture = true, livestock = true)
    private val agricultural = FieldActivities(agriculture = true, livestock = false)
    private val geometry =
        assertNotNull(
            SectorGeometry.create(
                listOf(
                    SectorPolygon(
                        listOf(
                            GeoPoint(0.0, 0.0),
                            GeoPoint(0.0, 0.001),
                            GeoPoint(0.001, 0.001),
                            GeoPoint(0.001, 0.0),
                        ),
                    ),
                ),
            ),
        )

    @Test
    fun eligibleLivestockSectorsReturnsOnlyLivestockSectorsOfTheField() {
        val pasture = sector("north", "pasture", SectorClassification.LIVESTOCK)
        val lot = sector("north", "lot", SectorClassification.AGRICULTURAL)
        val lagoon = sector("north", "lagoon", SectorClassification.NON_PRODUCTIVE)
        val foreign = sector("south", "foreign", SectorClassification.LIVESTOCK)
        val sectors = listOf(lot, pasture, foreign, lagoon)

        assertEquals(listOf(pasture), eligibleLivestockSectors(field("north", livestockOnly), sectors))
        assertEquals(listOf(pasture), eligibleLivestockSectors(field("north", mixed), sectors))
        assertEquals(emptyList(), eligibleLivestockSectors(field("north", agricultural), sectors))
        assertEquals(emptyList(), eligibleLivestockSectors(field("north", livestockOnly), emptyList()))
    }

    @Test
    fun originSectorExcludedFromSameFieldSectorsAndNonLivestockSiblingsIgnored() {
        val originField = field("origin", mixed)
        val origin = sector("origin", "origin-livestock", SectorClassification.LIVESTOCK)
        val later = sector("origin", "north-pasture", SectorClassification.LIVESTOCK, time.plusSeconds(60))
        val first = sector("origin", "south-pasture", SectorClassification.LIVESTOCK)
        val lot = sector("origin", "lot", SectorClassification.AGRICULTURAL)
        val lagoon = sector("origin", "lagoon", SectorClassification.NON_PRODUCTIVE)

        val options =
            transferDestinationOptions(
                originSector = origin,
                fields = listOf(originField),
                allSectors = listOf(origin, later, lot, first, lagoon),
            )

        assertEquals(listOf(later, first), options.sameFieldSectors)
        assertTrue(options.canTransferWithinField)
        assertFalse(options.canTransferToOtherField)
        assertTrue(options.hasAnyDestination)
        assertTrue(options.otherFieldOptions.isEmpty())
    }

    @Test
    fun singleOriginLivestockSectorLeavesNoWithinFieldDestination() {
        val originField = field("origin", mixed)
        val origin = sector("origin", "origin-livestock", SectorClassification.LIVESTOCK)
        val lot = sector("origin", "lot", SectorClassification.AGRICULTURAL)

        val options =
            transferDestinationOptions(
                originSector = origin,
                fields = listOf(originField),
                allSectors = listOf(origin, lot),
            )

        assertTrue(options.sameFieldSectors.isEmpty())
        assertFalse(options.canTransferWithinField)
        assertFalse(options.canTransferToOtherField)
        assertFalse(options.hasAnyDestination)
    }

    @Test
    fun otherFieldsWithoutEligibleLivestockSectorsProduceNoDestination() {
        val originField = field("origin", livestockOnly)
        val origin = sector("origin", "origin-livestock", SectorClassification.LIVESTOCK)
        val agriculturalField = field("agriculture", agricultural)
        val agriculturalSector = sector("agriculture", "lot", SectorClassification.AGRICULTURAL)
        val lagoonField = field("livestock-without-pasture", livestockOnly)
        val lagoon = sector("livestock-without-pasture", "lagoon", SectorClassification.NON_PRODUCTIVE)
        val emptyField = field("empty", livestockOnly)

        val options =
            transferDestinationOptions(
                originSector = origin,
                fields = listOf(originField, agriculturalField, lagoonField, emptyField),
                allSectors = listOf(origin, agriculturalSector, lagoon),
            )

        assertTrue(options.sameFieldSectors.isEmpty())
        assertTrue(options.otherFieldOptions.isEmpty())
        assertFalse(options.canTransferWithinField)
        assertFalse(options.canTransferToOtherField)
        assertFalse(options.hasAnyDestination)
    }

    @Test
    fun wholeFieldDestinationRequiresExclusiveLivestockBoundaryAndNoActiveSectors() {
        val originField = field("origin", livestockOnly)
        val origin = sector("origin", "origin-pasture", SectorClassification.LIVESTOCK)
        val boundary = assertNotNull(FieldBoundary.create(geometry.polygons.single().shell))
        val whole = field("whole", livestockOnly).copy(boundary = boundary)
        val mixedField = field("mixed", mixed).copy(boundary = boundary)
        val crop = field("crop", agricultural).copy(boundary = boundary)
        val covered = field("covered", livestockOnly).copy(boundary = boundary)
        val archived = sector("whole", "archived", SectorClassification.LIVESTOCK).copy(archived = true)
        val lagoon = sector("covered", "lagoon", SectorClassification.NON_PRODUCTIVE)

        val options =
            transferDestinationOptions(
                origin,
                listOf(originField, whole, mixedField, crop, covered),
                listOf(origin, archived, lagoon),
            )

        assertTrue(options.canTransferToOtherField)
        assertEquals(listOf(whole), options.otherFieldOptions.map { it.field })
        val destination = options.otherFieldOptions.single()
        assertTrue(destination.sectors.isEmpty())
    }

    @Test
    fun originFieldMustBeLivestockCapableForAnyDestination() {
        val originField = field("origin", agricultural)
        val origin = sector("origin", "origin-livestock", SectorClassification.LIVESTOCK)
        val mixedField = field("mixed", mixed)
        val sibling = sector("origin", "sibling", SectorClassification.LIVESTOCK)
        val pasture = sector("mixed", "pasture", SectorClassification.LIVESTOCK)

        val options =
            transferDestinationOptions(
                originSector = origin,
                fields = listOf(originField, mixedField),
                allSectors = listOf(origin, sibling, pasture),
            )

        assertTrue(options.sameFieldSectors.isEmpty())
        assertTrue(options.otherFieldOptions.isEmpty())
        assertFalse(options.hasAnyDestination)
    }

    @Test
    fun crossFieldOptionsIncludeEligibleLivestockFieldsInInputOrder() {
        val originField = field("origin", mixed)
        val origin = sector("origin", "origin-pasture", SectorClassification.LIVESTOCK)
        val agriculturalField = field("agriculture", agricultural)
        val mixedField = field("mixed", mixed)
        val livestockField = field("livestock", livestockOnly)
        val lagoonField = field("lagoon-field", livestockOnly)
        val noSectorField = field("no-sectors", mixed)

        val mixedPastureFirst = sector("mixed", "mixed-pasture-1", SectorClassification.LIVESTOCK, time.plusSeconds(5))
        val mixedLot = sector("mixed", "mixed-lot", SectorClassification.AGRICULTURAL)
        val mixedPastureSecond = sector("mixed", "mixed-pasture-2", SectorClassification.LIVESTOCK)
        val agriculturalLot = sector("agriculture", "agriculture-lot", SectorClassification.AGRICULTURAL)
        val livestockLagoon = sector("livestock", "livestock-lagoon", SectorClassification.NON_PRODUCTIVE)
        val livestockPasture = sector("livestock", "livestock-pasture", SectorClassification.LIVESTOCK)
        val lagoon = sector("lagoon-field", "lagoon", SectorClassification.NON_PRODUCTIVE)

        val allSectors =
            listOf(
                mixedLot,
                mixedPastureFirst,
                agriculturalLot,
                livestockPasture,
                mixedPastureSecond,
                origin,
                livestockLagoon,
                lagoon,
            )
        val fields =
            listOf(originField, agriculturalField, mixedField, lagoonField, livestockField, noSectorField)

        val options =
            transferDestinationOptions(
                originSector = origin,
                fields = fields,
                allSectors = allSectors,
            )

        assertEquals(
            listOf(
                TransferFieldOption(mixedField, listOf(mixedPastureFirst, mixedPastureSecond)),
                TransferFieldOption(livestockField, listOf(livestockPasture)),
            ),
            options.otherFieldOptions,
        )
        assertTrue(options.sameFieldSectors.isEmpty())
        assertFalse(options.canTransferWithinField)
        assertTrue(options.canTransferToOtherField)
        assertTrue(options.hasAnyDestination)
        val destinationSectors = options.otherFieldOptions.flatMap { it.sectors }
        assertEquals(destinationSectors, destinationSectors.distinct())
    }

    @Test
    fun transferFieldOptionRejectsIneligibleContents() {
        val livestockField = field("livestock", livestockOnly)
        val pasture = sector("livestock", "pasture", SectorClassification.LIVESTOCK)
        val lot = sector("livestock", "lot", SectorClassification.AGRICULTURAL)
        val foreign = sector("other", "foreign", SectorClassification.LIVESTOCK)

        assertFailsWith<IllegalArgumentException> {
            TransferFieldOption(field("agriculture", agricultural), listOf(lot))
        }
        assertFailsWith<IllegalArgumentException> { TransferFieldOption(livestockField, emptyList()) }
        assertFailsWith<IllegalArgumentException> { TransferFieldOption(livestockField, listOf(pasture, lot)) }
        assertFailsWith<IllegalArgumentException> { TransferFieldOption(livestockField, listOf(foreign)) }
    }

    private fun field(
        id: String,
        activities: FieldActivities,
    ): Field =
        Field.create(
            assertNotNull(FieldId.parse(id)),
            FieldValues(
                assertNotNull(FieldName.parse("Field $id")),
                assertNotNull(Hectares.parse("10")),
                activities,
            ),
            time,
        )

    private fun sector(
        fieldId: String,
        id: String,
        classification: SectorClassification,
        createdAt: Instant = time,
    ): FieldSector =
        FieldSector(
            id = assertNotNull(SectorId.parse(id)),
            fieldId = assertNotNull(FieldId.parse(fieldId)),
            classification = classification,
            name = null,
            geometry = geometry,
            createdAt = createdAt,
            modifiedAt = createdAt,
        )
}
