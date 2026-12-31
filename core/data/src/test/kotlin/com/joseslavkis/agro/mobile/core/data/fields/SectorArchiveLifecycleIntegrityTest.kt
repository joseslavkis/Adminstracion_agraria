@file:Suppress("MaxLineLength")

package com.joseslavkis.agro.mobile.core.data.fields

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.room.Room
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.livestock.EntryDraft
import com.joseslavkis.agro.mobile.core.data.livestock.entriesEntity
import com.joseslavkis.agro.mobile.core.data.livestock.insertOperationWithEntries
import com.joseslavkis.agro.mobile.core.data.livestock.operationEntity
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPartitionIssue
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.SectorProblem
import com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class ProbeMutableClock(
    var now: Instant,
) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant = now
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SectorArchiveLifecycleIntegrityTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val open = mutableListOf<AgroDatabase>()
    private val names = mutableSetOf<String>()
    private lateinit var clock: ProbeMutableClock

    @BeforeTest
    fun setUp() {
        clock = ProbeMutableClock(Instant.parse("2026-12-31T12:00:00.123456789Z"))
    }

    @AfterTest
    fun tearDown() {
        open.forEach(AgroDatabase::close)
        open.clear()
        names.forEach(context::deleteDatabase)
        names.clear()
    }

    @Test
    @Suppress("LongMethod")
    fun `deleteArchived enforces ownership archived state and ledger references atomically`() =
        runBlocking {
            val database = memory()
            val fields = RoomFieldRepository(database, clock)
            val repository = RoomSectorRepository(database, clock)
            val field = createField(fields)
            val otherField = createField(fields, "field-2")
            val active = createSector(repository, field, "s-active", SectorClassification.AGRICULTURAL, northHalf)
            clock.now = clock.now.plusSeconds(1)
            val plain = createSector(repository, field, "s-plain", SectorClassification.NON_PRODUCTIVE, eastHalf)
            clock.now = clock.now.plusSeconds(1)
            val history = createSector(repository, field, "s-history", SectorClassification.LIVESTOCK, southWest)
            val otherArchived = createSector(repository, otherField, "s-other", SectorClassification.AGRICULTURAL, westHalf)
            recordInitialLoad(database, "op-zero", history, head = 0L, sequence = 1L)
            recordMortality(database, "op-resolved", history, head = 0L, sequence = 2L)
            saved(repository.archive(field.id, plain.id))
            saved(repository.archive(field.id, history.id))
            saved(repository.archive(otherField.id, otherArchived.id))
            val sectorsBefore = sectorsDump(database)
            val entriesBefore = entriesDump(database)
            val operationsBefore = operationsDump(database)

            assertEquals(SectorSaveResult.SectorNotFound, repository.deleteArchived(field.id, active.id))
            assertEquals(sectorsBefore, sectorsDump(database))
            assertEquals(entriesBefore, entriesDump(database))
            assertEquals(operationsBefore, operationsDump(database))

            assertEquals(SectorSaveResult.SectorNotFound, repository.deleteArchived(field.id, otherArchived.id))
            assertEquals(sectorsBefore, sectorsDump(database))

            assertEquals(SectorSaveResult.FieldNotFound, repository.deleteArchived(fieldId("missing-field"), plain.id))
            assertEquals(sectorsBefore, sectorsDump(database))

            assertEquals(SectorSaveResult.SectorNotFound, repository.deleteArchived(field.id, sectorId("missing")))
            assertEquals(sectorsBefore, sectorsDump(database))

            val rejected = assertNotNull(repository.deleteArchived(field.id, history.id) as? SectorSaveResult.Rejected)
            assertEquals(
                listOf(SectorPartitionIssue.Invalid(history.id, SectorProblem.LIVESTOCK_HISTORY)),
                rejected.issues,
            )
            assertEquals(sectorsBefore, sectorsDump(database))
            assertEquals(entriesBefore, entriesDump(database))
            assertEquals(operationsBefore, operationsDump(database))
            assertForeignKeyCheckClean(database)

            assertEquals(
                listOf(active),
                saved(repository.deleteArchived(field.id, plain.id)),
            )
            assertEquals(listOf(active), repository.sectors(field.id).first())
            assertEquals(listOf(history.copy(archived = true)), repository.archivedSectors(field.id).first())
            assertNull(database.fieldSectorDao().find(plain.id.value))
            assertEquals(
                listOf(history.copy(archived = true)),
                repository.archivedSectors(field.id).first(),
            )
            assertEquals(
                listOf(otherArchived.copy(archived = true)),
                repository.archivedSectors(otherField.id).first(),
            )
            assertEquals(entriesBefore, entriesDump(database))
            assertEquals(operationsBefore, operationsDump(database))
            assertForeignKeyCheckClean(database)
            assertIntegrityOk(database)

            assertEquals(SectorSaveResult.SectorNotFound, repository.deleteArchived(field.id, plain.id))
            assertNull(database.fieldSectorDao().find(plain.id.value))
            assertForeignKeyCheckClean(database)
        }

    @Test
    fun `archive rejects live animals preserves identity and archives all sector classifications`() =
        runBlocking {
            val database = memory()
            val fields = RoomFieldRepository(database, clock)
            val repository = RoomSectorRepository(database, clock)
            val field = createField(fields)
            val pasture = createSector(repository, field, "s-live", SectorClassification.LIVESTOCK, westHalf)
            recordInitialLoad(database, "op-live", pasture, head = 3L, sequence = 1L)
            val sectorsBefore = sectorsDump(database)
            val entriesBefore = entriesDump(database)
            val operationsBefore = operationsDump(database)

            val rejected = assertNotNull(repository.archive(field.id, pasture.id) as? SectorSaveResult.Rejected)
            assertEquals(
                listOf(SectorPartitionIssue.Invalid(pasture.id, SectorProblem.LIVESTOCK_HEAD_REMAINING)),
                rejected.issues,
            )
            assertEquals(sectorsBefore, sectorsDump(database))
            assertEquals(entriesBefore, entriesDump(database))
            assertEquals(operationsBefore, operationsDump(database))
            assertTrue(repository.archivedSectors(field.id).first().isEmpty())

            recordMortality(database, "op-exit", pasture, head = 3L, sequence = 2L)
            clock.now = clock.now.plusSeconds(10)
            val rowBefore = storedSector(database, pasture.id)
            val initialEntriesBefore = database.livestockDao().entriesForOperation("op-live")
            val archivedResult = saved(repository.archive(field.id, pasture.id))
            assertEquals(emptyList(), archivedResult)
            val rowAfter = storedSector(database, pasture.id)
            assertTrue(rowAfter.archived)
            assertEquals(rowBefore.copy(archived = true), rowAfter)
            assertEquals(pasture.id, rowAfter.id)
            assertEquals(pasture.fieldId, rowAfter.fieldId)
            assertEquals(pasture.classification, rowAfter.classification)
            assertEquals(pasture.name, rowAfter.name)
            assertEquals(pasture.geometry, rowAfter.geometry)
            assertEquals(pasture.createdAt, rowAfter.createdAt)
            assertEquals(pasture.modifiedAt, rowAfter.modifiedAt)
            assertEquals(pasture.copy(archived = true), repository.archivedSectors(field.id).first().single())
            assertEquals(initialEntriesBefore, database.livestockDao().entriesForOperation("op-live"))
            assertEquals(0L, database.livestockDao().headSumForSector(pasture.id.value))
            assertForeignKeyCheckClean(database)

            clock.now = clock.now.plusSeconds(1)
            val agricultural = createSector(repository, field, "s-agri", SectorClassification.AGRICULTURAL, eastHalf)
            clock.now = clock.now.plusSeconds(1)
            val nonProductive =
                createSector(repository, field, "s-np", SectorClassification.NON_PRODUCTIVE, northHalf)
            assertEquals(listOf(nonProductive), saved(repository.archive(field.id, agricultural.id)))
            assertEquals(emptyList(), saved(repository.archive(field.id, nonProductive.id)))
            assertEquals(
                setOf(pasture.id, agricultural.id, nonProductive.id),
                repository
                    .archivedSectors(field.id)
                    .first()
                    .map(FieldSector::id)
                    .toSet(),
            )
            assertEquals(emptyList(), repository.sectors(field.id).first())
        }

    @Test
    fun `failed archived deletion rolls back the sector row`() =
        runBlocking {
            val database = memory()
            val fields = RoomFieldRepository(database, clock)
            val repository = RoomSectorRepository(database, clock)
            val field = createField(fields)
            val plain = createSector(repository, field, "s-plain", SectorClassification.AGRICULTURAL, westHalf)
            saved(repository.archive(field.id, plain.id))
            val before = sectorsDump(database)
            val sqlite = database.openHelper.writableDatabase
            sqlite.execSQL(
                "CREATE TRIGGER probe_fail_sector_delete BEFORE DELETE ON field_sectors " +
                    "BEGIN SELECT RAISE(ABORT, 'probe fail delete'); END",
            )
            assertFailsWith<SQLiteException> {
                repository.deleteArchived(field.id, plain.id)
            }
            assertEquals(before, sectorsDump(database))
            assertEquals(
                listOf(plain.copy(archived = true)),
                repository.archivedSectors(field.id).first(),
            )
            assertForeignKeyCheckClean(database)
            sqlite.execSQL("DROP TRIGGER probe_fail_sector_delete")
            assertEquals(emptyList(), saved(repository.deleteArchived(field.id, plain.id)))
            assertTrue(repository.archivedSectors(field.id).first().isEmpty())
            assertForeignKeyCheckClean(database)
        }

    private fun memory(): AgroDatabase =
        Room
            .inMemoryDatabaseBuilder(context, AgroDatabase::class.java)
            .build()
            .also(open::add)

    private suspend fun createField(
        fields: RoomFieldRepository,
        id: String = "field-1",
    ): Field =
        assertNotNull(
            (
                fields.create(
                    fieldId(id),
                    FieldValues(
                        name = assertNotNull(FieldName.parse("Campo $id")),
                        area = assertNotNull(Hectares.parse("90")),
                        activities = assertNotNull(FieldActivities.of(agriculture = true, livestock = true)),
                    ),
                    fieldBoundary,
                ) as? FieldSaveResult.Saved
            )?.field,
        )

    private suspend fun createSector(
        repository: RoomSectorRepository,
        field: Field,
        id: String,
        classification: SectorClassification,
        geometry: SectorGeometry,
    ): FieldSector =
        saved(
            repository.create(
                field.id,
                FieldSector(
                    id = sectorId(id),
                    fieldId = field.id,
                    classification = classification,
                    name = sectorName("Sector $id"),
                    geometry = geometry,
                    createdAt = Instant.EPOCH,
                    modifiedAt = Instant.EPOCH,
                ),
            ),
        ).single { it.id == sectorId(id) }

    private suspend fun recordInitialLoad(
        database: AgroDatabase,
        operationId: String,
        sector: FieldSector,
        head: Long,
        sequence: Long,
    ) {
        val entries =
            CattleCategory.ALL.map { category ->
                EntryDraft(
                    sectorId = sector.id.value,
                    fieldId = sector.fieldId.value,
                    category = category,
                    deltaHead = if (category == CattleCategory.COW) head else 0L,
                )
            }
        insertOperationWithEntries(
            database,
            operationEntity(operationId, EPOCH_DAY, sequence, LivestockMovementType.INITIAL_LOAD),
            entriesEntity(operationId, *entries.toTypedArray()),
        )
    }

    private suspend fun recordMortality(
        database: AgroDatabase,
        operationId: String,
        sector: FieldSector,
        head: Long,
        sequence: Long,
    ) {
        insertOperationWithEntries(
            database,
            operationEntity(operationId, EPOCH_DAY, sequence, LivestockMovementType.MORTALITY),
            entriesEntity(operationId, EntryDraft(sector.id.value, sector.fieldId.value, CattleCategory.COW, -head)),
        )
    }

    private suspend fun storedSector(
        database: AgroDatabase,
        id: SectorId,
    ): FieldSector = requireNotNull(database.fieldSectorDao().find(id.value)).toSector()

    private fun saved(result: SectorSaveResult): List<FieldSector> = assertNotNull(result as? SectorSaveResult.Saved).sectors

    private fun fieldId(raw: String): FieldId = assertNotNull(FieldId.parse(raw))

    private fun sectorId(raw: String): SectorId = assertNotNull(SectorId.parse(raw))

    private fun sectorName(raw: String): SectorName = assertNotNull(SectorName.parse(raw))

    private fun sectorsDump(database: AgroDatabase): List<List<String?>> = rows(database, "SELECT * FROM field_sectors ORDER BY id")

    private fun entriesDump(database: AgroDatabase): List<List<String?>> = rows(database, "SELECT * FROM livestock_entries ORDER BY id")

    private fun operationsDump(database: AgroDatabase): List<List<String?>> =
        rows(
            database,
            "SELECT id, kind, effectiveOn, sequenceOrder, recordedAtSeconds, recordedAtNanos, " +
                "observation, correctsOperationId FROM livestock_operations ORDER BY id",
        )

    private fun rows(
        database: AgroDatabase,
        sql: String,
    ): List<List<String?>> =
        database.openHelper.readableDatabase.query(sql).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(List(cursor.columnCount) { index -> cursor.getString(index) })
                }
            }
        }

    private fun assertForeignKeyCheckClean(database: AgroDatabase) {
        database.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { cursor ->
            assertFalse(cursor.moveToFirst())
        }
    }

    private fun assertIntegrityOk(database: AgroDatabase) {
        database.openHelper.readableDatabase.query("PRAGMA integrity_check").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("ok", cursor.getString(0))
        }
    }

    private fun geometry(
        longitudeMin: Double,
        longitudeMax: Double,
        latitudeMin: Double = -37.82,
        latitudeMax: Double = -37.81,
    ): SectorGeometry =
        assertNotNull(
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

    private val boundaryRing =
        listOf(
            GeoPoint(-37.82, -58.28),
            GeoPoint(-37.82, -58.27),
            GeoPoint(-37.81, -58.27),
            GeoPoint(-37.81, -58.28),
        )
    private val fieldBoundary: FieldBoundary = assertNotNull(FieldBoundary.create(boundaryRing))
    private val westHalf: SectorGeometry = geometry(-58.28, -58.275)
    private val eastHalf: SectorGeometry = geometry(-58.275, -58.27)
    private val northHalf: SectorGeometry = geometry(-58.28, -58.275, -37.815, -37.81)
    private val southWest: SectorGeometry = geometry(-58.28, -58.275, -37.82, -37.815)

    private companion object {
        private val EPOCH_DAY: Long =
            java.time.LocalDate
                .of(2026, 12, 30)
                .toEpochDay()
    }
}
