package com.joseslavkis.agro.mobile.livestock.operation

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleOperationId
import com.joseslavkis.agro.mobile.core.domain.livestock.DailyLivestockDelta
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockCommand
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockHistoryFilter
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockOperation
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockRepository
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockWriteResult
import com.joseslavkis.agro.mobile.core.domain.livestock.SectorLivestockStock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import java.time.Instant
import java.time.LocalDate

internal class FakeLivestockRepository(
    stock: Map<SectorId, SectorLivestockStock> = emptyMap(),
    history: List<LivestockOperation> = emptyList(),
) : LivestockRepository {
    val stockFlow = MutableStateFlow(stock)
    val historyFlow = MutableStateFlow(history)
    val recorded = mutableListOf<LivestockCommand>()
    var result: (LivestockCommand) -> LivestockWriteResult = {
        LivestockWriteResult.Saved(operationFor(it), false)
    }
    var failure: Exception? = null
    var gate: CompletableDeferred<Unit>? = null

    override fun sectorStock(): Flow<Map<SectorId, SectorLivestockStock>> = stockFlow

    override fun history(
        filter: LivestockHistoryFilter,
        limit: Int,
    ): Flow<List<LivestockOperation>> = historyFlow

    override fun dailyDeltas(
        sectorId: SectorId?,
        fieldId: FieldId?,
        category: CattleCategory?,
        toInclusive: LocalDate,
    ): Flow<List<DailyLivestockDelta>> = flowOf(emptyList())

    override fun hasAnyHistory(fieldId: FieldId): Flow<Boolean> = flowOf(false)

    override suspend fun record(command: LivestockCommand): LivestockWriteResult {
        recorded += command
        gate?.await()
        failure?.let { throw it }
        return result(command)
    }
}

internal fun operationFor(command: LivestockCommand): LivestockOperation =
    LivestockOperation(
        id = command.operationId,
        type = movementTypeOf(command),
        effectiveOn = command.effectiveOn,
        sequenceOrder = 1L,
        recordedAt = Instant.parse("2026-12-31T12:00:00Z"),
        observation = command.observation,
        correctsOperationId =
            when (command) {
                is LivestockCommand.OperationCorrection -> command.targetOperationId
                is LivestockCommand.RecountCorrection -> command.correctsOperationId
                else -> null
            },
        entries = emptyList(),
    )

private fun movementTypeOf(command: LivestockCommand): LivestockMovementType =
    when (command) {
        is LivestockCommand.InitialLoad -> {
            LivestockMovementType.INITIAL_LOAD
        }

        is LivestockCommand.Addition -> {
            LivestockMovementType.ADDITION
        }

        is LivestockCommand.Transfer -> {
            LivestockMovementType.TRANSFER
        }

        is LivestockCommand.Reclassification -> {
            LivestockMovementType.RECLASSIFICATION
        }

        is LivestockCommand.Mortality -> {
            LivestockMovementType.MORTALITY
        }

        is LivestockCommand.RecountCorrection, is LivestockCommand.OperationCorrection -> {
            LivestockMovementType.ADJUSTMENT
        }
    }

internal fun testSector(
    id: String,
    fieldId: FieldId,
    classification: SectorClassification,
    name: String,
): FieldSector {
    val geometry =
        requireNotNull(
            SectorGeometry.create(
                listOf(
                    SectorPolygon(
                        listOf(
                            GeoPoint(-37.82, -58.28),
                            GeoPoint(-37.82, -58.27),
                            GeoPoint(-37.81, -58.27),
                            GeoPoint(-37.81, -58.28),
                        ),
                    ),
                ),
            ),
        )
    val at = Instant.parse("2026-12-30T12:00:00Z")
    return FieldSector(
        id = SectorId.parse(id) ?: error("invalid sector id"),
        fieldId = fieldId,
        classification = classification,
        name = SectorName.parse(name),
        geometry = geometry,
        createdAt = at,
        modifiedAt = at,
    )
}

internal fun testFieldId(raw: String): FieldId = FieldId.parse(raw) ?: error("invalid field id")

internal fun testOperationId(raw: String): CattleOperationId = CattleOperationId.parse(raw) ?: error("bad operation id")
