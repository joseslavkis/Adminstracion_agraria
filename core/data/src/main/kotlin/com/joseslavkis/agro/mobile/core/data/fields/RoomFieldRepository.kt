package com.joseslavkis.agro.mobile.core.data.fields

import androidx.room.withTransaction
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldEditWithBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveRejection
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.clearFieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.createField
import com.joseslavkis.agro.mobile.core.domain.fields.editField
import com.joseslavkis.agro.mobile.core.domain.fields.editFieldWithBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.setFieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.validateFieldSectors
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Clock
import java.time.Instant

/**
 * Room-backed [FieldRepository]. [Instant] timestamps persist losslessly as epoch seconds and
 * nanoseconds; writes execute the domain decision and persistence in one transaction.
 */
@Suppress("TooManyFunctions") // Implements the optional atomic edit capability alongside the base repository contract.
class RoomFieldRepository(
    private val database: AgroDatabase,
    private val clock: Clock = Clock.systemUTC(),
) : FieldRepository,
    FieldEditWithBoundary {
    private val dao = database.fieldDao()
    private val sectorDao = database.fieldSectorDao()
    private val livestock = database.livestockDao()

    override fun fields(): Flow<List<Field>> = dao.fields().map { rows -> rows.map(FieldEntity::toField) }

    override fun field(id: FieldId): Flow<Field?> = dao.field(id.value).map { it?.toField() }

    override fun count(): Flow<Int> = dao.count()

    override fun totalArea(): Flow<Hectares?> =
        dao.totalAreaSquareMeters().map { total ->
            total?.let { squareMeters ->
                Hectares.fromSquareMeters(squareMeters)
                    ?: error("Stored total field area must be positive")
            }
        }

    override suspend fun create(
        id: FieldId,
        values: FieldValues,
        boundary: FieldBoundary?,
    ): FieldSaveResult =
        database.withTransaction {
            val existing = dao.find(id.value)?.toField()
            when (val result = createField(existing, id, values, clock.instant(), boundary)) {
                is FieldSaveResult.Saved -> {
                    if (existing == null) dao.insert(result.field.toEntity())
                    result
                }

                is FieldSaveResult.Rejected -> {
                    result
                }
            }
        }

    override suspend fun edit(
        id: FieldId,
        values: FieldValues,
    ): FieldSaveResult =
        database.withTransaction {
            val existing = dao.find(id.value)?.toField()
            when (val result = editField(existing, id, values, clock.instant())) {
                is FieldSaveResult.Saved -> saveChanged(existing, result)
                is FieldSaveResult.Rejected -> result
            }
        }

    override suspend fun editWithBoundary(
        id: FieldId,
        values: FieldValues,
        boundary: FieldBoundary?,
    ): FieldSaveResult =
        database.withTransaction {
            val existing = dao.find(id.value)?.toField()
            when (val result = editFieldWithBoundary(existing, id, values, boundary, clock.instant())) {
                is FieldSaveResult.Saved -> saveChanged(existing, result)
                is FieldSaveResult.Rejected -> result
            }
        }

    override suspend fun setBoundary(
        id: FieldId,
        boundary: FieldBoundary,
    ): FieldSaveResult =
        database.withTransaction {
            val existing = dao.find(id.value)?.toField()
            val result = setFieldBoundary(existing, id, boundary, clock.instant())
            if (result is FieldSaveResult.Saved) saveChanged(existing, result) else result
        }

    override suspend fun clearBoundary(id: FieldId): FieldSaveResult =
        database.withTransaction {
            val existing = dao.find(id.value)?.toField()
            val result = clearFieldBoundary(existing, id, clock.instant())
            if (result is FieldSaveResult.Saved) saveChanged(existing, result) else result
        }

    private suspend fun saveChanged(
        existing: Field?,
        result: FieldSaveResult.Saved,
    ): FieldSaveResult {
        val fieldChanged =
            existing != null &&
                (existing.activities != result.field.activities || existing.boundary != result.field.boundary)
        return when {
            existing == null || result.field == existing -> {
                result
            }

            fieldChanged && !sectorsRemainCompatible(result.field) -> {
                FieldSaveResult.Rejected(FieldSaveRejection.INCOMPATIBLE_SECTORS)
            }

            existing.activities.livestock &&
                !result.field.activities.livestock &&
                livestock.countEntriesForField(result.field.id.value) > 0 -> {
                FieldSaveResult.Rejected(FieldSaveRejection.INCOMPATIBLE_SECTORS)
            }

            dao.update(result.field.toEntity()) == 1 -> {
                result
            }

            else -> {
                rejectedNotFound()
            }
        }
    }

    private suspend fun sectorsRemainCompatible(field: Field): Boolean {
        val sectors = sectorDao.findForField(field.id.value).map(FieldSectorEntity::toSector)
        return sectors.isEmpty() || validateFieldSectors(field, sectors).isEmpty()
    }

    private fun rejectedNotFound(): FieldSaveResult = FieldSaveResult.Rejected(FieldSaveRejection.NOT_FOUND)
}

internal fun FieldEntity.toField(): Field =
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

private fun Field.toEntity(): FieldEntity =
    FieldEntity(
        id = id.value,
        name = name.value,
        areaSquareMeters = area.squareMeters,
        agriculture = activities.agriculture,
        livestock = activities.livestock,
        createdAtSeconds = createdAt.epochSecond,
        createdAtNanos = createdAt.nano,
        modifiedAtSeconds = modifiedAt.epochSecond,
        modifiedAtNanos = modifiedAt.nano,
        boundaryGeoJson = boundary?.let(FieldBoundaryGeoJson::encode),
    )

internal fun storedInstant(
    seconds: Long,
    nanos: Int,
): Instant {
    require(nanos in 0..MAX_NANOS) { "Stored timestamp nanoseconds are out of range" }
    return Instant.ofEpochSecond(seconds, nanos.toLong())
}

private const val MAX_NANOS = 999_999_999
