package com.joseslavkis.agro.mobile.core.data.livestock

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.fields.FieldEntity
import com.joseslavkis.agro.mobile.core.data.fields.FieldSectorEntity
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

private const val LEGACY_GEOMETRY =
    """{"type":"Polygon","coordinates":[""" +
        """[[-58.28,-37.82],[-58.27,-37.82],[-58.27,-37.81],[-58.28,-37.82]]]}"""

private const val HISTORY_LIMIT = 50

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LivestockMigrationTest {
    private lateinit var context: Context

    @BeforeTest
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    @Test
    fun migratesVersionsOneThroughSixPreservingRowsAndLivestockBehavior() =
        runBlocking {
            for (version in 1..6) {
                verifyMigration(version)
            }
        }

    private suspend fun verifyMigration(version: Int) {
        val name = "agro-livestock-v$version.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name).also { it.parentFile?.mkdirs() }
        createLegacyDatabase(file, version)
        val database = openMigrated(name)
        try {
            assertVersionSeven(database)
            assertForeignKeyCheckClean(database)
            assertLegacyRowsPreserved(database, version)
            ensureLegacySector(database, version)
            val snapshot = assertLivestockWrites(database)
            assertFreshDatabaseMatches(snapshot)
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    private fun createLegacyDatabase(
        file: File,
        version: Int,
    ) {
        val databaseJson = exportedSchema(version).getJSONObject("database")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            createLegacyEntities(db, databaseJson.getJSONArray("entities"))
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
            db.execSQL(
                "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, ?)",
                arrayOf(databaseJson.getString("identityHash")),
            )
            insertLegacyRows(db, version)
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
            createLegacyIndices(db, entity.optJSONArray("indices"), table)
        }
    }

    private fun createLegacyIndices(
        db: SQLiteDatabase,
        indices: JSONArray?,
        table: String,
    ) {
        if (indices == null) return
        for (index in 0 until indices.length()) {
            db.execSQL(indices.getJSONObject(index).getString("createSql").replace("\${TABLE_NAME}", table))
        }
    }

    private fun insertLegacyRows(
        db: SQLiteDatabase,
        version: Int,
    ) {
        val fieldColumns =
            "`id`, `name`, `areaSquareMeters`, `agriculture`, `livestock`, " +
                "`createdAtSeconds`, `createdAtNanos`, `modifiedAtSeconds`, `modifiedAtNanos`"
        val fieldValues = "'legacy', 'Campo legado', 900000, 1, 0, 1700000000, 123, 1700000000, 123"
        if (version == 1) {
            db.execSQL("INSERT INTO `fields` ($fieldColumns) VALUES ($fieldValues)")
        } else {
            db.execSQL(
                "INSERT INTO `fields` ($fieldColumns, `boundaryGeoJson`) VALUES ($fieldValues, ?)",
                arrayOf(LEGACY_GEOMETRY),
            )
        }
        if (version >= 3) insertLegacyRainfall(db)
        if (version >= 4) insertLegacySector(db)
    }

    private fun insertLegacyRainfall(db: SQLiteDatabase) {
        db.execSQL(
            "INSERT INTO `rainfall_readings` (`id`, `fieldId`, `epochDay`, `tenths`, `notes`, " +
                "`createdAtSeconds`, `createdAtNanos`, `modifiedAtSeconds`, `modifiedAtNanos`) " +
                "VALUES ('rain-1', 'legacy', ?, 120, 'Nota', 1700000100, 5, 1700000100, 5)",
            arrayOf(legacyEpochDay()),
        )
        db.execSQL("INSERT INTO `rainfall_receipts` (`operationId`, `payloadDigest`) VALUES ('rain-1', X'010203')")
    }

    private fun insertLegacySector(db: SQLiteDatabase) {
        val sector = legacySector()
        db.execSQL(
            "INSERT INTO `field_sectors` (`id`, `fieldId`, `classification`, `name`, `geometryGeoJson`, " +
                "`createdAtSeconds`, `createdAtNanos`, `modifiedAtSeconds`, `modifiedAtNanos`) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            arrayOf<Any?>(
                sector.id,
                sector.fieldId,
                sector.classification,
                sector.name,
                sector.geometryGeoJson,
                sector.createdAtSeconds,
                sector.createdAtNanos,
                sector.modifiedAtSeconds,
                sector.modifiedAtNanos,
            ),
        )
    }

    private fun openMigrated(name: String): AgroDatabase =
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

    private suspend fun assertLegacyRowsPreserved(
        database: AgroDatabase,
        version: Int,
    ) {
        val field = assertNotNull(database.fieldDao().find("legacy"))
        assertEquals("Campo legado", field.name)
        assertEquals(900_000L, field.areaSquareMeters)
        assertTrue(field.agriculture)
        assertFalse(field.livestock)
        assertEquals(1_700_000_000L, field.createdAtSeconds)
        assertEquals(123, field.createdAtNanos)
        assertEquals(1_700_000_000L, field.modifiedAtSeconds)
        assertEquals(123, field.modifiedAtNanos)
        if (version >= 2) {
            assertEquals(LEGACY_GEOMETRY, field.boundaryGeoJson)
        } else {
            assertNull(field.boundaryGeoJson)
        }
        assertRainfallPreserved(database, version)
        val sectors = database.fieldSectorDao().findForField("legacy")
        if (version >= 4) {
            assertEquals(listOf(legacySector()), sectors)
        } else {
            assertTrue(sectors.isEmpty())
        }
    }

    private suspend fun assertRainfallPreserved(
        database: AgroDatabase,
        version: Int,
    ) {
        val day = legacyEpochDay()
        val readings = database.rainfallDao().readings(day, day).first()
        if (version < 3) {
            assertTrue(readings.isEmpty())
            return
        }
        val reading = readings.single()
        assertEquals("rain-1", reading.id)
        assertEquals("legacy", reading.fieldId)
        assertEquals(day, reading.epochDay)
        assertEquals(120L, reading.tenths)
        assertEquals("Nota", reading.notes)
        assertEquals(
            1,
            rawCount(database, "SELECT COUNT(*) FROM rainfall_receipts WHERE operationId = 'rain-1'"),
        )
    }

    private suspend fun ensureLegacySector(
        database: AgroDatabase,
        version: Int,
    ) {
        if (version < 4) database.fieldSectorDao().insert(legacySector())
    }

    private suspend fun assertLivestockWrites(database: AgroDatabase): LivestockSnapshot {
        val snapshot = seedLivestockAndSnapshot(database)
        assertEquals(
            listOf(
                SectorCategorySumRow("sector-legacy", "legacy", "terneros", 2),
                SectorCategorySumRow("sector-legacy", "legacy", "vacas", 5),
            ),
            snapshot.sums,
        )
        assertEquals(listOf("sector-legacy"), snapshot.baselines)
        assertEquals(listOf("op-initial"), snapshot.historyIds)
        assertEquals(listOf(DailyDeltaRow(legacyEpochDay(), 7)), snapshot.dailyDeltas)
        return snapshot
    }

    private suspend fun seedLivestockAndSnapshot(database: AgroDatabase): LivestockSnapshot {
        val dao = database.livestockDao()
        val epochDay = legacyEpochDay()
        val digest = byteArrayOf(9, 8, 7)
        val operation =
            operationEntity(
                id = "op-initial",
                epochDay = epochDay,
                sequenceOrder = 1,
                kind = LivestockMovementType.INITIAL_LOAD,
            ).copy(observation = "Conteo inicial", payloadDigest = digest)
        insertOperationWithEntries(
            database,
            operation,
            entriesEntity(
                "op-initial",
                EntryDraft("sector-legacy", "legacy", CattleCategory.COW, 5),
                EntryDraft("sector-legacy", "legacy", CattleCategory.MALE_CALF, 2),
            ),
        )
        assertTrue(requireNotNull(dao.operationDigest("op-initial")).contentEquals(digest))
        val stored = assertNotNull(dao.findOperation("op-initial"))
        assertEquals("op-initial", stored.id)
        assertEquals(LivestockMovementType.INITIAL_LOAD.storageKey, stored.kind)
        assertEquals(epochDay, stored.effectiveOn)
        assertEquals(1L, stored.sequenceOrder)
        assertEquals("Conteo inicial", stored.observation)
        assertEquals(2L, dao.nextSequenceOrder())
        assertEquals(2, dao.entriesForOperation("op-initial").size)
        assertEquals(2, dao.countEntriesForField("legacy"))
        assertTrue(dao.hasFieldEntries("legacy").first())
        return LivestockSnapshot(
            sums = dao.sectorCategorySums().first(),
            baselines = dao.baselineSectorIds().first(),
            historyIds = dao.historyOperations(null, null, null, null, null, HISTORY_LIMIT).first().map { it.id },
            dailyDeltas = dao.dailyDeltas(null, null, null, epochDay).first(),
        )
    }

    private suspend fun assertFreshDatabaseMatches(expected: LivestockSnapshot) {
        val fresh = Room.inMemoryDatabaseBuilder(context, AgroDatabase::class.java).build()
        try {
            assertVersionSeven(fresh)
            fresh.fieldDao().insert(legacyField())
            fresh.fieldSectorDao().insert(legacySector())
            assertEquals(expected, seedLivestockAndSnapshot(fresh))
        } finally {
            fresh.close()
        }
    }

    private fun assertVersionSeven(database: AgroDatabase) {
        database.openHelper.readableDatabase.query("PRAGMA user_version").use { cursor ->
            check(cursor.moveToFirst())
            assertEquals(7, cursor.getInt(0))
        }
    }

    private fun assertForeignKeyCheckClean(database: AgroDatabase) {
        database.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { cursor ->
            assertFalse(cursor.moveToFirst())
        }
    }

    private fun rawCount(
        database: AgroDatabase,
        sql: String,
    ): Int =
        database.openHelper.readableDatabase.query(sql).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getInt(0)
        }

    private fun legacyField(): FieldEntity =
        FieldEntity(
            id = "legacy",
            name = "Campo legado",
            areaSquareMeters = 900_000L,
            agriculture = true,
            livestock = false,
            createdAtSeconds = 1_700_000_000L,
            createdAtNanos = 123,
            modifiedAtSeconds = 1_700_000_000L,
            modifiedAtNanos = 123,
            boundaryGeoJson = LEGACY_GEOMETRY,
        )

    private fun legacySector(): FieldSectorEntity =
        FieldSectorEntity(
            id = "sector-legacy",
            fieldId = "legacy",
            classification = "AGRICULTURAL",
            name = "Lote legado",
            geometryGeoJson = LEGACY_GEOMETRY,
            createdAtSeconds = 1_700_000_000L,
            createdAtNanos = 123,
            modifiedAtSeconds = 1_700_000_000L,
            modifiedAtNanos = 123,
        )

    private fun legacyEpochDay(): Long = LocalDate.of(2026, 12, 29).toEpochDay()

    private fun exportedSchema(version: Int): JSONObject {
        val relative = "schemas/com.joseslavkis.agro.mobile.core.data.AgroDatabase/$version.json"
        val schemaFile =
            listOf(File(relative), File("core/data/$relative")).firstOrNull { it.isFile }
                ?: fail("schema $version.json not found from ${File("").absolutePath}")
        return JSONObject(schemaFile.readText())
    }

    private data class LivestockSnapshot(
        val sums: List<SectorCategorySumRow>,
        val baselines: List<String>,
        val historyIds: List<String>,
        val dailyDeltas: List<DailyDeltaRow>,
    )
}
