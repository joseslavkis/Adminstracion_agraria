package com.joseslavkis.agro.mobile.core.data.fields

import androidx.room.withTransaction
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.livestock.LivestockDao
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPartitionIssue
import com.joseslavkis.agro.mobile.core.domain.fields.SectorProblem
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.validateFieldSectors
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Clock
import java.time.Instant

class RoomSectorRepository(
    private val database: AgroDatabase,
    private val clock: Clock = Clock.systemUTC(),
) : SectorRepository {
    private val sectors = database.fieldSectorDao()
    private val fields = database.fieldDao()
    private val livestock = database.livestockDao()

    override fun sectors(fieldId: FieldId): Flow<List<FieldSector>> =
        sectors.sectors(fieldId.value).map { rows -> rows.map(FieldSectorEntity::toSector) }

    override fun sector(
        fieldId: FieldId,
        sectorId: SectorId,
    ): Flow<FieldSector?> =
        sectors.sector(sectorId.value).map { row ->
            row?.takeIf { it.fieldId == fieldId.value }?.toSector()
        }

    override suspend fun create(
        fieldId: FieldId,
        sector: FieldSector,
    ): SectorSaveResult =
        database.withTransaction {
            val field = field(fieldId) ?: return@withTransaction SectorSaveResult.FieldNotFound
            val current = sectors.findForField(fieldId.value).map(FieldSectorEntity::toSector)
            sectors.find(sector.id.value)?.let { existing ->
                return@withTransaction when {
                    existing.fieldId == fieldId.value && existing.toSector().sameContentAs(sector) -> {
                        SectorSaveResult.Saved(current)
                    }

                    existing.fieldId == fieldId.value -> {
                        SectorSaveResult.Rejected(
                            listOf(SectorPartitionIssue.Invalid(sector.id, SectorProblem.DUPLICATE_ID)),
                        )
                    }

                    else -> {
                        SectorSaveResult.Rejected(
                            listOf(SectorPartitionIssue.Invalid(sector.id, SectorProblem.WRONG_FIELD)),
                        )
                    }
                }
            }
            if (sector.fieldId != fieldId) {
                return@withTransaction SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(sector.id, SectorProblem.WRONG_FIELD)),
                )
            }
            val added = sector.canonicalForNew(clock.instant())
            when (val result = validate(field, current + added)) {
                is SectorSaveResult.Rejected -> {
                    result
                }

                is SectorSaveResult.Saved -> {
                    sectors.insert(added.toEntity())
                    SectorSaveResult.Saved(result.sectors)
                }

                else -> {
                    error("Unexpected save result")
                }
            }
        }

    override suspend fun edit(
        fieldId: FieldId,
        sector: FieldSector,
    ): SectorSaveResult =
        database.withTransaction {
            val field = field(fieldId) ?: return@withTransaction SectorSaveResult.FieldNotFound
            if (sector.fieldId != fieldId) {
                return@withTransaction SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(sector.id, SectorProblem.WRONG_FIELD)),
                )
            }
            val current = sectors.findForField(fieldId.value).map(FieldSectorEntity::toSector)
            val existing =
                current.singleOrNull { it.id == sector.id }
                    ?: return@withTransaction SectorSaveResult.SectorNotFound
            val edited = existing.edited(sector.classification, sector.name, sector.geometry, clock.instant())
            if (edited == existing) return@withTransaction SectorSaveResult.Saved(current)
            if (
                existing.classification == SectorClassification.LIVESTOCK &&
                edited.classification != SectorClassification.LIVESTOCK &&
                livestock.hasLivestockHistory(existing.id.value)
            ) {
                return@withTransaction SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(sector.id, SectorProblem.LIVESTOCK_HISTORY)),
                )
            }
            val proposed = current.map { if (it.id == edited.id) edited else it }
            when (val result = validate(field, proposed)) {
                is SectorSaveResult.Rejected -> {
                    result
                }

                is SectorSaveResult.Saved -> {
                    sectors.update(edited.toEntity()).requireOne()
                    SectorSaveResult.Saved(result.sectors)
                }

                else -> {
                    error("Unexpected save result")
                }
            }
        }

    override suspend fun delete(
        fieldId: FieldId,
        sectorId: SectorId,
    ): SectorSaveResult =
        database.withTransaction {
            field(fieldId) ?: return@withTransaction SectorSaveResult.FieldNotFound
            val current = sectors.findForField(fieldId.value).map(FieldSectorEntity::toSector)
            if (current.none { it.id == sectorId }) return@withTransaction SectorSaveResult.Saved(current)
            if (livestock.hasLivestockHistory(sectorId.value)) {
                return@withTransaction SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(sectorId, SectorProblem.LIVESTOCK_HISTORY)),
                )
            }
            sectors.delete(sectorId.value)
            SectorSaveResult.Saved(current.filterNot { it.id == sectorId })
        }

    override suspend fun replace(
        fieldId: FieldId,
        expected: List<FieldSector>,
        proposed: List<FieldSector>,
    ): SectorSaveResult =
        database.withTransaction {
            val field = field(fieldId) ?: return@withTransaction SectorSaveResult.FieldNotFound
            val current = sectors.findForField(fieldId.value).map(FieldSectorEntity::toSector)
            if (!current.matches(expected)) return@withTransaction SectorSaveResult.Stale
            if (proposed.any { it.fieldId != fieldId }) {
                return@withTransaction SectorSaveResult.Rejected(
                    proposed
                        .filter { it.fieldId != fieldId }
                        .map { SectorPartitionIssue.Invalid(it.id, SectorProblem.WRONG_FIELD) },
                )
            }
            val claimsForeignIdentity =
                proposed.any { candidate ->
                    current.none { it.id == candidate.id } && sectors.find(candidate.id.value) != null
                }
            if (claimsForeignIdentity) return@withTransaction SectorSaveResult.Stale
            val normalized =
                proposed.canonicalFor(current, clock.instant())
                    ?: return@withTransaction SectorSaveResult.Stale
            when (val result = validate(field, normalized)) {
                is SectorSaveResult.Rejected -> {
                    result
                }

                is SectorSaveResult.Saved -> {
                    val protectedIssues = livestock.livestockGuardIssues(current, normalized)
                    if (protectedIssues.isNotEmpty()) {
                        return@withTransaction SectorSaveResult.Rejected(protectedIssues)
                    }
                    saveDifference(current, normalized)
                    SectorSaveResult.Saved(result.sectors)
                }

                else -> {
                    error("Unexpected save result")
                }
            }
        }

    private suspend fun saveDifference(
        current: List<FieldSector>,
        proposed: List<FieldSector>,
    ) {
        val previousById = current.associateBy(FieldSector::id)
        val proposedIds = proposed.map(FieldSector::id).toSet()
        current.filterNot { it.id in proposedIds }.forEach { sectors.delete(it.id.value).requireOne() }
        proposed.forEach { sector ->
            val before = previousById[sector.id]
            when {
                before == null -> sectors.insert(sector.toEntity())
                before != sector -> sectors.update(sector.toEntity()).requireOne()
            }
        }
    }

    private fun validate(
        field: Field,
        sectors: List<FieldSector>,
    ): SectorSaveResult {
        val ordered = sectors.sortedWith(compareBy<FieldSector> { it.createdAt }.thenBy { it.id.value })
        val issues = validateFieldSectors(field, ordered)
        return if (issues.isEmpty()) SectorSaveResult.Saved(immutable(ordered)) else SectorSaveResult.Rejected(issues)
    }

    private suspend fun field(fieldId: FieldId): Field? = fields.find(fieldId.value)?.toField()
}

