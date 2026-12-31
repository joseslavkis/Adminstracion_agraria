package com.joseslavkis.agro.mobile.core.data.livestock

import androidx.sqlite.db.SupportSQLiteDatabase
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.fields.MutableClock
import com.joseslavkis.agro.mobile.core.data.fields.toSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleOperationId
import com.joseslavkis.agro.mobile.core.domain.livestock.DailyLivestockDelta
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockCommand
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockDensity
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockHistoryFilter
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockOperation
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockWriteResult
import com.joseslavkis.agro.mobile.core.domain.livestock.SectorLivestockStock
import com.joseslavkis.agro.mobile.core.domain.livestock.summarizeLivestockScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SAFETY_TIMEOUT_MILLIS = 60_000L
private const val PERF_FIXED_CLOCK = "2026-12-30T12:00:00Z"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LivestockVolumeConsistencyTest {
    private lateinit var harness: PerfDatabaseHarness

    @BeforeTest
    fun setUp() {
        harness = PerfDatabaseHarness(RuntimeEnvironment.getApplication())
    }

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    @Test
    fun syntheticMultiYearVolumeMatchesSqlGroundTruthAndMeasuredPerformance() =
        runBlocking {
            val database = harness.file("perf-volume.db")
            seedPerfBase(database)
            val dataset = generatePerfDataset()
            println(
                "PERF_DATA operations=${dataset.operationCount} entries=${dataset.entryCount} " +
                    "days=$PERF_DAYS seed=$PERF_SEED",
            )
            assertDatasetVolume(dataset)
            val (_, insertMs) =
                measurePerf("bulkFixtureInsert") {
                    insertPerfDataset(database, dataset, chunkSize = 200)
                }
            val sqlite = database.openHelper.writableDatabase
            assertDatasetShape(sqlite)
            val clock = MutableClock(Instant.parse(PERF_FIXED_CLOCK))
            val repository = RoomLivestockRepository(database, clock) { PERF_TODAY }
            val (repoOperations, repoCommandsMs) =
                measurePerf("repositoryCommands") {
                    recordRepositoryCommands(repository)
                }
            assertRepositoryCommands(repoOperations)
            val measured = measureReadQueries(repository)
            assertStockReconciles(sqlite, measured.stock)
            assertScopeSummary(sqlite, database, measured.stock)
            assertHistoryAtScale(sqlite, repository, dataset, repoOperations, measured)
            assertDailyDeltasReconcile(sqlite, repository, measured.stock, measured.globalDeltas)
            assertHistoryFlags(repository, measured.hasHistoryF1)
            harness.close(database)
            val reopenMs = assertReopenDurability(harness, clock, measured.stock, measured.history50)
            assertSafetyBounds(
                measured.timings +
                    listOf(
                        "bulkFixtureInsert" to insertMs,
                        "repositoryCommands" to repoCommandsMs,
                        "dbReopenAndReload" to reopenMs,
                    ),
            )
            println(
                "PERF_SUMMARY operations=${dataset.operationCount} entries=${dataset.entryCount} " +
                    "bulkInsertMs=$insertMs repositoryCommandsMs=$repoCommandsMs " +
                    measured.summary() +
                    " reopenMs=$reopenMs",
            )
        }

    @Test
    fun reconciliationHelperDetectsOffByOneAndSizeMismatch() {
        val expected =
            listOf(
                DailyLivestockDelta(PERF_TODAY.minusDays(1), 10L),
                DailyLivestockDelta(PERF_TODAY, -3L),
            )
        assertTrue(reconciliationMismatches(expected, expected).isEmpty())
        val offByOne = listOf(expected[0].copy(deltaHead = expected[0].deltaHead + 1L), expected[1])
        val offByOneMismatches = reconciliationMismatches(offByOne, expected)
        assertTrue(offByOneMismatches.isNotEmpty())
        assertTrue(offByOneMismatches.single().contains("row 0 mismatch"), offByOneMismatches.toString())
        assertTrue(
            reconciliationMismatches(expected.drop(1), expected).any { it.contains("size mismatch") },
        )
    }

    @Test
    fun reconciliationDetectsWrongScopeFilterAgainstSqlGroundTruth() =
        runBlocking {
            val database = harness.file("perf-reconciliation.db")
            val repository = seedScopeCheckRepository(database)
            val sqlite = database.openHelper.writableDatabase
            val f1Actual = repository.dailyDeltas(fieldId = fid("perf-f1"), toInclusive = PERF_TODAY).first()
            val f1Oracle = perfSqlDailyDeltas(sqlite, PerfDeltaSpec(fieldId = "perf-f1"), PERF_TODAY)
            assertTrue(f1Actual.isNotEmpty())
            assertTrue(reconciliationMismatches(f1Actual, f1Oracle).isEmpty(), "f1 delta mismatch: $f1Actual")
            val f2Oracle = perfSqlDailyDeltas(sqlite, PerfDeltaSpec(fieldId = "perf-f2"), PERF_TODAY)
            assertTrue(reconciliationMismatches(f1Actual, f2Oracle).isNotEmpty())
            val sector1Actual =
                repository.dailyDeltas(sectorId = sid("perf-f1-s1"), toInclusive = PERF_TODAY).first()
            val sector2Oracle = perfSqlDailyDeltas(sqlite, PerfDeltaSpec(sectorId = "perf-f1-s2"), PERF_TODAY)
            assertTrue(reconciliationMismatches(sector1Actual, sector2Oracle).isNotEmpty())
        }
}

