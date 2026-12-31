package com.joseslavkis.agro.mobile.core.data.livestock

import android.database.sqlite.SQLiteException
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.fields.FieldEntity
import com.joseslavkis.agro.mobile.core.data.fields.FieldSectorEntity
import com.joseslavkis.agro.mobile.core.data.fields.MutableClock
import com.joseslavkis.agro.mobile.core.data.fields.TestDatabases
import com.joseslavkis.agro.mobile.core.data.fields.fieldId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleOperationId
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockCommand
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockEntry
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockError
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockWriteResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomLivestockRepositoryTest {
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
    fun recordsLifecycleAndStockThroughEveryMovement() =
        runBlocking {
            val database = databases.memory()
            seedBase(database)
            val repository = repository(database)
            assertFalse(repository.hasAnyHistory(fieldId("f1")).first())
            assertFalse(repository.hasAnyHistory(fieldId("f2")).first())
            lifecycleInitialAndAddition(repository)
            lifecycleTransfers(repository)
            lifecycleAdjustments(repository)
            lifecycleOperationCorrection(repository)
            val expected =
                listOf(
                    "op-correct-cross",
                    "op-recount",
                    "op-mortality",
                    "op-reclass",
                    "op-transfer-cross",
                    "op-transfer-internal",
                    "op-add",
                    "op-init",
                )
            assertEquals(expected, repository.history().first().map { it.id.value })
        }

    @Test
    fun persistsStockHistoryAndRoomIdentityAcrossReopen() =
        runBlocking {
            val name = "livestock-repository-reopen.db"
            val database = databases.file(name)
            seedBase(database)
            val repository = repository(database)
            saved(repository.record(initial("op-init", day(-2), "s1", quantities(cow = 6, heifer = 2))))
            val transferQuantities = mapOf(CattleCategory.COW to 2L, CattleCategory.HEIFER to 1L)
            saved(repository.record(move("op-transfer", day(-1), "s1", "s3", transferQuantities)))
            val stockBefore = repository.sectorStock().first()
            val historyBefore = repository.history().first()
            val identityHash = rawString(database, "SELECT identity_hash FROM room_master_table WHERE id = 42")
            assertEquals(exportedIdentityHash(), identityHash)
            databases.close(database)

            val reopened = databases.file(name)
            val restarted = repository(reopened)
            assertEquals(stockBefore, restarted.sectorStock().first())
            assertEquals(historyBefore, restarted.history().first())
            assertEquals(identityHash, rawString(reopened, "SELECT identity_hash FROM room_master_table WHERE id = 42"))
            assertEquals(2, rawCount(reopened, "SELECT COUNT(*) FROM livestock_operations"))
            assertEquals(11, rawCount(reopened, "SELECT COUNT(*) FROM livestock_entries"))
        }

    @Test
    fun exactRetriesReplayStoredOperationAndChangedPayloadConflicts() =
        runBlocking {
            val database = databases.memory()
            seedBase(database)
            val repository = repository(database)
            val start = clock.now
            val original = initial("op-init", day(-3), "s1", quantities(cow = 5, heifer = 2), "  inicial ")
            val first = saved(repository.record(original))
            assertFalse(first.alreadyExisted)
            assertEquals(start, first.operation.recordedAt)
            assertEquals("inicial", first.operation.observation)
            val stockAfterFirst = repository.sectorStock().first()
            val historyAfterFirst = repository.history().first()
            assertEquals(1 to 7, counts(database))

            clock.now = start.plusSeconds(30)
            val retry = saved(repository.record(original))
            assertTrue(retry.alreadyExisted)
            assertEquals(first.operation, retry.operation)
            assertEquals(stockAfterFirst, repository.sectorStock().first())
            assertEquals(historyAfterFirst, repository.history().first())
            assertEquals(1 to 7, counts(database))

            val addition = saved(repository.record(add("op-add", day(-2), "s1", mapOf(CattleCategory.COW to 2L))))
            assertEquals(clock.now, addition.operation.recordedAt)
            val replay = saved(repository.record(original))
            assertTrue(replay.alreadyExisted)
            assertEquals(first.operation, replay.operation)
            assertEquals(1L, replay.operation.sequenceOrder)
            assertEquals(start, replay.operation.recordedAt)
            assertEquals(7L, requireNotNull(repository.sectorStock().first()[sid("s1")]).totals[CattleCategory.COW])
            assertEquals(2 to 8, counts(database))

            val beforeConflicts = repository.sectorStock().first() to counts(database)
            val conflicts =
                listOf(
                    initial("op-init", day(-3), "s1", quantities(cow = 6, heifer = 2), "  inicial "),
                    initial("op-init", day(-2), "s1", quantities(cow = 5, heifer = 2), "  inicial "),
                    initial("op-init", day(-3), "s1", quantities(cow = 5, heifer = 2), "otra"),
                    add("op-init", day(-3), "s1", mapOf(CattleCategory.COW to 5L)),
                )
            conflicts.forEach { changed ->
                assertEquals(LivestockWriteResult.OperationConflict, repository.record(changed))
                assertEquals(beforeConflicts, repository.sectorStock().first() to counts(database))
            }
            val history = repository.history().first()
            assertEquals(listOf("op-add", "op-init"), history.map { it.id.value })
            assertEquals(first.operation, history.last())
        }

    @Test
    fun backdatedMortalityRejectsNegativeBalanceWithoutPartialWrites() =
        runBlocking {
            val database = databases.memory()
            seedBase(database)
            val repository = repository(database)
            saved(repository.record(initial("op-init", day(-1), "s1", quantities(cow = 5))))
            val beforeStock = repository.sectorStock().first()
            val beforeHistory = repository.history().first()
            val beforeCounts = counts(database)
            val result = repository.record(death("op-backdated", day(-2), "s1", mapOf(CattleCategory.COW to 2L)))
            val rejected = assertIs<LivestockWriteResult.Rejected>(result)
            assertEquals(LivestockError.NEGATIVE_STOCK, rejected.reason.error)
            assertEquals(sid("s1"), rejected.reason.sectorId)
            assertEquals(CattleCategory.COW, rejected.reason.category)
            assertEquals(day(-2), rejected.reason.on)
            assertEquals(beforeStock, repository.sectorStock().first())
            assertEquals(beforeHistory, repository.history().first())
            assertEquals(beforeCounts, counts(database))
            assertNull(database.livestockDao().findOperation("op-backdated"))
            assertTrue(database.livestockDao().entriesForOperation("op-backdated").isEmpty())
        }

    @Test
    fun arithmeticOverflowRejectsInvalidQuantitiesWithoutWriting() =
        runBlocking {
            val database = databases.memory()
            seedBase(database)
            val repository = repository(database)
            saved(repository.record(initial("op-init", day(-2), "s1", quantities(cow = Long.MAX_VALUE))))
            val beforeStock = repository.sectorStock().first()
            val beforeCounts = counts(database)
            val overflow = add("op-overflow", day(-1), "s1", mapOf(CattleCategory.COW to 1L))
            val rejected = assertIs<LivestockWriteResult.Rejected>(repository.record(overflow))
            assertEquals(LivestockError.INVALID_QUANTITIES, rejected.reason.error)
            assertEquals(beforeStock, repository.sectorStock().first())
            assertEquals(beforeCounts, counts(database))
            assertNull(database.livestockDao().findOperation("op-overflow"))
        }

    @Test
    fun droppedEntriesTableFailsAtomicallyWithoutPartialHeader() =
        runBlocking {
            val database = databases.memory()
            seedBase(database)
            val repository = repository(database)
            database.openHelper.writableDatabase.execSQL("DROP TABLE livestock_entries")
            val qty = mapOf(CattleCategory.COW to 1L, CattleCategory.HEIFER to 1L)
            val transfer = move("op-transfer", day(0), "s1", "s3", qty)
            assertFailsWith<SQLiteException> { repository.record(transfer) }
            assertEquals(0, rawCount(database, "SELECT COUNT(*) FROM livestock_operations"))
            assertTrue(database.openHelper.readableDatabase.isOpen)
            assertEquals(0, rawCount(database, "SELECT COUNT(*) FROM livestock_operations"))
        }

    @Test
    fun entryInsertFailureRollsBackHeaderAndAllowsRetryAfterReopen() =
        runBlocking {
            val name = "livestock-trigger-failure.db"
            val database = databases.file(name)
            seedBase(database)
            val repository = repository(database)
            saved(repository.record(initial("op-init", day(-1), "s1", quantities(cow = 6, heifer = 4))))
            val beforeStock = repository.sectorStock().first()
            val beforeHistory = repository.history().first()
            val beforeCounts = counts(database)
            database.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER reject_livestock_entries BEFORE INSERT ON livestock_entries " +
                    "BEGIN SELECT RAISE(ABORT, 'reject entries'); END",
            )
            val qty = mapOf(CattleCategory.COW to 2L, CattleCategory.HEIFER to 1L)
            val transfer = move("op-failed-transfer", day(0), "s1", "s3", qty)
            assertFailsWith<SQLiteException> { repository.record(transfer) }
            assertNull(database.livestockDao().findOperation("op-failed-transfer"))
            assertTrue(database.livestockDao().entriesForOperation("op-failed-transfer").isEmpty())
            assertEquals(
                0,
                rawCount(database, "SELECT COUNT(*) FROM livestock_operations WHERE id = 'op-failed-transfer'"),
            )
            assertEquals(beforeCounts, counts(database))
            assertEquals(beforeStock, repository.sectorStock().first())
            assertEquals(beforeHistory, repository.history().first())
            database.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_livestock_entries")
            databases.close(database)

            val reopened = databases.file(name)
            val restarted = repository(reopened)
            assertEquals(beforeStock, restarted.sectorStock().first())
            assertFalse(saved(restarted.record(transfer)).alreadyExisted)
            assertEquals(2, rawCount(reopened, "SELECT COUNT(*) FROM livestock_operations"))
            assertEquals(4L, requireNotNull(restarted.sectorStock().first()[sid("s1")]).totals[CattleCategory.COW])
            assertEquals(2L, requireNotNull(restarted.sectorStock().first()[sid("s3")]).totals[CattleCategory.COW])
        }

    @Test
    fun concurrentMortalityAndTransfersNeverOverdraw() =
        runBlocking {
            val database = databases.memory()
            seedBase(database)
            val repository = repository(database)
            saved(repository.record(initial("op-init", day(-1), "s1", quantities(cow = 8))))
            val results =
                List(12) { index ->
                    async(Dispatchers.Default) {
                        val command =
                            if (index % 2 == 0) {
                                death("m-$index", day(0), "s1", mapOf(CattleCategory.COW to 1L))
                            } else {
                                move("t-$index", day(0), "s1", "s2", mapOf(CattleCategory.COW to 1L))
                            }
                        command.operationId.value to repository.record(command)
                    }
                }.awaitAll()
            val savedResults = results.filter { (_, result) -> result is LivestockWriteResult.Saved }
            val rejected = results.filter { (_, result) -> result is LivestockWriteResult.Rejected }
            assertEquals(8, savedResults.size)
            assertEquals(4, rejected.size)
            assertTrue(savedResults.all { (_, result) -> !(result as LivestockWriteResult.Saved).alreadyExisted })
            assertTrue(
                rejected.all { (_, result) ->
                    val reason = (result as LivestockWriteResult.Rejected).reason
                    reason.error == LivestockError.NEGATIVE_STOCK && reason.sectorId == sid("s1")
                },
            )
            val stock = repository.sectorStock().first()
            val s1 = requireNotNull(stock[sid("s1")])
            val s2 = requireNotNull(stock[sid("s2")])
            assertEquals(0L, s1.totals[CattleCategory.COW] ?: 0L)
            val transfers = savedResults.count { (id, _) -> id.startsWith("t-") }
            val deaths = savedResults.count { (id, _) -> id.startsWith("m-") }
            assertEquals(transfers.toLong(), s2.totals[CattleCategory.COW])
            assertEquals(8L - deaths, s1.totalHead + s2.totalHead)
            assertEquals(1 + savedResults.size, counts(database).first)
            rejected.forEach { (id, _) ->
                assertNull(database.livestockDao().findOperation(id))
                assertTrue(database.livestockDao().entriesForOperation(id).isEmpty())
            }
        }

    @Test
    fun concurrentSameCommandCommitsOnceAndReplaysForAllCallers() =
        runBlocking {
            val database = databases.memory()
            seedBase(database)
            val repository = repository(database)
            val command = add("op-same", day(0), "s1", mapOf(CattleCategory.COW to 3L, CattleCategory.HEIFER to 1L))
            val results = List(8) { async(Dispatchers.Default) { repository.record(command) } }.awaitAll()
            val saved = results.map { assertIs<LivestockWriteResult.Saved>(it) }
            assertEquals(1, saved.count { !it.alreadyExisted })
            assertEquals(7, saved.count { it.alreadyExisted })
            assertEquals(1, saved.map { it.operation }.distinct().size)
            assertEquals(1L, saved.first().operation.sequenceOrder)
            val stock = requireNotNull(repository.sectorStock().first()[sid("s1")])
            assertEquals(3L, stock.totals[CattleCategory.COW])
            assertEquals(1L, stock.totals[CattleCategory.HEIFER])
            assertEquals(1, rawCount(database, "SELECT COUNT(*) FROM livestock_operations"))
            assertEquals(2, rawCount(database, "SELECT COUNT(*) FROM livestock_entries"))
        }

    @Test
    fun rejectsIneligibleMissingAndSameSectorCommandsWithoutWriting() =
        runBlocking {
            val database = databases.memory()
            seedBase(database)
            val repository = repository(database)
            saved(repository.record(initial("op-init", day(-2), "s1", quantities(cow = 5))))
            val beforeStock = repository.sectorStock().first()
            val beforeCounts = counts(database)
            val one = mapOf(CattleCategory.COW to 1L)
            val rejections =
                listOf(
                    move("to-agro", day(0), "s1", "s-agro", one) to LivestockError.INELIGIBLE_SECTOR,
                    move("to-nonprod", day(0), "s1", "s-nonprod", one) to LivestockError.INELIGIBLE_SECTOR,
                    move("to-nolivestock", day(0), "s1", "s-nolivestock", one) to LivestockError.INELIGIBLE_SECTOR,
                    move("to-missing", day(0), "s1", "s-missing", one) to LivestockError.SECTOR_NOT_FOUND,
                    move("same-sector", day(0), "s1", "s1", one) to LivestockError.SAME_TRANSFER_SECTORS,
                    recount("wrong-link", day(0), "s2", one, op("op-init")) to
                        LivestockError.CORRECTION_TARGET_NOT_FOUND,
                    correction("missing-target", day(0), "op-absent") to
                        LivestockError.CORRECTION_TARGET_NOT_FOUND,
                )
            rejections.forEach { (command, expectedError) ->
                val result = repository.record(command)
                val rejected = assertIs<LivestockWriteResult.Rejected>(result)
                assertEquals(expectedError, rejected.reason.error, "Unexpected error for ${command.operationId.value}")
                assertEquals(beforeStock, repository.sectorStock().first())
                assertEquals(beforeCounts, counts(database))
                assertNull(database.livestockDao().findOperation(command.operationId.value))
                assertTrue(database.livestockDao().entriesForOperation(command.operationId.value).isEmpty())
            }
        }

    @Test
    fun persistedEntryFieldIdsMatchSectorFields() =
        runBlocking {
            val database = databases.memory()
            seedBase(database)
            val repository = repository(database)
            saved(repository.record(initial("op-init", day(-2), "s1", quantities(cow = 4))))
            saved(repository.record(move("op-cross", day(-1), "s1", "s3", mapOf(CattleCategory.COW to 1L))))
            saved(
                repository.record(
                    reclass("op-reclass", day(0), "s1", CattleCategory.COW to CattleCategory.HEIFER),
                ),
            )
            val mismatches =
                "SELECT COUNT(*) FROM livestock_entries e " +
                    "JOIN field_sectors s ON s.id = e.sectorId WHERE e.fieldId <> s.fieldId"
            assertEquals(0, rawCount(database, mismatches))
            assertEquals(11, rawCount(database, "SELECT COUNT(*) FROM livestock_entries"))
            val source = database.livestockDao().entriesForOperation("op-cross")
            assertEquals("f2", requireNotNull(source.firstOrNull { it.sectorId == "s3" }).fieldId)
        }

    private suspend fun lifecycleInitialAndAddition(repository: RoomLivestockRepository) {
        val initial =
            saved(
                repository.record(
                    initial("op-init", day(-4), "s1", quantities(cow = 10, heifer = 4), "  Conteo inicial  "),
                ),
            )
        assertFalse(initial.alreadyExisted)
        val operation = initial.operation
        assertEquals(LivestockMovementType.INITIAL_LOAD, operation.type)
        assertEquals("Conteo inicial", operation.observation)
        assertEquals(1L, operation.sequenceOrder)
        assertEquals(clock.now, operation.recordedAt)
        assertEquals(CattleCategory.entries.map { it.id }.sorted(), operation.entries.map { it.category.id })
        assertEquals(CattleCategory.entries.size, operation.entries.size)
        assertEquals(0L, operation.entries.single { it.category == CattleCategory.BULL }.deltaHead)
        val initialStock = repository.sectorStock().first()
        assertEquals(setOf(sid("s1")), initialStock.keys)
        val first = requireNotNull(initialStock[sid("s1")])
        assertEquals(CattleCategory.ALL, first.knownCategories)
        assertEquals(quantities(cow = 10, heifer = 4), first.totals)
        assertTrue(first.hasBaseline)
        assertFalse(first.isPartial)
        assertEquals(14L, first.totalHead)
        assertNull(initialStock[sid("s-unrecorded")])

        val additionQty = mapOf(CattleCategory.COW to 2L, CattleCategory.FEMALE_CALF to 1L)
        val addition = saved(repository.record(add("op-add", day(-3), "s1", additionQty)))
        assertEquals(LivestockMovementType.ADDITION, addition.operation.type)
        val afterAdd = requireNotNull(repository.sectorStock().first()[sid("s1")])
        assertEquals(12L, afterAdd.totals[CattleCategory.COW])
        assertEquals(1L, afterAdd.totals[CattleCategory.FEMALE_CALF])
        assertEquals(17L, afterAdd.totalHead)
    }

    private suspend fun lifecycleTransfers(repository: RoomLivestockRepository) {
        saved(repository.record(move("op-transfer-internal", day(-2), "s1", "s2", mapOf(CattleCategory.COW to 3L))))
        val afterInternal = repository.sectorStock().first()
        assertEquals(9L, requireNotNull(afterInternal[sid("s1")]).totals[CattleCategory.COW])
        assertEquals(CattleCategory.ALL, requireNotNull(afterInternal[sid("s1")]).knownCategories)
        val s2 = requireNotNull(afterInternal[sid("s2")])
        assertEquals(mapOf(CattleCategory.COW to 3L), s2.totals)
        assertEquals(setOf(CattleCategory.COW), s2.knownCategories)
        assertFalse(s2.hasBaseline)
        assertTrue(s2.isPartial)
        assertNull(afterInternal[sid("s-unrecorded")])

        saved(repository.record(move("op-transfer-cross", day(-1), "s1", "s3", mapOf(CattleCategory.COW to 2L))))
        val afterCross = repository.sectorStock().first()
        assertEquals(7L, requireNotNull(afterCross[sid("s1")]).totals[CattleCategory.COW])
        val s3 = requireNotNull(afterCross[sid("s3")])
        assertEquals(2L, s3.totals[CattleCategory.COW])
        assertEquals(fieldId("f2"), s3.fieldId)
        assertFalse(s3.hasBaseline)
        assertTrue(s3.isPartial)
    }

    private suspend fun lifecycleAdjustments(repository: RoomLivestockRepository) {
        saved(
            repository.record(
                reclass("op-reclass", day(-1), "s1", CattleCategory.COW to CattleCategory.HEIFER),
            ),
        )
        val reclassified = requireNotNull(repository.sectorStock().first()[sid("s1")])
        assertEquals(6L, reclassified.totals[CattleCategory.COW])
        assertEquals(5L, reclassified.totals[CattleCategory.HEIFER])
        assertEquals(12L, reclassified.totalHead)

        val mortalityQty = mapOf(CattleCategory.HEIFER to 2L)
        val mortality = saved(repository.record(death("op-mortality", day(0), "s1", mortalityQty)))
        assertEquals(LivestockMovementType.MORTALITY, mortality.operation.type)
        val afterMortality = requireNotNull(repository.sectorStock().first()[sid("s1")])
        assertEquals(3L, afterMortality.totals[CattleCategory.HEIFER])
        assertEquals(10L, afterMortality.totalHead)

        val counted = mapOf(CattleCategory.COW to 5L, CattleCategory.HEIFER to 4L)
        val recount =
            saved(
                repository.record(recount("op-recount", day(0), "s1", counted, op("op-mortality"))),
            ).operation
        assertEquals(LivestockMovementType.ADJUSTMENT, recount.type)
        assertEquals(op("op-mortality"), recount.correctsOperationId)
        assertEquals(listOf(-1L, 1L), recount.entries.map { it.deltaHead })
        val afterRecount = requireNotNull(repository.sectorStock().first()[sid("s1")])
        assertEquals(5L, afterRecount.totals[CattleCategory.COW])
        assertEquals(4L, afterRecount.totals[CattleCategory.HEIFER])
        assertEquals(10L, afterRecount.totalHead)
    }

    private suspend fun lifecycleOperationCorrection(repository: RoomLivestockRepository) {
        val correction =
            saved(
                repository.record(correction("op-correct-cross", day(0), "op-transfer-cross", "Anula traslado")),
            ).operation
        assertEquals(LivestockMovementType.ADJUSTMENT, correction.type)
        assertEquals(op("op-transfer-cross"), correction.correctsOperationId)
        assertEquals(
            listOf(
                LivestockEntry(sid("s1"), fieldId("f1"), CattleCategory.COW, 2L),
                LivestockEntry(sid("s3"), fieldId("f2"), CattleCategory.COW, -2L),
            ),
            correction.entries,
        )
        val afterCorrection = repository.sectorStock().first()
        assertEquals(7L, requireNotNull(afterCorrection[sid("s1")]).totals[CattleCategory.COW])
        val s3 = requireNotNull(afterCorrection[sid("s3")])
        assertEquals(mapOf(CattleCategory.COW to 0L), s3.totals)
        assertEquals(setOf(CattleCategory.COW), s3.knownCategories)
        assertEquals(0L, s3.totalHead)
        assertFalse(s3.hasBaseline)
        assertTrue(s3.isPartial)
        val s1Final = requireNotNull(afterCorrection[sid("s1")])
        assertEquals(12L, s1Final.totalHead)
        assertEquals(7L, s1Final.totals[CattleCategory.COW])
        assertEquals(4L, s1Final.totals[CattleCategory.HEIFER])
        assertEquals(1L, s1Final.totals[CattleCategory.FEMALE_CALF])
        assertNull(afterCorrection[sid("s-unrecorded")])
        assertTrue(repository.hasAnyHistory(fieldId("f1")).first())
        assertTrue(repository.hasAnyHistory(fieldId("f2")).first())
    }

    private fun repository(database: AgroDatabase) = RoomLivestockRepository(database, clock) { today }

    private suspend fun seedBase(database: AgroDatabase) {
        insertRepoField(database, "f1")
        insertRepoField(database, "f2")
        insertRepoField(database, "f-agri", livestock = false)
        insertRepoSector(database, "s1", "f1")
        insertRepoSector(database, "s2", "f1")
        insertRepoSector(database, "s3", "f2")
        insertRepoSector(database, "s-agro", "f1", classification = "AGRICULTURAL")
        insertRepoSector(database, "s-nonprod", "f1", classification = "NON_PRODUCTIVE")
        insertRepoSector(database, "s-nolivestock", "f-agri")
        insertRepoSector(database, "s-unrecorded", "f1")
    }

    private fun initial(
        id: String,
        on: LocalDate,
        s: String,
        q: Map<CattleCategory, Long>,
        obs: String? = null,
    ) = LivestockCommand.InitialLoad(op(id), on, sid(s), q, obs)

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

    private fun reclass(
        id: String,
        on: LocalDate,
        s: String,
        change: Pair<CattleCategory, CattleCategory>,
    ) = LivestockCommand.Reclassification(op(id), on, sid(s), change.first, change.second, 1L)

    private fun recount(
        id: String,
        on: LocalDate,
        s: String,
        counted: Map<CattleCategory, Long>,
        corrects: CattleOperationId? = null,
    ) = LivestockCommand.RecountCorrection(op(id), on, sid(s), counted, corrects)

    private fun correction(
        id: String,
        on: LocalDate,
        target: String,
        obs: String? = null,
    ) = LivestockCommand.OperationCorrection(op(id), on, op(target), obs)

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

    private fun saved(result: LivestockWriteResult) = assertIs<LivestockWriteResult.Saved>(result)

    private fun counts(database: AgroDatabase): Pair<Int, Int> =
        rawCount(database, "SELECT COUNT(*) FROM livestock_operations") to
            rawCount(database, "SELECT COUNT(*) FROM livestock_entries")

    private fun rawCount(
        database: AgroDatabase,
        sql: String,
    ): Int =
        database.openHelper.readableDatabase.query(sql).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getInt(0)
        }

    private fun rawString(
        database: AgroDatabase,
        sql: String,
    ): String =
        database.openHelper.readableDatabase.query(sql).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getString(0)
        }

    private fun exportedIdentityHash(): String {
        val relative = "schemas/com.joseslavkis.agro.mobile.core.data.AgroDatabase/5.json"
        val file =
            listOf(File(relative), File("core/data/$relative")).firstOrNull { it.isFile }
                ?: fail("schema 5.json not found from ${File("").absolutePath}")
        return JSONObject(file.readText()).getJSONObject("database").getString("identityHash")
    }
}

