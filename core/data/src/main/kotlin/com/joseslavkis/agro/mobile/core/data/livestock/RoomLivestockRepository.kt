package com.joseslavkis.agro.mobile.core.data.livestock

import androidx.room.withTransaction
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.fields.toEntity
import com.joseslavkis.agro.mobile.core.data.fields.toSector
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.validateFieldSectors
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.DailyLivestockDelta
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockCommand
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockEntry
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockError
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockHistoryFilter
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockOperation
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockPlan
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockPlanResult
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockPlanningContext
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockWriteResult
import com.joseslavkis.agro.mobile.core.domain.livestock.SectorCategorySum
import com.joseslavkis.agro.mobile.core.domain.livestock.SectorLivestockStock
import com.joseslavkis.agro.mobile.core.domain.livestock.WholeFieldLivestockLocation
import com.joseslavkis.agro.mobile.core.domain.livestock.WholeFieldLivestockRepository
import com.joseslavkis.agro.mobile.core.domain.livestock.canUseWholeFieldForLivestock
import com.joseslavkis.agro.mobile.core.domain.livestock.planLivestockOperation
import com.joseslavkis.agro.mobile.core.domain.livestock.summarizeSectorStock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.time.Clock
import java.time.LocalDate

private const val MAX_HISTORY_LIMIT = 500

@Suppress("TooManyFunctions") // All reads and operations share the same ledger and transaction boundary.
class RoomLivestockRepository(
    private val database: AgroDatabase,
    private val clock: Clock = Clock.systemUTC(),
    private val today: () -> LocalDate = { LocalDate.now(clock) },
) : WholeFieldLivestockRepository {
    private val dao = database.livestockDao()
    private val sectorDao = database.fieldSectorDao()
    private val fieldDao = database.fieldDao()

    override fun sectorStock(): Flow<Map<SectorId, SectorLivestockStock>> =
        combine(dao.sectorCategorySums(), dao.baselineSectorIds()) { sums, baselineIds ->
            summarizeSectorStock(
                sums.map(SectorCategorySumRow::toSectorCategorySum),
                baselineIds.map { raw -> requireNotNull(SectorId.parse(raw)) }.toSet(),
            )
        }

    override fun history(
        filter: LivestockHistoryFilter,
        limit: Int,
    ): Flow<List<LivestockOperation>> {
        require(limit in 1..MAX_HISTORY_LIMIT) { "History limit must be between 1 and $MAX_HISTORY_LIMIT" }
        return dao
            .historyOperations(
                sectorId = filter.sectorId?.value,
                fieldId = filter.fieldId?.value,
                categoryId = filter.category?.id,
                fromEpoch = filter.fromInclusive?.toEpochDay(),
                toEpoch = filter.toInclusive?.toEpochDay(),
                limit = limit,
            ).map { operations ->
                if (operations.isEmpty()) {
                    emptyList()
                } else {
                    val entriesByOperation =
                        dao.entriesForOperations(operations.map { it.id }).groupBy { it.operationId }
                    operations.map { operation ->
                        operation.toDomain(entriesByOperation[operation.id].orEmpty())
                    }
                }
            }.flowOn(Dispatchers.IO)
    }

    override fun dailyDeltas(
        sectorId: SectorId?,
        fieldId: FieldId?,
        category: CattleCategory?,
        toInclusive: LocalDate,
    ): Flow<List<DailyLivestockDelta>> =
        dao
            .dailyDeltas(
                sectorId = sectorId?.value,
                fieldId = fieldId?.value,
                categoryId = category?.id,
                toEpoch = toInclusive.toEpochDay(),
            ).map { rows -> rows.map(DailyDeltaRow::toDomain) }

    override fun hasAnyHistory(fieldId: FieldId): Flow<Boolean> = dao.hasFieldEntries(fieldId.value)

    override suspend fun record(command: LivestockCommand): LivestockWriteResult = write(command, null)

    override suspend fun recordWithWholeField(
        command: LivestockCommand,
        location: WholeFieldLivestockLocation,
    ): LivestockWriteResult = write(command, location)

    private suspend fun write(
        command: LivestockCommand,
        location: WholeFieldLivestockLocation?,
    ): LivestockWriteResult {
        return database.withTransaction {
            val digest = command.canonicalDigest(location)
            val storedDigest = dao.operationDigest(command.operationId.value)
            if (storedDigest != null) {
                if (!storedDigest.contentEquals(digest)) {
                    return@withTransaction LivestockWriteResult.OperationConflict
                }
                val stored = requireNotNull(dao.findOperation(command.operationId.value))
                val entries = dao.entriesForOperation(command.operationId.value)
                return@withTransaction LivestockWriteResult.Saved(stored.toDomain(entries), alreadyExisted = true)
            }
            val proposed = location?.let { database.proposeWholeField(command.newWholeFieldSectorId(), it, clock) }
            if (location != null && proposed == null) {
                return@withTransaction rejectWholeField(command)
            }
            val targetEntries =
                if (command is LivestockCommand.OperationCorrection) {
                    val target =
                        dao.findOperation(command.targetOperationId.value)
                            ?: return@withTransaction LivestockWriteResult.Rejected(
                                LivestockPlanResult.Rejected(LivestockError.CORRECTION_TARGET_NOT_FOUND),
                            )
                    dao.entriesForOperation(target.id).map(LivestockEntryEntity::toDomain)
                } else {
                    null
                }
            val context = planningContext(command, targetEntries, linkedTargetExists(command), proposed)
            val missingSectorRawId =
                command
                    .candidateSectorIds(targetEntries)
                    .firstOrNull { rawId -> context.sectors.keys.none { it.value == rawId } }
            if (missingSectorRawId != null) {
                return@withTransaction LivestockWriteResult.Rejected(
                    LivestockPlanResult.Rejected(
                        LivestockError.SECTOR_NOT_FOUND,
                        SectorId.parse(missingSectorRawId),
                    ),
                )
            }
            val planResult =
                runCatching { planLivestockOperation(command, context) }.getOrElse { error ->
                    if (error is ArithmeticException) {
                        LivestockPlanResult.Rejected(LivestockError.INVALID_QUANTITIES)
                    } else {
                        throw error
                    }
                }
            when (planResult) {
                is LivestockPlanResult.Rejected -> {
                    LivestockWriteResult.Rejected(planResult)
                }

                is LivestockPlanResult.Planned -> {
                    if (proposed != null) sectorDao.insert(proposed.toEntity())
                    persist(planResult.plan, digest)
                }
            }
        }
    }

    private suspend fun planningContext(
        command: LivestockCommand,
        targetEntries: List<LivestockEntry>?,
        linkedOperationExists: Boolean,
        proposed: FieldSector?,
    ): LivestockPlanningContext {
        val sectorIds = command.candidateSectorIds(targetEntries)
        val sectors =
            sectorIds
                .mapNotNull { sectorId -> if (sectorId == proposed?.id?.value) proposed else findSector(sectorId) }
                .associateBy(FieldSector::id)
        val history =
            if (sectorIds.isEmpty()) {
                emptyList()
            } else {
                dao.ledgerRowsForSectors(sectorIds).map(LedgerJoinRow::toDomain)
            }
        return LivestockPlanningContext(
            sectors = sectors,
            fields = loadFields(sectors.values),
            sectorHistory = history,
            targetEntries = targetEntries,
            linkedOperationExists = linkedOperationExists,
            today = today(),
        )
    }

    private suspend fun linkedTargetExists(command: LivestockCommand): Boolean {
        val recount = command as? LivestockCommand.RecountCorrection
        val targetId = recount?.correctsOperationId?.value
        return if (recount == null || targetId == null) {
            true
        } else {
            dao.findOperation(targetId) != null &&
                dao.entriesForOperation(targetId).any { it.sectorId == recount.sectorId.value }
        }
    }

    private suspend fun findSector(sectorId: String): FieldSector? = sectorDao.find(sectorId)?.toSector()

    private suspend fun loadFields(sectors: Collection<FieldSector>): Map<FieldId, Field> {
        val fields = mutableMapOf<FieldId, Field>()
        for (fieldId in sectors.map(FieldSector::fieldId).distinct()) {
            fieldDao.find(fieldId.value)?.let { entity -> fields[fieldId] = entity.toLivestockField() }
        }
        return fields
    }

    private suspend fun persist(
        plan: LivestockPlan,
        digest: ByteArray,
    ): LivestockWriteResult.Saved {
        val sequenceOrder = dao.nextSequenceOrder()
        val operation = plan.toOperationEntity(digest, sequenceOrder, clock.instant())
        dao.insertOperation(operation)
        val entries = plan.toEntryEntities()
        if (entries.isNotEmpty()) dao.insertEntries(entries)
        return LivestockWriteResult.Saved(operation.toDomain(entries), alreadyExisted = false)
    }
}