private fun assertDatasetVolume(dataset: PerfDataset) {
    assertTrue(dataset.operationCount in 3_000..5_000, "Operations out of range: ${dataset.operationCount}")
    assertTrue(dataset.entryCount in 15_000..30_000, "Entries out of range: ${dataset.entryCount}")
    assertTrue(PERF_DAYS in 1_200..1_800, "Representative day count out of range: $PERF_DAYS")
    val yearSpan = PERF_TODAY.year - PERF_START_DAY.year
    assertTrue(yearSpan in 3..5, "Year span out of range: $yearSpan")
}

private suspend fun measureReadQueries(repository: RoomLivestockRepository): PerfReadMeasurements {
    val (stock, stockMs) =
        measurePerf("coldSectorStock") {
            repository.sectorStock().first()
        }
    val (history50, history50Ms) =
        measurePerf("historyLimit50") {
            repository.history(limit = 50).first()
        }
    val (history200, history200Ms) =
        measurePerf("historyLimit200") {
            repository.history(limit = 200).first()
        }
    val (deltas, deltasMs) =
        measurePerf("dailyDeltasFullRange") {
            repository.dailyDeltas(toInclusive = PERF_TODAY).first()
        }
    val (hasHistory, hasAnyHistoryMs) =
        measurePerf("hasAnyHistory") {
            repository.hasAnyHistory(fid("perf-f1")).first()
        }
    return PerfReadMeasurements(
        stock = stock,
        history50 = history50,
        history200 = history200,
        globalDeltas = deltas,
        hasHistoryF1 = hasHistory,
        timings =
            listOf(
                "coldSectorStock" to stockMs,
                "historyLimit50" to history50Ms,
                "historyLimit200" to history200Ms,
                "dailyDeltasFullRange" to deltasMs,
                "hasAnyHistory" to hasAnyHistoryMs,
            ),
    )
}

private suspend fun assertReopenDurability(
    harness: PerfDatabaseHarness,
    clock: MutableClock,
    stock: Map<SectorId, SectorLivestockStock>,
    history50: List<LivestockOperation>,
): Long {
    val (reopenedState, reopenMs) =
        measurePerf("dbReopenAndReload") {
            val reopened = harness.file("perf-volume.db")
            val reopenedRepository = RoomLivestockRepository(reopened, clock) { PERF_TODAY }
            reopenedRepository.sectorStock().first() to
                reopenedRepository.history(limit = 50).first().map { it.id.value }
        }
    assertEquals(stock, reopenedState.first)
    assertEquals(history50.map { it.id.value }, reopenedState.second)
    return reopenMs
}

private fun assertSafetyBounds(timings: List<Pair<String, Long>>) {
    timings.forEach { (label, millis) ->
        assertTrue(millis < SAFETY_TIMEOUT_MILLIS, "Timing safety bound exceeded for $label: ${millis}ms")
    }
}

