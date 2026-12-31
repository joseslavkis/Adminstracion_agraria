package com.joseslavkis.agro.mobile.core.data.livestock

import android.database.sqlite.SQLiteException
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.fields.MutableClock
import com.joseslavkis.agro.mobile.core.data.fields.TestDatabases
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockCommand
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockError
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockHistoryFilter
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockWriteResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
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
class LivestockWriteVerifierProbeTest {
    private val baseInstant = Instant.parse("2026-12-30T12:00:00.123456789Z")
    private val clock = MutableClock(baseInstant)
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
    fun cancellationExceptionIsNeverSwallowedInPlanningPersistOrPreCancelledCall() =
        runBlocking {
            val database = databases.memory()
            seedVerifierSectors(database)
            val repo = RoomLivestockRepository(database, clock) { VERIFIER_TODAY }

            val cancellingToday =
                RoomLivestockRepository(
                    database,
                    clock,
                    today = { throw CancellationException("probe cancellation in today") },
                )
            val oneCow = mapOf(CattleCategory.COW to 1L)
            assertFailsWith<CancellationException> {
                cancellingToday.record(vadd("cancel-today", vday(0), "s1", oneCow))
            }
            assertFailsWith<CancellationException> {
                cancellingToday.record(vinit("cancel-today-init", vday(-1), "s1", vcow(1L)))
            }

            val throwingClock =
                object : Clock() {
                    override fun getZone(): ZoneId = ZoneOffset.UTC

                    override fun withZone(zone: ZoneId): Clock = this

                    override fun instant(): Instant = throw CancellationException("probe cancellation in persist")
                }
            val cancellingPersist = RoomLivestockRepository(database, throwingClock) { VERIFIER_TODAY }
            assertFailsWith<CancellationException> {
                cancellingPersist.record(vadd("cancel-persist", vday(0), "s1", mapOf(CattleCategory.COW to 2L)))
            }

            val illegalFailure =
                RoomLivestockRepository(database, clock, today = { throw IllegalStateException("boom") })
            assertFailsWith<IllegalStateException> {
                illegalFailure.record(vadd("fail-today", vday(0), "s1", oneCow))
            }

            val preCancelled =
                async(Dispatchers.Default, start = CoroutineStart.LAZY) {
                    repo.record(vadd("pre-cancelled", vday(0), "s1", oneCow))
                }
            preCancelled.cancel(CancellationException("cancelled before start"))
            assertFailsWith<CancellationException> { preCancelled.await() }

            assertEquals(emptyList(), repo.history().first())
            assertTrue(repo.sectorStock().first().isEmpty())
            assertEquals(0, countSql(database, "SELECT COUNT(*) FROM livestock_operations"))
            assertEquals(0, countSql(database, "SELECT COUNT(*) FROM livestock_entries"))

            val after = vadd("after-cancel", vday(0), "s1", mapOf(CattleCategory.COW to 3L))
            assertFalse(vsaved(repo.record(after)).alreadyExisted)
            assertEquals(1, countSql(database, "SELECT COUNT(*) FROM livestock_operations"))
            assertEquals(1, countSql(database, "SELECT COUNT(*) FROM livestock_entries"))
        }

    @Test
    fun exactReplayAfterLaterMovementsLeavesDatabaseUnchanged() =
        runBlocking {
            val database = databases.memory()
            seedVerifierSectors(database)
            val repo = RoomLivestockRepository(database, clock) { VERIFIER_TODAY }

            val firstInit =
                vsaved(repo.record(vinit("op-init", vday(-5), "s1", vquantities(20, 10), "  Carga inicial  ")))
            assertFalse(firstInit.alreadyExisted)
            assertEquals("Carga inicial", firstInit.operation.observation)
            vsaved(repo.record(vadd("op-add1", vday(-4), "s1", mapOf(CattleCategory.COW to 5L))))
            vsaved(repo.record(vmove("op-tr1", vday(-3), "s1", "s2", mapOf(CattleCategory.COW to 7L))))
            vsaved(repo.record(vdeath("op-m1", vday(-2), "s1", mapOf(CattleCategory.COW to 2L))))
            val snapshot = logicalSnapshot(repo, database)

            clock.now = baseInstant.plusSeconds(99_999)
            val reversedQuantities =
                CattleCategory.entries.reversed().associateWith { category ->
                    if (category == CattleCategory.COW) {
                        20L
                    } else if (category == CattleCategory.HEIFER) {
                        10L
                    } else {
                        0L
                    }
                }
            val replayInit =
                vsaved(repo.record(vinit("op-init", vday(-5), "s1", reversedQuantities, "Carga inicial")))
            assertTrue(replayInit.alreadyExisted)
            assertEquals(firstInit.operation, replayInit.operation)

            val replayTransfer =
                vsaved(repo.record(vmove("op-tr1", vday(-3), "s1", "s2", mapOf(CattleCategory.COW to 7L))))
            assertTrue(replayTransfer.alreadyExisted)
            assertEquals(snapshot, logicalSnapshot(repo, database))
        }

