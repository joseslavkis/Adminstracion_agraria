package com.joseslavkis.agro.mobile.core.domain.fields

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class FieldTest {
    private val createdAt = Instant.parse("2026-12-26T12:00:00Z")

    @Test
    fun supportsAgriculturalLivestockAndMixedFields() {
        val cases =
            listOf(
                Triple(activities(agriculture = true, livestock = false), FieldClassification.AGRICULTURAL, "field-1"),
                Triple(activities(agriculture = false, livestock = true), FieldClassification.LIVESTOCK, "field-2"),
                Triple(activities(agriculture = true, livestock = true), FieldClassification.MIXED, "field-3"),
            )

        for ((fieldActivities, classification, rawId) in cases) {
            val field =
                Field.create(
                    id = fieldId(rawId),
                    values = FieldValues(name("Campo $rawId"), area("1,5"), fieldActivities),
                    at = createdAt,
                )

            assertEquals(classification, field.activities.classification)
            assertEquals(fieldActivities, field.activities)
            assertEquals(createdAt, field.createdAt)
            assertEquals(createdAt, field.modifiedAt)
        }
    }

    @Test
    fun rejectsBlankNamesAndTrimsValidNames() {
        for (raw in listOf("", " ", "   ", "\t", "\n", " \t\n ")) {
            assertNull(FieldName.parse(raw))
        }

        assertEquals("Campo Norte", requireNotNull(FieldName.parse("  Campo Norte  ")).value)
    }

    @Test
    fun rejectsZeroNegativeAndMalformedAreas() {
        val invalid =
            listOf(
                "",
                " ",
                "0",
                "0,0",
                "0.0000",
                "-1",
                "-0.5",
                "+1",
                "1.2.3",
                "1,2.3",
                "1e3",
                "abc",
                "5,",
                "5.",
                ".",
                ",",
            )

        for (raw in invalid) {
            assertNull(Hectares.parse(raw), raw)
        }
    }

    @Test
    fun acceptsExactDecimalHectaresWithCommaOrDotAndFourDecimalScale() {
        val decimal = requireNotNull(Hectares.parse("12,50"))
        assertEquals(125_000L, decimal.squareMeters)
        assertEquals(decimal, Hectares.parse("12.50"))
        assertEquals(decimal, Hectares.parse("012.5000"))
        assertEquals("12.5", decimal.toString())

        val smallest = requireNotNull(Hectares.parse("0,0001"))
        assertEquals(1L, smallest.squareMeters)
        assertEquals("0.0001", smallest.toString())
        assertEquals(smallest, Hectares.fromSquareMeters(1))
        assertEquals(decimal, Hectares.fromSquareMeters(125_000))
        assertNull(Hectares.fromSquareMeters(0))
        assertNull(Hectares.fromSquareMeters(-1))
        assertEquals(5_000L, requireNotNull(Hectares.parse(",5")).squareMeters)

        assertNull(Hectares.parse("0.00001"))
        assertNull(Hectares.parse("1,23456"))
        assertNull(Hectares.parse("1.23450"))
    }

    @Test
    fun rejectsAreaOverflowAndProtectsTotalAreaSum() {
        val max = requireNotNull(Hectares.parse("922337203685477.5807"))
        assertEquals(Long.MAX_VALUE, max.squareMeters)
        assertNull(Hectares.parse("922337203685477.5808"))
        assertNull(Hectares.parse("999999999999999999999"))

        val smallest = requireNotNull(Hectares.parse("0.0001"))
        assertFailsWith<ArithmeticException> { max + smallest }
        val oneAndHalf = requireNotNull(Hectares.parse("1")) + requireNotNull(Hectares.parse("0.5"))
        assertEquals(requireNotNull(Hectares.parse("1.5")), oneAndHalf)
    }

    @Test
    fun requiresAtLeastOneProductiveActivity() {
        assertNull(FieldActivities.of(agriculture = false, livestock = false))
    }

    @Test
    fun editPreservesIdentityAndCreationTimestamp() {
        val original =
            Field.create(
                id = fieldId("field-1"),
                values = FieldValues(name("Lote Sur"), area("10,25"), activities(true, false)),
                at = createdAt,
            )
        val editedAt = createdAt.plusSeconds(3_600)

        val edited =
            original.edited(
                FieldValues(name("Lote Norte"), area("7.5"), activities(true, true)),
                editedAt,
            )

        assertEquals(original.id, edited.id)
        assertEquals(original.createdAt, edited.createdAt)
        assertEquals("Lote Norte", edited.name.value)
        assertEquals(requireNotNull(Hectares.parse("7.5")), edited.area)
        assertEquals(FieldClassification.MIXED, edited.activities.classification)
        assertEquals(editedAt, edited.modifiedAt)
    }

    @Test
    fun fieldRejectsModificationBeforeCreation() {
        assertFailsWith<IllegalArgumentException> {
            Field(
                id = fieldId("field-1"),
                name = name("Campo"),
                area = area("1"),
                activities = activities(true, false),
                createdAt = createdAt,
                modifiedAt = createdAt.minusSeconds(1),
            )
        }
    }

    @Test
    fun editNeverMovesModificationTimestampBackwards() {
        val original =
            Field.create(
                id = fieldId("field-1"),
                values = FieldValues(name("Campo"), area("1"), activities(true, false)),
                at = createdAt,
            )

        val edited =
            original.edited(
                FieldValues(name("Campo editado"), area("2"), activities(false, true)),
                createdAt.minusSeconds(60),
            )

        assertEquals(createdAt, edited.modifiedAt)
    }

    private fun fieldId(raw: String): FieldId = requireNotNull(FieldId.parse(raw))

    private fun name(raw: String): FieldName = requireNotNull(FieldName.parse(raw))

    private fun area(raw: String): Hectares = requireNotNull(Hectares.parse(raw))

    private fun activities(
        agriculture: Boolean,
        livestock: Boolean,
    ): FieldActivities = requireNotNull(FieldActivities.of(agriculture, livestock))
}
