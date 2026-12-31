package com.joseslavkis.agro.mobile.core.data.fields

import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.livestock.EntryDraft
import com.joseslavkis.agro.mobile.core.data.livestock.entriesEntity
import com.joseslavkis.agro.mobile.core.data.livestock.insertOperationWithEntries
import com.joseslavkis.agro.mobile.core.data.livestock.operationEntity
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveRejection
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
import com.joseslavkis.agro.mobile.core.domain.fields.excluding
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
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
class LivestockTerritorialGuardTest {
    private val createdAt = Instant.parse("2026-12-30T12:00:00.123456789Z")
    private val clock = MutableClock(createdAt)
    private val fieldBoundary: FieldBoundary =
        boundary(-58.28, -58.27, -37.82, -37.81)
    private val westHalf: SectorGeometry = geometry(-58.28, -58.275)
    private val eastHalf: SectorGeometry = geometry(-58.275, -58.27)
    private val westMoved: SectorGeometry = geometry(-58.28, -58.276)
    private val eastMoved: SectorGeometry = geometry(-58.276, -58.27)
    private lateinit var databases: TestDatabases
    private lateinit var database: AgroDatabase
    private lateinit var fields: RoomFieldRepository
    private lateinit var sectors: RoomSectorRepository
    private var nextSequence = 1L

    @BeforeTest
    fun setUp() {
        databases = TestDatabases(RuntimeEnvironment.getApplication())
        database = databases.memory()
        fields = RoomFieldRepository(database, clock)
        sectors = RoomSectorRepository(database, clock)
    }

    @AfterTest
    fun tearDown() {
        databases.close()
    }

    @Test
    fun deleteIsBlockedByHistoryEvenWithZeroStockAndStillAllowsUnrecordedSector() =
        runBlocking {
            val field = createField()
            val stocked = create("s-1", field.id, SectorClassification.LIVESTOCK, westHalf)
            val plain = create("s-2", field.id, SectorClassification.AGRICULTURAL, eastHalf)
            record("op-add", "s-1", field.id, 5L, kind = LivestockMovementType.ADDITION)
            record("op-sub", "s-1", field.id, -5L, kind = LivestockMovementType.ADJUSTMENT)
            assertEquals(0L, stockHead("s-1"))
            assertEquals(2, entryCount("s-1"))

            val rejected = assertIs<SectorSaveResult.Rejected>(sectors.delete(field.id, stocked.id))
            assertEquals(
                listOf(SectorPartitionIssue.Invalid(stocked.id, SectorProblem.LIVESTOCK_HISTORY)),
                rejected.issues,
            )
            val stored = assertNotNull(sectors.sector(field.id, stocked.id).first())
            assertEquals(stocked.id, stored.id)
            assertEquals(field.id, stored.fieldId)
            assertEquals(westHalf, stored.geometry)
            assertEquals(2, entryCount("s-1"))

            val saved = assertIs<SectorSaveResult.Saved>(sectors.delete(field.id, plain.id))
            assertEquals(listOf(stocked), saved.sectors)
            assertEquals(listOf(stocked), sectors.sectors(field.id).first())
        }

    @Test
    fun editRejectsReclassificationAwayFromLivestockButAllowsGeometryAndPlainEdits() =
        runBlocking {
            val field = createField()
            val stocked = create("s-1", field.id, SectorClassification.LIVESTOCK, westHalf)
            val plain = create("s-2", field.id, SectorClassification.AGRICULTURAL, eastHalf)
            record("op-1", "s-1", field.id, 3L)

            val toAgricultural = stocked.copy(classification = SectorClassification.AGRICULTURAL)
            assertRejectedHistory(stocked.id, sectors.edit(field.id, toAgricultural))
            val toNonProductive = stocked.copy(classification = SectorClassification.NON_PRODUCTIVE)
            assertRejectedHistory(stocked.id, sectors.edit(field.id, toNonProductive))
            val unchanged = assertNotNull(sectors.sector(field.id, stocked.id).first())
            assertEquals(stocked, unchanged)
            assertEquals(1, entryCount("s-1"))

            clock.now = createdAt.plusSeconds(60)
            val geometryEdit = stocked.copy(geometry = westMoved)
            val edited = assertIs<SectorSaveResult.Saved>(sectors.edit(field.id, geometryEdit)).sectors
            val moved = edited.single { it.id == stocked.id }
            assertEquals(stocked.id, moved.id)
            assertEquals(stocked.createdAt, moved.createdAt)
            assertEquals(SectorClassification.LIVESTOCK, moved.classification)
            assertEquals(westMoved, moved.geometry)
            assertEquals(westMoved.areaSquareMeters, moved.areaSquareMeters)
            assertTrue(moved.areaSquareMeters < stocked.areaSquareMeters)
            assertEquals(1, entryCount("s-1"))

            val recolored =
                assertIs<SectorSaveResult.Saved>(
                    sectors.edit(field.id, plain.copy(classification = SectorClassification.NON_PRODUCTIVE)),
                ).sectors.single { it.id == plain.id }
            assertEquals(SectorClassification.NON_PRODUCTIVE, recolored.classification)
        }