    @Test
    fun sameIdPayloadAndTypeConflictsWriteNothing() =
        runBlocking {
            val database = databases.memory()
            seedVerifierSectors(database)
            val repo = RoomLivestockRepository(database, clock) { VERIFIER_TODAY }
            vsaved(repo.record(vinit("op-init", vday(-5), "s1", vquantities(20, 10))))
            vsaved(repo.record(vmove("op-tr1", vday(-3), "s1", "s2", mapOf(CattleCategory.COW to 7L))))
            vsaved(repo.record(vadd("op-partial", vday(-1), "s1", mapOf(CattleCategory.COW to 1L))))
            val before = logicalSnapshot(repo, database)

            conflictMatrix().forEach { command ->
                assertEquals(
                    LivestockWriteResult.OperationConflict,
                    repo.record(command),
                    "Expected conflict for ${command.operationId.value} / ${command.javaClass.simpleName}",
                )
            }
            assertEquals(before, logicalSnapshot(repo, database))
        }

    @Test
    fun canonicalDigestFramingHasNoCollisionsAndIgnoresMapOrder() {
        val obsVariants = listOf("", "a", "a\u0000", "a\u0000b", "\u0000ab", "é", "e\u0301", "🐄", "4:abcd")
        val commands =
            buildList {
                obsVariants.forEach { obs ->
                    add(vadd("digest-a", vday(0), "s1", mapOf(CattleCategory.COW to 1L), obs))
                    add(vdeath("digest-m", vday(0), "s1", mapOf(CattleCategory.COW to 1L)).copy(observation = obs))
                    val moved = vmove("digest-t", vday(0), "s1", "s2", mapOf(CattleCategory.COW to 1L))
                    add(moved.copy(observation = obs))
                }
                add(vrecount("digest-r", vday(0), "s1", mapOf(CattleCategory.COW to 1L), null))
                add(vrecount("digest-r2", vday(0), "s1", mapOf(CattleCategory.COW to 1L), vop("op-init")))
                add(vrecount("digest-r3", vday(0), "s1", mapOf(CattleCategory.COW to 1L), vop("op-add1")))
            }
        val digests = commands.map { it.canonicalDigest() }
        digests.forEachIndexed { i, first ->
            digests.drop(i + 1).forEach { second ->
                assertFalse(first.contentEquals(second), "Digest collision between index $i and later command")
            }
        }
        val forward = vadd("d", vday(0), "s1", linkedMapOf(CattleCategory.COW to 2L, CattleCategory.HEIFER to 3L))
        val backward = vadd("d", vday(0), "s1", linkedMapOf(CattleCategory.HEIFER to 3L, CattleCategory.COW to 2L))
        assertTrue(forward.canonicalDigest().contentEquals(backward.canonicalDigest()))
    }

