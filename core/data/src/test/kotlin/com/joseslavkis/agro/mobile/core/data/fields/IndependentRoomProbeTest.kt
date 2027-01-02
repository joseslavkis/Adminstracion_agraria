package com.joseslavkis.agro.mobile.core.data.fields

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveRejection
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

private class ProbeClock(
    var now: Instant,
) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant = now
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IndependentRoomProbeTest {
    private val t0 = Instant.parse("2026-12-26T12:00:00.123456789Z")
    private lateinit var context: Context
    private val open = mutableListOf<AgroDatabase>()
    private val fileNames = mutableSetOf<String>()

    @BeforeTest
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    @AfterTest
    fun tearDown() {
        open.forEach(AgroDatabase::close)
        open.clear()
        fileNames.forEach(context::deleteDatabase)
        fileNames.clear()
    }

    @Test
    fun emptyDatabaseExposesEmptyObservables() =
        runBlocking {
            val repository = repository(memory())

            assertTrue(repository.fields().first().isEmpty())
            assertNull(repository.field(fieldId("absent")).first())
            assertEquals(0, repository.count().first())
            assertNull(repository.totalArea().first())
        }

    @Test
    fun persistsExactAreaAndNanosAcrossCloseAndReopen() =
        runBlocking {
            val name = "independent-reopen-probe.db"
            val clock = ProbeClock(t0)
            val firstDatabase = file(name)
            val firstRepository = repository(firstDatabase, clock)
            val createdA = saved(firstRepository.create(fieldId("f-a"), values(" Lote Norte ", "0,0001", true, false)))
            val createdB =
                run {
                    clock.now = Instant.ofEpochSecond(1_800_000_000L, 999_999_999)
                    saved(firstRepository.create(fieldId("f-b"), values("Lote Sur", "12.3456", false, true)))
                }
            assertEquals("Lote Norte", createdA.name.value)
            assertEquals(1L, createdA.area.squareMeters)
            assertEquals(123_456L, createdB.area.squareMeters)
            assertPersistedRows(firstDatabase, createdB)
            assertEquals(listOf(createdA, createdB), firstRepository.fields().first())
            assertEquals(2, firstRepository.count().first())
            assertEquals(123_457L, firstRepository.totalArea().first()?.squareMeters)
            closeDatabase(firstDatabase)
            assertReopenAndEdit(name, clock, createdA, createdB)
        }

    @Test
    fun classificationsStableOrderCountAndTotal() =
        runBlocking {
            val clock = ProbeClock(t0)
            val repository = repository(memory(), clock)
            val agricultural = saved(repository.create(fieldId("z-last"), values("Z", "0,0001", true, false)))
            val livestock = saved(repository.create(fieldId("a-first"), values("A", "0,0001", false, true)))
            clock.now = t0.plusSeconds(1)
            val mixed = saved(repository.create(fieldId("m-mid"), values("M", "2,5", true, true)))

            assertEquals(FieldClassification.AGRICULTURAL, agricultural.activities.classification)
            assertEquals(FieldClassification.LIVESTOCK, livestock.activities.classification)
            assertEquals(FieldClassification.MIXED, mixed.activities.classification)
            assertEquals(listOf(livestock, agricultural, mixed), repository.fields().first())
            assertEquals(3, repository.count().first())
            assertEquals(25_002L, repository.totalArea().first()?.squareMeters)
            assertEquals(livestock, repository.field(fieldId("a-first")).first())

            clock.now = t0.plusSeconds(60)
            val edited = saved(repository.edit(fieldId("z-last"), values("Z editado", "3", false, true)))
            assertEquals(listOf(livestock, edited, mixed), repository.fields().first())
            assertEquals(55_001L, repository.totalArea().first()?.squareMeters)
        }

    @Test
    fun idempotentRetriesConflictsAndNotFoundDoNotMutate() =
        runBlocking {
            val clock = ProbeClock(t0)
            val repository = repository(memory(), clock)
            val original = saved(repository.create(fieldId("f-1"), values("Norte", "1,50", true, false)))

            clock.now = t0.plusSeconds(10)
            val createRetry = saved(repository.create(fieldId("f-1"), values(" Norte ", "1.5000", true, false)))
            assertEquals(original, createRetry)

            val conflicts =
                listOf(
                    values("Otro", "1,50", true, false),
                    values("Norte", "1,5001", true, false),
                    values("Norte", "1,50", true, true),
                    values("Norte", "1,50", false, true),
                )
            for (conflictValues in conflicts) {
                assertEquals(
                    FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT),
                    repository.create(fieldId("f-1"), conflictValues),
                )
            }
            assertEquals(original, repository.field(fieldId("f-1")).first())
            assertEquals(listOf(original), repository.fields().first())
            assertEquals(1, repository.count().first())

            val editAt = t0.plusSeconds(20)
            clock.now = editAt
            val edited = saved(repository.edit(fieldId("f-1"), values("Sur", "2,25", true, true)))
            assertEquals(original.id, edited.id)
            assertEquals(original.createdAt, edited.createdAt)
            assertEquals(editAt, edited.modifiedAt)
            assertEquals("Sur", edited.name.value)
            assertEquals(22_500L, edited.area.squareMeters)
            assertEquals(FieldClassification.MIXED, edited.activities.classification)

            clock.now = t0.plusSeconds(30)
            val editRetry = saved(repository.edit(fieldId("f-1"), values("Sur", "2.2500", true, true)))
            assertEquals(edited, editRetry)
            assertEquals(edited, repository.field(fieldId("f-1")).first())
            assertEquals(listOf(edited), repository.fields().first())
            assertEquals(1, repository.count().first())

            val missing = repository.edit(fieldId("missing"), values("Fantasma", "1", false, true))
            assertEquals(FieldSaveResult.Rejected(FieldSaveRejection.NOT_FOUND), missing)
            assertEquals(listOf(edited), repository.fields().first())
            assertEquals(1, repository.count().first())
            assertEquals(22_500L, repository.totalArea().first()?.squareMeters)
        }

    @Test
    fun rejectedOperationsLeaveDatabaseFileUnchanged() =
        runBlocking {
            val name = "independent-invariant-probe.db"
            val clock = ProbeClock(t0)
            val firstDatabase = file(name)
            val firstRepository = repository(firstDatabase, clock)
            val created = saved(firstRepository.create(fieldId("f-1"), values("Norte", "1,5", true, false)))
            closeDatabase(firstDatabase)
            val beforeFiles = databaseFiles(name).map { it.name }.sorted()
            val beforeHash = databaseFilesHash(name)

            val secondDatabase = file(name)
            val secondRepository = repository(secondDatabase, clock)
            clock.now = t0.plusSeconds(5)
            assertEquals(
                FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT),
                secondRepository.create(fieldId("f-1"), values("Otro", "1,5", true, false)),
            )
            assertEquals(
                FieldSaveResult.Rejected(FieldSaveRejection.NOT_FOUND),
                secondRepository.edit(fieldId("missing"), values("Fantasma", "1", false, true)),
            )
            clock.now = t0.plusSeconds(6)
            assertEquals(
                FieldSaveResult.Saved(created),
                secondRepository.edit(fieldId("f-1"), values("Norte", "1,5", true, false)),
            )
            closeDatabase(secondDatabase)
            val afterFiles = databaseFiles(name).map { it.name }.sorted()
            val afterHash = databaseFilesHash(name)
            assertEquals(beforeFiles, afterFiles, "database files changed")
            assertEquals(beforeHash, afterHash, "database bytes changed after rejected operations")
        }

    @Test
    fun failedWritesRollBackDatabaseFileBytes() =
        runBlocking {
            val name = "independent-failure-bytes-probe.db"
            val clock = ProbeClock(t0)
            val database = file(name)
            val repository = repository(database, clock)
            val created = saved(repository.create(fieldId("f-1"), values("Campo", "1", true, false)))
            database.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER probe_reject_insert BEFORE INSERT ON fields " +
                    "BEGIN SELECT RAISE(ABORT, 'probe reject insert'); END",
            )
            closeDatabase(database)
            val before = databaseFilesHash(name)

            val reopened = file(name)
            val reopenedRepository = repository(reopened, clock)
            assertFailsWith<SQLiteException> {
                reopenedRepository.create(fieldId("f-2"), values("Otro", "2", false, true))
            }
            closeDatabase(reopened)
            assertEquals(before, databaseFilesHash(name), "failed insert changed database bytes")
            assertEquals(created, repoAfterReopen(name, clock).field(fieldId("f-1")).first())
        }

    @Test
    fun failedInsertAndUpdateRollBackCompletely() =
        runBlocking {
            val clock = ProbeClock(t0)
            val database = memory()
            val repository = repository(database, clock)
            val sqlite = database.openHelper.writableDatabase
            sqlite.execSQL(
                "CREATE TRIGGER probe_reject_insert BEFORE INSERT ON fields " +
                    "BEGIN SELECT RAISE(ABORT, 'probe reject insert'); END",
            )
            assertFailsWith<SQLiteException> {
                repository.create(fieldId("f-1"), values("Campo", "1", true, false))
            }
            assertTrue(repository.fields().first().isEmpty())
            assertEquals(0, repository.count().first())
            assertNull(repository.totalArea().first())
            assertNull(repository.field(fieldId("f-1")).first())

            sqlite.execSQL("DROP TRIGGER probe_reject_insert")
            val created = saved(repository.create(fieldId("f-1"), values("Campo", "1", true, false)))
            sqlite.execSQL(
                "CREATE TRIGGER probe_reject_update BEFORE UPDATE ON fields " +
                    "BEGIN SELECT RAISE(ABORT, 'probe reject update'); END",
            )
            clock.now = t0.plusSeconds(60)
            assertFailsWith<SQLiteException> {
                repository.edit(fieldId("f-1"), values("Cambiado", "2", false, true))
            }
            assertEquals(created, repository.field(fieldId("f-1")).first())
            assertEquals(listOf(created), repository.fields().first())
            assertEquals(1, repository.count().first())
            assertEquals(10_000L, repository.totalArea().first()?.squareMeters)

            sqlite.execSQL("DROP TRIGGER probe_reject_update")
            val edited = saved(repository.edit(fieldId("f-1"), values("Cambiado", "2", false, true)))
            assertEquals(created.id, edited.id)
            assertEquals(created.createdAt, edited.createdAt)
            assertEquals(clock.now, edited.modifiedAt)
            assertEquals("Cambiado", edited.name.value)
            assertEquals(20_000L, edited.area.squareMeters)
        }

    @Test
    fun concurrentSameIdCreatesAndEditsDoNotDuplicateOrLoseInvariants() =
        runBlocking {
            val repository = repository(memory())
            val samePayload = values("Único", "3,125", true, true)
            val sameResults =
                List(16) {
                    async(Dispatchers.IO) { repository.create(fieldId("same"), samePayload) }
                }.awaitAll()
            val sameFields = sameResults.map(::saved)
            assertEquals(1, sameFields.distinct().size)
            assertEquals(1, repository.count().first())
            assertEquals(sameFields.first(), repository.field(fieldId("same")).first())

            val payloadA = values("A", "1", true, false)
            val payloadB = values("B", "2", false, true)
            val mixedResults =
                List(20) { index ->
                    async(Dispatchers.IO) {
                        repository.create(fieldId("mixed"), if (index % 2 == 0) payloadA else payloadB)
                    }
                }.awaitAll()
            val savedMixed = mixedResults.filterIsInstance<FieldSaveResult.Saved>().map { it.field }
            val rejectedMixed = mixedResults.filterIsInstance<FieldSaveResult.Rejected>()
            assertEquals(1, savedMixed.distinct().size)
            assertEquals(10, savedMixed.size)
            assertEquals(10, rejectedMixed.size)
            assertTrue(rejectedMixed.all { it.reason == FieldSaveRejection.CONFLICT })
            assertEquals(savedMixed.first(), repository.field(fieldId("mixed")).first())
            assertEquals(2, repository.count().first())

            val base = saved(repository.create(fieldId("edit"), values("Base", "1", true, false)))
            val editResults =
                List(12) { index ->
                    async(Dispatchers.IO) {
                        val editValues =
                            if (index % 2 == 0) {
                                values("Edit A", "2", true, true)
                            } else {
                                values("Edit B", "3", false, true)
                            }
                        repository.edit(base.id, editValues)
                    }
                }.awaitAll()
            val editedFields = editResults.map(::saved)
            assertTrue(editedFields.all { it.id == base.id && it.createdAt == base.createdAt })
            val stored = assertNotNull(repository.field(base.id).first())
            assertTrue(editedFields.contains(stored))
            assertEquals(3, repository.count().first())

            val finalValues = FieldValues(stored.name, stored.area, stored.activities)
            val retryResults =
                List(10) {
                    async(Dispatchers.IO) { repository.edit(base.id, finalValues) }
                }.awaitAll()
            assertEquals(List(10) { FieldSaveResult.Saved(stored) }, retryResults)
            assertEquals(stored, repository.field(base.id).first())
        }

    @Test
    fun reactiveFlowsEmitAfterCreateAndEdit() =
        runBlocking {
            val clock = ProbeClock(t0)
            val repository = repository(memory(), clock)
            val countUpdates = Channel<Int>(Channel.UNLIMITED)
            val fieldUpdates = Channel<List<Field>>(Channel.UNLIMITED)
            val singleUpdates = Channel<Field?>(Channel.UNLIMITED)
            val totalUpdates = Channel<Hectares?>(Channel.UNLIMITED)
            val jobs =
                listOf(
                    launch(Dispatchers.IO) { repository.count().collect { countUpdates.send(it) } },
                    launch(Dispatchers.IO) { repository.fields().collect { fieldUpdates.send(it) } },
                    launch(Dispatchers.IO) { repository.field(fieldId("f-1")).collect { singleUpdates.send(it) } },
                    launch(Dispatchers.IO) { repository.totalArea().collect { totalUpdates.send(it) } },
                )
            try {
                withTimeout(10_000) {
                    assertEquals(0, countUpdates.receive())
                    assertTrue(fieldUpdates.receive().isEmpty())
                    assertNull(singleUpdates.receive())
                    assertNull(totalUpdates.receive())

                    val created = saved(repository.create(fieldId("f-1"), values("Campo", "1,5", true, false)))
                    assertEquals(listOf(created), fieldUpdates.receive())
                    assertEquals(created, singleUpdates.receive())
                    assertEquals(1, countUpdates.receive())
                    assertEquals(15_000L, totalUpdates.receive()?.squareMeters)

                    clock.now = t0.plusSeconds(60)
                    val edited = saved(repository.edit(fieldId("f-1"), values("Campo editado", "2,5", false, true)))
                    assertEquals(listOf(edited), fieldUpdates.receive())
                    assertEquals(edited, singleUpdates.receive())
                    assertEquals(25_000L, totalUpdates.receive()?.squareMeters)
                }
            } finally {
                jobs.forEach { it.cancelAndJoin() }
            }
        }

    @Test
    fun totalAreaOverflowFailsInsteadOfReturningWrappedValue() =
        runBlocking {
            val repository = repository(memory())
            val max = saved(repository.create(fieldId("max"), values("Max", "922337203685477.5807", true, false)))
            assertEquals(Long.MAX_VALUE, max.area.squareMeters)
            assertEquals(Long.MAX_VALUE, repository.totalArea().first()?.squareMeters)

            val smallest = saved(repository.create(fieldId("one"), values("Uno", "0,0001", false, true)))
            val outcome = runCatching { repository.totalArea().first() }
            val failure = outcome.exceptionOrNull()
            assertNotNull(failure, "SUM overflow must fail instead of returning ${outcome.getOrNull()}")
            assertTrue(
                failure is SQLiteException || failure is ArithmeticException,
                "Unexpected overflow failure: $failure",
            )
            assertEquals(2, repository.count().first())
            assertEquals(max, repository.field(fieldId("max")).first())
            assertEquals(smallest, repository.field(fieldId("one")).first())
        }

    @Test
    fun schemaMatchesExportedVersionSevenJson() {
        val database = memory()
        val sqlite = database.openHelper.readableDatabase
        val version =
            sqlite.query("PRAGMA user_version").use { cursor ->
                check(cursor.moveToFirst())
                cursor.getInt(0)
            }
        assertEquals(7, version)
        val expectedColumns =
            mapOf(
                "id" to Triple("TEXT", true, true),
                "name" to Triple("TEXT", true, false),
                "areaSquareMeters" to Triple("INTEGER", true, false),
                "agriculture" to Triple("INTEGER", true, false),
                "livestock" to Triple("INTEGER", true, false),
                "createdAtSeconds" to Triple("INTEGER", true, false),
                "createdAtNanos" to Triple("INTEGER", true, false),
                "modifiedAtSeconds" to Triple("INTEGER", true, false),
                "modifiedAtNanos" to Triple("INTEGER", true, false),
                "boundaryGeoJson" to Triple("TEXT", false, false),
            )
        assertEquals(expectedColumns, tableColumns(sqlite))
        val tables = mutableListOf<String>()
        sqlite.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { cursor ->
            while (cursor.moveToNext()) tables.add(cursor.getString(0))
        }
        assertEquals(
            listOf(
                "field_sectors",
                "fields",
                "livestock_entries",
                "livestock_operations",
                "rainfall_readings",
                "rainfall_receipts",
            ),
            tables.filterNot { it == "android_metadata" || it == "room_master_table" }.sorted(),
        )
        val identityHash =
            sqlite.query("SELECT identity_hash FROM room_master_table WHERE id = 42").use { cursor ->
                check(cursor.moveToFirst())
                cursor.getString(0)
            }
        assertExportedSchema(identityHash, expectedColumns)
    }

    private fun assertPersistedRows(
        database: AgroDatabase,
        createdB: Field,
    ) {
        val rawRows = mutableListOf<List<Any?>>()
        database.openHelper.readableDatabase
            .query(
                "SELECT id, name, areaSquareMeters, agriculture, livestock, " +
                    "createdAtSeconds, createdAtNanos, modifiedAtSeconds, modifiedAtNanos " +
                    "FROM fields ORDER BY id",
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    rawRows.add(
                        listOf(
                            cursor.getString(0),
                            cursor.getString(1),
                            cursor.getLong(2),
                            cursor.getInt(3),
                            cursor.getInt(4),
                            cursor.getLong(5),
                            cursor.getInt(6),
                            cursor.getLong(7),
                            cursor.getInt(8),
                        ),
                    )
                }
            }
        val expectedRows: List<List<Any?>> =
            listOf(
                listOf<Any?>("f-a", "Lote Norte", 1L, 1, 0, t0.epochSecond, t0.nano, t0.epochSecond, t0.nano),
                listOf<Any?>(
                    "f-b",
                    "Lote Sur",
                    123_456L,
                    0,
                    1,
                    createdB.createdAt.epochSecond,
                    999_999_999,
                    createdB.createdAt.epochSecond,
                    999_999_999,
                ),
            )
        assertEquals(expectedRows, rawRows)
    }

    private suspend fun assertReopenAndEdit(
        name: String,
        clock: ProbeClock,
        createdA: Field,
        createdB: Field,
    ) {
        val reopenedDatabase = file(name)
        val reopened = repository(reopenedDatabase, clock)
        assertEquals(listOf(createdA, createdB), reopened.fields().first())
        assertEquals(createdB, reopened.field(fieldId("f-b")).first())
        assertEquals(123_457L, reopened.totalArea().first()?.squareMeters)

        val t2 = Instant.ofEpochSecond(1_800_000_100L, 123_456_789)
        clock.now = t2
        val edited = saved(reopened.edit(fieldId("f-a"), values("Lote Norte Editado", "0.0002", true, true)))
        assertEquals(createdA.id, edited.id)
        assertEquals(createdA.createdAt, edited.createdAt)
        assertEquals(t2, edited.modifiedAt)
        closeDatabase(reopenedDatabase)

        val thirdDatabase = file(name)
        val third = repository(thirdDatabase, clock)
        assertEquals(edited, third.field(fieldId("f-a")).first())
        assertEquals(listOf(edited, createdB), third.fields().first())
        assertEquals(2, third.count().first())
        assertEquals(123_458L, third.totalArea().first()?.squareMeters)
    }

    private fun tableColumns(sqlite: SupportSQLiteDatabase): Map<String, Triple<String, Boolean, Boolean>> {
        val columns = mutableMapOf<String, Triple<String, Boolean, Boolean>>()
        sqlite.query("PRAGMA table_info(`fields`)").use { cursor ->
            while (cursor.moveToNext()) {
                columns[cursor.getString(cursor.getColumnIndexOrThrow("name"))] =
                    Triple(
                        cursor.getString(cursor.getColumnIndexOrThrow("type")),
                        cursor.getInt(cursor.getColumnIndexOrThrow("notnull")) != 0,
                        cursor.getInt(cursor.getColumnIndexOrThrow("pk")) != 0,
                    )
            }
        }
        return columns
    }

    private fun assertExportedSchema(
        identityHash: String,
        expectedColumns: Map<String, Triple<String, Boolean, Boolean>>,
    ) {
        val schemaFile =
            listOf(
                File("schemas/com.joseslavkis.agro.mobile.core.data.AgroDatabase/7.json"),
                File("core/data/schemas/com.joseslavkis.agro.mobile.core.data.AgroDatabase/7.json"),
            ).firstOrNull { it.isFile } ?: fail("schema 7.json not found from ${File("").absolutePath}")
        val root = JSONObject(schemaFile.readText())
        assertEquals(1, root.getInt("formatVersion"))
        val exported = root.getJSONObject("database")
        assertEquals(7, exported.getInt("version"))
        assertEquals(identityHash, exported.getString("identityHash"))
        val entities = exported.getJSONArray("entities")
        val tables =
            (0 until entities.length()).associate { index ->
                entities.getJSONObject(index).let { entity -> entity.getString("tableName") to entity }
            }
        assertEquals(
            setOf(
                "fields",
                "field_sectors",
                "livestock_entries",
                "livestock_operations",
                "rainfall_readings",
                "rainfall_receipts",
            ),
            tables.keys,
        )
        val entity = tables.getValue("fields")
        assertEquals("fields", entity.getString("tableName"))
        val jsonFields = entity.getJSONArray("fields")
        val jsonColumns = mutableMapOf<String, Pair<String, Boolean>>()
        for (index in 0 until jsonFields.length()) {
            val field = jsonFields.getJSONObject(index)
            jsonColumns[field.getString("columnName")] =
                field.getString("affinity") to field.optBoolean("notNull", false)
        }
        assertEquals(expectedColumns.mapValues { it.value.first to it.value.second }, jsonColumns)
        val primaryKey = entity.getJSONObject("primaryKey")
        val keyColumns = primaryKey.getJSONArray("columnNames")
        assertEquals(listOf("id"), (0 until keyColumns.length()).map { keyColumns.getString(it) })
        assertFalse(primaryKey.getBoolean("autoGenerate"))
    }

    private fun repoAfterReopen(
        name: String,
        clock: ProbeClock,
    ): RoomFieldRepository = repository(file(name), clock)

    private fun memory(): AgroDatabase =
        Room
            .inMemoryDatabaseBuilder(context, AgroDatabase::class.java)
            .build()
            .also(open::add)

    private fun file(name: String): AgroDatabase {
        fileNames.add(name)
        return Room
            .databaseBuilder(context, AgroDatabase::class.java, name)
            .build()
            .also(open::add)
    }

    private fun closeDatabase(database: AgroDatabase) {
        open.remove(database)
        database.close()
    }

    private fun repository(
        database: AgroDatabase,
        clock: ProbeClock = ProbeClock(t0),
    ): RoomFieldRepository = RoomFieldRepository(database, clock)

    private fun databaseFiles(name: String): List<File> {
        val databaseFile = context.getDatabasePath(name)
        return listOf(
            databaseFile,
            File("${databaseFile.path}-wal"),
            File("${databaseFile.path}-shm"),
            File("${databaseFile.path}-journal"),
        ).filter { it.isFile }
    }

    private fun databaseFilesHash(name: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        for (file in databaseFiles(name).sortedBy { it.name }) {
            digest.update(file.name.toByteArray())
            digest.update(file.readBytes())
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun fieldId(raw: String): FieldId = assertNotNull(FieldId.parse(raw))

    private fun values(
        rawName: String,
        rawArea: String,
        agriculture: Boolean,
        livestock: Boolean,
    ): FieldValues =
        FieldValues(
            name = assertNotNull(FieldName.parse(rawName)),
            area = assertNotNull(Hectares.parse(rawArea)),
            activities = assertNotNull(FieldActivities.of(agriculture, livestock)),
        )

    private fun saved(result: FieldSaveResult): Field = assertIs<FieldSaveResult.Saved>(result).field
}