    @Test
    fun replaceRejectsSplitReclassificationAndRemovalWithoutPartialWrites() =
        runBlocking {
            val field = createField()
            create("s-1", field.id, SectorClassification.LIVESTOCK, westHalf)
            create("s-2", field.id, SectorClassification.AGRICULTURAL, eastHalf)
            record("op-1", "s-1", field.id, 4L)
            val current = sectors.sectors(field.id).first()
            val east = current.single { it.id == sectorId("s-2") }

            clock.now = createdAt.plusSeconds(120)
            val splitProposal =
                listOf(
                    east,
                    newSector("s-piece-1", field.id, SectorClassification.LIVESTOCK, geometry(-58.28, -58.2775)),
                    newSector("s-piece-2", field.id, SectorClassification.LIVESTOCK, geometry(-58.2775, -58.275)),
                )
            assertRejectedHistory(sectorId("s-1"), sectors.replace(field.id, current, splitProposal))
            assertEquals(current, sectors.sectors(field.id).first())
            assertNull(sectors.sector(field.id, sectorId("s-piece-1")).first())
            assertNull(sectors.sector(field.id, sectorId("s-piece-2")).first())
            assertEquals(1, entryCount("s-1"))

            val reclassified =
                current.map { sector ->
                    if (sector.id == sectorId("s-1")) {
                        sector.copy(classification = SectorClassification.NON_PRODUCTIVE)
                    } else {
                        sector
                    }
                }
            assertRejectedHistory(sectorId("s-1"), sectors.replace(field.id, current, reclassified))
            assertEquals(current, sectors.sectors(field.id).first())
            assertEquals(1, entryCount("s-1"))

            assertRejectedHistory(
                sectorId("s-1"),
                sectors.replace(field.id, current, current.filterNot { it.id == sectorId("s-1") }),
            )
            assertEquals(current, sectors.sectors(field.id).first())
            assertEquals(1, entryCount("s-1"))
        }

    @Test
    fun replaceAllowsSharedBoundaryGeometryUpdatesWithHistory() =
        runBlocking {
            val field = createField()
            create("s-1", field.id, SectorClassification.LIVESTOCK, westHalf)
            create("s-2", field.id, SectorClassification.LIVESTOCK, eastHalf)
            record("op-1", "s-1", field.id, 2L)
            record("op-2", "s-2", field.id, 7L)
            val current = sectors.sectors(field.id).first()
            clock.now = createdAt.plusSeconds(120)
            val proposed =
                listOf(
                    current[0].copy(geometry = westMoved),
                    current[1].copy(geometry = eastMoved),
                )
            val saved = assertIs<SectorSaveResult.Saved>(sectors.replace(field.id, current, proposed)).sectors
            assertEquals(2, saved.size)
            assertEquals(current[0].id, saved[0].id)
            assertEquals(current[0].createdAt, saved[0].createdAt)
            assertEquals(westMoved, saved[0].geometry)
            assertEquals(current[1].id, saved[1].id)
            assertEquals(current[1].createdAt, saved[1].createdAt)
            assertEquals(eastMoved, saved[1].geometry)
            assertEquals(1, entryCount("s-1"))
            assertEquals(1, entryCount("s-2"))
        }

