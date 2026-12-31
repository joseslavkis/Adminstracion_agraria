package com.joseslavkis.agro.mobile.core.domain.fields

import kotlinx.coroutines.flow.Flow

sealed interface SectorSaveResult {
    data class Saved(
        val sectors: List<FieldSector>,
    ) : SectorSaveResult

    data class Rejected(
        val issues: List<SectorPartitionIssue>,
    ) : SectorSaveResult

    data object FieldNotFound : SectorSaveResult

    data object SectorNotFound : SectorSaveResult

    data object Stale : SectorSaveResult
}

/**
 * Atomic persistence contract for sectors and their field invariants.
 *
 * Every write executes validation and the complete change in one transaction. [sectors] emits only active
 * (non-archived) sectors, while [archivedSectors] exposes the historical records and [sector] resolves either one.
 * Archived sectors keep their original identity, name, classification, geometry and livestock history, but stay out
 * of active geometry checks, transfer destinations, active surfaces and density.
 *
 * [replace] compares [expected] with the stored active sector set before persisting [proposed], so a multi-sector
 * edit never overwrites a newer change. Existing identities preserve owner and creation time; retries with the same
 * content do not rewrite timestamps. Removing an active sector that has livestock history archives it instead of
 * deleting it when its live head is zero, and rejects with a typed issue without writes while animals remain; sectors
 * without livestock history are deleted physically as before.
 */
interface SectorRepository {
    /** Active sectors of [fieldId], ordered by creation time and id. */
    fun sectors(fieldId: FieldId): Flow<List<FieldSector>>

    /** Archived sectors of [fieldId], ordered by creation time and id. */
    fun archivedSectors(fieldId: FieldId): Flow<List<FieldSector>>

    /** Single sector of [fieldId], whether active or archived. */
    fun sector(
        fieldId: FieldId,
        sectorId: SectorId,
    ): Flow<FieldSector?>

    suspend fun create(
        fieldId: FieldId,
        sector: FieldSector,
    ): SectorSaveResult

    suspend fun edit(
        fieldId: FieldId,
        sector: FieldSector,
    ): SectorSaveResult

    suspend fun delete(
        fieldId: FieldId,
        sectorId: SectorId,
    ): SectorSaveResult

    /**
     * Archives an active sector, preserving its stored identity, name, classification, geometry and history.
     *
     * Idempotent: archiving an already archived sector returns [SectorSaveResult.Saved] with the remaining active
     * sectors. Returns [SectorSaveResult.FieldNotFound] when the field is missing and [SectorSaveResult.SectorNotFound]
     * when the sector does not belong to that field. Rejects with [SectorProblem.LIVESTOCK_HEAD_REMAINING] while the
     * sector still has live animals; otherwise returns the remaining active sectors.
     */
    suspend fun archive(
        fieldId: FieldId,
        sectorId: SectorId,
    ): SectorSaveResult

    /** Permanently removes only an archived sector of [fieldId] with no retained references. */
    suspend fun deleteArchived(
        fieldId: FieldId,
        sectorId: SectorId,
    ): SectorSaveResult

    suspend fun replace(
        fieldId: FieldId,
        expected: List<FieldSector>,
        proposed: List<FieldSector>,
    ): SectorSaveResult
}
