package com.joseslavkis.agro.mobile.core.domain.livestock

import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import java.time.LocalDate

data class LivestockEntry(
    val sectorId: SectorId,
    val fieldId: FieldId,
    val category: CattleCategory,
    val deltaHead: Long,
)

data class LivestockLedgerRow(
    val operationId: CattleOperationId,
    val sectorId: SectorId,
    val category: CattleCategory,
    val deltaHead: Long,
    val effectiveOn: LocalDate,
    val sequenceOrder: Long,
)

sealed interface LivestockCommand {
    val operationId: CattleOperationId
    val effectiveOn: LocalDate
    val observation: String?

    data class InitialLoad(
        override val operationId: CattleOperationId,
        override val effectiveOn: LocalDate,
        val sectorId: SectorId,
        val quantities: Map<CattleCategory, Long>,
        override val observation: String? = null,
    ) : LivestockCommand

    data class Addition(
        override val operationId: CattleOperationId,
        override val effectiveOn: LocalDate,
        val sectorId: SectorId,
        val quantities: Map<CattleCategory, Long>,
        override val observation: String? = null,
    ) : LivestockCommand

    data class Transfer(
        override val operationId: CattleOperationId,
        override val effectiveOn: LocalDate,
        val fromSectorId: SectorId,
        val toSectorId: SectorId,
        val quantities: Map<CattleCategory, Long>,
        override val observation: String? = null,
    ) : LivestockCommand

    data class Reclassification(
        override val operationId: CattleOperationId,
        override val effectiveOn: LocalDate,
        val sectorId: SectorId,
        val fromCategory: CattleCategory,
        val toCategory: CattleCategory,
        val head: Long,
        override val observation: String? = null,
    ) : LivestockCommand

    data class Mortality(
        override val operationId: CattleOperationId,
        override val effectiveOn: LocalDate,
        val sectorId: SectorId,
        val quantities: Map<CattleCategory, Long>,
        override val observation: String? = null,
    ) : LivestockCommand
}

enum class LivestockError {
    FUTURE_DATE,
    INVALID_QUANTITIES,
    MISSING_CATEGORIES,
    SECTOR_NOT_FOUND,
    INELIGIBLE_SECTOR,
    SAME_TRANSFER_SECTORS,
    SAME_CATEGORY,
    INITIAL_LOAD_NOT_ALLOWED,
    NO_CHANGES,
    NEGATIVE_STOCK,
    CORRECTION_TARGET_NOT_FOUND,
}

data class LivestockPlan(
    val operationId: CattleOperationId,
    val type: LivestockMovementType,
    val effectiveOn: LocalDate,
    val observation: String?,
    val correctsOperationId: CattleOperationId?,
    val entries: List<LivestockEntry>,
)

sealed interface LivestockPlanResult {
    data class Planned(
        val plan: LivestockPlan,
    ) : LivestockPlanResult

    data class Rejected(
        val error: LivestockError,
        val sectorId: SectorId? = null,
        val category: CattleCategory? = null,
        val on: LocalDate? = null,
    ) : LivestockPlanResult
}

data class LivestockPlanningContext(
    val sectors: Map<SectorId, FieldSector>,
    val fields: Map<FieldId, Field>,
    val sectorHistory: List<LivestockLedgerRow>,
    val today: LocalDate,
)
