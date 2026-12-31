package com.joseslavkis.agro.mobile.core.domain.livestock

import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import java.time.Instant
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

    data class RecountCorrection(
        override val operationId: CattleOperationId,
        override val effectiveOn: LocalDate,
        val sectorId: SectorId,
        val counted: Map<CattleCategory, Long>,
        val correctsOperationId: CattleOperationId? = null,
        override val observation: String? = null,
    ) : LivestockCommand

    data class OperationCorrection(
        override val operationId: CattleOperationId,
        override val effectiveOn: LocalDate,
        val targetOperationId: CattleOperationId,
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
    val targetEntries: List<LivestockEntry>? = null,
    val linkedOperationExists: Boolean = true,
    val today: LocalDate,
)

data class LivestockOperation(
    val id: CattleOperationId,
    val type: LivestockMovementType,
    val effectiveOn: LocalDate,
    val sequenceOrder: Long,
    val recordedAt: Instant,
    val observation: String?,
    val correctsOperationId: CattleOperationId?,
    val entries: List<LivestockEntry>,
)

data class DailyLivestockDelta(
    val day: LocalDate,
    val deltaHead: Long,
)

data class LivestockHistoryFilter(
    val sectorId: SectorId? = null,
    val fieldId: FieldId? = null,
    val category: CattleCategory? = null,
    val fromInclusive: LocalDate? = null,
    val toInclusive: LocalDate? = null,
) {
    init {
        require(sectorId == null || fieldId == null) { "History scope cannot combine sector and field filters" }
        require(
            fromInclusive == null || toInclusive == null || !fromInclusive.isAfter(toInclusive),
        ) { "History start date cannot be after end date" }
    }
}
