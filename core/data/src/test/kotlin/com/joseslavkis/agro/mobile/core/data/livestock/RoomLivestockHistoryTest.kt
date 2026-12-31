package com.joseslavkis.agro.mobile.core.data.livestock

import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.fields.MutableClock
import com.joseslavkis.agro.mobile.core.data.fields.TestDatabases
import com.joseslavkis.agro.mobile.core.data.fields.fieldId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleOperationId
import com.joseslavkis.agro.mobile.core.domain.livestock.DailyLivestockDelta
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockCommand
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockEntry
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockHistoryFilter
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockWriteResult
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
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomLivestockHistoryTest {
    private val clock = MutableClock(Instant.parse("2026-12-30T12:00:00.123456789Z"))
    private val today = LocalDate.of(2026, 12, 30)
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
    fun historyReturnsTransfersOnceWithAllEntriesAndSectorFieldViews() =
        runBlocking {
            val repository = seedHistory(databases.memory())
            val all = repository.history().first()
            assertEquals(listOf("op6", "op5", "op4", "op3", "op2", "op1"), all.map { it.id.value })
            assertEquals(1, all.count { it.id == op("op3") })
            val cross = all.single { it.id == op("op3") }
            assertEquals(
                listOf(
                    LivestockEntry(sid("a1"), fieldId("f1"), CattleCategory.COW, -3L),
                    LivestockEntry(sid("a1"), fieldId("f1"), CattleCategory.HEIFER, -1L),
                    LivestockEntry(sid("b1"), fieldId("f2"), CattleCategory.COW, 3L),
                    LivestockEntry(sid("b1"), fieldId("f2"), CattleCategory.HEIFER, 1L),
                ),
                cross.entries,
            )

            val originView = repository.history(LivestockHistoryFilter(sectorId = sid("a1"))).first()
            val destinationView = repository.history(LivestockHistoryFilter(sectorId = sid("b1"))).first()
            assertEquals(listOf("op5", "op3", "op2", "op1"), originView.map { it.id.value })
            assertEquals(listOf("op6", "op4", "op3"), destinationView.map { it.id.value })
            assertEquals(cross, originView.single { it.id == op("op3") })
            assertEquals(cross, destinationView.single { it.id == op("op3") })

            val originField = repository.history(LivestockHistoryFilter(fieldId = fieldId("f1"))).first()
            val destinationField = repository.history(LivestockHistoryFilter(fieldId = fieldId("f2"))).first()
            assertEquals(listOf("op5", "op3", "op2", "op1"), originField.map { it.id.value })
            assertEquals(listOf("op6", "op4", "op3"), destinationField.map { it.id.value })
            assertEquals(cross, originField.single { it.id == op("op3") })
            assertEquals(cross, destinationField.single { it.id == op("op3") })

            val heiferHistory = repository.history(LivestockHistoryFilter(category = CattleCategory.HEIFER)).first()
            assertEquals(listOf("op6", "op3", "op1"), heiferHistory.map { it.id.value })
            assertEquals(cross, heiferHistory.single { it.id == op("op3") })
            val cowHistory = repository.history(LivestockHistoryFilter(category = CattleCategory.COW)).first()
            assertEquals(listOf("op5", "op4", "op3", "op2", "op1"), cowHistory.map { it.id.value })
        }

    @Test
    fun historyOrdersSameDayOperationsAndAppliesDateRangeAndLimit() =
        runBlocking<Unit> {
            val repository = seedHistory(databases.memory())
            val all = repository.history().first()
            val op3 = all.single { it.id == op("op3") }
            val op4 = all.single { it.id == op("op4") }
            assertEquals(day(-3), op3.effectiveOn)
            assertEquals(day(-3), op4.effectiveOn)
            assertTrue(op4.sequenceOrder > op3.sequenceOrder)
            assertEquals(listOf("op6", "op5", "op4", "op3", "op2", "op1"), all.map { it.id.value })

            val range =
                repository
                    .history(LivestockHistoryFilter(fromInclusive = day(-3), toInclusive = day(-2)))
                    .first()
            assertEquals(listOf("op5", "op4", "op3"), range.map { it.id.value })
            val cutoff = repository.history(LivestockHistoryFilter(toInclusive = day(-4))).first()
            assertEquals(listOf("op2", "op1"), cutoff.map { it.id.value })
            val fromOnly = repository.history(LivestockHistoryFilter(fromInclusive = day(-2))).first()
            assertEquals(listOf("op6", "op5"), fromOnly.map { it.id.value })
            val combined =
                repository
                    .history(
                        LivestockHistoryFilter(
                            fieldId = fieldId("f1"),
                            category = CattleCategory.HEIFER,
                            fromInclusive = day(-3),
                            toInclusive = day(-2),
                        ),
                    ).first()
            assertEquals(listOf("op3"), combined.map { it.id.value })

            assertEquals(listOf("op6", "op5"), repository.history(limit = 2).first().map { it.id.value })
            val f2Limited =
                repository
                    .history(LivestockHistoryFilter(fieldId = fieldId("f2")), limit = 2)
                    .first()
            assertEquals(listOf("op6", "op4"), f2Limited.map { it.id.value })
            assertEquals(1, repository.history(limit = 1).first().size)
            assertEquals(6, repository.history(limit = 500).first().size)
            assertFailsWith<IllegalArgumentException> { repository.history(limit = 0) }
            assertFailsWith<IllegalArgumentException> { repository.history(limit = 501) }
        }

    @Test
    fun dailyDeltasAggregateNetPerDayByScope() =
        runBlocking {
            val repository = seedHistory(databases.memory())
            val global = repository.dailyDeltas(toInclusive = today).first()
            assertEquals(
                listOf(
                    DailyLivestockDelta(day(-5), 15L),
                    DailyLivestockDelta(day(-4), 2L),
                    DailyLivestockDelta(day(-3), 4L),
                    DailyLivestockDelta(day(-2), 0L),
                    DailyLivestockDelta(day(-1), -1L),
                ),
                global,
            )
            assertEquals(
                listOf(
                    DailyLivestockDelta(day(-5), 15L),
                    DailyLivestockDelta(day(-4), 2L),
                    DailyLivestockDelta(day(-3), -4L),
                    DailyLivestockDelta(day(-2), 0L),
                ),
                repository.dailyDeltas(fieldId = fieldId("f1"), toInclusive = today).first(),
            )
            assertEquals(
                listOf(DailyLivestockDelta(day(-3), 8L), DailyLivestockDelta(day(-1), -1L)),
                repository.dailyDeltas(fieldId = fieldId("f2"), toInclusive = today).first(),
            )
            assertEquals(
                listOf(
                    DailyLivestockDelta(day(-5), 15L),
                    DailyLivestockDelta(day(-4), 2L),
                    DailyLivestockDelta(day(-3), -4L),
                    DailyLivestockDelta(day(-2), -1L),
                ),
                repository.dailyDeltas(sectorId = sid("a1"), toInclusive = today).first(),
            )
            assertEquals(
                listOf(DailyLivestockDelta(day(-2), 1L)),
                repository.dailyDeltas(sectorId = sid("a2"), toInclusive = today).first(),
            )
        }

    @Test
    fun dailyDeltasFilterByCategoryAndDateCutoff() =
        runBlocking {
            val repository = seedHistory(databases.memory())
            assertEquals(
                listOf(
                    DailyLivestockDelta(day(-5), 5L),
                    DailyLivestockDelta(day(-3), 0L),
                    DailyLivestockDelta(day(-1), -1L),
                ),
                repository.dailyDeltas(category = CattleCategory.HEIFER, toInclusive = today).first(),
            )
            assertEquals(
                listOf(DailyLivestockDelta(day(-3), 1L), DailyLivestockDelta(day(-1), -1L)),
                repository
                    .dailyDeltas(fieldId = fieldId("f2"), category = CattleCategory.HEIFER, toInclusive = today)
                    .first(),
            )
            assertEquals(
                listOf(DailyLivestockDelta(day(-5), 15L), DailyLivestockDelta(day(-4), 2L)),
                repository.dailyDeltas(toInclusive = day(-4)).first(),
            )
            assertTrue(repository.dailyDeltas(toInclusive = day(-6)).first().isEmpty())
        }

    @Test
    fun historyDailyDeltasAndStockAreCohortConsistent() =
        runBlocking {
            val repository = seedHistory(databases.memory())
            val historyEntries = repository.history().first().flatMap { it.entries }
            val stock = repository.sectorStock().first()
            val historyByCategory =
                historyEntries
                    .groupBy { it.category }
                    .mapValues { (_, rows) -> rows.sumOf { it.deltaHead } }
            for (category in CattleCategory.entries) {
                val historySum = historyByCategory[category] ?: 0L
                val deltaSum =
                    repository
                        .dailyDeltas(category = category, toInclusive = today)
                        .first()
                        .sumOf { it.deltaHead }
                val stockSum = stock.values.sumOf { it.totals[category] ?: 0L }
                assertEquals(historySum, deltaSum, "daily deltas mismatch for $category")
                assertEquals(stockSum, deltaSum, "stock mismatch for $category")
            }
            val globalTotal = repository.dailyDeltas(toInclusive = today).first().sumOf { it.deltaHead }
            assertEquals(20L, globalTotal)
            assertEquals(globalTotal, stock.values.sumOf { it.totalHead })
            assertEquals(globalTotal, historyEntries.sumOf { it.deltaHead })
        }

    @Test
    fun hasAnyHistoryStartsFalseAndStaysTrueWhenStockReturnsToZero() =
        runBlocking {
            val database = databases.memory()
            insertRepoField(database, "f1")
            insertRepoField(database, "f2")
            insertRepoSector(database, "s1", "f1")
            val repository = RoomLivestockRepository(database, clock) { today }
            assertFalse(repository.hasAnyHistory(fieldId("f1")).first())
            assertFalse(repository.hasAnyHistory(fieldId("f2")).first())
            assertFalse(repository.hasAnyHistory(fieldId("absent")).first())
            record(repository, initial("op-init", day(-1), "s1", quantities(cow = 2)))
            assertTrue(repository.hasAnyHistory(fieldId("f1")).first())
            assertFalse(repository.hasAnyHistory(fieldId("f2")).first())
            record(repository, death("op-out", today, "s1", mapOf(CattleCategory.COW to 2L)))
            val stock = assertNotNull(repository.sectorStock().first()[sid("s1")])
            assertEquals(0L, stock.totalHead)
            assertEquals(0L, stock.totals[CattleCategory.COW])
            assertTrue(repository.hasAnyHistory(fieldId("f1")).first())
            assertFalse(repository.hasAnyHistory(fieldId("f2")).first())
        }

    private suspend fun seedHistory(database: AgroDatabase): RoomLivestockRepository {
        insertRepoField(database, "f1")
        insertRepoField(database, "f2")
        insertRepoSector(database, "a1", "f1")
        insertRepoSector(database, "a2", "f1")
        insertRepoSector(database, "b1", "f2")
        val repository = RoomLivestockRepository(database, clock) { today }
        record(repository, initial("op1", day(-5), "a1", quantities(cow = 10, heifer = 5)))
        record(repository, add("op2", day(-4), "a1", mapOf(CattleCategory.COW to 2L)))
        val transferQty = mapOf(CattleCategory.COW to 3L, CattleCategory.HEIFER to 1L)
        record(repository, move("op3", day(-3), "a1", "b1", transferQty))
        record(repository, add("op4", day(-3), "b1", mapOf(CattleCategory.COW to 4L)))
        record(repository, move("op5", day(-2), "a1", "a2", mapOf(CattleCategory.COW to 1L)))
        record(repository, death("op6", day(-1), "b1", mapOf(CattleCategory.HEIFER to 1L)))
        return repository
    }

    private fun initial(
        id: String,
        on: LocalDate,
        s: String,
        q: Map<CattleCategory, Long>,
    ) = LivestockCommand.InitialLoad(op(id), on, sid(s), q)

    private fun add(
        id: String,
        on: LocalDate,
        s: String,
        q: Map<CattleCategory, Long>,
    ) = LivestockCommand.Addition(op(id), on, sid(s), q)

    private fun move(
        id: String,
        on: LocalDate,
        from: String,
        to: String,
        q: Map<CattleCategory, Long>,
    ) = LivestockCommand.Transfer(op(id), on, sid(from), sid(to), q)

    private fun death(
        id: String,
        on: LocalDate,
        s: String,
        q: Map<CattleCategory, Long>,
    ) = LivestockCommand.Mortality(op(id), on, sid(s), q)

    private suspend fun record(
        repository: RoomLivestockRepository,
        command: LivestockCommand,
    ) {
        val saved = assertIs<LivestockWriteResult.Saved>(repository.record(command))
        assertFalse(saved.alreadyExisted)
    }

    private fun quantities(
        cow: Long = 0L,
        heifer: Long = 0L,
    ): Map<CattleCategory, Long> =
        CattleCategory.entries.associateWith { category ->
            when (category) {
                CattleCategory.COW -> cow
                CattleCategory.HEIFER -> heifer
                else -> 0L
            }
        }

    private fun sid(raw: String): SectorId = requireNotNull(SectorId.parse(raw))

    private fun op(raw: String): CattleOperationId = requireNotNull(CattleOperationId.parse(raw))

    private fun day(offset: Long): LocalDate = today.plusDays(offset)
}