    @Test
    fun concurrentIdenticalAndDistinctCommandsKeepSingleTruthAndUniqueSequence() =
        runBlocking {
            val database = databases.memory()
            seedVerifierSectors(database)
            val repo = RoomLivestockRepository(database, clock) { VERIFIER_TODAY }
            vsaved(repo.record(vinit("op-init", vday(-1), "s1", vcow(50L))))

            val same = vadd("op-concurrent-same", vday(0), "s1", mapOf(CattleCategory.COW to 3L))
            val sameResults = List(20) { async(Dispatchers.Default) { repo.record(same) } }.awaitAll()
            val sameSaved = sameResults.map { assertIs<LivestockWriteResult.Saved>(it) }
            assertEquals(1, sameSaved.count { !it.alreadyExisted })
            assertEquals(19, sameSaved.count { it.alreadyExisted })
            assertEquals(1, sameSaved.map { it.operation }.distinct().size)

            val distinctResults =
                List(24) { index ->
                    async(Dispatchers.Default) {
                        repo.record(vadd("op-concurrent-$index", vday(0), "s1", mapOf(CattleCategory.COW to 1L)))
                    }
                }.awaitAll()
            distinctResults.forEach { assertFalse(assertIs<LivestockWriteResult.Saved>(it).alreadyExisted) }

            val allOps = repo.history(LivestockHistoryFilter(), limit = 500).first()
            assertEquals(26, allOps.size)
            assertEquals(26, allOps.map { it.sequenceOrder }.toSet().size)
            assertEquals(26, allOps.map { it.id }.toSet().size)
            assertEquals(26L, allOps.maxOf { it.sequenceOrder })
            assertEquals(
                77L,
                repo
                    .sectorStock()
                    .first()
                    .getValue(vsid("s1"))
                    .totals[CattleCategory.COW],
            )
            assertEquals(26, countSql(database, "SELECT COUNT(*) FROM livestock_operations"))
        }

    @Test
    fun longMaxValueOverflowMapsToInvalidQuantitiesAndKeepsTransferAtomic() =
        runBlocking {
            val database = databases.memory()
            seedVerifierSectors(database)
            val repo = RoomLivestockRepository(database, clock) { VERIFIER_TODAY }
            vsaved(repo.record(vinit("op-init-max", vday(-2), "s1", vcow(Long.MAX_VALUE))))
            vsaved(repo.record(vinit("op-init-s2", vday(-2), "s2", vcow(10L))))

            val overflowAdd = vadd("op-overflow-add", vday(-1), "s1", mapOf(CattleCategory.COW to 1L))
            vrejectedWith(repo.record(overflowAdd), LivestockError.INVALID_QUANTITIES)
            assertNull(database.livestockDao().findOperation("op-overflow-add"))

            val overflowTransfer = vmove("op-overflow-tr", vday(-1), "s2", "s1", mapOf(CattleCategory.COW to 1L))
            vrejectedWith(repo.record(overflowTransfer), LivestockError.INVALID_QUANTITIES)
            assertNull(database.livestockDao().findOperation("op-overflow-tr"))
            assertTrue(database.livestockDao().entriesForOperation("op-overflow-tr").isEmpty())

            val stock = repo.sectorStock().first()
            assertEquals(Long.MAX_VALUE, stock.getValue(vsid("s1")).totals[CattleCategory.COW])
            assertEquals(10L, stock.getValue(vsid("s2")).totals[CattleCategory.COW])

            val next = vsaved(repo.record(vadd("op-after-overflow", vday(-1), "s2", mapOf(CattleCategory.COW to 2L))))
            assertEquals(3L, next.operation.sequenceOrder)
            assertEquals(
                12L,
                repo
                    .sectorStock()
                    .first()
                    .getValue(vsid("s2"))
                    .totals[CattleCategory.COW],
            )
        }

