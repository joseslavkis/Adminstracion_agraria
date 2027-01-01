package com.joseslavkis.agro.mobile.core.data.livestock

import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.fields.MutableClock
import com.joseslavkis.agro.mobile.core.data.fields.TestDatabases
import com.joseslavkis.agro.mobile.core.data.livestock.LivestockEntryEntity
import com.joseslavkis.agro.mobile.core.data.livestock.LivestockOperationEntity
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockError
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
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
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LivestockCorrectionVerifierProbeTest {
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
    fun recountCorrectionOnMissingSectorReturnsRejectedInsteadOfThrowing() =
        runBlocking {
            val database = databases.memory()
            seedVerifierSectors(database)
            val repo = RoomLivestockRepository(database, clock) { VERIFIER_TODAY }
            val qty = mapOf(CattleCategory.COW to 3L)
            val command = vrecount("rc-missing-sector", vday(0), "s-does-not-exist", qty)
            vrejectedWith(repo.record(command), LivestockError.SECTOR_NOT_FOUND)
            assertEquals(0, countSql(database, "SELECT COUNT(*) FROM livestock_operations"))
            assertEquals(0, countSql(database, "SELECT COUNT(*) FROM livestock_entries"))
        }

    @Test
    fun operationCorrectionRejectsHistoricalNegativesAndKeepsOriginalImmutable() =
        runBlocking {
            val database = databases.memory()
            seedVerifierSectors(database)
            val repo = RoomLivestockRepository(database, clock) { VERIFIER_TODAY }
            vrejectedWith(
                repo.record(vcorr("corr-missing", vday(0), "op-absent")),
                LivestockError.CORRECTION_TARGET_NOT_FOUND,
            )

            vsaved(repo.record(vinit("op-hist-init", vday(-10), "s1", vquantities(10, 0))))
            vsaved(repo.record(vdeath("op-hist-mort", vday(-5), "s1", mapOf(CattleCategory.COW to 8L))))
            vsaved(repo.record(vadd("op-hist-add", vday(-2), "s1", mapOf(CattleCategory.COW to 20L))))
            assertEquals(
                22L,
                repo
                    .sectorStock()
                    .first()
                    .getValue(vsid("s1"))
                    .totals[CattleCategory.COW],
            )
            val originalEntity = assertNotNull(database.livestockDao().findOperation("op-hist-init"))
            val originalEntries = database.livestockDao().entriesForOperation("op-hist-init")

            vrejectedWith(
                repo.record(vcorr("corr-retro-bad", vday(-3), "op-hist-init")),
                LivestockError.NEGATIVE_STOCK,
            )
            assertNull(database.livestockDao().findOperation("corr-retro-bad"))

            val retroGood = vsaved(repo.record(vcorr("corr-retro-good", vday(0), "op-hist-init")))
            assertEquals(LivestockMovementType.ADJUSTMENT, retroGood.operation.type)
            assertEquals(vop("op-hist-init"), retroGood.operation.correctsOperationId)
            assertEquals(
                12L,
                repo
                    .sectorStock()
                    .first()
                    .getValue(vsid("s1"))
                    .totals[CattleCategory.COW],
            )
            assertStoredInitUnchanged(database, originalEntity, originalEntries)
            assertDbIntegrityClean(database)
        }

    @Test
    fun crossFieldTransferReversalStaysAtomicWhenDestinationStockAlreadyLeft() =
        runBlocking {
            val database = databases.memory()
            seedVerifierSectors(database)
            val repo = RoomLivestockRepository(database, clock) { VERIFIER_TODAY }
            vsaved(repo.record(vinit("s1-init", vday(-9), "s1", vquantities(10, 0))))
            vsaved(repo.record(vinit("s3-zero", vday(-9), "s3", vquantities(0, 0))))
            vsaved(repo.record(vmove("op-tr-x", vday(-5), "s1", "s3", mapOf(CattleCategory.COW to 4L))))
            vsaved(repo.record(vmove("op-tr-away", vday(-3), "s3", "s1b", mapOf(CattleCategory.COW to 3L))))

            val s1Before = repo.sectorStock().first().getValue(vsid("s1"))
            val s3Before = repo.sectorStock().first().getValue(vsid("s3"))
            listOf(vday(-4), vday(0)).forEachIndexed { index, date ->
                val result = repo.record(vcorr("corr-tr-$index", date, "op-tr-x"))
                vrejectedWith(result, LivestockError.NEGATIVE_STOCK)
            }
            assertEquals(s1Before, repo.sectorStock().first().getValue(vsid("s1")))
            assertEquals(s3Before, repo.sectorStock().first().getValue(vsid("s3")))
        }

    @Test
    fun linkedRecountAndCorrectionOfAdjustmentMatchDomainSemantics() =
        runBlocking {
            val database = databases.memory()
            seedVerifierSectors(database)
            val repo = RoomLivestockRepository(database, clock) { VERIFIER_TODAY }
            vsaved(repo.record(vinit("s1-init", vday(-9), "s1", vquantities(10, 0))))
            vsaved(repo.record(vmove("op-tr-away", vday(-3), "s1", "s3", mapOf(CattleCategory.COW to 3L))))

            val missingLink = vrecount("rc-nope", vday(0), "s1", mapOf(CattleCategory.COW to 20L), vop("no-such-op"))
            vrejectedWith(
                repo.record(missingLink),
                LivestockError.CORRECTION_TARGET_NOT_FOUND,
            )
            // Target op "s1-init" touches s1 only, so linking from s3 is rejected by repository link check.
            val wrongLink = vrecount("rc-wrong-sector", vday(0), "s3", mapOf(CattleCategory.COW to 20L), vop("s1-init"))
            vrejectedWith(
                repo.record(wrongLink),
                LivestockError.CORRECTION_TARGET_NOT_FOUND,
            )

            val stockBeforeLink =
                repo
                    .sectorStock()
                    .first()
                    .getValue(vsid("s3"))
                    .totals[CattleCategory.COW] ?: 0L
            val counted = mapOf(CattleCategory.COW to 5L)
            val linked = vsaved(repo.record(vrecount("rc-linked", vday(0), "s3", counted, vop("op-tr-away"))))
            assertEquals(LivestockMovementType.ADJUSTMENT, linked.operation.type)
            assertEquals(vop("op-tr-away"), linked.operation.correctsOperationId)
            assertEquals(
                5L,
                repo
                    .sectorStock()
                    .first()
                    .getValue(vsid("s3"))
                    .totals[CattleCategory.COW],
            )

            // Correcting an ADJUSTMENT negates its net entries and links correctsOperationId to that ADJUSTMENT.
            val reverse = vsaved(repo.record(vcorr("corr-of-adj", vday(0), "rc-linked")))
            assertFalse(reverse.alreadyExisted)
            assertEquals(LivestockMovementType.ADJUSTMENT, reverse.operation.type)
            assertEquals(vop("rc-linked"), reverse.operation.correctsOperationId)
            assertEquals(
                linked.operation.entries
                    .map { it.copy(deltaHead = -it.deltaHead) }
                    .toSet(),
                reverse.operation.entries.toSet(),
            )
            assertEquals(
                stockBeforeLink,
                repo
                    .sectorStock()
                    .first()
                    .getValue(vsid("s3"))
                    .totals[CattleCategory.COW],
            )

            val inHistory = repo.history(limit = 500).first().single { it.id == vop("corr-of-adj") }
            assertEquals(vop("rc-linked"), inHistory.correctsOperationId)
            assertDbIntegrityClean(database)
        }

    private suspend fun assertStoredInitUnchanged(
        database: AgroDatabase,
        original: LivestockOperationEntity,
        originalEntries: List<LivestockEntryEntity>,
    ) {
        val stored = assertNotNull(database.livestockDao().findOperation(original.id))
        assertEquals(original.id, stored.id)
        assertEquals(original.kind, stored.kind)
        assertEquals(original.effectiveOn, stored.effectiveOn)
        assertEquals(original.sequenceOrder, stored.sequenceOrder)
        assertEquals(original.recordedAtSeconds, stored.recordedAtSeconds)
        assertEquals(original.recordedAtNanos, stored.recordedAtNanos)
        assertEquals(original.observation, stored.observation)
        assertEquals(original.correctsOperationId, stored.correctsOperationId)
        assertTrue(original.payloadDigest.contentEquals(stored.payloadDigest))
        assertEquals(originalEntries, database.livestockDao().entriesForOperation(original.id))
    }
}