    @Test
    fun replaceAllowsExclusionPlanKeepingSourceIdentityAndNewSectorWithoutHistory() =
        runBlocking {
            val field = createField()
            val source = create("s-1", field.id, SectorClassification.LIVESTOCK, westHalf)
            record("op-1", "s-1", field.id, 6L)
            val piece = geometry(-58.279, -58.278, -37.818, -37.817)
            val remainder = requireNotNull(source.geometry.excluding(piece))
            clock.now = createdAt.plusSeconds(120)
            val created = newSector("s-new", field.id, SectorClassification.NON_PRODUCTIVE, piece)
            val saved =
                assertIs<SectorSaveResult.Saved>(
                    sectors.replace(field.id, listOf(source), listOf(source.copy(geometry = remainder), created)),
                ).sectors
            assertEquals(2, saved.size)
            val remained = saved.single { it.id == source.id }
            assertEquals(source.createdAt, remained.createdAt)
            assertEquals(remainder, remained.geometry)
            assertEquals(SectorClassification.LIVESTOCK, remained.classification)
            val added = saved.single { it.id == sectorId("s-new") }
            assertEquals(piece, added.geometry)
            assertEquals(clock.now, added.createdAt)
            assertEquals(1, entryCount("s-1"))
            assertEquals(0, entryCount("s-new"))
        }

    @Test
    fun replaceAllowsSplittingUnclassifiedSurfaceWithoutRemovingExistingIds() =
        runBlocking {
            val field = createField()
            val existing = create("s-1", field.id, SectorClassification.AGRICULTURAL, westHalf)
            val current = sectors.sectors(field.id).first()
            clock.now = createdAt.plusSeconds(120)
            val proposed =
                current +
                    listOf(
                        newSector("s-new-1", field.id, SectorClassification.AGRICULTURAL, geometry(-58.275, -58.2725)),
                        newSector("s-new-2", field.id, SectorClassification.NON_PRODUCTIVE, geometry(-58.2725, -58.27)),
                    )
            val saved = assertIs<SectorSaveResult.Saved>(sectors.replace(field.id, current, proposed)).sectors
            assertEquals(3, saved.size)
            val preserved = saved.single { it.id == existing.id }
            assertEquals(existing.createdAt, preserved.createdAt)
            assertEquals(existing.geometry, preserved.geometry)
            assertEquals(existing.classification, preserved.classification)
            assertEquals(0, entryCount("s-1"))
            assertEquals(1, saved.count { it.id == sectorId("s-new-1") })
            assertEquals(1, saved.count { it.id == sectorId("s-new-2") })
        }

    @Test
    fun replaceKeepsStaleExpectedSetSemanticsBeforeTouchingHistory() =
        runBlocking {
            val field = createField()
            val stocked = create("s-1", field.id, SectorClassification.LIVESTOCK, westHalf)
            record("op-1", "s-1", field.id, 2L)
            clock.now = createdAt.plusSeconds(60)
            val staleExpected = sectors.sectors(field.id).first()
            val edited =
                assertIs<SectorSaveResult.Saved>(
                    sectors.edit(field.id, stocked.copy(name = sectorName("Nuevo nombre"))),
                ).sectors
            assertEquals(SectorSaveResult.Stale, sectors.replace(field.id, emptyList(), emptyList()))
            val proposal = edited.map { it.copy(geometry = westMoved) }
            assertEquals(SectorSaveResult.Stale, sectors.replace(field.id, staleExpected, proposal))
            val stored = sectors.sectors(field.id).first()
            assertEquals(edited, stored)
            assertEquals(1, entryCount("s-1"))
        }

    @Test
    fun fieldActivityRemovalIsRejectedWhenFieldHasLivestockHistory() =
        runBlocking {
            val field = createField()
            create("s-1", field.id, SectorClassification.AGRICULTURAL, westHalf)
            record("op-1", "s-1", field.id, 1L)
            clock.now = createdAt.plusSeconds(60)
            val withoutLivestock = values("Campo field-1", "90", agriculture = true, livestock = false)
            assertEquals(
                FieldSaveResult.Rejected(FieldSaveRejection.INCOMPATIBLE_SECTORS),
                fields.edit(field.id, withoutLivestock),
            )
            val stored = assertNotNull(fields.field(field.id).first())
            assertTrue(stored.activities.livestock)
            assertTrue(stored.activities.agriculture)
            assertEquals(1, database.livestockDao().countEntriesForField(field.id.value))
            assertForeignKeysClean()

            val plainField =
                assertIs<FieldSaveResult.Saved>(
                    fields.create(
                        fieldId("field-2"),
                        values("Campo libre", "90", agriculture = true, livestock = true),
                        fieldBoundary,
                    ),
                ).field
            val edited =
                assertIs<FieldSaveResult.Saved>(
                    fields.edit(plainField.id, values("Campo libre", "90", agriculture = true, livestock = false)),
                ).field
            assertFalse(edited.activities.livestock)
            assertForeignKeysClean()
        }

