@file:Suppress("LargeClass", "LongMethod", "TooManyFunctions")

package com.joseslavkis.agro.mobile.core.data.livestock

import android.content.Context
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.fields.MutableClock
import com.joseslavkis.agro.mobile.core.data.fields.RoomFieldRepository
import com.joseslavkis.agro.mobile.core.data.fields.RoomSectorRepository
import com.joseslavkis.agro.mobile.core.data.fields.TestDatabases
import com.joseslavkis.agro.mobile.core.data.fields.fieldId
import com.joseslavkis.agro.mobile.core.data.fields.values
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPartitionIssue
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.SectorProblem
import com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleOperationId
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockCommand
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockDensity
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockError
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockHistoryFilter
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockRepository
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockWriteResult
import com.joseslavkis.agro.mobile.core.domain.livestock.summarizeLivestockScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Independent verifier probes for post-merge integration with PR #109 (`RoomLivestockRepository`).
 *
 * Covers S5 (compensation/links and atomic transfer with archive), S10 (consolidated history and deltas),
 * S6 (no new movements on archived sectors, history preserved), S3 and S9 (active summary and head/ha).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArchivedLivestockRepositoryVerifierProbeTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var databases: TestDatabases
    private val clock = MutableClock(Instant.parse("2026-12-31T15:00:00Z"))
    private val today = LocalDate.of(2026, 12, 31)

    @BeforeTest
    fun setUp() {
        databases = TestDatabases(context)
    }

    @AfterTest
    fun tearDown() {
        databases.close()
    }

    @Test
    fun `archived sector rejects all new repository records while field global and sector history stay complete`() =
        runBlocking {
            val db = databases.memory()
            val livestock = liveRepo(db)
            val sectors = RoomSectorRepository(db, clock)
            val f1 = seedField(db, "f1")
            val f2 = seedField(db, "f2")
            val sA = createSector(db, f1, "s-a", rect(-58.28, -58.275, -37.82, -37.81))
            val sB = createSector(db, f1, "s-b", rect(-58.275, -58.27, -37.82, -37.81))
            val sD = createSector(db, f2, "s-d", rect(-58.28, -58.275, -37.82, -37.81))

            val initB = initial("op-b-init", 5, sB.id, cow = 50L, heifer = 10L)
            assertSaved(livestock.record(initB))
            assertSaved(livestock.record(move("op-b-out-a", 4, sB.id, sA.id, cow = 50L)))
            assertSaved(livestock.record(mortality("op-b-mort", 3, sB.id, heifer = 10L)))
            assertSaved(livestock.record(initial("op-d-init", 5, sD.id, cow = 15L)))
            assertSaved(livestock.record(move("op-cross-in-b", 3, sD.id, sB.id, cow = 5L)))
            assertSaved(livestock.record(move("op-b-out-back", 2, sB.id, sD.id, cow = 5L)))
            assertSaved(livestock.record(addition("op-a-add", 2, sA.id, cow = 5L)))

            assertEquals(0L, stockOf(livestock, sB.id))
            val sectorHistBefore = livestock.history(LivestockHistoryFilter(sectorId = sB.id)).first()
            val fieldHistBefore = livestock.history(LivestockHistoryFilter(fieldId = f1.id), limit = 100).first()
            val globalHistBefore = livestock.history(LivestockHistoryFilter(), limit = 100).first()
            val deltasBBefore = livestock.dailyDeltas(sectorId = sB.id, toInclusive = today).first()
            val deltasFieldBefore = livestock.dailyDeltas(fieldId = f1.id, toInclusive = today).first()
            val deltasGlobalBefore = livestock.dailyDeltas(toInclusive = today).first()
            val stockMapBefore = livestock.sectorStock().first()
            assertTrue(deltasBBefore.isNotEmpty())
            assertTrue(sectorHistBefore.size >= 5)

            assertTrue(sectors.archive(f1.id, sB.id) is SectorSaveResult.Saved)

            // History, deltas and stock-derived totals are unchanged by archiving.
            assertEquals(sectorHistBefore, livestock.history(LivestockHistoryFilter(sectorId = sB.id)).first())
            assertEquals(
                fieldHistBefore,
                livestock.history(LivestockHistoryFilter(fieldId = f1.id), limit = 100).first(),
            )
            assertEquals(globalHistBefore, livestock.history(LivestockHistoryFilter(), limit = 100).first())
            assertEquals(deltasBBefore, livestock.dailyDeltas(sectorId = sB.id, toInclusive = today).first())
            assertEquals(deltasFieldBefore, livestock.dailyDeltas(fieldId = f1.id, toInclusive = today).first())
            assertEquals(deltasGlobalBefore, livestock.dailyDeltas(toInclusive = today).first())
            assertEquals(stockMapBefore, livestock.sectorStock().first())
            assertTrue(livestock.hasAnyHistory(f1.id).first())

            // S10: transfer appears once globally, once in each endpoint's sector history, with both entries.
            val transferId = requireNotNull(CattleOperationId.parse("op-b-out-a"))
            assertEquals(1, globalHistBefore.count { it.id == transferId })
            assertEquals(2, globalHistBefore.single { it.id == transferId }.entries.size)
            assertTrue(sectorHistBefore.any { it.id == transferId })
            assertTrue(livestock.history(LivestockHistoryFilter(sectorId = sA.id)).first().any { it.id == transferId })

            // DAO queries: historyOperations, dailyDeltas and sectorCategorySums include archived rows.
            val dao = db.livestockDao()
            val daoOps = dao.historyOperations(sB.id.value, null, null, null, null, 100).first()
            assertEquals(sectorHistBefore.map { it.id.value }.toSet(), daoOps.map { it.id }.toSet())
            val daoDeltas = dao.dailyDeltas(sB.id.value, null, null, today.toEpochDay()).first()
            assertEquals(0L, daoDeltas.sumOf { it.deltaHead })
            val daoSums = dao.sectorCategorySums().first().filter { it.sectorId == sB.id.value }
            assertTrue(daoSums.isNotEmpty())
            assertEquals(0L, daoSums.sumOf { it.head })
            assertTrue(sB.id.value in dao.baselineSectorIds().first())
            assertTrue(db.livestockDao().headSumForSector(sB.id.value) == 0L)

            // Active summary excludes archived sB even with stock map entries present.
            val archivedRow = assertNotNull(sectors.sector(f1.id, sB.id).first())
            assertTrue(archivedRow.archived)
            val activeSectors = sectors.sectors(f1.id).first()
            assertFalse(activeSectors.any { it.id == sB.id })
            val summary = summarizeLivestockScope(activeSectors + archivedRow, stockMapBefore)
            val expectedHead = activeSectors.sumOf { stockMapBefore[it.id]?.totalHead ?: 0L }
            val expectedArea =
                activeSectors
                    .filter { it.classification == SectorClassification.LIVESTOCK }
                    .sumOf { it.areaSquareMeters }
            assertEquals(expectedHead, summary.head)
            assertEquals(expectedArea, summary.areaSquareMeters, 1e-6)
            val density = assertIs<LivestockDensity.Available>(summary.density)
            assertEquals(expectedHead * 10_000.0 / expectedArea, density.headsPerHectare, 1e-9)

            // All seven command families via repository.record on archived -> INELIGIBLE_SECTOR.
            val countsBeforeReject = opAndEntryCounts(db)
            val rejectionCases: List<Pair<LivestockCommand, SectorId>> =
                listOf(
                    initial("op-arc-1", 1, sB.id, cow = 1L) to sB.id,
                    addition("op-arc-2", 1, sB.id, cow = 1L) to sB.id,
                    move("op-arc-3", 1, sB.id, sA.id, cow = 1L) to sB.id,
                    move("op-arc-4", 1, sA.id, sB.id, cow = 1L) to sB.id,
                    LivestockCommand.Reclassification(
                        opId("op-arc-5"),
                        day(1),
                        sB.id,
                        CattleCategory.COW,
                        CattleCategory.STEER,
                        1L,
                    ) to
                        sB.id,
                    mortality("op-arc-6", 1, sB.id, cow = 1L) to sB.id,
                    LivestockCommand.RecountCorrection(
                        opId("op-arc-7"),
                        day(1),
                        sB.id,
                        mapOf(
                            CattleCategory.COW to
                                30L,
                        ),
                    ) to sB.id,
                    LivestockCommand.OperationCorrection(opId("op-arc-8"), day(1), transferId) to sB.id,
                    // Malformed quantities on Addition/Mortality still rejected INELIGIBLE_SECTOR without crash.
                    LivestockCommand.Addition(opId("op-arc-9"), day(1), sB.id, emptyMap()) to sB.id,
                    LivestockCommand.Mortality(
                        opId("op-arc-10"),
                        day(1),
                        sB.id,
                        mapOf(
                            CattleCategory.COW to
                                -2L,
                        ),
                    ) to sB.id,
                )
            for ((command, expectedSector) in rejectionCases) {
                val result = livestock.record(command)
                val rejected = assertIs<LivestockWriteResult.Rejected>(result, "command=$command result=$result")
                assertEquals(LivestockError.INELIGIBLE_SECTOR, rejected.reason.error, "command=$command")
                assertEquals(expectedSector, rejected.reason.sectorId, "command=$command")
            }
            assertEquals(
                countsBeforeReject,
                opAndEntryCounts(db),
                "rejected records must write zero operations and entries",
            )
            assertEquals(stockMapBefore, livestock.sectorStock().first())
            assertEquals(sectorHistBefore, livestock.history(LivestockHistoryFilter(sectorId = sB.id)).first())

            // Idempotent retry of pre-archive operation replays receipt without new writes; altered payload conflicts.
            val replay = assertIs<LivestockWriteResult.Saved>(livestock.record(initB))
            assertTrue(replay.alreadyExisted)
            assertEquals(countsBeforeReject, opAndEntryCounts(db))
            val altered = initial("op-b-init", 5, sB.id, cow = 99L)
            assertEquals(LivestockWriteResult.OperationConflict, livestock.record(altered))
            assertEquals(countsBeforeReject, opAndEntryCounts(db))
        }

    @Test
    fun `hasAnyHistory remains true after all history sectors of a field are archived`() =
        runBlocking {
            val db = databases.memory()
            val livestock = liveRepo(db)
            val sectors = RoomSectorRepository(db, clock)
            val field = seedField(db, "f-hist")
            val s1 = createSector(db, field, "s-h1", rect(-58.28, -58.275, -37.82, -37.81))
            val s2 = createSector(db, field, "s-h2", rect(-58.275, -58.27, -37.82, -37.81))
            assertSaved(livestock.record(initial("op-h1-init", 5, s1.id, cow = 8L)))
            assertSaved(livestock.record(move("op-h1-s2", 4, s1.id, s2.id, cow = 8L)))
            assertSaved(livestock.record(mortality("op-h2-mort", 3, s2.id, cow = 8L)))
            assertEquals(0L, stockOf(livestock, s1.id))
            assertEquals(0L, stockOf(livestock, s2.id))

            assertTrue(sectors.archive(field.id, s1.id) is SectorSaveResult.Saved)
            assertTrue(sectors.archive(field.id, s2.id) is SectorSaveResult.Saved)
            assertTrue(sectors.sectors(field.id).first().isEmpty())
            assertEquals(2, sectors.archivedSectors(field.id).first().size)
            assertTrue(livestock.hasAnyHistory(field.id).first())
            assertEquals(3, livestock.history(LivestockHistoryFilter(fieldId = field.id), limit = 100).first().size)
        }

    @Test
    fun `concurrent archive vs record addition is linearizable without archived stock`() =
        runBlocking {
            repeat(20) { trial ->
                val name = "arc-rec-add-$trial.db"
                val dbA = databases.file(name)
                val dbB = databases.file(name)
                val field = seedField(dbA, "f-c$trial")
                val s = createSector(dbA, field, "s-c$trial", rect(-58.28, -58.275, -37.82, -37.81))
                val sectorRepo = RoomSectorRepository(dbA, clock)
                val livestockRepo = liveRepo(dbB)
                assertSaved(livestockRepo.record(initial("op-init-c$trial", 5, s.id, cow = 10L)))
                assertSaved(livestockRepo.record(mortality("op-mort-c$trial", 4, s.id, cow = 10L)))
                assertEquals(0L, stockOf(livestockRepo, s.id))

                val gate = CountDownLatch(1)
                val archiveJob =
                    async(Dispatchers.Default) {
                        gate.await()
                        sectorRepo.archive(field.id, s.id)
                    }
                val addJob =
                    async(Dispatchers.Default) {
                        gate.await()
                        livestockRepo.record(addition("op-race-add-$trial", 1, s.id, cow = 5L))
                    }
                gate.countDown()
                val archiveResult = withTimeout(20_000) { archiveJob.await() }
                val addResult = withTimeout(20_000) { addJob.await() }

                val row = assertNotNull(dbA.fieldSectorDao().find(s.id.value))
                val head = dbA.livestockDao().headSumForSector(s.id.value)
                if (addResult is LivestockWriteResult.Saved) {
                    assertTrue(
                        archiveResult is SectorSaveResult.Rejected,
                        "trial $trial archive must reject when addition committed",
                    )
                    val rej = (archiveResult as SectorSaveResult.Rejected).issues
                    assertEquals(
                        listOf(SectorPartitionIssue.Invalid(s.id, SectorProblem.LIVESTOCK_HEAD_REMAINING)),
                        rej,
                    )
                    assertFalse(row.archived)
                    assertEquals(5L, head)
                } else {
                    assertTrue(
                        archiveResult is SectorSaveResult.Saved,
                        "trial $trial archive must win when addition rejected: $addResult",
                    )
                    val rej = assertIs<LivestockWriteResult.Rejected>(addResult).reason
                    assertEquals(LivestockError.INELIGIBLE_SECTOR, rej.error)
                    assertTrue(row.archived)
                    assertEquals(0L, head)
                }
                if (row.archived) assertEquals(0L, head)
            }
        }

    @Test
    fun `concurrent archive vs incoming transfer never transfers partially into archived sector`() =
        runBlocking {
            repeat(12) { trial ->
                val name = "arc-rec-tr-$trial.db"
                val dbA = databases.file(name)
                val dbB = databases.file(name)
                val field = seedField(dbA, "f-t$trial")
                val src = createSector(dbA, field, "s-src$trial", rect(-58.28, -58.275, -37.82, -37.81))
                val dst = createSector(dbA, field, "s-dst$trial", rect(-58.275, -58.27, -37.82, -37.81))
                val sectorRepo = RoomSectorRepository(dbA, clock)
                val livestockRepo = liveRepo(dbB)
                assertSaved(livestockRepo.record(initial("op-init-t$trial", 5, src.id, cow = 20L)))

                val gate = CountDownLatch(1)
                val archiveJob =
                    async(Dispatchers.Default) {
                        gate.await()
                        sectorRepo.archive(field.id, dst.id)
                    }
                val transferJob =
                    async(Dispatchers.Default) {
                        gate.await()
                        livestockRepo.record(move("op-tr-race-$trial", 1, src.id, dst.id, cow = 5L))
                    }
                gate.countDown()
                val archiveResult = withTimeout(20_000) { archiveJob.await() }
                val transferResult = withTimeout(20_000) { transferJob.await() }

                val dstArchived = assertNotNull(dbA.fieldSectorDao().find(dst.id.value)).archived
                val srcHead = dbA.livestockDao().headSumForSector(src.id.value)
                val dstHead = dbA.livestockDao().headSumForSector(dst.id.value)
                assertEquals(20L, srcHead + dstHead, "total head conserved across racing archive and transfer")
                if (transferResult is LivestockWriteResult.Saved) {
                    assertTrue(archiveResult is SectorSaveResult.Rejected)
                    assertFalse(dstArchived)
                    assertEquals(15L, srcHead)
                    assertEquals(5L, dstHead)
                } else {
                    assertEquals(
                        LivestockError.INELIGIBLE_SECTOR,
                        assertIs<LivestockWriteResult.Rejected>(transferResult).reason.error,
                    )
                    assertTrue(archiveResult is SectorSaveResult.Saved)
                    assertTrue(dstArchived)
                    assertEquals(20L, srcHead)
                    assertEquals(0L, dstHead)
                }
            }
        }

    private fun liveRepo(db: AgroDatabase): LivestockRepository =
        RoomLivestockRepository(
            db,
            clock = clock,
            today = { today },
        )

    private fun assertSaved(result: LivestockWriteResult): LivestockWriteResult.Saved {
        assertIs<LivestockWriteResult.Saved>(result, "expected Saved, got $result")
        return result
    }

    private suspend fun stockOf(
        repo: LivestockRepository,
        id: SectorId,
    ): Long = repo.sectorStock().first()[id]?.totalHead ?: 0L

    private fun opAndEntryCounts(db: AgroDatabase): Pair<Long, Long> {
        val ops =
            db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM livestock_operations").use { c ->
                c.moveToFirst()
                c.getLong(0)
            }
        val entries =
            db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM livestock_entries").use { c ->
                c.moveToFirst()
                c.getLong(0)
            }
        return ops to entries
    }

    private suspend fun seedField(
        db: AgroDatabase,
        id: String,
    ): Field {
        val boundary =
            requireNotNull(
                FieldBoundary.create(
                    listOf(
                        GeoPoint(-37.83, -58.29),
                        GeoPoint(-37.83, -58.25),
                        GeoPoint(-37.79, -58.25),
                        GeoPoint(-37.79, -58.29),
                    ),
                ),
            )
        val res =
            RoomFieldRepository(db, clock).create(
                fieldId(id),
                values("Campo $id", "100", true, true),
                boundary,
            )
        assertIs<FieldSaveResult.Saved>(res)
        return res.field
    }

    private suspend fun createSector(
        db: AgroDatabase,
        field: Field,
        id: String,
        geometry: SectorGeometry,
    ): FieldSector {
        val payload =
            FieldSector(
                id = requireNotNull(SectorId.parse(id)),
                fieldId = field.id,
                classification = SectorClassification.LIVESTOCK,
                name = requireNotNull(SectorName.parse("Lote $id")),
                geometry = geometry,
                createdAt = Instant.parse("2026-12-01T00:00:00Z"),
                modifiedAt = Instant.parse("2026-12-01T00:00:00Z"),
            )
        val res = RoomSectorRepository(db, clock).create(field.id, payload)
        assertIs<SectorSaveResult.Saved>(res)
        return res.sectors.single { it.id == payload.id }
    }

    private fun rect(
        lonMin: Double,
        lonMax: Double,
        latMin: Double,
        latMax: Double,
    ): SectorGeometry =
        requireNotNull(
            SectorGeometry.create(
                listOf(
                    SectorPolygon(
                        listOf(
                            GeoPoint(latMin, lonMin),
                            GeoPoint(latMin, lonMax),
                            GeoPoint(latMax, lonMax),
                            GeoPoint(latMax, lonMin),
                        ),
                    ),
                ),
            ),
        )

    private fun day(offset: Long): LocalDate = today.minusDays(offset)

    private fun opId(raw: String): CattleOperationId = requireNotNull(CattleOperationId.parse(raw))

    private fun allQuantities(
        cow: Long = 0L,
        heifer: Long = 0L,
    ): Map<CattleCategory, Long> =
        CattleCategory.ALL.associateWith { category ->
            when (category) {
                CattleCategory.COW -> cow
                CattleCategory.HEIFER -> heifer
                else -> 0L
            }
        }

    private fun initial(
        id: String,
        offset: Long,
        sectorId: SectorId,
        cow: Long = 0L,
        heifer: Long = 0L,
    ): LivestockCommand = LivestockCommand.InitialLoad(opId(id), day(offset), sectorId, allQuantities(cow, heifer))

    private fun addition(
        id: String,
        offset: Long,
        sectorId: SectorId,
        cow: Long,
    ): LivestockCommand =
        LivestockCommand.Addition(
            opId(id),
            day(offset),
            sectorId,
            mapOf(CattleCategory.COW to cow),
        )

    private fun move(
        id: String,
        offset: Long,
        from: SectorId,
        to: SectorId,
        cow: Long,
    ): LivestockCommand =
        LivestockCommand.Transfer(
            opId(id),
            day(offset),
            from,
            to,
            mapOf(CattleCategory.COW to cow),
        )

    private fun mortality(
        id: String,
        offset: Long,
        sectorId: SectorId,
        cow: Long = 0L,
        heifer: Long = 0L,
    ): LivestockCommand =
        LivestockCommand.Mortality(
            opId(id),
            day(offset),
            sectorId,
            allQuantities(cow, heifer).filterValues { it != 0L },
        )
}