private suspend fun recordRepositoryCommands(repository: RoomLivestockRepository): List<LivestockOperation> {
    val today = PERF_TODAY
    val commands =
        listOf(
            LivestockCommand.InitialLoad(
                op("op-repo-init"),
                today,
                sid(PERF_REPO_INIT_SECTOR),
                fullQuantities(CattleCategory.COW to 5L, CattleCategory.HEIFER to 3L),
            ),
            LivestockCommand.Addition(
                op("op-repo-add"),
                today,
                sid(PERF_REPO_INIT_SECTOR),
                mapOf(CattleCategory.COW to 2L, CattleCategory.MALE_CALF to 1L),
            ),
            LivestockCommand.Transfer(
                op("op-repo-transfer"),
                today,
                sid(PERF_REPO_INIT_SECTOR),
                sid(PERF_REPO_TARGET_SECTOR),
                mapOf(CattleCategory.COW to 2L, CattleCategory.HEIFER to 1L),
            ),
            LivestockCommand.Mortality(
                op("op-repo-mortality"),
                today,
                sid(PERF_REPO_TARGET_SECTOR),
                mapOf(CattleCategory.COW to 1L),
            ),
            LivestockCommand.RecountCorrection(
                op("op-repo-recount"),
                today,
                sid(PERF_REPO_TARGET_SECTOR),
                mapOf(CattleCategory.COW to 2L, CattleCategory.HEIFER to 1L),
                op("op-repo-mortality"),
            ),
            LivestockCommand.OperationCorrection(
                op("op-repo-correction"),
                today,
                op("op-repo-transfer"),
            ),
        )
    return commands.map { recordSaved(repository, it) }
}

private fun assertRepositoryCommands(operations: List<LivestockOperation>) {
    assertEquals(6, operations.size)
    val initial = operations[0]
    val addition = operations[1]
    val transfer = operations[2]
    val mortality = operations[3]
    val recount = operations[4]
    val correction = operations[5]
    assertEquals(LivestockMovementType.INITIAL_LOAD, initial.type)
    assertEquals(7, initial.entries.size)
    assertEquals(LivestockMovementType.ADDITION, addition.type)
    assertEquals(2, addition.entries.size)
    assertEquals(LivestockMovementType.TRANSFER, transfer.type)
    assertEquals(4, transfer.entries.size)
    assertEquals(LivestockMovementType.MORTALITY, mortality.type)
    assertEquals(1, mortality.entries.size)
    assertEquals(LivestockMovementType.ADJUSTMENT, recount.type)
    assertEquals(op("op-repo-mortality"), recount.correctsOperationId)
    assertEquals(1, recount.entries.size)
    assertEquals(LivestockMovementType.ADJUSTMENT, correction.type)
    assertEquals(op("op-repo-transfer"), correction.correctsOperationId)
    assertEquals(4, correction.entries.size)
    val sequences = operations.map { it.sequenceOrder }
    assertEquals(sequences.sorted(), sequences)
    assertEquals(sequences.size, sequences.toSet().size)
}

private fun assertDatasetShape(sqlite: SupportSQLiteDatabase) {
    val kinds =
        sqlite.query("SELECT DISTINCT kind FROM livestock_operations ORDER BY kind").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }
    assertEquals(LivestockMovementType.entries.map { it.storageKey }.sorted(), kinds)
    val categories =
        sqlite.query("SELECT DISTINCT categoryId FROM livestock_entries ORDER BY categoryId").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }
    assertEquals(CattleCategory.entries.map { it.id }.sorted(), categories)
    sqlite
        .query(
            "SELECT COUNT(*), MIN(sequenceOrder), MAX(sequenceOrder), COUNT(DISTINCT sequenceOrder) " +
                "FROM livestock_operations",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            val count = cursor.getLong(0)
            assertEquals(1L, cursor.getLong(1))
            assertEquals(count, cursor.getLong(2))
            assertEquals(count, cursor.getLong(3))
        }
    sqlite.query("SELECT MIN(effectiveOn), MAX(effectiveOn) FROM livestock_operations").use { cursor ->
        assertTrue(cursor.moveToFirst())
        assertEquals(PERF_START_DAY.toEpochDay(), cursor.getLong(0))
        assertEquals(PERF_TODAY.toEpochDay(), cursor.getLong(1))
    }
}