private suspend fun LivestockDao.hasLivestockHistory(id: String): Boolean = countEntriesForSectors(listOf(id)) > 0

private suspend fun LivestockDao.livestockGuardIssues(
    current: List<FieldSector>,
    proposed: List<FieldSector>,
): List<SectorPartitionIssue> {
    val proposedById = proposed.associateBy(FieldSector::id)
    val removed = current.filterNot { it.id in proposedById }.map(FieldSector::id)
    val reclassified =
        current
            .filter { before ->
                val after = proposedById[before.id]
                before.classification == SectorClassification.LIVESTOCK &&
                    after != null &&
                    after.classification != SectorClassification.LIVESTOCK
            }.map(FieldSector::id)
    return (removed + reclassified)
        .distinct()
        .mapNotNull { id ->
            if (hasLivestockHistory(id.value)) {
                SectorPartitionIssue.Invalid(id, SectorProblem.LIVESTOCK_HISTORY)
            } else {
                null
            }
        }
}

private fun FieldSector.sameContentAs(other: FieldSector): Boolean =
    fieldId == other.fieldId &&
        classification == other.classification &&
        name == other.name &&
        geometry == other.geometry

private fun FieldSector.canonicalForNew(at: Instant): FieldSector =
    FieldSector(
        id = id,
        fieldId = fieldId,
        classification = classification,
        name = name,
        geometry = geometry,
        createdAt = at,
        modifiedAt = at,
    )

private fun List<FieldSector>.matches(other: List<FieldSector>) = size == other.size && toSet() == other.toSet()

private fun List<FieldSector>.canonicalFor(
    current: List<FieldSector>,
    at: Instant,
): List<FieldSector>? {
    val previousById = current.associateBy(FieldSector::id)
    return map { candidate ->
        val before = previousById[candidate.id]
        when {
            before == null -> candidate.canonicalForNew(at)

            candidate.createdAt != before.createdAt -> return null

            candidate.classification == before.classification &&
                candidate.name == before.name &&
                candidate.geometry == before.geometry -> before

            else -> before.edited(candidate.classification, candidate.name, candidate.geometry, at)
        }
    }
}

private fun Int.requireOne() {
    check(this == 1) { "Stored field sector disappeared during a transaction" }
}

private fun <T> immutable(values: List<T>): List<T> = java.util.Collections.unmodifiableList(ArrayList(values))
