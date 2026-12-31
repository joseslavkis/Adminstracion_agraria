package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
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
            return if (existing.fieldId == fieldId && existing.sameContentAs(sector)) {
                SectorSaveResult.Saved(stored.value.forField(fieldId))
            } else {
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(sector.id, SectorProblem.DUPLICATE_ID)),
                )
            }
        }
        val now = clock.instant()
        stored.value = stored.value + sector.copy(createdAt = now, modifiedAt = now)
        return SectorSaveResult.Saved(stored.value.forField(fieldId))
    }

    override suspend fun edit(
        fieldId: FieldId,
        sector: FieldSector,
    ): SectorSaveResult {
        val existing =
            stored.value.firstOrNull { it.fieldId == fieldId && it.id == sector.id }
                ?: return SectorSaveResult.SectorNotFound
        val edited = existing.edited(sector.classification, sector.name, sector.geometry, clock.instant())
        stored.value = stored.value.map { if (it.id == edited.id) edited else it }
        return SectorSaveResult.Saved(stored.value.forField(fieldId))
    }

    override suspend fun delete(
        fieldId: FieldId,
        sectorId: SectorId,
    ): SectorSaveResult {
        stored.value = stored.value.filterNot { it.fieldId == fieldId && it.id == sectorId }
        return SectorSaveResult.Saved(stored.value.forField(fieldId))
    }

    override suspend fun replace(
        fieldId: FieldId,
        expected: List<FieldSector>,
        proposed: List<FieldSector>,
    ): SectorSaveResult {
        val current = stored.value.forField(fieldId)
        if (current.size != expected.size || current.toSet() != expected.toSet()) return SectorSaveResult.Stale
        stored.value = stored.value.filterNot { it.fieldId == fieldId } + proposed
        return SectorSaveResult.Saved(stored.value.forField(fieldId))
    }

    private fun List<FieldSector>.forField(fieldId: FieldId): List<FieldSector> =
        filter { it.fieldId == fieldId }
            .sortedWith(compareBy<FieldSector> { it.createdAt }.thenBy { it.id.value })
}

private fun FieldSector.sameContentAs(other: FieldSector): Boolean =
    fieldId == other.fieldId &&
        classification == other.classification &&
        name == other.name &&
        geometry == other.geometry