private const val REPO_FIELD_BOUNDARY_GEOJSON =
    """{"type":"Polygon","coordinates":[""" +
        """[[-58.30,-37.85],[-58.25,-37.85],[-58.25,-37.80],[-58.30,-37.80],[-58.30,-37.85]]]}"""

private const val REPO_SECTOR_GEOMETRY_GEOJSON =
    """{"type":"MultiPolygon","coordinates":[""" +
        """[[[-58.28,-37.82],[-58.27,-37.82],[-58.27,-37.81],[-58.28,-37.82]]]]}"""

internal suspend fun insertRepoField(
    database: AgroDatabase,
    id: String,
    livestock: Boolean = true,
) {
    database.fieldDao().insert(
        FieldEntity(
            id = id,
            name = "Campo $id",
            areaSquareMeters = 900_000L,
            agriculture = true,
            livestock = livestock,
            createdAtSeconds = 1_700_000_000L,
            createdAtNanos = 123,
            modifiedAtSeconds = 1_700_000_000L,
            modifiedAtNanos = 123,
            boundaryGeoJson = REPO_FIELD_BOUNDARY_GEOJSON,
        ),
    )
}

internal suspend fun insertRepoSector(
    database: AgroDatabase,
    id: String,
    fieldId: String,
    classification: String = "LIVESTOCK",
) {
    database.fieldSectorDao().insert(
        FieldSectorEntity(
            id = id,
            fieldId = fieldId,
            classification = classification,
            name = null,
            geometryGeoJson = REPO_SECTOR_GEOMETRY_GEOJSON,
            createdAtSeconds = 1_700_000_000L,
            createdAtNanos = 123,
            modifiedAtSeconds = 1_700_000_000L,
            modifiedAtNanos = 123,
        ),
    )
}
