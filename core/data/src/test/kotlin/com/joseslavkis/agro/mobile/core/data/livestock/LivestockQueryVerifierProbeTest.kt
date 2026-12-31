package com.joseslavkis.agro.mobile.core.data.livestock

import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.fields.MutableClock
import com.joseslavkis.agro.mobile.core.data.fields.TestDatabases
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockCommand
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockError
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockHistoryFilter
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockWriteResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LivestockQueryVerifierProbeTest {
    private val clock = MutableClock(Instant.parse("2026-12-30T12:00:00.123456789Z"))
    private lateinit var databases: TestDatabases

    @BeforeTest
    fun setUp() {
        databases = TestDatabases(RuntimeEnvironment.getApplication())
    }

    @AfterTest
    fun tearDown() {
        databases.close()
    }

    @Test
    fun missingAndIneligibleSectorsReturnTypedRejectionsWithoutWriting() =
        runBlocking {
            val database = databases.memory()
            seedVerifierSectors(database)
            val repo = RoomLivestockRepository(database, clock) { VERIFIER_TODAY }
            vsaved(repo.record(vinit("op-init", vday(-3), "s1", vquantities(10, 5))))
            val before = logicalSnapshot(repo, database)

            val expectations =
                mapOf(
                    "s-missing" to LivestockError.SECTOR_NOT_FOUND,
                    "s-agro" to LivestockError.INELIGIBLE_SECTOR,
                    "s-nonprod" to LivestockError.INELIGIBLE_SECTOR,
                    "s-fagri" to LivestockError.INELIGIBLE_SECTOR,
                )
            expectations.forEach { (rawSector, error) ->
                nonRecountCommands(rawSector).forEach { command ->
                    vrejectedWith(repo.record(command), error)
                    assertNull(database.livestockDao().findOperation(command.operationId.value))
                }
            }
            nonMissingBadSectors().forEach { rawSector ->
                val command = vrecount("bad-rc-$rawSector", vday(0), rawSector, mapOf(CattleCategory.COW to 1L))
                val result = repo.record(command)
                vrejectedWith(result, LivestockError.INELIGIBLE_SECTOR)
            }
            assertEquals(before, logicalSnapshot(repo, database))
            assertDbIntegrityClean(database)
        }

    @Test
    fun historyLimitIsValidatedBeforeQueryAndEmptyScopesReturnEmpty() =
        runBlocking {
            val database = databases.memory()
            seedVerifierSectors(database)
            val repo = RoomLivestockRepository(database, clock) { VERIFIER_TODAY }
            vsaved(repo.record(vadd("one", vday(-1), "s1", mapOf(CattleCategory.COW to 1L))))

            listOf(Int.MIN_VALUE, -1, 0, 501, Int.MAX_VALUE).forEach { badLimit ->
                assertFailsWith<IllegalArgumentException> { repo.history(LivestockHistoryFilter(), badLimit) }
            }
            assertEquals(1, repo.history(LivestockHistoryFilter(), 1).first().size)
            assertEquals(1, repo.history(LivestockHistoryFilter(), 500).first().size)
            assertEquals(emptyList(), repo.history(LivestockHistoryFilter(sectorId = vsid("s-missing")), 10).first())
            assertTrue(repo.sectorStock().first().containsKey(vsid("s1")))
        }

    @Test
    fun hasAnyHistoryDistinguishesKnownZeroAndSurvivesStockZero() =
        runBlocking {
            val database = databases.memory()
            seedVerifierSectors(database)
            val repo = RoomLivestockRepository(database, clock) { VERIFIER_TODAY }
            assertFalse(repo.hasAnyHistory(vfid("f1")).first())
            assertNull(repo.sectorStock().first()[vsid("s1")])

            vsaved(repo.record(vinit("init-zero", vday(-2), "s1", vquantities(0, 0))))
            val knownZero = repo.sectorStock().first().getValue(vsid("s1"))
            assertEquals(0L, knownZero.totalHead)
            assertTrue(knownZero.hasBaseline)
            assertFalse(knownZero.isPartial)
            assertEquals(CattleCategory.ALL, knownZero.knownCategories)
            assertNull(repo.sectorStock().first()[vsid("s2")])
            assertTrue(repo.hasAnyHistory(vfid("f1")).first())

            vsaved(repo.record(vinit("init-live", vday(-2), "s2", vquantities(5, 0))))
            vsaved(repo.record(vdeath("mort-all", vday(-1), "s2", mapOf(CattleCategory.COW to 5L))))
            assertEquals(
                0L,
                repo
                    .sectorStock()
                    .first()
                    .getValue(vsid("s2"))
                    .totalHead,
            )
            assertTrue(repo.hasAnyHistory(vfid("f1")).first())
            assertFalse(repo.hasAnyHistory(vfid("f2")).first())
        }

    @Test
    fun generatedHistoriesReconcileStockDailyDeltasAndFieldIds() =
        runBlocking {
            val database = databases.memory()
            val sectorNames = seedGeneratedBase(database)
            val repo = RoomLivestockRepository(database, clock) { VERIFIER_TODAY }
            val stats = runGeneratedScenario(repo)

            assertTrue(stats.savedCount >= 150, "Expected many committed ops, got $stats")
            assertTrue(stats.rejectedCount >= 30, "Expected rejected commands exercised, got $stats")
            assertTrue(stats.replayCount >= 20, "Expected replays exercised, got $stats")
            assertTrue(stats.conflictCount >= 10, "Expected conflicts exercised, got $stats")

            val stock = repo.sectorStock().first()
            val allOps = repo.history(LivestockHistoryFilter(), limit = 500).first()
            assertEquals(stats.savedCount + 4, allOps.size)
            assertEquals(allOps.size, allOps.map { it.id }.toSet().size)
            assertEntryFieldIdsMatchSectors(database)

            assertTrue(stock.values.sumOf { it.totalHead } > 0L)
            assertGlobalCategoryTotals(repo, database)
            assertSectorDeltasMatch(repo, database, sectorNames + listOf("s-f3-live", "s-f1-agro"))
            assertFieldDeltasMatch(repo, database)
            assertDbIntegrityClean(database)
        }

    private suspend fun seedGeneratedBase(database: AgroDatabase): List<String> {
        insertRepoField(database, "f1", livestock = true)
        insertRepoField(database, "f2", livestock = true)
        insertRepoField(database, "f3", livestock = false)
        listOf("a", "b", "c").forEach { insertRepoSector(database, "s1$it", "f1", "LIVESTOCK") }
        listOf("d", "e").forEach { insertRepoSector(database, "s2$it", "f2", "LIVESTOCK") }
        insertRepoSector(database, "s-f3-live", "f3", "LIVESTOCK")
        insertRepoSector(database, "s-f1-agro", "f1", "AGRICULTURAL")
        val repo = RoomLivestockRepository(database, clock) { VERIFIER_TODAY }
        listOf("s1a", "s1b", "s1c").forEachIndexed { idx, s ->
            vsaved(repo.record(vinit("seed-init-$s", vday(-60), s, vquantities(100L + idx * 10, 40L))))
        }
        vsaved(repo.record(vinit("seed-init-s2d", vday(-50), "s2d", vquantities(80L, 30L))))
        return listOf("s1a", "s1b", "s1c", "s2d", "s2e")
    }

    private class GenStats(
        var savedCount: Int = 0,
        var rejectedCount: Int = 0,
        var replayCount: Int = 0,
        var conflictCount: Int = 0,
    )

    private suspend fun runGeneratedScenario(repo: RoomLivestockRepository): GenStats {
        val sectors = listOf("s1a", "s1b", "s1c", "s2d", "s2e")
        val random = kotlin.random.Random(20261230)
        val stats = GenStats()
        val recordedIds = mutableListOf<String>()
        val originalCommands = mutableMapOf<String, LivestockCommand>()

        repeat(280) { step ->
            val on = vday(-55L + random.nextInt(56))
            val s1 = sectors.random(random)
            val command = generatedCommand(step, on, s1, random, recordedIds)
            when (val result = repo.record(command)) {
                is LivestockWriteResult.Saved -> {
                    if (result.alreadyExisted) {
                        stats.replayCount++
                    } else {
                        stats.savedCount++
                        recordedIds.add(command.operationId.value)
                        originalCommands[command.operationId.value] = command
                    }
                }

                is LivestockWriteResult.Rejected -> {
                    stats.rejectedCount++
                }

                LivestockWriteResult.OperationConflict -> {
                    stats.conflictCount++
                }
            }
            if (step % 11 == 0 && originalCommands.isNotEmpty()) {
                val key = originalCommands.keys.random(random)
                val retry = repo.record(originalCommands.getValue(key))
                assertTrue(retry is LivestockWriteResult.Saved && retry.alreadyExisted, "Retry of $key failed: $retry")
                stats.replayCount++
            }
            if (step % 17 == 0 && originalCommands.isNotEmpty()) {
                val key = originalCommands.keys.random(random)
                val bad = vadd(key, originalCommands.getValue(key).effectiveOn, s1, mapOf(CattleCategory.BULL to 999L))
                assertEquals(LivestockWriteResult.OperationConflict, repo.record(bad))
                stats.conflictCount++
            }
        }
        return stats
    }

    private suspend fun generatedCommand(
        step: Int,
        on: java.time.LocalDate,
        s1: String,
        random: kotlin.random.Random,
        recordedIds: List<String>,
    ): LivestockCommand {
        val candidates = listOf("s1a", "s1b", "s1c", "s2d", "s2e").filter { it != s1 }
        val s2 = candidates.random(random)
        val id = "gen-$step"
        val q = mapOf(CattleCategory.COW to (1L + random.nextInt(15).toLong()), CattleCategory.HEIFER to 1L)
        return when (step % 7) {
            0 -> vinit(id, on, s1, vquantities(10L + random.nextInt(20), 5L))
            1 -> vadd(id, on, s1, q)
            2 -> vmove(id, on, s1, s2, q)
            3 -> LivestockCommand.Reclassification(vop(id), on, vsid(s1), CattleCategory.COW, CattleCategory.HEIFER, 3L)
            4 -> vdeath(id, on, s1, mapOf(CattleCategory.COW to (1L + random.nextInt(8).toLong())))
            5 -> vrecount(id, on, s1, mapOf(CattleCategory.COW to (5L + random.nextInt(20).toLong())))
            else -> if (recordedIds.isEmpty()) vadd(id, on, s1, q) else vcorr(id, on, recordedIds.random(random))
        }
    }

    private fun assertEntryFieldIdsMatchSectors(database: AgroDatabase) {
        val sql =
            "SELECT COUNT(*) FROM livestock_entries e " +
                "JOIN field_sectors s ON s.id = e.sectorId WHERE e.fieldId <> s.fieldId"
        assertEquals(0, countSql(database, sql))
    }

    private suspend fun assertGlobalCategoryTotals(
        repo: RoomLivestockRepository,
        database: AgroDatabase,
    ) {
        val stock = repo.sectorStock().first()
        CattleCategory.entries.forEach { category ->
            val stockSum = stock.values.sumOf { it.totals[category] ?: 0L }
            val sql =
                "SELECT COALESCE(SUM(deltaHead), 0) FROM livestock_entries WHERE categoryId = ?"
            val sqlSum = sumSql(database, sql, category.id)
            val deltaSum =
                repo
                    .dailyDeltas(category = category, toInclusive = VERIFIER_TODAY)
                    .first()
                    .sumOf { it.deltaHead }
            assertEquals(stockSum, sqlSum, "stock vs SQL sum mismatch for $category")
            assertEquals(stockSum, deltaSum, "stock vs dailyDeltas sum mismatch for $category")
        }
    }

    private suspend fun assertSectorDeltasMatch(
        repo: RoomLivestockRepository,
        database: AgroDatabase,
        names: List<String>,
    ) {
        val stock = repo.sectorStock().first()
        names.forEach { raw ->
            val sectorId = vsid(raw)
            CattleCategory.entries.forEach { category ->
                val expected = stock[sectorId]?.totals?.get(category) ?: 0L
                val deltas =
                    repo.dailyDeltas(sectorId = sectorId, category = category, toInclusive = VERIFIER_TODAY).first()
                assertTrue(deltas.zipWithNext().all { (a, b) -> a.day < b.day })
                assertEquals(expected, deltas.sumOf { it.deltaHead }, "sector $raw category $category mismatch")
            }
            assertCutoffReconciliation(repo, database, raw)
        }
    }

    private suspend fun assertCutoffReconciliation(
        repo: RoomLivestockRepository,
        database: AgroDatabase,
        raw: String,
    ) {
        listOf(1L, 7L, 15L, 30L, 55L).forEach { back ->
            val cutoff = vday(-back)
            CattleCategory.entries.take(3).forEach { category ->
                val cumulative =
                    repo.dailyDeltas(sectorId = vsid(raw), category = category, toInclusive = cutoff).first()
                assertTrue(cumulative.all { it.day <= cutoff })
                val sql =
                    "SELECT COALESCE(SUM(e.deltaHead), 0) FROM livestock_entries e " +
                        "INNER JOIN livestock_operations o ON o.id = e.operationId " +
                        "WHERE e.sectorId = ? AND e.categoryId = ? AND o.effectiveOn <= ?"
                val expected = sumSql(database, sql, raw, category.id, cutoff.toEpochDay().toString())
                assertEquals(expected, cumulative.sumOf { it.deltaHead }, "cutoff $cutoff s=$raw cat=$category")
            }
        }
    }

    private suspend fun assertFieldDeltasMatch(
        repo: RoomLivestockRepository,
        database: AgroDatabase,
    ) {
        val stock = repo.sectorStock().first()
        listOf("f1", "f2", "f3").forEach { fieldRaw ->
            val fieldId = vfid(fieldRaw)
            val fieldOps = repo.history(LivestockHistoryFilter(fieldId = fieldId), limit = 500).first()
            assertEquals(fieldOps.size, fieldOps.map { it.id }.toSet().size)
            CattleCategory.entries.forEach { category ->
                val expected = stock.values.filter { it.fieldId == fieldId }.sumOf { it.totals[category] ?: 0L }
                val deltaSum =
                    repo
                        .dailyDeltas(fieldId = fieldId, category = category, toInclusive = VERIFIER_TODAY)
                        .first()
                        .sumOf { it.deltaHead }
                assertEquals(expected, deltaSum, "field $fieldRaw category $category mismatch")
            }
            val expectedHistory =
                countSql(database, "SELECT COUNT(*) FROM livestock_entries WHERE fieldId = '$fieldRaw'") > 0
            assertEquals(expectedHistory, repo.hasAnyHistory(fieldId).first())
        }
        assertTrue(repo.hasAnyHistory(vfid("f1")).first())
        assertFalse(repo.hasAnyHistory(vfid("f3")).first())
    }

    private fun nonMissingBadSectors(): List<String> = listOf("s-agro", "s-nonprod", "s-fagri")

    private fun nonRecountCommands(rawSector: String): List<LivestockCommand> =
        listOf(
            vinit("bad-init-$rawSector", vday(0), rawSector, vcow(1L)),
            vadd("bad-add-$rawSector", vday(0), rawSector, mapOf(CattleCategory.COW to 1L)),
            vdeath("bad-mort-$rawSector", vday(0), rawSector, mapOf(CattleCategory.COW to 1L)),
            LivestockCommand.Reclassification(
                vop("bad-reclass-$rawSector"),
                vday(0),
                vsid(rawSector),
                CattleCategory.COW,
                CattleCategory.HEIFER,
                1L,
            ),
            vmove("bad-from-$rawSector", vday(0), rawSector, "s2", mapOf(CattleCategory.COW to 1L)),
            vmove("bad-to-$rawSector", vday(0), "s1", rawSector, mapOf(CattleCategory.COW to 1L)),
        )
}