private fun assertStockReconciles(
    sqlite: SupportSQLiteDatabase,
    stock: Map<SectorId, SectorLivestockStock>,
) {
    val sums = perfSqlSectorCategorySums(sqlite)
    assertTrue(stock.size == 39, "Unexpected stock sector count: ${stock.size}")
    assertEquals(sums.keys.map { it.first }.toSet(), stock.keys.map { it.value }.toSet())
    assertNull(stock[sid(PERF_EMPTY_SECTOR)])
    assertNull(stock[sid("$PERF_EMPTY_FIELD-s1")])
    assertNull(stock[sid("$PERF_AGRI_FIELD-s1")])
    assertNull(stock[sid("$PERF_AGRI_FIELD-s2")])
    val sectorFields = perfSqlSectorFields(sqlite)
    val baselineIds = perfSqlBaselineSectorIds(sqlite)
    val sumsBySector = sums.entries.groupBy({ it.key.first }, { it.key.second to it.value })
    for ((rawSector, _) in sumsBySector) {
        val sectorId = sid(rawSector)
        val actual = assertNotNull(stock[sectorId], "Expected stock entry for $rawSector")
        val expectedTotals =
            sumsBySector.getValue(rawSector).associate { (categoryId, head) ->
                requireNotNull(CattleCategory.fromId(categoryId)) to head
            }
        assertEquals(sectorFields.getValue(rawSector), actual.fieldId.value)
        assertEquals(expectedTotals, actual.totals, "Totals mismatch for $rawSector")
        assertEquals(expectedTotals.keys, actual.knownCategories, "Known categories mismatch for $rawSector")
        assertEquals(expectedTotals.values.sum(), actual.totalHead, "Total head mismatch for $rawSector")
        assertEquals(rawSector in baselineIds, actual.hasBaseline, "Baseline flag mismatch for $rawSector")
    }
    assertSpecialSectorStocks(stock)
}

private fun assertSpecialSectorStocks(stock: Map<SectorId, SectorLivestockStock>) {
    val zeroStock = assertNotNull(stock[sid(PERF_ZERO_SECTOR)])
    assertTrue(zeroStock.hasBaseline)
    assertEquals(CattleCategory.ALL, zeroStock.knownCategories)
    assertEquals(0L, zeroStock.totalHead)
    assertTrue(zeroStock.totals.values.all { it == 0L })
    val drainedStock = assertNotNull(stock[sid(PERF_DRAINED_SECTOR)])
    assertTrue(drainedStock.hasBaseline)
    assertEquals(0L, drainedStock.totalHead)
    assertEquals(CattleCategory.ALL, drainedStock.knownCategories)
    val repoInit = assertNotNull(stock[sid(PERF_REPO_INIT_SECTOR)])
    assertEquals(7L, repoInit.totals[CattleCategory.COW])
    assertEquals(3L, repoInit.totals[CattleCategory.HEIFER])
    assertEquals(1L, repoInit.totals[CattleCategory.MALE_CALF])
    assertEquals(11L, repoInit.totalHead)
    val repoTarget = assertNotNull(stock[sid(PERF_REPO_TARGET_SECTOR)])
    assertEquals(0L, repoTarget.totalHead)
    assertFalse(repoTarget.hasBaseline)
    assertEquals(setOf(CattleCategory.COW, CattleCategory.HEIFER), repoTarget.knownCategories)
}

private suspend fun assertScopeSummary(
    sqlite: SupportSQLiteDatabase,
    database: AgroDatabase,
    stock: Map<SectorId, SectorLivestockStock>,
) {
    val allSectors =
        (PERF_FIELDS + listOf(PERF_EMPTY_FIELD, PERF_AGRI_FIELD)).flatMap { rawField ->
            database.fieldSectorDao().findForField(rawField).map { it.toSector() }
        }
    val summary = summarizeLivestockScope(allSectors, stock)
    val expectedHead = perfSqlTotalHead(sqlite)
    val expectedByCategory = perfSqlCategoryTotals(sqlite)
    val expectedArea =
        allSectors.filter { it.classification == SectorClassification.LIVESTOCK }.sumOf { it.areaSquareMeters }
    val allArea = allSectors.sumOf { it.areaSquareMeters }
    assertTrue(allArea > expectedArea, "Non-livestock sectors should add area outside the denominator")
    assertEquals(expectedHead, summary.head)
    assertEquals(expectedHead, stock.values.sumOf { it.totalHead })
    assertEquals(expectedByCategory, summary.byCategory)
    assertEquals(expectedArea, summary.areaSquareMeters, 0.0)
    val density = assertIs<LivestockDensity.Available>(summary.density)
    assertEquals(expectedHead * 10_000.0 / expectedArea, density.headsPerHectare, 1e-9)
    assertTrue(summary.hasUnrecordedSectors)
    assertTrue(summary.isPartial)
}

