package com.joseslavkis.agro.mobile.core.data.livestock

import com.joseslavkis.agro.mobile.core.data.fields.FieldBoundaryGeoJson
import com.joseslavkis.agro.mobile.core.data.fields.FieldEntity
import com.joseslavkis.agro.mobile.core.data.fields.storedInstant
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleOperationId
import com.joseslavkis.agro.mobile.core.domain.livestock.DailyLivestockDelta
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockCommand
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockEntry
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockLedgerRow
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockOperation
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockPlan
import com.joseslavkis.agro.mobile.core.domain.livestock.WholeFieldLivestockLocation
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate

internal fun FieldEntity.toLivestockField(): Field =
    Field(
        id = FieldId.parse(id) ?: error("Stored field id must not be blank"),
        name = FieldName.parse(name) ?: error("Stored field name must not be blank"),
        area =
            Hectares.fromSquareMeters(areaSquareMeters)
                ?: error("Stored field area must be positive"),
        activities =
            FieldActivities.of(agriculture, livestock)
                ?: error("Stored field must have at least one productive activity"),
        createdAt = storedInstant(createdAtSeconds, createdAtNanos),
        modifiedAt = storedInstant(modifiedAtSeconds, modifiedAtNanos),
        boundary =
            boundaryGeoJson?.let { raw ->
                FieldBoundaryGeoJson.decode(raw)
                    ?: error("Stored field boundary must be a valid WGS84 GeoJSON polygon")
            },
    )

internal fun LivestockEntryEntity.toDomain(): LivestockEntry =
    LivestockEntry(
        sectorId = requireNotNull(SectorId.parse(sectorId)),
        fieldId = requireNotNull(FieldId.parse(fieldId)),
        category = requireNotNull(CattleCategory.fromId(categoryId)),
        deltaHead = deltaHead,
    )

internal fun LivestockOperationEntity.toDomain(entries: List<LivestockEntryEntity>): LivestockOperation =
    LivestockOperation(
        id = requireNotNull(CattleOperationId.parse(id)),
        type =
            LivestockMovementType.fromStorageKey(kind)
                ?: error("Stored livestock movement type is invalid"),
        effectiveOn = LocalDate.ofEpochDay(effectiveOn),
        sequenceOrder = sequenceOrder,
        recordedAt = Instant.ofEpochSecond(recordedAtSeconds, recordedAtNanos.toLong()),
        observation = observation,
        correctsOperationId =
            correctsOperationId?.let { raw ->
                requireNotNull(CattleOperationId.parse(raw))
            },
        entries = entries.map(LivestockEntryEntity::toDomain),
    )

internal fun LedgerJoinRow.toDomain(): LivestockLedgerRow =
    LivestockLedgerRow(
        operationId = requireNotNull(CattleOperationId.parse(entry.operationId)),
        sectorId = requireNotNull(SectorId.parse(entry.sectorId)),
        category = requireNotNull(CattleCategory.fromId(entry.categoryId)),
        deltaHead = entry.deltaHead,
        effectiveOn = LocalDate.ofEpochDay(effectiveOn),
        sequenceOrder = sequenceOrder,
    )

internal fun DailyDeltaRow.toDomain(): DailyLivestockDelta =
    DailyLivestockDelta(day = LocalDate.ofEpochDay(epochDay), deltaHead = deltaHead)

internal fun LivestockPlan.toOperationEntity(
    digest: ByteArray,
    sequenceOrder: Long,
    recordedAt: Instant,
): LivestockOperationEntity =
    LivestockOperationEntity(
        id = operationId.value,
        kind = type.storageKey,
        effectiveOn = effectiveOn.toEpochDay(),
        sequenceOrder = sequenceOrder,
        recordedAtSeconds = recordedAt.epochSecond,
        recordedAtNanos = recordedAt.nano,
        observation = observation,
        correctsOperationId = correctsOperationId?.value,
        payloadDigest = digest,
    )

internal fun LivestockPlan.toEntryEntities(): List<LivestockEntryEntity> =
    entries.mapIndexed { index, entry ->
        LivestockEntryEntity(
            id = "${operationId.value}:$index",
            operationId = operationId.value,
            sectorId = entry.sectorId.value,
            fieldId = entry.fieldId.value,
            categoryId = entry.category.id,
            deltaHead = entry.deltaHead,
        )
    }

internal fun LivestockCommand.canonicalDigest(location: WholeFieldLivestockLocation? = null): ByteArray {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { output ->
        // Keep this framing stable so committed operations stay retryable across releases.
        output.writeFramed(requireNotNull(COMMAND_DIGEST_TAGS[javaClass]))
        output.writeLong(effectiveOn.toEpochDay())
        output.writeFramed(observation?.trim()?.takeIf(String::isNotEmpty).orEmpty())
        when (this) {
            is LivestockCommand.InitialLoad -> {
                output.writeFramed(sectorId.value)
                output.writeQuantities(quantities)
            }

            is LivestockCommand.Addition -> {
                output.writeFramed(sectorId.value)
                output.writeQuantities(quantities)
            }

            is LivestockCommand.Transfer -> {
                output.writeFramed(fromSectorId.value)
                output.writeFramed(toSectorId.value)
                output.writeQuantities(quantities)
            }

            is LivestockCommand.Reclassification -> {
                output.writeFramed(sectorId.value)
                output.writeFramed(fromCategory.id)
                output.writeFramed(toCategory.id)
                output.writeLong(head)
            }

            is LivestockCommand.Mortality -> {
                output.writeFramed(sectorId.value)
                output.writeQuantities(quantities)
            }

            is LivestockCommand.RecountCorrection -> {
                output.writeFramed(sectorId.value)
                output.writeQuantities(counted)
                output.writeFramed(correctsOperationId?.value.orEmpty())
            }

            is LivestockCommand.OperationCorrection -> {
                output.writeFramed(targetOperationId.value)
            }
        }
        if (location != null) {
            output.writeFramed("whole_field_v1")
            output.writeFramed(location.fieldId.value)
            output.writeFramed(location.name.value)
            val points = location.perimeter.vertices
            output.writeInt(points.size)
            for (point in points) {
                output.writeDouble(point.latitude)
                output.writeDouble(point.longitude)
            }
        }
    }
    return MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())
}

private fun DataOutputStream.writeFramed(value: String) {
    val bytes = value.toByteArray(Charsets.UTF_8)
    writeInt(bytes.size)
    write(bytes)
}

private val COMMAND_DIGEST_TAGS: Map<Class<*>, String> =
    mapOf(
        LivestockCommand.InitialLoad::class.java to "initial_load",
        LivestockCommand.Addition::class.java to "addition",
        LivestockCommand.Transfer::class.java to "transfer",
        LivestockCommand.Reclassification::class.java to "reclassification",
        LivestockCommand.Mortality::class.java to "mortality",
        LivestockCommand.RecountCorrection::class.java to "recount_correction",
        LivestockCommand.OperationCorrection::class.java to "operation_correction",
    )

private fun DataOutputStream.writeQuantities(quantities: Map<CattleCategory, Long>) {
    writeInt(quantities.size)
    quantities.entries.sortedBy { it.key.id }.forEach { (category, head) ->
        writeFramed(category.id)
        writeLong(head)
    }
}
