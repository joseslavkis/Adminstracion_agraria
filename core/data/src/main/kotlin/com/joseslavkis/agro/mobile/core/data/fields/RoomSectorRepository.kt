package com.joseslavkis.agro.mobile.core.data.fields

import androidx.room.withTransaction
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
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

@Suppress("TooManyFunctions") // Cohesive sector persistence contract sharing transaction helpers.
class RoomSectorRepository(
    private val database: AgroDatabase,
    private val clock: Clock = Clock.systemUTC(),
) : SectorRepository {
    private val sectors = database.fieldSectorDao()
    private val fields = database.fieldDao()
    private val livestock = database.livestockDao()

    override fun sectors(fieldId: FieldId): Flow<List<FieldSector>> =
        sectors.sectors(fieldId.value).map { rows -> rows.map(FieldSectorEntity::toSector) }

    override fun archivedSectors(fieldId: FieldId): Flow<List<FieldSector>> =
        sectors.archivedSectors(fieldId.value).map { rows -> rows.map(FieldSectorEntity::toSector) }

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
            val storedActive = activeSectors(fieldId)
            sectors.find(sector.id.value)?.let { existing ->
                val stored = existing.toSector()
                return@withTransaction when {
                    existing.fieldId == fieldId.value && !stored.archived && stored.sameContentAs(sector) -> {
                        SectorSaveResult.Saved(immutable(storedActive))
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
            when (val result = validate(field, storedActive + added)) {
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
            val storedActive = activeSectors(fieldId)
            val existing =
                storedActive.singleOrNull { it.id == sector.id }
                    ?: return@withTransaction SectorSaveResult.SectorNotFound
            val edited = existing.edited(sector.classification, sector.name, sector.geometry, clock.instant())
            if (edited == existing) return@withTransaction SectorSaveResult.Saved(immutable(storedActive))
            if (losesLivestockWithHistory(existing.classification, edited.classification) && hasEntries(existing.id)) {
                return@withTransaction SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(existing.id, SectorProblem.LIVESTOCK_HISTORY)),
                )
            }
            val proposedActive = storedActive.map { if (it.id == edited.id) edited else it }
            when (val result = validate(field, proposedActive)) {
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
            val storedActive = activeSectors(fieldId)
            if (storedActive.none { it.id == sectorId }) {
                return@withTransaction SectorSaveResult.Saved(immutable(storedActive))
            }
            if (hasEntries(sectorId)) {
                return@withTransaction SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(sectorId, SectorProblem.LIVESTOCK_HISTORY)),
                )
            }
            sectors.delete(sectorId.value)
            SectorSaveResult.Saved(immutable(storedActive.filterNot { it.id == sectorId }))
        }

    override suspend fun archive(
        fieldId: FieldId,
        sectorId: SectorId,
    ): SectorSaveResult =
        database.withTransaction {
            field(fieldId) ?: return@withTransaction SectorSaveResult.FieldNotFound
            val storedAll = allSectors(fieldId)
            val target =
                storedAll.singleOrNull { it.id == sectorId }
                    ?: return@withTransaction SectorSaveResult.SectorNotFound
            val storedActive = storedAll.filterNot { it.archived }
            if (target.archived) return@withTransaction SectorSaveResult.Saved(immutable(storedActive))
            if (livestock.headSumForSector(sectorId.value) != 0L) {
                return@withTransaction SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(sectorId, SectorProblem.LIVESTOCK_HEAD_REMAINING)),
                )
            }
            sectors.update(target.copy(archived = true).toEntity()).requireOne()
            SectorSaveResult.Saved(immutable(storedActive.filterNot { it.id == sectorId }))
        }

    override suspend fun replace(
        fieldId: FieldId,
        expected: List<FieldSector>,
        proposed: List<FieldSector>,
    ): SectorSaveResult =
        database.withTransaction {
            val field = field(fieldId) ?: return@withTransaction SectorSaveResult.FieldNotFound
            val storedActive = activeSectors(fieldId)
            val precondition = replacePrecondition(fieldId, storedActive, expected, proposed)
            if (precondition != null) return@withTransaction precondition
            val removedActive = storedActive.filter { old -> proposed.none { it.id == old.id } }
            val toArchive = removedActive.filter { hasEntries(it.id) }
            val headIssues = headRemainingIssues(toArchive)
            if (headIssues.isNotEmpty()) return@withTransaction SectorSaveResult.Rejected(headIssues)
            val historyIssues = reclassificationHistoryIssues(storedActive, proposed)
            if (historyIssues.isNotEmpty()) return@withTransaction SectorSaveResult.Rejected(historyIssues)
            val normalized =
                proposed.canonicalFor(storedActive, clock.instant())
                    ?: return@withTransaction SectorSaveResult.Stale
            when (val result = validate(field, normalized)) {
                is SectorSaveResult.Rejected -> {
                    result
                }

                is SectorSaveResult.Saved -> {
                    persistReplacement(storedActive, toArchive, normalized)
                    SectorSaveResult.Saved(result.sectors)
                }

                else -> {
                    error("Unexpected save result")
                }
            }
        }

    override suspend fun deleteArchived(
        fieldId: FieldId,
        sectorId: SectorId,
    ): SectorSaveResult =
        database.withTransaction {
            field(fieldId) ?: return@withTransaction SectorSaveResult.FieldNotFound
            val target = sectors.find(sectorId.value)
            if (target == null || target.fieldId != fieldId.value || !target.archived) {
                return@withTransaction SectorSaveResult.SectorNotFound
            }
            if (hasEntries(sectorId)) {
                return@withTransaction SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(sectorId, SectorProblem.LIVESTOCK_HISTORY)),
                )
            }
            sectors.delete(sectorId.value).requireOne()
            SectorSaveResult.Saved(immutable(activeSectors(fieldId)))
        }

    private suspend fun replacePrecondition(
        fieldId: FieldId,
        storedActive: List<FieldSector>,
        expected: List<FieldSector>,
        proposed: List<FieldSector>,
    ): SectorSaveResult? {
        if (!storedActive.matches(expected)) return SectorSaveResult.Stale
        val wrongField = proposed.filter { it.fieldId != fieldId }
        val claimsForeignIdentity =
            proposed.any { candidate ->
                storedActive.none { it.id == candidate.id } && sectors.find(candidate.id.value) != null
            }
        return when {
            wrongField.isNotEmpty() -> {
                SectorSaveResult.Rejected(
                    wrongField.map { SectorPartitionIssue.Invalid(it.id, SectorProblem.WRONG_FIELD) },
                )
            }

            claimsForeignIdentity -> {
                SectorSaveResult.Stale
            }

            else -> {
                null
            }
        }
    }

    private suspend fun headRemainingIssues(candidates: List<FieldSector>): List<SectorPartitionIssue> =
        candidates.mapNotNull { removed ->
            if (livestock.headSumForSector(removed.id.value) != 0L) {
                SectorPartitionIssue.Invalid(removed.id, SectorProblem.LIVESTOCK_HEAD_REMAINING)
            } else {
                null
            }
        }

    private suspend fun reclassificationHistoryIssues(
        storedActive: List<FieldSector>,
        proposed: List<FieldSector>,
    ): List<SectorPartitionIssue> =
        proposed.mapNotNull { candidate ->
            val before = storedActive.firstOrNull { it.id == candidate.id } ?: return@mapNotNull null
            if (losesLivestockWithHistory(before.classification, candidate.classification) && hasEntries(before.id)) {
                SectorPartitionIssue.Invalid(before.id, SectorProblem.LIVESTOCK_HISTORY)
            } else {
                null
            }
        }

    private suspend fun persistReplacement(
        storedActive: List<FieldSector>,
        toArchive: List<FieldSector>,
        normalized: List<FieldSector>,
    ) {
        val archivedIds = toArchive.map { it.id }.toSet()
        saveDifference(storedActive.filterNot { it.id in archivedIds }, normalized)
        toArchive.forEach { removed ->
            sectors.update(removed.copy(archived = true).toEntity()).requireOne()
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

    private suspend fun allSectors(fieldId: FieldId): List<FieldSector> =
        sectors.findForField(fieldId.value).map(FieldSectorEntity::toSector)

    private suspend fun activeSectors(fieldId: FieldId): List<FieldSector> {
        val stored = allSectors(fieldId)
        return stored.filterNot { it.archived }
    }

    private suspend fun hasEntries(sectorId: SectorId): Boolean {
        val count = livestock.countEntriesForSectors(listOf(sectorId.value))
        return count > 0
    }

    private suspend fun field(fieldId: FieldId): Field? = fields.find(fieldId.value)?.toField()
}

private fun losesLivestockWithHistory(
    from: SectorClassification,
    to: SectorClassification,
): Boolean = from == SectorClassification.LIVESTOCK && to != SectorClassification.LIVESTOCK

private fun FieldSector.sameContentAs(other: FieldSector): Boolean =
    fieldId == other.fieldId &&
        classification == other.classification &&
        name == other.name &&
        geometry == other.geometry &&
        wholeField == other.wholeField

private fun FieldSector.canonicalForNew(at: Instant): FieldSector =
    FieldSector(
        id = id,
        fieldId = fieldId,
        classification = classification,
        name = name,
        geometry = geometry,
        createdAt = at,
        modifiedAt = at,
        archived = false,
        wholeField = wholeField,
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
                candidate.geometry == before.geometry &&
                candidate.wholeField == before.wholeField -> before

            else -> before.edited(candidate.classification, candidate.name, candidate.geometry, at)
        }
    }
}

private fun Int.requireOne() {
    check(this == 1) { "Stored field sector disappeared during a transaction" }
}

private fun <T> immutable(values: List<T>): List<T> = java.util.Collections.unmodifiableList(ArrayList(values))
