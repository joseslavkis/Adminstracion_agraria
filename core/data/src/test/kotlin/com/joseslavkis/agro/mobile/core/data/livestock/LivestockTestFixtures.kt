package com.joseslavkis.agro.mobile.core.data.livestock

import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.fields.FieldEntity
import com.joseslavkis.agro.mobile.core.data.fields.FieldSectorEntity
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import java.time.Instant

internal const val LIVESTOCK_GEOMETRY =
    """{"type":"Polygon","coordinates":[""" +
        """[[-58.28,-37.82],[-58.27,-37.82],[-58.27,-37.81],[-58.28,-37.82]]]}"""

private val RECORDED_AT = Instant.parse("2026-12-30T12:00:00.123456789Z")

internal fun operationEntity(
    id: String,
    epochDay: Long,
    sequenceOrder: Long,
    kind: LivestockMovementType = LivestockMovementType.ADDITION,
): LivestockOperationEntity =
    LivestockOperationEntity(
        id = id,
        kind = kind.storageKey,
        effectiveOn = epochDay,
        sequenceOrder = sequenceOrder,
        recordedAtSeconds = RECORDED_AT.epochSecond,
        recordedAtNanos = RECORDED_AT.nano,
        observation = null,
        correctsOperationId = null,
        payloadDigest = "digest-$id".toByteArray(),
    )

internal data class EntryDraft(
    val sectorId: String,
    val fieldId: String,
    val category: CattleCategory,
    val deltaHead: Long,
)

internal fun entriesEntity(
    operationId: String,
    vararg entries: EntryDraft,
): List<LivestockEntryEntity> =
    entries.mapIndexed { index, entry ->
        LivestockEntryEntity(
            id = "$operationId:$index",
            operationId = operationId,
            sectorId = entry.sectorId,
            fieldId = entry.fieldId,
            categoryId = entry.category.id,
            deltaHead = entry.deltaHead,
        )
    }

internal fun fieldEntity(
    id: String,
    livestock: Boolean = true,
): FieldEntity =
    FieldEntity(
        id = id,
        name = "Campo $id",
        areaSquareMeters = 900_000L,
        agriculture = true,
        livestock = livestock,
        createdAtSeconds = 1_700_000_000L,
        createdAtNanos = 123,
        modifiedAtSeconds = 1_700_000_000L,
        modifiedAtNanos = 123,
        boundaryGeoJson = null,
    )

internal fun sectorEntity(
    id: String,
    fieldId: String,
    classification: String = "LIVESTOCK",
    name: String? = null,
): FieldSectorEntity =
    FieldSectorEntity(
        id = id,
        fieldId = fieldId,
        classification = classification,
        name = name,
        geometryGeoJson = LIVESTOCK_GEOMETRY,
        createdAtSeconds = 1_700_000_000L,
        createdAtNanos = 123,
        modifiedAtSeconds = 1_700_000_000L,
        modifiedAtNanos = 123,
    )

internal suspend fun insertField(
    database: AgroDatabase,
    id: String,
    livestock: Boolean = true,
) {
    database.fieldDao().insert(fieldEntity(id, livestock))
}

internal suspend fun insertSector(
    database: AgroDatabase,
    id: String,
    fieldId: String,
    classification: String = "LIVESTOCK",
    name: String? = null,
) {
    database.fieldSectorDao().insert(sectorEntity(id, fieldId, classification, name))
}

internal suspend fun insertOperationWithEntries(
    database: AgroDatabase,
    operation: LivestockOperationEntity,
    entries: List<LivestockEntryEntity>,
) {
    database.livestockDao().insertOperation(operation)
    if (entries.isNotEmpty()) database.livestockDao().insertEntries(entries)
}
