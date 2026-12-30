package com.joseslavkis.agro.mobile.core.domain.fields

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class SectorValuesTest {
    @Test
    fun agriculturalFieldsAcceptAgriculturalAndNonProductiveSectors() {
        assertEquals(
            listOf(SectorClassification.AGRICULTURAL, SectorClassification.NON_PRODUCTIVE),
            SectorClassification.allowedFor(FieldActivities(agriculture = true, livestock = false)),
        )
    }

    @Test
    fun livestockFieldsAcceptLivestockAndNonProductiveSectors() {
        assertEquals(
            listOf(SectorClassification.LIVESTOCK, SectorClassification.NON_PRODUCTIVE),
            SectorClassification.allowedFor(FieldActivities(agriculture = false, livestock = true)),
        )
    }

    @Test
    fun mixedFieldsAcceptAllThreeSectorClassifications() {
        assertEquals(
            listOf(
                SectorClassification.AGRICULTURAL,
                SectorClassification.LIVESTOCK,
                SectorClassification.NON_PRODUCTIVE,
            ),
            SectorClassification.allowedFor(FieldActivities(agriculture = true, livestock = true)),
        )
    }

    @Test
    fun generatedIdentitiesRoundTripWithoutDependingOnNamesOrPositions() {
        val first = SectorId.generate()
        val second = SectorId.generate()

        assertNotEquals(first, second)
        assertEquals(first, SectorId.parse(first.value))
        assertEquals(second, SectorId.parse(second.value))
        assertNull(SectorId.parse(" \t "))
    }

    @Test
    fun namesAreOptionalAndNonBlankNamesAreTrimmed() {
        assertNull(SectorName.parse(""))
        assertNull(SectorName.parse(" \t "))
        assertEquals("Potrero norte", SectorName.parse(" Potrero norte ")?.value)
    }
}
