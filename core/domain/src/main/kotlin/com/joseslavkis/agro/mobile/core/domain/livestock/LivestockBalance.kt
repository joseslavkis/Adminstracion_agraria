package com.joseslavkis.agro.mobile.core.domain.livestock

import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import java.time.LocalDate

internal fun sectorCheck(
    sectorId: SectorId,
    context: LivestockPlanningContext,
): LivestockPlanResult.Rejected? =
    when (val sector = context.sectors[sectorId]) {
        null -> {
            rejectedPlan(LivestockError.SECTOR_NOT_FOUND, sectorId)
        }

        else -> {
            val field = context.fields[sector.fieldId]
            if (
                sector.archived ||
                sector.classification != SectorClassification.LIVESTOCK ||
                field?.activities?.livestock != true
            ) {
                rejectedPlan(LivestockError.INELIGIBLE_SECTOR, sectorId)
            } else {
                null
            }
        }
    }

internal fun positiveQuantities(
    quantities: Map<CattleCategory, Long>,
    sectorId: SectorId,
    context: LivestockPlanningContext,
): LivestockPlanResult.Rejected? =
    sectorCheck(sectorId, context)
        ?: if (quantities.isEmpty() || quantities.values.any { it <= 0L }) {
            rejectedPlan(LivestockError.INVALID_QUANTITIES, sectorId)
        } else {
            null
        }

internal fun signedEntries(
    quantities: Map<CattleCategory, Long>,
    sectorId: SectorId,
    context: LivestockPlanningContext,
    sign: Long,
): List<LivestockEntry> {
    val fieldId = context.sectors.getValue(sectorId).fieldId
    return quantities.map { (category, head) ->
        LivestockEntry(sectorId, fieldId, category, head * sign)
    }
}

internal fun recountEntries(
    command: LivestockCommand.RecountCorrection,
    context: LivestockPlanningContext,
): List<LivestockEntry>? =
    runCatching {
        val fieldId = context.sectors.getValue(command.sectorId).fieldId
        command.counted.mapNotNull { (category, target) ->
            val current =
                context.sectorHistory
                    .filter { it.sectorId == command.sectorId && it.category == category }
                    .fold(0L) { acc, row -> Math.addExact(acc, row.deltaHead) }
            val delta = Math.subtractExact(target, current)
            if (delta == 0L) null else LivestockEntry(command.sectorId, fieldId, category, delta)
        }
    }.getOrElse { error ->
        if (error is ArithmeticException) null else throw error
    }

internal fun inverseEntries(
    target: List<LivestockEntry>,
    context: LivestockPlanningContext,
): List<LivestockEntry>? =
    runCatching {
        target.groupBy { it.sectorId to it.category }.mapNotNull { (key, rows) ->
            val delta = rows.fold(0L) { acc, row -> Math.addExact(acc, Math.negateExact(row.deltaHead)) }
            if (delta == 0L) {
                null
            } else {
                LivestockEntry(key.first, context.sectors.getValue(key.first).fieldId, key.second, delta)
            }
        }
    }.getOrElse { error ->
        if (error is ArithmeticException) null else throw error
    }

internal fun rejectedPlan(
    error: LivestockError,
    sectorId: SectorId? = null,
): LivestockPlanResult.Rejected = LivestockPlanResult.Rejected(error = error, sectorId = sectorId)

internal fun checkNonNegative(
    plan: LivestockPlan,
    history: List<LivestockLedgerRow>,
): LivestockPlanResult {
    val keys =
        plan.entries
            .map { it.sectorId to it.category }
            .distinct()
            .sortedWith(compareBy({ it.first.value }, { it.second.id }))
    for ((sectorId, category) in keys) {
        val proposed =
            plan.entries
                .filter { it.sectorId == sectorId && it.category == category }
                .fold(0L) { acc, entry -> acc + entry.deltaHead }
        val points =
            buildList {
                history.forEach { row ->
                    if (row.sectorId == sectorId && row.category == category) {
                        add(BalancePoint(row.effectiveOn, row.sequenceOrder, row.deltaHead))
                    }
                }
                add(BalancePoint(plan.effectiveOn, Long.MAX_VALUE, proposed))
            }.sortedWith(compareBy({ it.on }, { it.sequence }))

        var running = 0L
        for (point in points) {
            val next = Math.addExact(running, point.delta)
            if (next < 0L) {
                return LivestockPlanResult.Rejected(LivestockError.NEGATIVE_STOCK, sectorId, category, point.on)
            }
            running = next
        }
    }
    return LivestockPlanResult.Planned(plan)
}

private data class BalancePoint(
    val on: LocalDate,
    val sequence: Long,
    val delta: Long,
)
