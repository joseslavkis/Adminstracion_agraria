package com.joseslavkis.agro.mobile.core.data.fields

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.livestock.EntryDraft
import com.joseslavkis.agro.mobile.core.data.livestock.entriesEntity
import com.joseslavkis.agro.mobile.core.data.livestock.insertOperationWithEntries
import com.joseslavkis.agro.mobile.core.data.livestock.operationEntity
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
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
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
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

private val ARCHIVE_CREATED_AT = Instant.parse("2026-12-31T12:00:00.123456789Z")
private val ARCHIVE_EPOCH_DAY: Long = LocalDate.of(2026, 12, 30).toEpochDay()

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@Suppress("LargeClass")
class LivestockArchiveRepositoryTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val open = mutableListOf<AgroDatabase>()
    private val names = mutableSetOf<String>()
    private lateinit var clock: MutableClock

    @BeforeTest
    fun setUp() {
        clock = MutableClock(ARCHIVE_CREATED_AT)
    }

    @AfterTest
    fun tearDown() {
        open.forEach(AgroDatabase::close)
        open.clear()
        names.forEach(context::deleteDatabase)
        names.clear()
    }

    @Test
    fun `fresh version seven schema matches exported seven json and keeps version six intact`() {
        val database = memory()
        val sqlite = database.openHelper.readableDatabase
        assertEquals(7, userVersion(sqlite))
        val schemaSeven = exportedSchema(7).getJSONObject("database")
        assertEquals(7, schemaSeven.getInt("version"))
        val schemaSix = exportedSchema(6).getJSONObject("database")
        assertEquals(6, schemaSix.getInt("version"))
        val sixSectors = entity(schemaSix, "field_sectors")
        assertFalse(sixSectors.getString("createSql").contains("wholeField"))
        val sevenSectors = entity(schemaSeven, "field_sectors")
        val exportedColumns =
            sevenSectors.getJSONArray("fields").objects().associate { field ->
                field.getString("columnName") to (field.getString("affinity") to field.optBoolean("notNull", false))
            }
        val actualDefs = columnDefs(sqlite, "field_sectors")
        assertEquals(exportedColumns, actualDefs.mapValues { it.value.type to it.value.notNull })
        val defaultZeroInt = ColumnDef("INTEGER", notNull = true, primaryKey = false, defaultValue = "0")
        assertEquals(defaultZeroInt, actualDefs.getValue("archived"))
        assertEquals(defaultZeroInt, actualDefs.getValue("wholeField"))
        val exportedWholeField =
            sevenSectors
                .getJSONArray("fields")
                .objects()
                .single { it.getString("columnName") == "wholeField" }
        assertEquals("INTEGER", exportedWholeField.getString("affinity"))
        assertTrue(exportedWholeField.getBoolean("notNull"))
        assertEquals("0", exportedWholeField.getString("defaultValue"))
        assertEquals(schemaSeven.getString("identityHash"), identityHash(sqlite))
        assertTrue(schemaSix.getString("identityHash") != schemaSeven.getString("identityHash"))
    }

    @Test
    fun `migrates every legacy version to seven preserving fields and defaulting archived and wholeField to false`() =
        runBlocking {
            for (version in 1..6) {
                val name = "archive-migration-v$version.db"
                val file = legacyFile(name)
                createLegacyDatabase(file, version, withLivestockEntry = false)
                val database = migrated(name)
                try {
                    val sqlite = database.openHelper.readableDatabase
                    assertEquals(7, userVersion(sqlite), "version $version")
                    val defaults = columnDefs(sqlite, "field_sectors")
                    val defaultZeroInt = ColumnDef("INTEGER", notNull = true, primaryKey = false, defaultValue = "0")
                    assertEquals(defaultZeroInt, defaults.getValue("archived"), "version $version")
                    assertEquals(defaultZeroInt, defaults.getValue("wholeField"), "version $version")
                    assertEquals("Campo legado", assertNotNull(database.fieldDao().find("legacy")).name)
                    val sectors = database.fieldSectorDao().findForField("legacy")
                    if (version >= 4) {
                        val sector = sectors.single()
                        assertEquals("sector-legacy", sector.id)
                        assertEquals("LIVESTOCK", sector.classification)
                        assertFalse(sector.archived)
                        assertFalse(sector.wholeField)
                        assertEquals(
                            0L,
                            rawLong(sqlite, "SELECT archived FROM field_sectors WHERE id = 'sector-legacy'"),
                        )
                        assertEquals(
                            0L,
                            rawLong(sqlite, "SELECT wholeField FROM field_sectors WHERE id = 'sector-legacy'"),
                        )
                    } else {
                        assertTrue(sectors.isEmpty())
                    }
                    assertForeignKeyCheckClean(sqlite)
                } finally {
                    close(database)
                }
            }
        }

    @Test
    fun `migrates version five to seven preserving sectors entries and live head sums`() =
        runBlocking {
            val name = "archive-migration-v5-full.db"
            val file = legacyFile(name)
            createLegacyDatabase(file, 5, withLivestockEntry = true)
            val database = migrated(name)
            try {
                val sqlite = database.openHelper.readableDatabase
                assertEquals(7, userVersion(sqlite))
                assertEquals(
                    columnDefs(sqlite, "field_sectors").mapValues { it.value.type to it.value.notNull },
                    columnDefs(memory().openHelper.readableDatabase, "field_sectors")
                        .mapValues { it.value.type to it.value.notNull },
                )
                val repository = RoomSectorRepository(database, clock)
                val sector = repository.sectors(fieldId("legacy")).first().single()
                assertEquals(sectorId("sector-legacy"), sector.id)
                assertEquals(fieldId("legacy"), sector.fieldId)
                assertEquals(SectorClassification.LIVESTOCK, sector.classification)
                assertEquals("Lote legado", sector.name?.value)
                assertEquals(geometry(-58.28, -58.27), sector.geometry)
                assertEquals(Instant.ofEpochSecond(1_700_000_000, 123), sector.createdAt)
                assertFalse(sector.archived)
                assertFalse(sector.wholeField)
                assertTrue(repository.archivedSectors(fieldId("legacy")).first().isEmpty())
                assertEquals(sector, repository.sector(fieldId("legacy"), sector.id).first())
                val entry = database.livestockDao().entriesForOperation("op-legacy").single()
                assertEquals("sector-legacy", entry.sectorId)
                assertEquals("vacas", entry.categoryId)
                assertEquals(5L, entry.deltaHead)
                assertEquals(5L, database.livestockDao().headSumForSector("sector-legacy"))
                assertEquals(1, database.livestockDao().countEntriesForSectors(listOf("sector-legacy")))
                val sum =
                    database
                        .livestockDao()
                        .sectorCategorySums()
                        .first()
                        .single()
                assertEquals("sector-legacy", sum.sectorId)
                assertEquals("legacy", sum.fieldId)
                assertEquals("vacas", sum.categoryId)
                assertEquals(5L, sum.head)
                assertForeignKeyCheckClean(sqlite)
            } finally {
                close(database)
            }
        }

    @Test
    @Suppress("LongMethod")
    fun `archive succeeds at zero head preserving identity geometry classification and history`() =
        runBlocking {
            val database = memory()
            val fields = RoomFieldRepository(database, clock)
            val repository = RoomSectorRepository(database, clock)
            val field = createField(fields)
            val zeroLoad = createSector(repository, field, "s-zero", name = "Norte", geometry = westHalf)
            clock.now = ARCHIVE_CREATED_AT.plusSeconds(1)
            val destocked = createSector(repository, field, "s-destocked", name = "Este", geometry = eastHalf)
            recordInitialLoad(database, "op-zero", zeroLoad, head = 0L, sequence = 1L)
            recordInitialLoad(database, "op-up", destocked, head = 10L, sequence = 2L)
            recordMortality(database, "op-down", destocked, head = 10L, sequence = 3L)
            assertEquals(0L, database.livestockDao().headSumForSector(zeroLoad.id.value))
            assertEquals(0L, database.livestockDao().headSumForSector(destocked.id.value))
            val entriesBefore = entriesDump(database)
            val operationsBefore = operationsDump(database)
            val sumsBefore = database.livestockDao().sectorCategorySums().first()
            val zeroRowBefore = storedSector(database, zeroLoad.id)
            val baselinesBefore = database.livestockDao().baselineSectorIds().first()

            clock.now = ARCHIVE_CREATED_AT.plusSeconds(120)
            val firstResult = saved(repository.archive(field.id, zeroLoad.id))
            assertEquals(listOf(destocked), firstResult)
            val archivedZero = storedSector(database, zeroLoad.id)
            assertTrue(archivedZero.archived)
            assertEquals(zeroRowBefore.copy(archived = true), archivedZero)
            assertEquals(zeroLoad, archivedZero.copy(archived = false))
            assertEquals(listOf(destocked), repository.sectors(field.id).first())
            assertEquals(
                listOf(zeroLoad.copy(archived = true)),
                repository.archivedSectors(field.id).first(),
            )
            assertEquals(zeroLoad.copy(archived = true), repository.sector(field.id, zeroLoad.id).first())
            assertEquals(entriesBefore, entriesDump(database))
            assertEquals(operationsBefore, operationsDump(database))
            assertEquals(sumsBefore, database.livestockDao().sectorCategorySums().first())
            assertEquals(baselinesBefore, database.livestockDao().baselineSectorIds().first())
            assertEquals(
                setOf(zeroLoad.id.value, destocked.id.value),
                database
                    .livestockDao()
                    .baselineSectorIds()
                    .first()
                    .toSet(),
            )
            assertEquals(
                3,
                database
                    .livestockDao()
                    .historyOperations(null, null, null, null, null, 50)
                    .first()
                    .size,
            )

            val secondResult = saved(repository.archive(field.id, destocked.id))
            assertEquals(emptyList(), secondResult)
            assertTrue(repository.sectors(field.id).first().isEmpty())
            assertEquals(
                listOf(zeroLoad.copy(archived = true), destocked.copy(archived = true)),
                repository.archivedSectors(field.id).first(),
            )
            assertEquals(entriesBefore, entriesDump(database))
        }

    @Test
    fun `archive rejects remaining head and leaves stored rows untouched`() =
        runBlocking {
            val database = memory()
            val fields = RoomFieldRepository(database, clock)
            val repository = RoomSectorRepository(database, clock)
            val field = createField(fields)
            val pasture = createSector(repository, field, "s-animals", geometry = westHalf)
            recordInitialLoad(database, "op-init", pasture, head = 5L)
            val sectorsBefore = sectorsDump(database)
            val entriesBefore = entriesDump(database)
            val operationsBefore = operationsDump(database)

            clock.now = ARCHIVE_CREATED_AT.plusSeconds(60)
            assertEquals(
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(pasture.id, SectorProblem.LIVESTOCK_HEAD_REMAINING)),
                ),
                repository.archive(field.id, pasture.id),
            )
            assertEquals(sectorsBefore, sectorsDump(database))
            assertEquals(entriesBefore, entriesDump(database))
            assertEquals(operationsBefore, operationsDump(database))
            assertEquals(listOf(pasture), repository.sectors(field.id).first())
            assertTrue(repository.archivedSectors(field.id).first().isEmpty())
        }

    @Test
    fun `archive is idempotent and rejects missing or foreign sectors`() =
        runBlocking {
            val database = memory()
            val fields = RoomFieldRepository(database, clock)
            val repository = RoomSectorRepository(database, clock)
            val field = createField(fields)
            val otherField = createField(fields, id = "field-2")
            val sector = createSector(repository, field, "s-zero", geometry = westHalf)
            recordInitialLoad(database, "op-zero", sector, head = 0L)
            clock.now = ARCHIVE_CREATED_AT.plusSeconds(1)
            val foreign = createSector(repository, otherField, "s-foreign", geometry = westHalf)

            assertEquals(
                SectorSaveResult.FieldNotFound,
                repository.archive(fieldId("missing-field"), sector.id),
            )
            assertEquals(SectorSaveResult.SectorNotFound, repository.archive(field.id, sectorId("missing")))
            assertEquals(SectorSaveResult.SectorNotFound, repository.archive(field.id, foreign.id))
            assertEquals(listOf(sector), repository.sectors(field.id).first())
            assertEquals(listOf(foreign), repository.sectors(otherField.id).first())

            assertEquals(emptyList(), saved(repository.archive(field.id, sector.id)))
            assertEquals(emptyList(), saved(repository.archive(field.id, sector.id)))
            assertEquals(
                listOf(sector.copy(archived = true)),
                repository.archivedSectors(field.id).first(),
            )
            assertEquals(listOf(foreign), repository.sectors(otherField.id).first())
        }

    @Test
    fun `concurrent archive attempts on zero head sector converge to one archived row`() =
        runBlocking {
            val database = memory()
            val fields = RoomFieldRepository(database, clock)
            val repository = RoomSectorRepository(database, clock)
            val field = createField(fields)
            val sector = createSector(repository, field, "s-concurrent", geometry = westHalf)
            recordInitialLoad(database, "op-zero", sector, head = 0L)

            val results = List(12) { async(Dispatchers.IO) { repository.archive(field.id, sector.id) } }.awaitAll()
            assertTrue(results.all { it is SectorSaveResult.Saved })
            assertEquals(List(12) { emptyList<FieldSector>() }, results.map(::saved))
            assertEquals(1, database.fieldSectorDao().findForField(field.id.value).size)
            assertEquals(
                listOf(sector.copy(archived = true)),
                repository.archivedSectors(field.id).first(),
            )
            assertTrue(repository.sectors(field.id).first().isEmpty())
        }

    @Test
    fun `delete rejects zero head history and still deletes sectors without entries`() =
        runBlocking {
            val database = memory()
            val fields = RoomFieldRepository(database, clock)
            val repository = RoomSectorRepository(database, clock)
            val field = createField(fields)
            val historyZero = createSector(repository, field, "s-history", geometry = westHalf)
            recordInitialLoad(database, "op-zero", historyZero, head = 0L)
            clock.now = ARCHIVE_CREATED_AT.plusSeconds(1)
            val plain = createSector(repository, field, "s-plain", geometry = eastHalf)

            assertEquals(
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(historyZero.id, SectorProblem.LIVESTOCK_HISTORY)),
                ),
                repository.delete(field.id, historyZero.id),
            )
            assertEquals(listOf(historyZero, plain), repository.sectors(field.id).first())
            assertEquals(listOf(historyZero), saved(repository.delete(field.id, plain.id)))
            assertEquals(listOf(historyZero), repository.sectors(field.id).first())
            assertNull(database.fieldSectorDao().find(plain.id.value))
            assertEquals(
                CattleCategory.ALL.size,
                database.livestockDao().countEntriesForSectors(listOf(historyZero.id.value)),
            )

            assertEquals(emptyList(), saved(repository.archive(field.id, historyZero.id)))
            assertEquals(emptyList(), saved(repository.delete(field.id, historyZero.id)))
            assertEquals(
                listOf(historyZero.copy(archived = true)),
                repository.archivedSectors(field.id).first(),
            )
            assertEquals(
                CattleCategory.ALL.size,
                database.livestockDao().countEntriesForSectors(listOf(historyZero.id.value)),
            )
        }

    @Test
    fun `permanent deletion only removes archived sectors without references`() =
        runBlocking {
            val database = memory()
            val fields = RoomFieldRepository(database, clock)
            val repository = RoomSectorRepository(database, clock)
            val field = createField(fields)
            val history = createSector(repository, field, "s-history", geometry = westHalf)
            recordInitialLoad(database, "op-zero", history, head = 0L)
            val plain =
                createSector(repository, field, "s-plain", SectorClassification.AGRICULTURAL, geometry = eastHalf)
            assertEquals(SectorSaveResult.SectorNotFound, repository.deleteArchived(field.id, plain.id))
            assertEquals(listOf(history, plain), repository.sectors(field.id).first())

            saved(repository.archive(field.id, history.id))
            saved(repository.archive(field.id, plain.id))
            val entriesBefore = entriesDump(database)
            val operationsBefore = operationsDump(database)
            assertEquals(
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(history.id, SectorProblem.LIVESTOCK_HISTORY)),
                ),
                repository.deleteArchived(field.id, history.id),
            )
            val otherField = createField(fields, "field-2")
            assertEquals(SectorSaveResult.SectorNotFound, repository.deleteArchived(otherField.id, plain.id))
            assertEquals(
                listOf(history.copy(archived = true), plain.copy(archived = true)),
                repository.archivedSectors(field.id).first(),
            )
            assertEquals(emptyList(), saved(repository.deleteArchived(field.id, plain.id)))
            assertEquals(listOf(history.copy(archived = true)), repository.archivedSectors(field.id).first())
            assertNull(repository.sector(field.id, plain.id).first())
            assertEquals(entriesBefore, entriesDump(database))
            assertEquals(operationsBefore, operationsDump(database))
        }

    @Test
    fun `edit rejects reclassification with history and allows geometry keeping livestock`() =
        runBlocking {
            val database = memory()
            val fields = RoomFieldRepository(database, clock)
            val repository = RoomSectorRepository(database, clock)
            val field = createField(fields)
            val pasture = createSector(repository, field, "s-pasture", name = "Norte", geometry = westHalf)
            recordInitialLoad(database, "op-init", pasture, head = 5L, sequence = 1L)
            clock.now = ARCHIVE_CREATED_AT.plusSeconds(1)
            val zeroHistory = createSector(repository, field, "s-zero", name = "Zero", geometry = eastHalf)
            recordInitialLoad(database, "op-zero", zeroHistory, head = 0L, sequence = 2L)
            val sumsBefore = database.livestockDao().sectorCategorySums().first()

            clock.now = ARCHIVE_CREATED_AT.plusSeconds(60)
            assertEquals(
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(pasture.id, SectorProblem.LIVESTOCK_HISTORY)),
                ),
                repository.edit(field.id, pasture.copy(classification = SectorClassification.AGRICULTURAL)),
            )
            assertEquals(
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(zeroHistory.id, SectorProblem.LIVESTOCK_HISTORY)),
                ),
                repository.edit(field.id, zeroHistory.copy(classification = SectorClassification.NON_PRODUCTIVE)),
            )
            assertEquals(listOf(pasture, zeroHistory), repository.sectors(field.id).first())
            assertEquals(sumsBefore, database.livestockDao().sectorCategorySums().first())

            clock.now = ARCHIVE_CREATED_AT.plusSeconds(120)
            val westMoved = geometry(-58.28, -58.276)
            val edited =
                saved(
                    repository.edit(
                        field.id,
                        pasture.copy(name = sectorName("Norte ampliado"), geometry = westMoved),
                    ),
                ).single { it.id == pasture.id }
            assertEquals(pasture.id, edited.id)
            assertEquals(pasture.createdAt, edited.createdAt)
            assertEquals(clock.now, edited.modifiedAt)
            assertEquals(SectorClassification.LIVESTOCK, edited.classification)
            assertEquals("Norte ampliado", edited.name?.value)
            assertEquals(westMoved, edited.geometry)
            assertFalse(edited.archived)
            assertEquals(sumsBefore, database.livestockDao().sectorCategorySums().first())
            assertEquals(5L, database.livestockDao().headSumForSector(pasture.id.value))
        }

    @Test
    @Suppress("LongMethod")
    fun `replace archives removed zero head history sector and creates children over same footprint`() =
        runBlocking {
            val database = memory()
            val fields = RoomFieldRepository(database, clock)
            val repository = RoomSectorRepository(database, clock)
            val field = createField(fields)
            val original = createSector(repository, field, "s-original", name = "Potrero original", geometry = westHalf)
            recordInitialLoad(database, "op-up", original, head = 10L, sequence = 1L)
            recordMortality(database, "op-down", original, head = 10L, sequence = 2L)
            val entriesBefore = entriesDump(database)
            val activeBefore = repository.sectors(field.id).first()
            assertEquals(listOf(original), activeBefore)
            clock.now = ARCHIVE_CREATED_AT.plusSeconds(120)
            val proposed =
                listOf(
                    sectorPayload(
                        field.id,
                        "s-north",
                        SectorClassification.LIVESTOCK,
                        northHalf,
                    ).copy(createdAt = clock.now, modifiedAt = clock.now),
                    sectorPayload(
                        field.id,
                        "s-south",
                        SectorClassification.AGRICULTURAL,
                        southHalf,
                    ).copy(createdAt = clock.now, modifiedAt = clock.now),
                )

            val result = saved(repository.replace(field.id, activeBefore, proposed))
            assertEquals(listOf(sectorId("s-north"), sectorId("s-south")), result.map { it.id })
            assertTrue(result.all { it.createdAt == clock.now && !it.archived })
            assertEquals(result, repository.sectors(field.id).first())
            val archived = repository.archivedSectors(field.id).first().single()
            assertEquals(original.copy(archived = true), archived)
            assertEquals(original.geometry, archived.geometry)
            assertEquals(original.classification, archived.classification)
            assertEquals(original.name, archived.name)
            assertEquals(original.createdAt, archived.createdAt)
            assertEquals(original.modifiedAt, archived.modifiedAt)
            assertEquals(original.copy(archived = true), repository.sector(field.id, original.id).first())
            assertEquals(entriesBefore, entriesDump(database))
            assertEquals(10L - 10L, database.livestockDao().headSumForSector(original.id.value))
        }

    @Test
    fun `replace compares only active sectors and leaves archived rows untouched`() =
        runBlocking {
            val database = memory()
            val fields = RoomFieldRepository(database, clock)
            val repository = RoomSectorRepository(database, clock)
            val field = createField(fields)
            val archived = createSector(repository, field, "s-archived", geometry = westHalf)
            recordInitialLoad(database, "op-zero", archived, head = 0L)
            assertEquals(emptyList(), saved(repository.archive(field.id, archived.id)))
            val archivedBefore = storedSector(database, archived.id)
            assertTrue(archivedBefore.archived)
            clock.now = ARCHIVE_CREATED_AT.plusSeconds(1)
            val first = createSector(repository, field, "s-a", geometry = westHalf)
            clock.now = ARCHIVE_CREATED_AT.plusSeconds(2)
            val second = createSector(repository, field, "s-b", geometry = eastHalf)
            val expected = repository.sectors(field.id).first()
            assertEquals(listOf(first, second), expected)
            val westMoved = geometry(-58.28, -58.276)
            val eastMoved = geometry(-58.276, -58.27)
            clock.now = ARCHIVE_CREATED_AT.plusSeconds(60)
            val proposed =
                listOf(
                    first.copy(geometry = westMoved),
                    second.copy(geometry = eastMoved),
                )

            val updated = saved(repository.replace(field.id, expected, proposed))
            assertEquals(listOf(first.id, second.id), updated.map { it.id })
            assertEquals(listOf(westMoved, eastMoved), updated.map { it.geometry })
            assertEquals(clock.now, updated.first().modifiedAt)
            assertEquals(archivedBefore, storedSector(database, archived.id))
            assertEquals(
                listOf(archivedBefore),
                repository.archivedSectors(field.id).first(),
            )
            assertEquals(
                SectorSaveResult.Stale,
                repository.replace(field.id, expected + archivedBefore, proposed),
            )
            assertEquals(updated, repository.sectors(field.id).first())
        }

    @Test
    fun `replace rejects removing sector with remaining head without writes`() =
        runBlocking {
            val database = memory()
            val fields = RoomFieldRepository(database, clock)
            val repository = RoomSectorRepository(database, clock)
            val field = createField(fields)
            val pasture = createSector(repository, field, "s-animals", name = "Norte", geometry = westHalf)
            recordInitialLoad(database, "op-up", pasture, head = 7L)
            val activeBefore = repository.sectors(field.id).first()
            val sectorsBefore = sectorsDump(database)
            val entriesBefore = entriesDump(database)
            clock.now = ARCHIVE_CREATED_AT.plusSeconds(60)
            val proposed =
                listOf(
                    sectorPayload(field.id, "s-north", SectorClassification.LIVESTOCK, northHalf)
                        .copy(createdAt = clock.now, modifiedAt = clock.now),
                    sectorPayload(field.id, "s-south", SectorClassification.LIVESTOCK, southHalf)
                        .copy(createdAt = clock.now, modifiedAt = clock.now),
                )

            val rejected = assertIs<SectorSaveResult.Rejected>(repository.replace(field.id, activeBefore, proposed))
            assertEquals(
                listOf(SectorPartitionIssue.Invalid(pasture.id, SectorProblem.LIVESTOCK_HEAD_REMAINING)),
                rejected.issues,
            )
            assertEquals(sectorsBefore, sectorsDump(database))
            assertEquals(entriesBefore, entriesDump(database))
            assertEquals(activeBefore, repository.sectors(field.id).first())
            assertTrue(repository.archivedSectors(field.id).first().isEmpty())
        }

    @Test
    fun `replace rejects reclassifying sector with history out of livestock without writes`() =
        runBlocking {
            val database = memory()
            val fields = RoomFieldRepository(database, clock)
            val repository = RoomSectorRepository(database, clock)
            val field = createField(fields)
            val pasture = createSector(repository, field, "s-pasture", name = "Norte", geometry = westHalf)
            recordInitialLoad(database, "op-up", pasture, head = 7L)
            val activeBefore = repository.sectors(field.id).first()
            val sectorsBefore = sectorsDump(database)

            val rejected =
                assertIs<SectorSaveResult.Rejected>(
                    repository.replace(
                        field.id,
                        activeBefore,
                        listOf(pasture.copy(classification = SectorClassification.AGRICULTURAL)),
                    ),
                )
            assertEquals(
                listOf(SectorPartitionIssue.Invalid(pasture.id, SectorProblem.LIVESTOCK_HISTORY)),
                rejected.issues,
            )
            assertEquals(sectorsBefore, sectorsDump(database))
            assertEquals(activeBefore, repository.sectors(field.id).first())
        }

    @Test
    fun `archived sector identity cannot be reused and its footprint accepts new active sectors`() =
        runBlocking {
            val database = memory()
            val fields = RoomFieldRepository(database, clock)
            val repository = RoomSectorRepository(database, clock)
            val field = createField(fields)
            val old = createSector(repository, field, "s-old", name = "Viejo", geometry = westHalf)
            recordInitialLoad(database, "op-zero", old, head = 0L)
            assertEquals(emptyList(), saved(repository.archive(field.id, old.id)))

            clock.now = ARCHIVE_CREATED_AT.plusSeconds(120)
            val fresh =
                saved(
                    repository.create(
                        field.id,
                        sectorPayload(field.id, "s-new", SectorClassification.AGRICULTURAL, westHalf),
                    ),
                ).single()
            assertEquals(sectorId("s-new"), fresh.id)
            assertEquals(listOf(fresh), repository.sectors(field.id).first())

            val rename = sectorName("Renombrado")
            val updated =
                saved(repository.replace(field.id, listOf(fresh), listOf(fresh.copy(name = rename)))).single()
            assertEquals(rename, updated.name)
            assertEquals(
                SectorSaveResult.Stale,
                repository.replace(
                    field.id,
                    listOf(updated),
                    listOf(updated, sectorPayload(field.id, "s-old", SectorClassification.AGRICULTURAL, westHalf)),
                ),
            )
            assertEquals(
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(old.id, SectorProblem.DUPLICATE_ID)),
                ),
                repository.create(
                    field.id,
                    sectorPayload(field.id, "s-old", SectorClassification.LIVESTOCK, westHalf),
                ),
            )
            assertEquals(
                listOf(old.copy(archived = true)),
                repository.archivedSectors(field.id).first(),
            )
            assertEquals(listOf(updated), repository.sectors(field.id).first())
        }

    @Test
    fun `field boundary and activity edits ignore archived sectors`() =
        runBlocking {
            val database = memory()
            val fields = RoomFieldRepository(database, clock)
            val repository = RoomSectorRepository(database, clock)
            val field = createField(fields)
            val pasture = createSector(repository, field, "s-archive", geometry = westHalf)
            recordInitialLoad(database, "op-zero", pasture, head = 0L)
            assertEquals(emptyList(), saved(repository.archive(field.id, pasture.id)))

            clock.now = ARCHIVE_CREATED_AT.plusSeconds(60)
            val shrunk = assertIs<FieldSaveResult.Saved>(fields.setBoundary(field.id, eastBoundary)).field
            assertEquals(eastBoundary, shrunk.boundary)
            val livestockOnly =
                assertIs<FieldSaveResult.Saved>(
                    fields.edit(
                        shrunk.id,
                        values("Campo field-1", "90", agriculture = false, livestock = true),
                    ),
                ).field
            assertEquals(activities(false, true), livestockOnly.activities)
            val cleared = assertIs<FieldSaveResult.Saved>(fields.clearBoundary(field.id)).field
            assertNull(cleared.boundary)
            assertEquals(
                listOf(pasture.copy(archived = true)),
                repository.archivedSectors(field.id).first(),
            )
        }

    private fun memory(): AgroDatabase =
        Room
            .inMemoryDatabaseBuilder(context, AgroDatabase::class.java)
            .build()
            .also(open::add)

    private fun migrated(name: String): AgroDatabase =
        Room
            .databaseBuilder(context, AgroDatabase::class.java, name)
            .addMigrations(
                AgroDatabase.MIGRATION_1_2,
                AgroDatabase.MIGRATION_2_3,
                AgroDatabase.MIGRATION_3_4,
                AgroDatabase.MIGRATION_4_5,
                AgroDatabase.MIGRATION_5_6,
                AgroDatabase.MIGRATION_6_7,
            ).build()
            .also(open::add)

    private fun close(database: AgroDatabase) {
        open.remove(database)
        database.close()
    }

    private fun legacyFile(name: String): File {
        names.add(name)
        context.deleteDatabase(name)
        return context.getDatabasePath(name).also { it.parentFile?.mkdirs() }
    }

    private fun createLegacyDatabase(
        file: File,
        version: Int,
        withLivestockEntry: Boolean,
    ) {
        val databaseJson = exportedSchema(version).getJSONObject("database")
        val geometryJson = SectorGeometryGeoJson.encode(squareGeometry(-58.28, -58.27))
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            createLegacyEntities(db, databaseJson.getJSONArray("entities"))
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
            db.execSQL(
                "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, ?)",
                arrayOf(databaseJson.getString("identityHash")),
            )
            insertLegacyField(db, version)
            if (version >= 4) insertLegacySector(db, geometryJson)
            if (withLivestockEntry) insertLegacyLivestock(db)
            db.version = version
        }
    }

    private fun createLegacyEntities(
        db: SQLiteDatabase,
        entities: JSONArray,
    ) {
        for (index in 0 until entities.length()) {
            val entity = entities.getJSONObject(index)
            val table = entity.getString("tableName")
            db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
            entity.optJSONArray("indices")?.let { indices ->
                for (indexOffset in 0 until indices.length()) {
                    val sql = indices.getJSONObject(indexOffset).getString("createSql").replace("\${TABLE_NAME}", table)
                    db.execSQL(sql)
                }
            }
        }
    }

    private fun insertLegacyField(
        db: SQLiteDatabase,
        version: Int,
    ) {
        val columns =
            "`id`, `name`, `areaSquareMeters`, `agriculture`, `livestock`, " +
                "`createdAtSeconds`, `createdAtNanos`, `modifiedAtSeconds`, `modifiedAtNanos`"
        val row = "'legacy', 'Campo legado', 900000, 1, 1, 1700000000, 123, 1700000000, 123"
        if (version >= 2) {
            db.execSQL("INSERT INTO `fields` ($columns, `boundaryGeoJson`) VALUES ($row, NULL)")
        } else {
            db.execSQL("INSERT INTO `fields` ($columns) VALUES ($row)")
        }
    }

    private fun insertLegacySector(
        db: SQLiteDatabase,
        geometryJson: String,
    ) {
        db.execSQL(
            "INSERT INTO `field_sectors` (`id`, `fieldId`, `classification`, `name`, `geometryGeoJson`, " +
                "`createdAtSeconds`, `createdAtNanos`, `modifiedAtSeconds`, `modifiedAtNanos`) " +
                "VALUES ('sector-legacy', 'legacy', 'LIVESTOCK', 'Lote legado', ?, 1700000000, 123, 1700000000, 123)",
            arrayOf(geometryJson),
        )
    }

    private fun insertLegacyLivestock(db: SQLiteDatabase) {
        db.execSQL(
            "INSERT INTO `livestock_operations` (`id`, `kind`, `effectiveOn`, `sequenceOrder`, " +
                "`recordedAtSeconds`, `recordedAtNanos`, `observation`, `correctsOperationId`, `payloadDigest`) " +
                "VALUES ('op-legacy', '${LivestockMovementType.INITIAL_LOAD.storageKey}', ?, 1, " +
                "1700000000, 123, NULL, NULL, X'010203')",
            arrayOf(ARCHIVE_EPOCH_DAY),
        )
        db.execSQL(
            "INSERT INTO `livestock_entries` (`id`, `operationId`, `sectorId`, `fieldId`, `categoryId`, `deltaHead`) " +
                "VALUES ('op-legacy:0', 'op-legacy', 'sector-legacy', 'legacy', 'vacas', 5)",
        )
    }

    private suspend fun createField(
        fields: RoomFieldRepository,
        id: String = "field-1",
    ): Field =
        assertIs<FieldSaveResult.Saved>(
            fields.create(
                fieldId(id),
                values("Campo $id", "90", agriculture = true, livestock = true),
                fieldBoundary,
            ),
        ).field

    @Suppress("LongParameterList")
    private suspend fun createSector(
        repository: RoomSectorRepository,
        field: Field,
        id: String,
        classification: SectorClassification = SectorClassification.LIVESTOCK,
        geometry: SectorGeometry = westHalf,
        name: String? = null,
    ): FieldSector =
        saved(
            repository.create(field.id, sectorPayload(field.id, id, classification, geometry, name)),
        ).single { it.id == sectorId(id) }

    private fun sectorPayload(
        owner: FieldId,
        id: String,
        classification: SectorClassification,
        geometry: SectorGeometry,
        name: String? = null,
    ): FieldSector =
        FieldSector(
            id = sectorId(id),
            fieldId = owner,
            classification = classification,
            name = name?.let { requireNotNull(SectorName.parse(it)) },
            geometry = geometry,
            createdAt = Instant.EPOCH,
            modifiedAt = Instant.EPOCH,
        )

    private suspend fun recordInitialLoad(
        database: AgroDatabase,
        operationId: String,
        sector: FieldSector,
        head: Long,
        sequence: Long = 1L,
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
            operationEntity(operationId, ARCHIVE_EPOCH_DAY, sequence, LivestockMovementType.INITIAL_LOAD),
            entriesEntity(operationId, *entries.toTypedArray()),
        )
    }

    private suspend fun recordMortality(
        database: AgroDatabase,
        operationId: String,
        sector: FieldSector,
        head: Long,
        sequence: Long = 2L,
    ) {
        insertOperationWithEntries(
            database,
            operationEntity(operationId, ARCHIVE_EPOCH_DAY, sequence, LivestockMovementType.MORTALITY),
            entriesEntity(operationId, EntryDraft(sector.id.value, sector.fieldId.value, CattleCategory.COW, -head)),
        )
    }

    private suspend fun storedSector(
        database: AgroDatabase,
        id: SectorId,
    ): FieldSector = requireNotNull(database.fieldSectorDao().find(id.value)).toSector()

    private fun saved(result: SectorSaveResult): List<FieldSector> = assertIs<SectorSaveResult.Saved>(result).sectors

    private fun sectorId(raw: String): SectorId = requireNotNull(SectorId.parse(raw))

    private fun sectorName(raw: String): SectorName = requireNotNull(SectorName.parse(raw))

    private fun userVersion(sqlite: SupportSQLiteDatabase): Int =
        sqlite.query("PRAGMA user_version").use { cursor ->
            check(cursor.moveToFirst())
            cursor.getInt(0)
        }

    private fun identityHash(sqlite: SupportSQLiteDatabase): String =
        sqlite.query("SELECT identity_hash FROM room_master_table WHERE id = 42").use { cursor ->
            check(cursor.moveToFirst())
            cursor.getString(0)
        }

    private fun rawLong(
        sqlite: SupportSQLiteDatabase,
        sql: String,
    ): Long =
        sqlite.query(sql).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getLong(0)
        }

    private fun assertForeignKeyCheckClean(sqlite: SupportSQLiteDatabase) {
        sqlite.query("PRAGMA foreign_key_check").use { cursor ->
            assertFalse(cursor.moveToFirst())
        }
    }

    private fun columnDefs(
        sqlite: SupportSQLiteDatabase,
        table: String,
    ): Map<String, ColumnDef> {
        val columns = mutableMapOf<String, ColumnDef>()
        sqlite.query("PRAGMA table_info(`$table`)").use { cursor ->
            while (cursor.moveToNext()) {
                columns[cursor.getString(1)] =
                    ColumnDef(
                        type = cursor.getString(2),
                        notNull = cursor.getInt(3) != 0,
                        primaryKey = cursor.getInt(5) != 0,
                        defaultValue = if (cursor.isNull(4)) null else cursor.getString(4),
                    )
            }
        }
        return columns
    }

    private fun sectorsDump(database: AgroDatabase): List<List<String?>> {
        val sql = "SELECT * FROM field_sectors ORDER BY id"
        return rows(database, sql)
    }

    private fun entriesDump(database: AgroDatabase): List<List<String?>> {
        val sql = "SELECT * FROM livestock_entries ORDER BY id"
        return rows(database, sql)
    }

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

    private fun exportedSchema(version: Int): JSONObject {
        val relative = "schemas/com.joseslavkis.agro.mobile.core.data.AgroDatabase/$version.json"
        val schemaFile =
            listOf(File(relative), File("core/data/$relative")).firstOrNull { it.isFile }
                ?: fail("schema $version.json not found from ${File("").absolutePath}")
        return JSONObject(schemaFile.readText())
    }

    private fun entity(
        databaseJson: JSONObject,
        table: String,
    ): JSONObject {
        val entities = databaseJson.getJSONArray("entities")
        return (0 until entities.length())
            .map { entities.getJSONObject(it) }
            .first { it.getString("tableName") == table }
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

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

    private fun squareGeometry(
        longitudeMin: Double,
        longitudeMax: Double,
    ): SectorGeometry = geometry(longitudeMin, longitudeMax)

    private val boundaryRing =
        listOf(
            GeoPoint(-37.82, -58.28),
            GeoPoint(-37.82, -58.27),
            GeoPoint(-37.81, -58.27),
            GeoPoint(-37.81, -58.28),
        )
    private val fieldBoundary: FieldBoundary = requireNotNull(FieldBoundary.create(boundaryRing))
    private val eastBoundary: FieldBoundary =
        requireNotNull(
            FieldBoundary.create(
                listOf(
                    GeoPoint(-37.82, -58.276),
                    GeoPoint(-37.82, -58.27),
                    GeoPoint(-37.81, -58.27),
                    GeoPoint(-37.81, -58.276),
                ),
            ),
        )
    private val westHalf: SectorGeometry = geometry(-58.28, -58.275)
    private val eastHalf: SectorGeometry = geometry(-58.275, -58.27)
    private val northHalf: SectorGeometry = geometry(-58.28, -58.275, -37.815, -37.81)
    private val southHalf: SectorGeometry = geometry(-58.28, -58.275, -37.82, -37.815)

    private data class ColumnDef(
        val type: String,
        val notNull: Boolean,
        val primaryKey: Boolean,
        val defaultValue: String?,
    )
}