private suspend fun assertHistoryAtScale(
    sqlite: SupportSQLiteDatabase,
    repository: RoomLivestockRepository,
    dataset: PerfDataset,
    repoOperations: List<LivestockOperation>,
    measured: PerfReadMeasurements,
) {
    val entryCounts = perfSqlEntryCounts(sqlite)
    assertGlobalHistoryLimits(sqlite, repository, repoOperations, measured, entryCounts)
    assertFieldAndCategoryHistory(sqlite, repository, entryCounts)
    assertSectorScopes(sqlite, repository, entryCounts)
    assertInternalTransferOnce(repository, dataset, entryCounts)
}

private suspend fun assertGlobalHistoryLimits(
    sqlite: SupportSQLiteDatabase,
    repository: RoomLivestockRepository,
    repoOperations: List<LivestockOperation>,
    measured: PerfReadMeasurements,
    entryCounts: Map<String, Int>,
) {
    val history50 = measured.history50
    val history200 = measured.history200
    assertEquals(50, history50.size)
    assertEquals(perfSqlHistoryIds(sqlite, PerfHistorySpec(limit = 50)), history50.map { it.id.value })
    assertNewestFirst(history50)
    assertEntriesPopulated(history50, entryCounts)
    assertEquals(repoOperations.reversed().map { it.id.value }, history50.take(6).map { it.id.value })
    assertEquals(200, history200.size)
    assertEquals(perfSqlHistoryIds(sqlite, PerfHistorySpec(limit = 200)), history200.map { it.id.value })
    assertNewestFirst(history200)
    assertEntriesPopulated(history200, entryCounts)
    val history100 = repository.history(limit = 100).first()
    assertEquals(100, history100.size)
    assertEquals(history50, history100.take(50))
    assertEntriesPopulated(history100, entryCounts)
    val first50Ids = history50.map { it.id.value }.toSet()
    assertTrue(
        history100
            .drop(50)
            .map { it.id.value }
            .toSet()
            .none { it in first50Ids },
    )
    assertEquals(history100, history200.take(100))
    assertEquals(perfSqlHistoryIds(sqlite, PerfHistorySpec(limit = 100)), history100.map { it.id.value })
}

private suspend fun assertFieldAndCategoryHistory(
    sqlite: SupportSQLiteDatabase,
    repository: RoomLivestockRepository,
    entryCounts: Map<String, Int>,
) {
    val fieldHistory =
        repository.history(LivestockHistoryFilter(fieldId = fid("perf-f1")), limit = 50).first()
    assertEquals(
        perfSqlHistoryIds(sqlite, PerfHistorySpec(fieldId = "perf-f1", limit = 50)),
        fieldHistory.map { it.id.value },
    )
    assertNewestFirst(fieldHistory)
    assertEntriesPopulated(fieldHistory, entryCounts)
    assertTrue(fieldHistory.all { operation -> operation.entries.any { it.fieldId.value == "perf-f1" } })
    val categoryHistory =
        repository.history(LivestockHistoryFilter(category = CattleCategory.COW), limit = 50).first()
    assertEquals(
        perfSqlHistoryIds(sqlite, PerfHistorySpec(categoryId = CattleCategory.COW.id, limit = 50)),
        categoryHistory.map { it.id.value },
    )
    assertEntriesPopulated(categoryHistory, entryCounts)
    assertTrue(categoryHistory.all { operation -> operation.entries.any { it.category == CattleCategory.COW } })
}

