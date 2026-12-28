package com.joseslavkis.agro.mobile.core.domain.fields

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class IndependentDomainProbeTest {
    private val t0 = Instant.parse("2026-12-26T12:00:00.123456789Z")

    @Test
    fun exactHectareParsingRenderingAndScale() {
        val accepted =
            mapOf(
                "0,0001" to 1L,
                "0.0001" to 1L,
                "0,0010" to 10L,
                "0.1" to 1_000L,
                "1" to 10_000L,
                "12,50" to 125_000L,
                "12.3456" to 123_456L,
                "012.5000" to 125_000L,
                "922337203685477.5807" to Long.MAX_VALUE,
                "922337203685477.580" to 9_223_372_036_854_775_800L,
                " 7,25 " to 72_500L,
            )
        for ((raw, meters) in accepted) {
            val parsed = assertNotNull(Hectares.parse(raw), raw)
            assertEquals(meters, parsed.squareMeters, raw)
        }
        assertEquals(Hectares.parse("12,50"), Hectares.parse("12.50"))
        assertEquals(Hectares.parse("922337203685477,5807"), Hectares.parse("922337203685477.5807"))
        val rendered = listOf("0.0001", "0.1", "1", "12.3456", "999.9999", "922337203685477.5807")
        for (text in rendered) {
            val area = assertNotNull(Hectares.parse(text), text)
            assertEquals(text, area.toString())
            assertEquals(area, Hectares.fromSquareMeters(area.squareMeters))
        }
        assertEquals(Long.MAX_VALUE, Hectares.fromSquareMeters(Long.MAX_VALUE)?.squareMeters)
    }

    @Test
    fun rejectsZeroNegativeMalformedPrecisionAndOverflowAreas() {
        val invalid =
            listOf(
                "",
                " ",
                "\t",
                "0",
                "0,0",
                "0.0000",
                "0,00000",
                "-1",
                "-0.0001",
                "+1",
                "+0.5",
                "1e3",
                "1E3",
                "NaN",
                "Infinity",
                "abc",
                "1 000",
                "1.2.3",
                "1,2,3",
                "1,2.3",
                "1.2,3",
                "1..2",
                "1,,2",
                "5.",
                ",",
                ".",
                ",5.",
                "0,00001",
                "1.23456",
                "1,23450",
                "922337203685477.5808",
                "922337203685477.6",
                "9223372036854775",
                "9223372036854775807",
                "999999999999999999999999",
                "١",
                "１",
            )
        for (raw in invalid) assertNull(Hectares.parse(raw), raw)
        assertNull(Hectares.fromSquareMeters(0))
        assertNull(Hectares.fromSquareMeters(-1))
        assertNull(Hectares.fromSquareMeters(Long.MIN_VALUE))
    }

    @Test
    fun exactAreaSumAndOverflowProtection() {
        val half = assertNotNull(Hectares.parse("0,5"))
        val one = assertNotNull(Hectares.parse("1"))
        assertEquals(15_000L, (half + one).squareMeters)
        val smallest = assertNotNull(Hectares.parse("0.0001"))
        assertEquals(2L, (smallest + smallest).squareMeters)
        val max = assertNotNull(Hectares.parse("922337203685477.5807"))
        assertFailsWith<ArithmeticException> { max + assertNotNull(Hectares.parse("0,0001")) }
        assertFailsWith<ArithmeticException> { max + half }
    }

    @Test
    fun namesAreTrimmedAndBlankNamesRejected() {
        for (raw in listOf("", " ", "   ", "\t", "\n", " \t\n ", "\u00A0", "\u2003")) {
            assertNull(FieldName.parse(raw), raw)
        }
        assertEquals("Campo Norte", FieldName.parse("  Campo Norte  ")?.value)
        assertEquals("Lote  Sur", FieldName.parse("\u0009Lote  Sur\n")?.value)
    }

    @Test
    fun fieldIdsAreStableUniqueAndRejectBlank() {
        assertNull(FieldId.parse(""))
        assertNull(FieldId.parse(" \t\n"))
        val parsed = assertNotNull(FieldId.parse("field-1"))
        assertEquals("field-1", parsed.value)
        assertEquals(parsed, FieldId.parse("field-1"))
        val generated = List(1_000) { FieldId.generate() }
        assertEquals(1_000, generated.toSet().size)
        for (id in generated) assertNotNull(FieldId.parse(id.value))
    }

    @Test
    fun activitiesSupportExactlyThreeCombinations() {
        assertNull(FieldActivities.of(agriculture = false, livestock = false))
        assertFailsWith<IllegalArgumentException> { FieldActivities(agriculture = false, livestock = false) }
        assertEquals(FieldClassification.AGRICULTURAL, FieldActivities(true, false).classification)
        assertEquals(FieldClassification.LIVESTOCK, FieldActivities(false, true).classification)
        assertEquals(FieldClassification.MIXED, FieldActivities(true, true).classification)
        assertEquals(FieldClassification.MIXED, FieldActivities.of(true, true)?.classification)
    }

    @Test
    fun fieldLifecyclePreservesIdentityCreationAndMonotonicModification() {
        val id = assertNotNull(FieldId.parse("field-1"))
        val initial =
            FieldValues(
                name = assertNotNull(FieldName.parse("Lote Norte")),
                area = assertNotNull(Hectares.parse("10,25")),
                activities = assertNotNull(FieldActivities.of(true, false)),
            )
        val field = Field.create(id, initial, t0)
        assertEquals(id, field.id)
        assertEquals(t0, field.createdAt)
        assertEquals(t0, field.modifiedAt)
        assertFailsWith<IllegalArgumentException> {
            Field(
                id = id,
                name = initial.name,
                area = initial.area,
                activities = initial.activities,
                createdAt = t0,
                modifiedAt = t0.minusNanos(1),
            )
        }
        val editValues =
            FieldValues(
                name = assertNotNull(FieldName.parse("Lote Sur")),
                area = assertNotNull(Hectares.parse("20,5")),
                activities = assertNotNull(FieldActivities.of(false, true)),
            )
        val edited = field.edited(editValues, t0.plusSeconds(3_600))
        assertEquals(id, edited.id)
        assertEquals(t0, edited.createdAt)
        assertEquals(t0.plusSeconds(3_600), edited.modifiedAt)
        assertEquals(editValues.name, edited.name)
        assertEquals(editValues.area, edited.area)
        assertEquals(FieldClassification.LIVESTOCK, edited.activities.classification)
        val backwards = edited.edited(initial, t0.minusSeconds(60))
        assertEquals(id, backwards.id)
        assertEquals(t0, backwards.createdAt)
        assertEquals(t0.plusSeconds(3_600), backwards.modifiedAt)
        assertEquals(initial.name, backwards.name)
    }

    @Test
    fun pureCreateAndEditDecisionsAreIdempotentAndRejectConflicts() {
        val id = assertNotNull(FieldId.parse("field-1"))
        val v1 =
            FieldValues(
                name = assertNotNull(FieldName.parse("Norte")),
                area = assertNotNull(Hectares.parse("1,50")),
                activities = assertNotNull(FieldActivities.of(true, false)),
            )
        val created = assertNotNull(createField(null, id, v1, t0) as? FieldSaveResult.Saved).field
        assertEquals(t0, created.createdAt)
        assertEquals(t0, created.modifiedAt)
        val equivalent =
            FieldValues(
                name = assertNotNull(FieldName.parse(" Norte ")),
                area = assertNotNull(Hectares.parse("1.5000")),
                activities = assertNotNull(FieldActivities.of(true, false)),
            )
        assertEquals(FieldSaveResult.Saved(created), createField(created, id, equivalent, t0.plusSeconds(120)))
        val conflicts =
            listOf(
                v1.copy(name = assertNotNull(FieldName.parse("Otro"))),
                v1.copy(area = assertNotNull(Hectares.parse("1,5001"))),
                v1.copy(activities = assertNotNull(FieldActivities.of(true, true))),
                v1.copy(activities = assertNotNull(FieldActivities.of(false, true))),
            )
        for (conflictValues in conflicts) {
            assertEquals(
                FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT),
                createField(created, id, conflictValues, t0.plusSeconds(120)),
            )
        }
        val editAt = t0.plusSeconds(60)
        val v2 =
            FieldValues(
                name = assertNotNull(FieldName.parse("Sur")),
                area = assertNotNull(Hectares.parse("2,5")),
                activities = assertNotNull(FieldActivities.of(true, true)),
            )
        val edited = assertNotNull(editField(created, id, v2, editAt) as? FieldSaveResult.Saved).field
        assertEquals(created.id, edited.id)
        assertEquals(created.createdAt, edited.createdAt)
        assertEquals(editAt, edited.modifiedAt)
        assertEquals(v2, FieldValues(edited.name, edited.area, edited.activities))
        assertEquals(FieldSaveResult.Saved(edited), editField(edited, id, v2, t0.plusSeconds(600)))
        assertEquals(
            FieldSaveResult.Rejected(FieldSaveRejection.NOT_FOUND),
            editField(null, id, v2, editAt),
        )
        assertEquals(
            FieldSaveResult.Rejected(FieldSaveRejection.NOT_FOUND),
            editField(created, assertNotNull(FieldId.parse("other-id")), v2, editAt),
        )
    }
}
