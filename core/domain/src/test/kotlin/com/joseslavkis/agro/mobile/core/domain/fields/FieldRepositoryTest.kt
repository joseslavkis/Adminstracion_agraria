package com.joseslavkis.agro.mobile.core.domain.fields

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class FieldRepositoryTest {
    private val createdAt = Instant.parse("2026-12-26T12:00:00Z")

    @Test
    fun createRetryWithSameFieldIdAndValuesReturnsExistingField() {
        val originalAt = createdAt
        val first =
            assertIs<FieldSaveResult.Saved>(
                createField(
                    existing = null,
                    id = fieldId("field-1"),
                    values = values("Campo Sur", "10.5", true, false),
                    at = originalAt,
                ),
            ).field

        val retried =
            assertIs<FieldSaveResult.Saved>(
                createField(
                    existing = first,
                    id = fieldId("field-1"),
                    values = values("Campo Sur", "10,50", true, false),
                    at = originalAt.plusSeconds(120),
                ),
            ).field

        assertEquals(first, retried)
        assertEquals(originalAt, retried.createdAt)
        assertEquals(originalAt, retried.modifiedAt)
    }

    @Test
    fun createRejectsDifferentValuesForExistingFieldId() {
        val first =
            assertIs<FieldSaveResult.Saved>(
                createField(
                    existing = null,
                    id = fieldId("field-1"),
                    values = values("Campo Sur", "10.5", true, false),
                    at = createdAt,
                ),
            ).field

        val result =
            createField(
                existing = first,
                id = fieldId("field-1"),
                values = values("Otro campo", "10.5", true, false),
                at = createdAt.plusSeconds(120),
            )

        assertEquals(FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT), result)
    }

    @Test
    fun editUpdatesValuesPreservingIdentityAndCreationTimestamp() {
        val original =
            Field.create(
                id = fieldId("field-1"),
                values = values("Campo Sur", "10.5", true, false),
                at = createdAt,
            )
        val editedAt = createdAt.plusSeconds(300)

        val result =
            assertIs<FieldSaveResult.Saved>(
                editField(
                    existing = original,
                    id = original.id,
                    values = values("Campo Norte", "8,25", true, true),
                    at = editedAt,
                ),
            )

        assertEquals(original.id, result.field.id)
        assertEquals(original.createdAt, result.field.createdAt)
        assertEquals("Campo Norte", result.field.name.value)
        assertEquals(requireNotNull(Hectares.parse("8.25")), result.field.area)
        assertEquals(FieldClassification.MIXED, result.field.activities.classification)
        assertEquals(editedAt, result.field.modifiedAt)
    }

    @Test
    fun editRetryWithSameValuesLeavesFieldUnchanged() {
        val original =
            Field.create(
                id = fieldId("field-1"),
                values = values("Campo Sur", "10.5", true, false),
                at = createdAt,
            )

        val retried =
            assertIs<FieldSaveResult.Saved>(
                editField(
                    existing = original,
                    id = original.id,
                    values = values("Campo Sur", "10,50", true, false),
                    at = createdAt.plusSeconds(300),
                ),
            ).field

        assertEquals(original, retried)
        assertEquals(createdAt, retried.modifiedAt)
    }

    @Test
    fun editUnknownFieldIsRejected() {
        val result =
            editField(
                existing = null,
                id = fieldId("missing"),
                values = values("Campo", "1", true, false),
                at = createdAt,
            )

        assertEquals(FieldSaveResult.Rejected(FieldSaveRejection.NOT_FOUND), result)
    }

    private fun fieldId(raw: String): FieldId = requireNotNull(FieldId.parse(raw))

    private fun values(
        rawName: String,
        rawArea: String,
        agriculture: Boolean,
        livestock: Boolean,
    ): FieldValues =
        FieldValues(
            name = requireNotNull(FieldName.parse(rawName)),
            area = requireNotNull(Hectares.parse(rawArea)),
            activities = requireNotNull(FieldActivities.of(agriculture, livestock)),
        )
}