    @Test
    fun postHeaderEntryFailureRollsBackAndPreservesFileBytesAndRetryWorks() =
        runBlocking {
            val name = "verifier-livestock-atomicity.db"
            var database = databases.file(name)
            insertRepoField(database, "f1")
            insertRepoSector(database, "s1", "f1")
            insertRepoSector(database, "s2", "f1")
            val seedRepo = RoomLivestockRepository(database, clock) { VERIFIER_TODAY }
            vsaved(seedRepo.record(vinit("op-init", vday(-2), "s1", vquantities(10L, 5L))))
            installHeiferRejectTrigger(database)
            databases.close(database)
            val beforeHash = databaseFilesHash(name)

            database = databases.file(name)
            val repo = RoomLivestockRepository(database, clock) { VERIFIER_TODAY }
            val stockBefore = repo.sectorStock().first()
            val historyBefore = repo.history().first()
            val qty = mapOf(CattleCategory.COW to 2L, CattleCategory.HEIFER to 1L)
            val transfer = vmove("op-atomic-fail", vday(0), "s1", "s2", qty)

            assertFailsWith<SQLiteException> { repo.record(transfer) }
            assertEquals(1, countSql(database, "SELECT COUNT(*) FROM livestock_operations"))
            assertEquals(7, countSql(database, "SELECT COUNT(*) FROM livestock_entries"))
            assertNull(database.livestockDao().findOperation("op-atomic-fail"))
            assertEquals(stockBefore, repo.sectorStock().first())
            assertEquals(historyBefore, repo.history().first())
            assertDbIntegrityClean(database)
            databases.close(database)
            assertEquals(beforeHash, databaseFilesHash(name))

            database = databases.file(name)
            database.openHelper.writableDatabase.execSQL("DROP TRIGGER probe_reject_heifer")
            databases.close(database)
            database = databases.file(name)
            val reopenedRepo = RoomLivestockRepository(database, clock) { VERIFIER_TODAY }
            val retried = vsaved(reopenedRepo.record(transfer))
            assertFalse(retried.alreadyExisted)
            assertEquals(2L, retried.operation.sequenceOrder)
            assertEquals(
                8L,
                reopenedRepo
                    .sectorStock()
                    .first()
                    .getValue(vsid("s1"))
                    .totals[CattleCategory.COW],
            )
            assertEquals(
                2L,
                reopenedRepo
                    .sectorStock()
                    .first()
                    .getValue(vsid("s2"))
                    .totals[CattleCategory.COW],
            )
        }

    private fun installHeiferRejectTrigger(database: AgroDatabase) {
        val heiferId = CattleCategory.HEIFER.id
        database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER probe_reject_heifer BEFORE INSERT ON livestock_entries " +
                "WHEN NEW.categoryId = '$heiferId' " +
                "BEGIN SELECT RAISE(ABORT, 'probe reject entry'); END",
        )
    }

    private fun conflictMatrix(): List<LivestockCommand> =
        listOf(
            vmove("op-tr1", vday(-2), "s1", "s2", mapOf(CattleCategory.COW to 7L)),
            vmove("op-tr1", vday(-3), "s1", "s3", mapOf(CattleCategory.COW to 7L)),
            vmove("op-tr1", vday(-3), "s2", "s1", mapOf(CattleCategory.COW to 7L)),
            vmove("op-tr1", vday(-3), "s1", "s2", mapOf(CattleCategory.COW to 8L)),
            vadd("op-tr1", vday(-3), "s1", mapOf(CattleCategory.COW to 7L)),
            vdeath("op-tr1", vday(-3), "s1", mapOf(CattleCategory.COW to 7L)),
            vinit("op-tr1", vday(-3), "s1", vquantities(7L, 7L)),
            LivestockCommand.Reclassification(
                vop("op-tr1"),
                vday(-3),
                vsid("s1"),
                CattleCategory.COW,
                CattleCategory.HEIFER,
                7L,
            ),
            vrecount("op-tr1", vday(-3), "s1", mapOf(CattleCategory.COW to 7L), null),
            vrecount("op-tr1", vday(-3), "s1", mapOf(CattleCategory.COW to 7L), vop("op-init")),
            vcorr("op-tr1", vday(-3), "op-init"),
            vcorr("op-tr1", vday(-3), "op-add1"),
            vadd("op-partial", vday(-1), "s1", linkedMapOf(CattleCategory.COW to 1L, CattleCategory.HEIFER to 0L)),
            vadd("op-partial", vday(-1), "s1", mapOf(CattleCategory.COW to 1L, CattleCategory.HEIFER to 1L)),
            vadd("op-partial", vday(-1), "s2", mapOf(CattleCategory.COW to 1L)),
            vadd("op-partial", vday(-1), "s1", mapOf(CattleCategory.COW to 1L)).copy(observation = "nota"),
        )
}
