package com.joseslavkis.agro.mobile.core.data.livestock

import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.fields.RoomFieldRepository
import com.joseslavkis.agro.mobile.core.data.fields.RoomSectorRepository
import com.joseslavkis.agro.mobile.core.data.fields.TestDatabases
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleOperationId
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockCommand
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockError
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockWriteResult
import com.joseslavkis.agro.mobile.core.domain.livestock.WholeFieldLivestockLocation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomWholeFieldLivestockTest {
    private val today = LocalDate.of(2027, 1, 1)
    private val boundary =
        requireNotNull(
            FieldBoundary.create(
                listOf(
                    GeoPoint(-37.82, -58.28),
                    GeoPoint(-37.82, -58.27),
                    GeoPoint(-37.81, -58.27),
                    GeoPoint(-37.81, -58.28),
                ),
            ),
        )
    private lateinit var databases: TestDatabases

    @BeforeTest
    fun setUp() {
        databases = TestDatabases(RuntimeEnvironment.getApplication())
    }

    @AfterTest
    fun tearDown() = databases.close()

    @Test
    fun concurrentConfirmationCreatesOnlyOneSectorAndReplaysAnExactOperation() =
        runBlocking {
            val database = databases.memory()
            val location = seedField(database, "whole")
            val sectors = RoomSectorRepository(database)
            val livestock = RoomLivestockRepository(database, today = { today })
            val first = initial("first", "first-location", 4)
            val second = initial("second", "second-location", 5)
            val firstAttempt = async { livestock.recordWithWholeField(first, location) }
            val secondAttempt = async { livestock.recordWithWholeField(second, location) }
            val results = listOf(firstAttempt.await(), secondAttempt.await())
            assertEquals(1, results.count { it is LivestockWriteResult.Saved })
            assertEquals(1, results.count { it is LivestockWriteResult.Rejected })

            val winner =
                if (results.first() is LivestockWriteResult.Saved) {
                    first
                } else {
                    second
                }
            val replay = assertIs<LivestockWriteResult.Saved>(livestock.recordWithWholeField(winner, location))
            assertTrue(replay.alreadyExisted)
            val stored = sectors.sectors(location.fieldId).first().single()
            assertEquals(winner.sectorId, stored.id)
            assertEquals(location.name, stored.name)
            assertTrue(stored.wholeField)
            assertFalse(stored.archived)
            val ring = stored.geometry.polygons.single()
            assertEquals(boundary.vertices, ring.shell)
            val history = livestock.history().first()
            assertEquals(listOf(winner.operationId), history.map { it.id })
        }

    @Test
    fun invalidTransferRollsBackTheDestinationAndSuccessfulRetryTransfersBothLedgerEntries() =
        runBlocking {
            val database = databases.memory()
            val source = seedField(database, "source")
            val target = seedField(database, "target")
            val sectors = RoomSectorRepository(database)
            val livestock = RoomLivestockRepository(database, today = { today })
            val initial = initial("initial", "source-sector", 5)
            assertIs<LivestockWriteResult.Saved>(livestock.recordWithWholeField(initial, source))
            val transfer =
                LivestockCommand.Transfer(
                    requireNotNull(CattleOperationId.parse("transfer")),
                    today,
                    initial.sectorId,
                    requireNotNull(SectorId.parse("target-sector")),
                    mapOf(CattleCategory.COW to 6L),
                )
            val rejected = assertIs<LivestockWriteResult.Rejected>(livestock.recordWithWholeField(transfer, target))
            assertEquals(LivestockError.NEGATIVE_STOCK, rejected.reason.error)
            assertTrue(sectors.sectors(target.fieldId).first().isEmpty())
            assertFalse(livestock.hasAnyHistory(target.fieldId).first())
            val stockAfterRejection = livestock.sectorStock().first().getValue(initial.sectorId)
            assertEquals(5L, stockAfterRejection.totalHead)

            val corrected = transfer.copy(quantities = mapOf(CattleCategory.COW to 2L))
            val saved = assertIs<LivestockWriteResult.Saved>(livestock.recordWithWholeField(corrected, target))
            val replay = assertIs<LivestockWriteResult.Saved>(livestock.recordWithWholeField(corrected, target))
            assertTrue(replay.alreadyExisted)
            assertEquals(saved.operation, replay.operation)
            val deltas = saved.operation.entries.map { it.deltaHead }
            assertEquals(listOf(-2L, 2L), deltas.sorted())
            assertEquals(1, sectors.sectors(target.fieldId).first().size)
            val balances = livestock.sectorStock().first().values
            assertEquals(5L, balances.sumOf { it.totalHead })
        }

    @Test
    fun wholeFieldTransferReplayBindsConfirmationEvenAfterSourceReachesZero() =
        runBlocking {
            val database = databases.memory()
            val source = seedField(database, "source")
            val target = seedField(database, "target")
            val repo = RoomLivestockRepository(database, today = { today })
            val load = initial("load", "origin", 5)
            assertIs<LivestockWriteResult.Saved>(repo.recordWithWholeField(load, source))
            val transfer =
                LivestockCommand.Transfer(
                    requireNotNull(CattleOperationId.parse("transfer")),
                    today,
                    load.sectorId,
                    requireNotNull(SectorId.parse("destination")),
                    mapOf(CattleCategory.COW to 4L),
                )
            val saved = assertIs<LivestockWriteResult.Saved>(repo.recordWithWholeField(transfer, target))
            val mortality =
                LivestockCommand.Mortality(
                    requireNotNull(CattleOperationId.parse("mortality")),
                    today,
                    load.sectorId,
                    mapOf(CattleCategory.COW to 1L),
                )
            assertIs<LivestockWriteResult.Saved>(repo.record(mortality))
            val stock = repo.sectorStock().first()
            val history = repo.history().first()
            assertEquals(0L, stock.getValue(load.sectorId).totalHead)

            val replay = assertIs<LivestockWriteResult.Saved>(repo.recordWithWholeField(transfer, target))
            assertTrue(replay.alreadyExisted)
            assertEquals(saved.operation, replay.operation)

            val renamed = target.copy(name = requireNotNull(SectorName.parse("Otro sector")))
            val reshaped = target.copy(perimeter = requireNotNull(FieldBoundary.create(boundary.vertices.take(3))))
            for (changed in listOf(renamed, reshaped)) {
                assertEquals(LivestockWriteResult.OperationConflict, repo.recordWithWholeField(transfer, changed))
                assertEquals(stock, repo.sectorStock().first())
                assertEquals(history, repo.history().first())
            }
            assertEquals(LivestockWriteResult.OperationConflict, repo.record(transfer))
        }

    @Test
    fun cancellationAfterSectorInsertRollsBackAndAllowsExactRetry() =
        runBlocking {
            val database = databases.memory()
            val location = seedField(database, "whole")
            val load = initial("load", "new-sector", 3)
            val instant = Instant.parse("2027-01-01T00:00:00Z")
            val clock =
                object : Clock() {
                    private var calls = 0

                    override fun getZone(): ZoneId = ZoneOffset.UTC

                    override fun withZone(zone: ZoneId): Clock = fixed(instant, zone)

                    override fun instant(): Instant {
                        if (++calls == 2) throw CancellationException("cancel before ledger insert")
                        return instant
                    }
                }
            val repo = RoomLivestockRepository(database, clock) { today }
            val error =
                assertFailsWith<CancellationException> {
                    repo.recordWithWholeField(load, location)
                }
            assertEquals("cancel before ledger insert", error.message)
            val sectors = RoomSectorRepository(database)
            assertTrue(sectors.sectors(location.fieldId).first().isEmpty())
            assertTrue(repo.history().first().isEmpty())
            assertTrue(repo.sectorStock().first().isEmpty())

            val retry = assertIs<LivestockWriteResult.Saved>(repo.recordWithWholeField(load, location))
            assertFalse(retry.alreadyExisted)
            val stock = repo.sectorStock().first().getValue(load.sectorId)
            assertEquals(3L, stock.totalHead)
        }

    @Test
    fun aMixedFieldOrAChangedPerimeterDoesNotCreateAWholeFieldLocation() =
        runBlocking {
            val database = databases.memory()
            val mixed = seedField(database, "mixed", agriculture = true)
            val stale = seedField(database, "stale")
            RoomFieldRepository(database).clearBoundary(stale.fieldId)
            val livestock = RoomLivestockRepository(database, today = { today })
            val sectors = RoomSectorRepository(database)

            listOf(mixed, stale).forEachIndexed { index, location ->
                val result = livestock.recordWithWholeField(initial("load-$index", "sector-$index", 4), location)
                assertIs<LivestockWriteResult.Rejected>(result)
                assertTrue(sectors.sectors(location.fieldId).first().isEmpty())
                assertFalse(livestock.hasAnyHistory(location.fieldId).first())
            }
        }

    private suspend fun seedField(
        database: AgroDatabase,
        id: String,
        agriculture: Boolean = false,
    ): WholeFieldLivestockLocation {
        val fieldId = requireNotNull(FieldId.parse(id))
        val values =
            FieldValues(
                requireNotNull(FieldName.parse(id)),
                requireNotNull(Hectares.parse("100")),
                FieldActivities(agriculture = agriculture, livestock = true),
            )
        RoomFieldRepository(database).create(fieldId, values, boundary)
        return WholeFieldLivestockLocation(fieldId, boundary, requireNotNull(SectorName.parse("Campo completo")))
    }

    private fun initial(
        operation: String,
        sector: String,
        cows: Long,
    ) = LivestockCommand.InitialLoad(
        requireNotNull(CattleOperationId.parse(operation)),
        today,
        requireNotNull(SectorId.parse(sector)),
        CattleCategory.entries.associateWith { if (it == CattleCategory.COW) cows else 0L },
    )
}