private fun rejectWholeField(command: LivestockCommand): LivestockWriteResult =
    LivestockWriteResult.Rejected(
        LivestockPlanResult.Rejected(LivestockError.INELIGIBLE_SECTOR, command.newWholeFieldSectorId()),
    )

private suspend fun AgroDatabase.proposeWholeField(
    id: SectorId?,
    location: WholeFieldLivestockLocation,
    clock: Clock,
): FieldSector? {
    val sectors = fieldSectorDao()
    val entity = fieldDao().find(location.fieldId.value)
    if (id == null || entity == null || sectors.find(id.value) != null) return null
    val field = entity.toLivestockField()
    val hasActive = sectors.findForField(field.id.value).any { !it.archived }
    val confirmed = field.canUseWholeFieldForLivestock(hasActive) && field.boundary == location.perimeter
    return if (confirmed) {
        SectorGeometry.create(listOf(SectorPolygon(location.perimeter.vertices)))?.let { geometry ->
            val now = clock.instant()
            val proposed =
                FieldSector(
                    id,
                    field.id,
                    SectorClassification.LIVESTOCK,
                    location.name,
                    geometry,
                    now,
                    now,
                    wholeField = true,
                )
            proposed.takeIf { validateFieldSectors(field, listOf(it)).isEmpty() }
        }
    } else {
        null
    }
}

private fun LivestockCommand.newWholeFieldSectorId(): SectorId? =
    when (this) {
        is LivestockCommand.InitialLoad -> sectorId
        is LivestockCommand.Transfer -> toSectorId
        else -> null
    }

private fun SectorCategorySumRow.toSectorCategorySum(): SectorCategorySum =
    SectorCategorySum(
        sectorId = requireNotNull(SectorId.parse(sectorId)),
        fieldId = requireNotNull(FieldId.parse(fieldId)),
        category = requireNotNull(CattleCategory.fromId(categoryId)),
        head = head,
    )

private fun LivestockCommand.candidateSectorIds(targetEntries: List<LivestockEntry>?): List<String> =
    when (this) {
        is LivestockCommand.InitialLoad -> listOf(sectorId.value)
        is LivestockCommand.Addition -> listOf(sectorId.value)
        is LivestockCommand.Transfer -> listOf(fromSectorId.value, toSectorId.value)
        is LivestockCommand.Reclassification -> listOf(sectorId.value)
        is LivestockCommand.Mortality -> listOf(sectorId.value)
        is LivestockCommand.RecountCorrection -> listOf(sectorId.value)
        is LivestockCommand.OperationCorrection -> targetEntries.orEmpty().map { it.sectorId.value }
    }.distinct()