private suspend fun assertSectorScopes(
    sqlite: SupportSQLiteDatabase,
    repository: RoomLivestockRepository,
    entryCounts: Map<String, Int>,
) {
    val sectorFromHistory =
        repository
            .history(LivestockHistoryFilter(sectorId = sid(PERF_INTERNAL_TRANSFER_FROM)), limit = 500)
            .first()
    val sectorFromCount = perfSqlHistoryCount(sqlite, PERF_INTERNAL_TRANSFER_FROM)
    assertTrue(sectorFromCount < 500, "Sector history unexpectedly exceeds 500 operations: $sectorFromCount")
    assertEquals(sectorFromCount, sectorFromHistory.size)
    assertEquals(
        perfSqlHistoryIds(
            sqlite,
            PerfHistorySpec(sectorId = PERF_INTERNAL_TRANSFER_FROM, limit = 500),
        ),
        sectorFromHistory.map { it.id.value },
    )
    assertEquals(sectorFromHistory.size, sectorFromHistory.map { it.id.value }.toSet().size)
    assertNewestFirst(sectorFromHistory)
    assertEntriesPopulated(sectorFromHistory, entryCounts)
    assertTrue(
        sectorFromHistory.all { operation ->
            operation.entries.any { it.sectorId.value == PERF_INTERNAL_TRANSFER_FROM }
        },
    )
    val sectorToHistory =
        repository
            .history(LivestockHistoryFilter(sectorId = sid(PERF_INTERNAL_TRANSFER_TO)), limit = 500)
            .first()
    assertTrue(
        sectorToHistory.all { operation ->
            operation.entries.any { it.sectorId.value == PERF_INTERNAL_TRANSFER_TO }
        },
    )
    assertEntriesPopulated(sectorToHistory, entryCounts)
}

private suspend fun assertInternalTransferOnce(
    repository: RoomLivestockRepository,
    dataset: PerfDataset,
    entryCounts: Map<String, Int>,
) {
    val sectorFromHistory =
        repository
            .history(LivestockHistoryFilter(sectorId = sid(PERF_INTERNAL_TRANSFER_FROM)), limit = 500)
            .first()
    val sectorToHistory =
        repository
            .history(LivestockHistoryFilter(sectorId = sid(PERF_INTERNAL_TRANSFER_TO)), limit = 500)
            .first()
    val dayFilter = dataset.internalTransferDay
    val fieldDayHistory =
        repository
            .history(
                LivestockHistoryFilter(
                    fieldId = fid("perf-f1"),
                    fromInclusive = dayFilter,
                    toInclusive = dayFilter,
                ),
                limit = 500,
            ).first()
    val globalDayHistory =
        repository
            .history(
                LivestockHistoryFilter(fromInclusive = dayFilter, toInclusive = dayFilter),
                limit = 500,
            ).first()
    assertEntriesPopulated(fieldDayHistory, entryCounts)
    assertEntriesPopulated(globalDayHistory, entryCounts)
    val internalId = op(dataset.internalTransferId)
    assertEquals(1, sectorFromHistory.count { it.id == internalId })
    assertEquals(1, sectorToHistory.count { it.id == internalId })
    assertEquals(1, fieldDayHistory.count { it.id == internalId })
    assertEquals(1, globalDayHistory.count { it.id == internalId })
    val internalOperation = globalDayHistory.single { it.id == internalId }
    assertTrue(
        internalOperation.entries.any {
            it.sectorId.value == PERF_INTERNAL_TRANSFER_FROM && it.deltaHead < 0L
        },
    )
    assertTrue(
        internalOperation.entries.any {
            it.sectorId.value == PERF_INTERNAL_TRANSFER_TO && it.deltaHead > 0L
        },
    )
    assertEquals(entryCounts.getValue(dataset.internalTransferId), internalOperation.entries.size)
    assertTrue(internalOperation.entries.size > 0)
}

private suspend fun assertDailyDeltasReconcile(
    sqlite: SupportSQLiteDatabase,
    repository: RoomLivestockRepository,
    stock: Map<SectorId, SectorLivestockStock>,
    globalDeltas: List<DailyLivestockDelta>,
) {
    assertGlobalDailyDeltas(sqlite, repository, globalDeltas)
    assertSectorAndFieldDeltas(sqlite, repository)
    assertCategoryAndWrongScopeDeltas(sqlite, repository, stock, globalDeltas)
}