    private suspend fun createField(): Field =
        assertIs<FieldSaveResult.Saved>(
            fields.create(
                fieldId("field-1"),
                values("Campo field-1", "90", agriculture = true, livestock = true),
                fieldBoundary,
            ),
        ).field

    private suspend fun create(
        rawId: String,
        owner: FieldId,
        classification: SectorClassification,
        geometry: SectorGeometry,
    ): FieldSector =
        assertIs<SectorSaveResult.Saved>(
            sectors.create(owner, newSector(rawId, owner, classification, geometry)),
        ).sectors.single { it.id == sectorId(rawId) }

    private fun newSector(
        rawId: String,
        owner: FieldId,
        classification: SectorClassification,
        geometry: SectorGeometry,
    ): FieldSector =
        FieldSector(
            id = sectorId(rawId),
            fieldId = owner,
            classification = classification,
            name = null,
            geometry = geometry,
            createdAt = Instant.EPOCH,
            modifiedAt = Instant.EPOCH,
        )

    private suspend fun record(
        operationId: String,
        rawSectorId: String,
        owner: FieldId,
        delta: Long,
        kind: LivestockMovementType = LivestockMovementType.ADDITION,
    ) {
        val operation = operationEntity(operationId, epochDay = 1L, sequenceOrder = nextSequence++, kind = kind)
        val entries =
            entriesEntity(
                operationId,
                EntryDraft(rawSectorId, owner.value, CattleCategory.COW, delta),
            )
        insertOperationWithEntries(database, operation, entries)
    }

    private suspend fun entryCount(id: String): Int = database.livestockDao().countEntriesForSectors(listOf(id))

    private suspend fun stockHead(rawSectorId: String): Long =
        database.livestockDao().ledgerRowsForSectors(listOf(rawSectorId)).sumOf { it.entry.deltaHead }

    private fun assertRejectedHistory(
        sectorId: SectorId,
        result: SectorSaveResult,
    ) {
        val rejected = assertIs<SectorSaveResult.Rejected>(result)
        assertEquals(listOf(SectorPartitionIssue.Invalid(sectorId, SectorProblem.LIVESTOCK_HISTORY)), rejected.issues)
    }

    private fun assertForeignKeysClean() {
        database.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { cursor ->
            assertFalse(cursor.moveToFirst())
        }
    }

    private fun boundary(
        longitudeMin: Double,
        longitudeMax: Double,
        latitudeMin: Double,
        latitudeMax: Double,
    ): FieldBoundary =
        requireNotNull(
            FieldBoundary.create(
                listOf(
                    GeoPoint(latitudeMin, longitudeMin),
                    GeoPoint(latitudeMin, longitudeMax),
                    GeoPoint(latitudeMax, longitudeMax),
                    GeoPoint(latitudeMax, longitudeMin),
                ),
            ),
        )

    private fun geometry(
        longitudeMin: Double,
        longitudeMax: Double,
        latitudeMin: Double = -37.82,
        latitudeMax: Double = -37.81,
    ): SectorGeometry =
        requireNotNull(
            SectorGeometry.create(
                listOf(
                    SectorPolygon(
                        listOf(
                            GeoPoint(latitudeMin, longitudeMin),
                            GeoPoint(latitudeMin, longitudeMax),
                            GeoPoint(latitudeMax, longitudeMax),
                            GeoPoint(latitudeMax, longitudeMin),
                        ),
                    ),
                ),
            ),
        )

    private fun sectorId(raw: String): SectorId = requireNotNull(SectorId.parse(raw))

    private fun sectorName(raw: String): SectorName = requireNotNull(SectorName.parse(raw))
}
