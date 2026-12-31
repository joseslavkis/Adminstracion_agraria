package com.joseslavkis.agro.mobile.livestock.history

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
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockEntry
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockHistoryFilter
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockOperation
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockRepository
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockWriteResult
import com.joseslavkis.agro.mobile.core.domain.livestock.SectorLivestockStock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate

internal val TEST_TODAY: LocalDate = LocalDate.of(2026, 12, 30)
private val TEST_AT: Instant = Instant.parse("2026-12-26T12:00:00Z")

internal fun fieldIdOf(raw: String): FieldId = requireNotNull(FieldId.parse(raw))

internal fun sectorIdOf(raw: String): SectorId = requireNotNull(SectorId.parse(raw))

internal fun opIdOf(raw: String): CattleOperationId = requireNotNull(CattleOperationId.parse(raw))

internal fun testSector(
    id: String,
    field: String,
    name: String? = null,
): FieldSector =
    FieldSector(
        id = sectorIdOf(id),
        fieldId = fieldIdOf(field),
        classification = SectorClassification.LIVESTOCK,
        name = name?.let { requireNotNull(SectorName.parse(it)) },
        geometry =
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
            ),
        createdAt = TEST_AT,
        modifiedAt = TEST_AT,
    )

internal fun entry(
    field: String,
    sector: String,
    category: CattleCategory,
    delta: Long,
): LivestockEntry = LivestockEntry(sectorIdOf(sector), fieldIdOf(field), category, delta)

@Suppress("LongParameterList")
internal fun operation(
    id: String,
    type: LivestockMovementType,
    entries: List<LivestockEntry>,
    effectiveOn: LocalDate = TEST_TODAY,
    sequence: Long = 1L,
    observation: String? = null,
    correctsOperationId: CattleOperationId? = null,
): LivestockOperation =
    LivestockOperation(
        id = opIdOf(id),
        type = type,
        effectiveOn = effectiveOn,
        sequenceOrder = sequence,
        recordedAt = TEST_AT,
        observation = observation,
        correctsOperationId = correctsOperationId,
        entries = entries,
    )

internal data class HistoryRequest(
    val filter: LivestockHistoryFilter,
    val limit: Int,
)

internal class FakeLivestockRepository(
    initial: List<LivestockOperation> = emptyList(),
) : LivestockRepository {
    val operations = MutableStateFlow(initial)
    val requests = mutableListOf<HistoryRequest>()
    var failure: Exception? = null
    var gate: CompletableDeferred<Unit>? = null

    override fun sectorStock(): Flow<Map<SectorId, SectorLivestockStock>> = flowOf(emptyMap())

    override fun history(
        filter: LivestockHistoryFilter,
        limit: Int,
    ): Flow<List<LivestockOperation>> =
        flow {
            requests += HistoryRequest(filter, limit)
            gate?.await()
            failure?.let { throw it }
            emitAll(
                operations.map { list ->
                    list
                        .filter { matches(it, filter) }
                        .sortedWith(
                            compareByDescending<LivestockOperation> { it.effectiveOn }
                                .thenByDescending { it.sequenceOrder },
                        ).take(limit)
                },
            )
        }

    override fun dailyDeltas(
        sectorId: SectorId?,
        fieldId: FieldId?,
        category: CattleCategory?,
        toInclusive: LocalDate,
    ): Flow<List<DailyLivestockDelta>> = flowOf(emptyList())

    override fun hasAnyHistory(fieldId: FieldId): Flow<Boolean> = flowOf(false)

    override suspend fun record(command: LivestockCommand): LivestockWriteResult = error("Not used in history tests")

    private fun matches(
        operation: LivestockOperation,
        filter: LivestockHistoryFilter,
    ): Boolean =
        (filter.sectorId == null || operation.entries.any { it.sectorId == filter.sectorId }) &&
            (filter.fieldId == null || operation.entries.any { it.fieldId == filter.fieldId }) &&
            (filter.category == null || operation.entries.any { it.category == filter.category }) &&
            (filter.fromInclusive == null || !operation.effectiveOn.isBefore(filter.fromInclusive)) &&
            (filter.toInclusive == null || !operation.effectiveOn.isAfter(filter.toInclusive))
}
