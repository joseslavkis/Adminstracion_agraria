package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPartitionIssue
import com.joseslavkis.agro.mobile.core.domain.fields.SectorProblem
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

internal class FakeSectorRepository(
    initialSectors: List<FieldSector> = emptyList(),
    private val clock: Clock =
        Clock.fixed(Instant.parse("2026-12-30T12:00:00Z"), ZoneOffset.UTC),
    private val historySectorIds: Set<SectorId> = emptySet(),
    private val headBySector: Map<SectorId, Long> = emptyMap(),
) : SectorRepository {
    private val stored = MutableStateFlow(initialSectors)
    var sectorsFailure: Exception? = null

    fun replaceStored(sectors: List<FieldSector>) {
        stored.value = sectors
    }

    override fun sectors(fieldId: FieldId): Flow<List<FieldSector>> =
        flow {
            sectorsFailure?.let { throw it }
            emitAll(stored.map { list -> list.forField(fieldId) })
        }

    override fun archivedSectors(fieldId: FieldId): Flow<List<FieldSector>> =
        flow {
            sectorsFailure?.let { throw it }
            emitAll(stored.map { list -> list.archivedForField(fieldId) })
        }

    override fun sector(
        fieldId: FieldId,
        sectorId: SectorId,
    ): Flow<FieldSector?> =
        flow {
            sectorsFailure?.let { throw it }
            emitAll(stored.map { list -> list.firstOrNull { it.fieldId == fieldId && it.id == sectorId } })
        }

    override suspend fun create(
        fieldId: FieldId,
        sector: FieldSector,
    ): SectorSaveResult {
        val existing = stored.value.firstOrNull { it.id == sector.id }
        if (existing != null) {
            return if (existing.fieldId == fieldId && !existing.archived && existing.sameContentAs(sector)) {
                SectorSaveResult.Saved(stored.value.forField(fieldId))
            } else {
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(sector.id, SectorProblem.DUPLICATE_ID)),
                )
            }
        }
        val now = clock.instant()
        stored.value = stored.value + sector.copy(createdAt = now, modifiedAt = now, archived = false)
        return SectorSaveResult.Saved(stored.value.forField(fieldId))
    }

    override suspend fun edit(
        fieldId: FieldId,
        sector: FieldSector,
    ): SectorSaveResult {
        val existing =
            stored.value.firstOrNull { it.fieldId == fieldId && it.id == sector.id && !it.archived }
        return when {
            existing == null -> {
                SectorSaveResult.SectorNotFound
            }

            losesLivestockWithHistory(existing, sector) -> {
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(existing.id, SectorProblem.LIVESTOCK_HISTORY)),
                )
            }

            else -> {
                val edited = existing.edited(sector.classification, sector.name, sector.geometry, clock.instant())
                stored.value = stored.value.map { if (it.id == edited.id && !it.archived) edited else it }
                SectorSaveResult.Saved(stored.value.forField(fieldId))
            }
        }
    }

    override suspend fun delete(
        fieldId: FieldId,
        sectorId: SectorId,
    ): SectorSaveResult {
        val target = stored.value.firstOrNull { it.fieldId == fieldId && it.id == sectorId && !it.archived }
        return when {
            target != null && sectorId in historySectorIds -> {
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(sectorId, SectorProblem.LIVESTOCK_HISTORY)),
                )
            }

            else -> {
                stored.value = stored.value.filterNot { it.fieldId == fieldId && it.id == sectorId && !it.archived }
                SectorSaveResult.Saved(stored.value.forField(fieldId))
            }
        }
    }

    override suspend fun archive(
        fieldId: FieldId,
        sectorId: SectorId,
    ): SectorSaveResult {
        val target = stored.value.firstOrNull { it.fieldId == fieldId && it.id == sectorId }
        val active = stored.value.forField(fieldId)
        return when {
            target == null -> {
                SectorSaveResult.SectorNotFound
            }

            target.archived -> {
                SectorSaveResult.Saved(active)
            }

            (headBySector[target.id] ?: 0L) != 0L -> {
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(sectorId, SectorProblem.LIVESTOCK_HEAD_REMAINING)),
                )
            }

            else -> {
                stored.value =
                    stored.value.map { sector ->
                        if (sector.fieldId == fieldId && sector.id == sectorId) {
                            sector.copy(archived = true)
                        } else {
                            sector
                        }
                    }
                SectorSaveResult.Saved(stored.value.forField(fieldId))
            }
        }
    }

    override suspend fun deleteArchived(
        fieldId: FieldId,
        sectorId: SectorId,
    ): SectorSaveResult {
        val target =
            stored.value.firstOrNull { it.fieldId == fieldId && it.id == sectorId && it.archived }
                ?: return SectorSaveResult.SectorNotFound
        return if (sectorId in historySectorIds) {
            SectorSaveResult.Rejected(listOf(SectorPartitionIssue.Invalid(sectorId, SectorProblem.LIVESTOCK_HISTORY)))
        } else {
            stored.value = stored.value - target
            SectorSaveResult.Saved(stored.value.forField(fieldId))
        }
    }

    override suspend fun replace(
        fieldId: FieldId,
        expected: List<FieldSector>,
        proposed: List<FieldSector>,
    ): SectorSaveResult {
        val current = stored.value.forField(fieldId)
        val proposedIds = proposed.map { it.id }.toSet()
        val removed = current.filterNot { it.id in proposedIds }
        val removedWithHistory = removed.filter { it.id in historySectorIds }
        val headIssues =
            removedWithHistory.mapNotNull { removedSector ->
                if ((headBySector[removedSector.id] ?: 0L) != 0L) {
                    SectorPartitionIssue.Invalid(removedSector.id, SectorProblem.LIVESTOCK_HEAD_REMAINING)
                } else {
                    null
                }
            }
        val historyIssues =
            proposed.mapNotNull { candidate ->
                val before = current.firstOrNull { it.id == candidate.id } ?: return@mapNotNull null
                if (losesLivestockWithHistory(before, candidate)) {
                    SectorPartitionIssue.Invalid(before.id, SectorProblem.LIVESTOCK_HISTORY)
                } else {
                    null
                }
            }
        val stale = current.size != expected.size || current.toSet() != expected.toSet()
        return when {
            stale -> {
                SectorSaveResult.Stale
            }

            headIssues.isNotEmpty() -> {
                SectorSaveResult.Rejected(headIssues)
            }

            historyIssues.isNotEmpty() -> {
                SectorSaveResult.Rejected(historyIssues)
            }

            else -> {
                val archivedRemoved = removedWithHistory.map { it.copy(archived = true) }
                val untouched = stored.value.filterNot { it.fieldId == fieldId && !it.archived }
                stored.value = untouched + archivedRemoved + proposed.map { it.copy(archived = false) }
                SectorSaveResult.Saved(stored.value.forField(fieldId))
            }
        }
    }

    private fun losesLivestockWithHistory(
        before: FieldSector,
        candidate: FieldSector,
    ): Boolean =
        before.classification == SectorClassification.LIVESTOCK &&
            candidate.classification != SectorClassification.LIVESTOCK &&
            before.id in historySectorIds

    private fun List<FieldSector>.forField(fieldId: FieldId): List<FieldSector> =
        filter { it.fieldId == fieldId && !it.archived }
            .sortedWith(compareBy<FieldSector> { it.createdAt }.thenBy { it.id.value })

    private fun List<FieldSector>.archivedForField(fieldId: FieldId): List<FieldSector> =
        filter { it.fieldId == fieldId && it.archived }
            .sortedWith(compareBy<FieldSector> { it.createdAt }.thenBy { it.id.value })
}

private fun FieldSector.sameContentAs(other: FieldSector): Boolean =
    fieldId == other.fieldId &&
        classification == other.classification &&
        name == other.name &&
        geometry == other.geometry
