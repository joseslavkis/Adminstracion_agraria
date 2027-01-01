package com.joseslavkis.agro.mobile.core.data.livestock

import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LivestockQueryPlanTest {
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
    fun classifierRejectsFullScanAndAcceptsIndexedLookups() {
        assertTrue(
            ledgerFullScanViolations(listOf("SCAN TABLE livestock_entries"), setOf("livestock_entries")).isNotEmpty(),
        )
        assertTrue(
            ledgerFullScanViolations(
                listOf("SCAN TABLE livestock_operations AS o"),
                setOf("livestock_operations", "o"),
            ).isNotEmpty(),
        )
        assertTrue(ledgerFullScanViolations(listOf("SCAN livestock_entries"), setOf("livestock_entries")).isNotEmpty())
        assertTrue(
            ledgerFullScanViolations(
                listOf(
                    "SCAN TABLE livestock_operations AS o USING INDEX " +
                        "index_livestock_operations_effectiveOn_sequenceOrder",
                ),
                setOf("livestock_operations", "o"),
            ).isEmpty(),
        )
        assertTrue(
            ledgerFullScanViolations(
                listOf("SEARCH TABLE livestock_entries AS e USING INDEX index_livestock_entries_operationId"),
                setOf("livestock_entries", "e"),
            ).isEmpty(),
        )
        assertTrue(
            ledgerFullScanViolations(listOf("SCAN (subquery-1)", "SCAN CONSTANT ROW"), setOf("e", "o")).isEmpty(),
        )
        assertEquals("livestock_entries", unindexedScanRelation("SCAN TABLE livestock_entries AS e"))
        assertEquals("livestock_entries", unindexedScanRelation("SCAN livestock_entries"))
        assertEquals(null, unindexedScanRelation("SCAN TABLE e USING INDEX index_entries"))
        assertEquals(null, unindexedScanRelation("SEARCH TABLE e USING INDEX index_entries"))
    }

    @Test
    fun hotQueriesUseIndexesBeforeAndAfterAnalyze() =
        runBlocking {
            val database = harness.file("perf-query-plan.db")
            seedPerfBase(database)
            val dataset = generatePerfDataset()
            insertPerfDataset(database, dataset, chunkSize = 200)
            val sqlite = database.openHelper.writableDatabase
            verifyIndicesOnDisk(sqlite)
            val queries = buildPerfQueries(dataset)
            val before =
                queries.map { query ->
                    captureQueryPlan(sqlite, "${query.label}:preAnalyze", query.sql, query.args)
                }
            sqlite.execSQL("ANALYZE")
            val after =
                queries.map { query ->
                    captureQueryPlan(sqlite, "${query.label}:postAnalyze", query.sql, query.args)
                }
            val changedLabels =
                queries.indices
                    .filter { index -> before[index].details != after[index].details }
                    .map { queries[it].label }
            println("PERF_EQP_DIFF_LABELS ${changedLabels.joinToString(",") { it }}")
            for (plan in before + after) {
                val query = queries.first { it.label == plan.label.substringBefore(":") }
                requireIndexedPlan(plan)
                if (query.policy == PlanPolicy.HISTORY) {
                    requireIndexedEntrySearch(plan)
                    historyEntryIndexes.forEach { fragment ->
                        assertTrue(
                            fragment in plan.summary,
                            "Expected $fragment in ${plan.label}: ${plan.summary}",
                        )
                    }
                }
                query.expectedFragments.forEach { fragment ->
                    assertTrue(fragment in plan.summary, "Expected $fragment in ${plan.label}: ${plan.summary}")
                }
            }
            val control =
                captureQueryPlan(
                    sqlite,
                    "unindexedControl",
                    "SELECT * FROM livestock_entries WHERE deltaHead > ?",
                    arrayOf<Any?>(0L),
                )
            assertTrue(
                ledgerFullScanViolations(control.details, setOf("livestock_entries")).isNotEmpty(),
                "Expected unindexed control to full-scan livestock_entries, got ${control.summary}",
            )
        }

    private fun verifyIndicesOnDisk(sqlite: SupportSQLiteDatabase) {
        val operationsIndices = indexList(sqlite, "livestock_operations")
        val entriesIndices = indexList(sqlite, "livestock_entries")
        println("PERF_INDEX[livestock_operations] $operationsIndices")
        println("PERF_INDEX[livestock_entries] $entriesIndices")
        assertEquals(
            mapOf(
                "index_livestock_operations_sequenceOrder" to true,
                "index_livestock_operations_effectiveOn_sequenceOrder" to false,
                "index_livestock_operations_correctsOperationId" to false,
            ),
            operationsIndices,
        )
        assertEquals(
            mapOf(
                "index_livestock_entries_operationId" to false,
                "index_livestock_entries_sectorId_categoryId" to false,
                "index_livestock_entries_fieldId" to false,
            ),
            entriesIndices,
        )
    }

    private fun indexList(
        sqlite: SupportSQLiteDatabase,
        table: String,
    ): Map<String, Boolean> {
        val result = sortedMapOf<String, Boolean>()
        sqlite.query("PRAGMA index_list(`$table`)").use { cursor ->
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            val uniqueIndex = cursor.getColumnIndexOrThrow("unique")
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIndex)
                if (!name.startsWith("sqlite_autoindex_")) {
                    result[name] = cursor.getInt(uniqueIndex) != 0
                }
            }
        }
        return result
    }

    private fun buildPerfQueries(dataset: PerfDataset): List<PerfQuery> =
        planAggregateQueries() +
            planHistoryQueries() +
            planEntryQueries(dataset) +
            planDeltaQueries() +
            planLookupQueries()

    private fun planAggregateQueries(): List<PerfQuery> =
        listOf(
            PerfQuery(
                label = "sectorCategorySums",
                sql =
                    "SELECT sectorId, fieldId, categoryId, SUM(deltaHead) AS head FROM livestock_entries " +
                        "GROUP BY sectorId, categoryId ORDER BY sectorId ASC, categoryId ASC",
                args = emptyArray(),
                policy = PlanPolicy.INDEXED_LOOKUP,
                expectedFragments = listOf("index_livestock_entries_sectorId_categoryId"),
            ),
            PerfQuery(
                label = "baselineSectorIds",
                sql =
                    "SELECT DISTINCT e.sectorId FROM livestock_entries e " +
                        "INNER JOIN livestock_operations o ON o.id = e.operationId " +
                        "WHERE o.kind = 'initial_load' ORDER BY e.sectorId ASC",
                args = emptyArray(),
                policy = PlanPolicy.INDEXED_LOOKUP,
                expectedFragments =
                    listOf(
                        "index_livestock_entries_sectorId_categoryId",
                        "sqlite_autoindex_livestock_operations_1",
                    ),
            ),
        )

    private fun planHistoryQueries(): List<PerfQuery> =
        listOf(
            historyQuery("historyGlobal", PerfHistorySpec(limit = 50)),
            historyQuery("historySector", PerfHistorySpec(sectorId = "perf-f1-s1", limit = 50)),
            historyQuery("historyField", PerfHistorySpec(fieldId = "perf-f1", limit = 50)),
            historyQuery("historyCategory", PerfHistorySpec(categoryId = "vacas", limit = 50)),
            historyQuery(
                "historyDateRange",
                PerfHistorySpec(
                    fromEpoch = PERF_START_DAY.plusDays(500).toEpochDay(),
                    toEpoch = PERF_START_DAY.plusDays(900).toEpochDay(),
                    limit = 50,
                ),
            ),
        )

    private fun planEntryQueries(dataset: PerfDataset): List<PerfQuery> {
        val someId = PERF_INTERNAL_TRANSFER_ID
        val batchIds = dataset.operations.takeLast(50).map { it.operation.id }
        val sectorIds = listOf("perf-f1-s1", "perf-f1-s2", "perf-f2-s1")
        return listOf(
            PerfQuery(
                label = "entriesForOperation",
                sql = "SELECT * FROM livestock_entries WHERE operationId = ? ORDER BY rowid ASC",
                args = arrayOf<Any?>(someId),
                policy = PlanPolicy.INDEXED_LOOKUP,
                expectedFragments = listOf("index_livestock_entries_operationId"),
            ),
            PerfQuery(
                label = "entriesForOperations50",
                sql =
                    "SELECT * FROM livestock_entries WHERE operationId IN (${placeholders(batchIds.size)}) " +
                        "ORDER BY rowid ASC",
                args = batchIds.toTypedArray(),
                policy = PlanPolicy.INDEXED_LOOKUP,
                expectedFragments = listOf("index_livestock_entries_operationId"),
            ),
            PerfQuery(
                label = "ledgerRowsForSectors",
                sql =
                    "SELECT e.*, o.effectiveOn AS effectiveOn, o.sequenceOrder AS sequenceOrder " +
                        "FROM livestock_entries e INNER JOIN livestock_operations o ON o.id = e.operationId " +
                        "WHERE e.sectorId IN (${placeholders(sectorIds.size)}) " +
                        "ORDER BY o.effectiveOn ASC, o.sequenceOrder ASC, e.rowid ASC",
                args = sectorIds.toTypedArray(),
                policy = PlanPolicy.INDEXED_LOOKUP,
                expectedFragments =
                    listOf(
                        "index_livestock_entries_sectorId_categoryId",
                        "sqlite_autoindex_livestock_operations_1",
                    ),
            ),
        )
    }

    private fun planDeltaQueries(): List<PerfQuery> {
        val todayEpoch = PERF_TODAY.toEpochDay()
        return listOf(
            dailyDeltasQuery("dailyDeltasGlobal", PerfDeltaSpec(), todayEpoch),
            dailyDeltasQuery("dailyDeltasSector", PerfDeltaSpec(sectorId = "perf-f1-s1"), todayEpoch),
            dailyDeltasQuery("dailyDeltasField", PerfDeltaSpec(fieldId = "perf-f1"), todayEpoch),
            dailyDeltasQuery("dailyDeltasCategory", PerfDeltaSpec(categoryId = "vacas"), todayEpoch),
        )
    }

    private fun planLookupQueries(): List<PerfQuery> {
        val someId = PERF_INTERNAL_TRANSFER_ID
        val sectorIds = listOf("perf-f1-s1", "perf-f1-s2", "perf-f2-s1")
        return listOf(
            PerfQuery(
                label = "hasFieldEntries",
                sql = "SELECT EXISTS(SELECT 1 FROM livestock_entries WHERE fieldId = ?)",
                args = arrayOf<Any?>("perf-f1"),
                policy = PlanPolicy.INDEXED_LOOKUP,
                expectedFragments = listOf("USING COVERING INDEX index_livestock_entries_fieldId"),
            ),
            PerfQuery(
                label = "operationDigest",
                sql = "SELECT payloadDigest FROM livestock_operations WHERE id = ?",
                args = arrayOf<Any?>(someId),
                policy = PlanPolicy.INDEXED_LOOKUP,
                expectedFragments = listOf("sqlite_autoindex_livestock_operations_1"),
            ),
            PerfQuery(
                label = "findOperation",
                sql = "SELECT * FROM livestock_operations WHERE id = ?",
                args = arrayOf<Any?>(someId),
                policy = PlanPolicy.INDEXED_LOOKUP,
                expectedFragments = listOf("sqlite_autoindex_livestock_operations_1"),
            ),
            PerfQuery(
                label = "countEntriesForSectors",
                sql = "SELECT COUNT(*) FROM livestock_entries WHERE sectorId IN (${placeholders(sectorIds.size)})",
                args = sectorIds.toTypedArray(),
                policy = PlanPolicy.INDEXED_LOOKUP,
                expectedFragments = listOf("USING COVERING INDEX index_livestock_entries_sectorId_categoryId"),
            ),
        )
    }

    private fun historyQuery(
        label: String,
        spec: PerfHistorySpec,
    ): PerfQuery =
        PerfQuery(
            label = label,
            sql =
                "SELECT o.* FROM livestock_operations o " +
                    "WHERE (? IS NULL OR EXISTS (" +
                    "SELECT 1 FROM livestock_entries e WHERE e.operationId = o.id AND e.sectorId = ?)) " +
                    "AND (? IS NULL OR EXISTS (" +
                    "SELECT 1 FROM livestock_entries e WHERE e.operationId = o.id AND e.fieldId = ?)) " +
                    "AND (? IS NULL OR EXISTS (" +
                    "SELECT 1 FROM livestock_entries e WHERE e.operationId = o.id AND e.categoryId = ?)) " +
                    "AND (? IS NULL OR o.effectiveOn >= ?) " +
                    "AND (? IS NULL OR o.effectiveOn <= ?) " +
                    "ORDER BY o.effectiveOn DESC, o.sequenceOrder DESC LIMIT ?",
            args =
                arrayOf<Any?>(
                    spec.sectorId,
                    spec.sectorId,
                    spec.fieldId,
                    spec.fieldId,
                    spec.categoryId,
                    spec.categoryId,
                    spec.fromEpoch,
                    spec.fromEpoch,
                    spec.toEpoch,
                    spec.toEpoch,
                    spec.limit,
                ),
            policy = PlanPolicy.HISTORY,
            expectedFragments = listOf("index_livestock_operations_effectiveOn_sequenceOrder"),
        )

    private fun dailyDeltasQuery(
        label: String,
        spec: PerfDeltaSpec,
        toEpoch: Long,
    ): PerfQuery =
        PerfQuery(
            label = label,
            sql =
                "SELECT o.effectiveOn AS epochDay, SUM(e.deltaHead) AS deltaHead " +
                    "FROM livestock_entries e INNER JOIN livestock_operations o ON o.id = e.operationId " +
                    "WHERE o.effectiveOn <= ? " +
                    "AND (? IS NULL OR e.sectorId = ?) " +
                    "AND (? IS NULL OR e.fieldId = ?) " +
                    "AND (? IS NULL OR e.categoryId = ?) " +
                    "GROUP BY o.effectiveOn ORDER BY o.effectiveOn ASC",
            args =
                arrayOf<Any?>(
                    toEpoch,
                    spec.sectorId,
                    spec.sectorId,
                    spec.fieldId,
                    spec.fieldId,
                    spec.categoryId,
                    spec.categoryId,
                ),
            policy = PlanPolicy.INDEXED_LOOKUP,
            expectedFragments =
                listOf(
                    "index_livestock_operations_effectiveOn_sequenceOrder",
                    "index_livestock_entries_operationId",
                ),
        )

    private fun placeholders(count: Int): String = List(count) { "?" }.joinToString(", ")

    private enum class PlanPolicy {
        INDEXED_LOOKUP,
        HISTORY,
    }

    private data class PerfQuery(
        val label: String,
        val sql: String,
        val args: Array<Any?>,
        val policy: PlanPolicy,
        val expectedFragments: List<String> = emptyList(),
    )

    private companion object {
        val historyEntryIndexes =
            listOf(
                "index_livestock_entries_sectorId_categoryId",
                "index_livestock_entries_fieldId",
                "index_livestock_entries_operationId",
            )
    }
}