private suspend fun assertGlobalDailyDeltas(
    sqlite: SupportSQLiteDatabase,
    repository: RoomLivestockRepository,
    globalDeltas: List<DailyLivestockDelta>,
) {
    val midCutoff = PERF_START_DAY.plusDays(700)
    val lateCutoff = PERF_START_DAY.plusDays(1200)
    assertReconciles("global full", globalDeltas, perfSqlDailyDeltas(sqlite, PerfDeltaSpec(), PERF_TODAY))
    assertReconciles(
        "global mid",
        repository.dailyDeltas(toInclusive = midCutoff).first(),
        perfSqlDailyDeltas(sqlite, PerfDeltaSpec(), midCutoff),
    )
    assertReconciles(
        "global late",
        repository.dailyDeltas(toInclusive = lateCutoff).first(),
        perfSqlDailyDeltas(sqlite, PerfDeltaSpec(), lateCutoff),
    )
    assertTrue(repository.dailyDeltas(toInclusive = PERF_START_DAY.minusDays(1)).first().isEmpty())
}

private suspend fun assertSectorAndFieldDeltas(
    sqlite: SupportSQLiteDatabase,
    repository: RoomLivestockRepository,
) {
    val midCutoff = PERF_START_DAY.plusDays(700)
    val sectorSpec = PerfDeltaSpec(sectorId = PERF_INTERNAL_TRANSFER_FROM)
    assertReconciles(
        "sector mid",
        repository.dailyDeltas(sectorId = sid(PERF_INTERNAL_TRANSFER_FROM), toInclusive = midCutoff).first(),
        perfSqlDailyDeltas(sqlite, sectorSpec, midCutoff),
    )
    assertReconciles(
        "sector full",
        repository.dailyDeltas(sectorId = sid(PERF_INTERNAL_TRANSFER_FROM), toInclusive = PERF_TODAY).first(),
        perfSqlDailyDeltas(sqlite, sectorSpec, PERF_TODAY),
    )
    val fieldSpec = PerfDeltaSpec(fieldId = "perf-f2")
    assertReconciles(
        "field mid",
        repository.dailyDeltas(fieldId = fid("perf-f2"), toInclusive = midCutoff).first(),
        perfSqlDailyDeltas(sqlite, fieldSpec, midCutoff),
    )
    assertReconciles(
        "field full",
        repository.dailyDeltas(fieldId = fid("perf-f2"), toInclusive = PERF_TODAY).first(),
        perfSqlDailyDeltas(sqlite, fieldSpec, PERF_TODAY),
    )
}

private suspend fun assertCategoryAndWrongScopeDeltas(
    sqlite: SupportSQLiteDatabase,
    repository: RoomLivestockRepository,
    stock: Map<SectorId, SectorLivestockStock>,
    globalDeltas: List<DailyLivestockDelta>,
) {
    val midCutoff = PERF_START_DAY.plusDays(700)
    val categorySpec = PerfDeltaSpec(categoryId = CattleCategory.COW.id)
    assertReconciles(
        "category mid",
        repository.dailyDeltas(category = CattleCategory.COW, toInclusive = midCutoff).first(),
        perfSqlDailyDeltas(sqlite, categorySpec, midCutoff),
    )
    assertReconciles(
        "category full",
        repository.dailyDeltas(category = CattleCategory.COW, toInclusive = PERF_TODAY).first(),
        perfSqlDailyDeltas(sqlite, categorySpec, PERF_TODAY),
    )
    assertEquals(globalDeltas.sumOf { it.deltaHead }, stock.values.sumOf { it.totalHead })
    val wrongScope = repository.dailyDeltas(fieldId = fid("perf-f1"), toInclusive = PERF_TODAY).first()
    val f2Oracle = perfSqlDailyDeltas(sqlite, PerfDeltaSpec(fieldId = "perf-f2"), PERF_TODAY)
    assertTrue(
        reconciliationMismatches(wrongScope, f2Oracle).isNotEmpty(),
        "Wrong field scope must not match the f2 SQL oracle",
    )
}

private suspend fun assertHistoryFlags(
    repository: RoomLivestockRepository,
    hasHistoryF1: Boolean,
) {
    assertTrue(hasHistoryF1)
    assertTrue(repository.hasAnyHistory(fid("perf-f2")).first())
    assertFalse(repository.hasAnyHistory(fid(PERF_EMPTY_FIELD)).first())
    assertFalse(repository.hasAnyHistory(fid(PERF_AGRI_FIELD)).first())
    assertFalse(repository.hasAnyHistory(fid("perf-f-absent")).first())
}

