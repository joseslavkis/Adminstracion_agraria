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
 * Every write executes validation and the complete change in one transaction. [replace] compares
 * [expected] with the stored sector set before persisting [proposed], so a multi-sector edit never
 * overwrites a newer change. Existing identities preserve owner and creation time; retries with
 * the same content do not rewrite timestamps.
 */
interface SectorRepository {
    fun sectors(fieldId: FieldId): Flow<List<FieldSector>>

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

    suspend fun replace(
        fieldId: FieldId,
        expected: List<FieldSector>,
        proposed: List<FieldSector>,
    ): SectorSaveResult
}