private fun assertReconciles(
    label: String,
    actual: List<DailyLivestockDelta>,
    expected: List<DailyLivestockDelta>,
) {
    val mismatches = reconciliationMismatches(actual, expected)
    assertTrue(
        mismatches.isEmpty(),
        "$label mismatches: ${mismatches.take(3).joinToString("; ")}",
    )
}

private fun assertNewestFirst(operations: List<LivestockOperation>) {
    for (index in 0 until operations.size - 1) {
        val current = operations[index]
        val next = operations[index + 1]
        assertTrue(
            current.effectiveOn > next.effectiveOn ||
                (current.effectiveOn == next.effectiveOn && current.sequenceOrder > next.sequenceOrder),
            "History order violated at $index: ${current.id.value} before ${next.id.value}",
        )
    }
}

private fun assertEntriesPopulated(
    operations: List<LivestockOperation>,
    entryCounts: Map<String, Int>,
) {
    operations.forEach { operation ->
        val expectedCount =
            assertNotNull(entryCounts[operation.id.value], "Missing SQL entry count for ${operation.id.value}")
        assertTrue(expectedCount > 0)
        assertEquals(expectedCount, operation.entries.size, "Entry count mismatch for ${operation.id.value}")
    }
}

private suspend fun seedScopeCheckRepository(database: AgroDatabase): RoomLivestockRepository {
    seedPerfBase(database)
    val repository =
        RoomLivestockRepository(database, MutableClock(Instant.parse(PERF_FIXED_CLOCK))) {
            PERF_TODAY
        }
    val commands =
        listOf(
            LivestockCommand.InitialLoad(
                op("scope-init"),
                PERF_TODAY.minusDays(4),
                sid("perf-f1-s1"),
                fullQuantities(CattleCategory.COW to 10L, CattleCategory.HEIFER to 5L),
            ),
            LivestockCommand.Addition(
                op("scope-add"),
                PERF_TODAY.minusDays(3),
                sid("perf-f1-s1"),
                mapOf(CattleCategory.COW to 2L),
            ),
            LivestockCommand.Transfer(
                op("scope-transfer"),
                PERF_TODAY.minusDays(2),
                sid("perf-f1-s1"),
                sid("perf-f2-s1"),
                mapOf(CattleCategory.COW to 3L, CattleCategory.HEIFER to 1L),
            ),
            LivestockCommand.Addition(
                op("scope-add-f2"),
                PERF_TODAY.minusDays(1),
                sid("perf-f2-s1"),
                mapOf(CattleCategory.COW to 4L),
            ),
            LivestockCommand.Mortality(
                op("scope-death-f2"),
                PERF_TODAY,
                sid("perf-f2-s1"),
                mapOf(CattleCategory.COW to 1L),
            ),
        )
    commands.forEach { recordSaved(repository, it) }
    return repository
}

private suspend fun recordSaved(
    repository: RoomLivestockRepository,
    command: LivestockCommand,
): LivestockOperation {
    val saved =
        assertIs<LivestockWriteResult.Saved>(
            repository.record(command),
            "Expected Saved for ${command.operationId.value}",
        )
    assertFalse(saved.alreadyExisted, "Expected new operation for ${command.operationId.value}")
    return saved.operation
}

private fun fullQuantities(vararg pairs: Pair<CattleCategory, Long>): Map<CattleCategory, Long> {
    val provided = pairs.toMap()
    return CattleCategory.entries.associateWith { provided[it] ?: 0L }
}

private fun sid(raw: String): SectorId = requireNotNull(SectorId.parse(raw))

private fun fid(raw: String): FieldId = requireNotNull(FieldId.parse(raw))

private fun op(raw: String): CattleOperationId = requireNotNull(CattleOperationId.parse(raw))

private data class PerfReadMeasurements(
    val stock: Map<SectorId, SectorLivestockStock>,
    val history50: List<LivestockOperation>,
    val history200: List<LivestockOperation>,
    val globalDeltas: List<DailyLivestockDelta>,
    val hasHistoryF1: Boolean,
    val timings: List<Pair<String, Long>>,
) {
    fun summary(): String = timings.joinToString(separator = " ") { (label, millis) -> "${label}Ms=$millis" }
}
