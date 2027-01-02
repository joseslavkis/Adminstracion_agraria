package com.joseslavkis.agro.mobile.core.data.fields

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.rainfall.RoomRainfallRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallAmount
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRange
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallReading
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AgroDatabaseMigrationTest {
    @Test
    fun migratesDistributedVersionTwoPreservingIdentityPerimeterAndMetadata() =
        runBlocking {
            val context = RuntimeEnvironment.getApplication()
            val name = "agro-v2-migration.db"
            val file = context.getDatabasePath(name).also { it.parentFile?.mkdirs() }
            val geoJson =
                """{"type":"Polygon","coordinates":[""" +
                    """[[-58.28,-37.82],[-58.27,-37.82],[-58.27,-37.81],[-58.28,-37.82]]]}"""
            createDistributedDatabase(file, 2, geoJson)
            val database = openDatabase(context, name)
            try {
                assertVersionSeven(database)
                val existing = requireNotNull(RoomFieldRepository(database).field(fieldId("legacy")).first())
                assertEquals(fieldId("legacy"), existing.id)
                assertEquals("Campo legado", existing.name.value)
                assertEquals(hectares("90"), existing.area)
                assertEquals(activities(true, false), existing.activities)
                assertEquals(Instant.ofEpochSecond(1700000000, 123), existing.createdAt)
                assertEquals(Instant.ofEpochSecond(1700000000, 123), existing.modifiedAt)
                val points = listOf(GeoPoint(-37.82, -58.28), GeoPoint(-37.82, -58.27), GeoPoint(-37.81, -58.27))
                assertEquals(FieldBoundary.create(points), existing.boundary)
                val today = LocalDate.of(2026, 12, 29)
                val store = RoomRainfallRepository(database)
                assertTrue(store.readings(null, RainfallRange(today, today)).first().isEmpty())
                assertTrue(database.fieldSectorDao().findForField("legacy").isEmpty())
            } finally {
                database.close()
                context.deleteDatabase(name)
            }
        }

    @Test
    fun migratesDistributedVersionOneWithoutChangingExistingFields() =
        runBlocking {
            val context = RuntimeEnvironment.getApplication()
            val name = "agro-v1-migration.db"
            context.deleteDatabase(name)
            val file = context.getDatabasePath(name).also { it.parentFile?.mkdirs() }
            createDistributedDatabase(file, 1)
            val database = openDatabase(context, name)
            try {
                verifyAndPersistBoundary(database, context, name)
            } finally {
                database.close()
                context.deleteDatabase(name)
            }
        }

    @Test
    fun migratesDistributedVersionSixPreservingRowsAndDefaultingWholeFieldToFalse() =
        runBlocking {
            val context = RuntimeEnvironment.getApplication()
            val name = "agro-v6-migration.db"
            context.deleteDatabase(name)
            val file = context.getDatabasePath(name).also { it.parentFile?.mkdirs() }
            createVersionSixDatabase(file)
            val database = openDatabase(context, name)
            try {
                assertVersionSeven(database)
                val existing = requireNotNull(RoomFieldRepository(database).field(fieldId("legacy")).first())
                assertEquals("Campo legado", existing.name.value)
                assertEquals(hectares("90"), existing.area)
                assertEquals(activities(true, true), existing.activities)
                assertEquals(Instant.ofEpochSecond(1700000000, 123), existing.createdAt)
                val points = listOf(GeoPoint(-37.82, -58.28), GeoPoint(-37.82, -58.27), GeoPoint(-37.81, -58.27))
                assertEquals(FieldBoundary.create(points), existing.boundary)
                val sector = requireNotNull(database.fieldSectorDao().find("sector-legacy")).toSector()
                assertEquals("Lote legado", sector.name?.value)
                assertEquals(SectorClassification.LIVESTOCK, sector.classification)
                assertEquals(Instant.ofEpochSecond(1700000001, 7), sector.createdAt)
                assertEquals(Instant.ofEpochSecond(1700000002, 8), sector.modifiedAt)
                assertFalse(sector.archived)
                assertFalse(sector.wholeField)
                val sqlite = database.openHelper.readableDatabase
                assertEquals(
                    0L,
                    sqlite.query("SELECT wholeField FROM field_sectors WHERE id = 'sector-legacy'").use { cursor ->
                        check(cursor.moveToFirst())
                        cursor.getLong(0)
                    },
                )
                sqlite.query("PRAGMA table_info(`field_sectors`)").use { cursor ->
                    val defaults = mutableMapOf<String, String>()
                    while (cursor.moveToNext()) {
                        val column = cursor.getString(cursor.getColumnIndexOrThrow("name"))
                        if (column == "archived" || column == "wholeField") {
                            defaults[column] = cursor.getString(cursor.getColumnIndexOrThrow("dflt_value"))
                        }
                    }
                    assertEquals(mapOf("archived" to "0", "wholeField" to "0"), defaults)
                }
            } finally {
                database.close()
                context.deleteDatabase(name)
            }
        }

    private fun createVersionSixDatabase(file: File) {
        val databaseJson = exportedSchema(6).getJSONObject("database")
        val points = listOf(GeoPoint(-37.82, -58.28), GeoPoint(-37.82, -58.27), GeoPoint(-37.81, -58.27))
        val sectorGeometry = requireNotNull(SectorGeometry.create(listOf(SectorPolygon(points))))
        val fieldGeometry = FieldBoundaryGeoJson.encode(requireNotNull(FieldBoundary.create(points)))
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.createVersionThreeEntities(databaseJson.getJSONArray("entities"))
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            db.execSQL(
                "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES (42, ?)",
                arrayOf(databaseJson.getString("identityHash")),
            )
            db.execSQL(
                "INSERT INTO `fields` VALUES (" +
                    "'legacy', 'Campo legado', 900000, 1, 1, 1700000000, 123, 1700000000, 123, ?)",
                arrayOf(fieldGeometry),
            )
            db.execSQL(
                "INSERT INTO `field_sectors` (`id`, `fieldId`, `classification`, `name`, `geometryGeoJson`, " +
                    "`createdAtSeconds`, `createdAtNanos`, `modifiedAtSeconds`, `modifiedAtNanos`) " +
                    "VALUES ('sector-legacy', 'legacy', 'LIVESTOCK', 'Lote legado', ?, 1700000001, 7, 1700000002, 8)",
                arrayOf(SectorGeometryGeoJson.encode(sectorGeometry)),
            )
            db.version = 6
        }
    }

    private fun openDatabase(
        context: Context,
        name: String,
    ): AgroDatabase =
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

    private fun createDistributedDatabase(
        file: File,
        version: Int,
        perimeter: String? = null,
    ) {
        val databaseJson = exportedSchema(version).getJSONObject("database")
        val createSql = databaseJson.getJSONArray("entities").getJSONObject(0).getString("createSql")
        val identityHash = databaseJson.getString("identityHash")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(createSql.replace("\${TABLE_NAME}", "fields"))
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
            )
            db.execSQL(
                "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, ?)",
                arrayOf(identityHash),
            )
            val fields = "'legacy', 'Campo legado', 900000, 1, 0, 1700000000, 123, 1700000000, 123"
            if (version == 1) {
                db.execSQL("INSERT INTO `fields` VALUES ($fields)")
            } else {
                db.execSQL("INSERT INTO `fields` VALUES ($fields, ?)", arrayOf(requireNotNull(perimeter)))
            }
            db.version = version
        }
    }

    private suspend fun verifyAndPersistBoundary(
        database: AgroDatabase,
        context: Context,
        name: String,
    ) {
        val repository = RoomFieldRepository(database, MutableClock(Instant.ofEpochSecond(1_800_000_000)))
        val legacy = requireNotNull(repository.field(fieldId("legacy")).first())
        assertEquals("Campo legado", legacy.name.value)
        assertEquals(90, legacy.area.squareMeters / 10_000)
        assertNull(legacy.boundary)
        val sqlite = database.openHelper.readableDatabase
        assertVersionSeven(database)
        sqlite.query("PRAGMA table_info(`fields`)").use { cursor ->
            val names = mutableListOf<String>()
            while (cursor.moveToNext()) names.add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
            assertEquals("boundaryGeoJson", names.last())
        }
        val boundary =
            requireNotNull(
                FieldBoundary.create(
                    listOf(GeoPoint(-37.82, -58.28), GeoPoint(-37.82, -58.27), GeoPoint(-37.81, -58.27)),
                ),
            )
        assertIs<FieldSaveResult.Saved>(repository.setBoundary(legacy.id, boundary))
        val reopened = openDatabase(context, name)
        try {
            val stored = requireNotNull(RoomFieldRepository(reopened).field(legacy.id).first())
            assertEquals(boundary, stored.boundary)
            assertEquals(legacy.area, stored.area)
            assertEquals(legacy.createdAt, stored.createdAt)
        } finally {
            reopened.close()
        }
    }

    @Test
    fun migratesDistributedVersionThreePreservingFieldsAndRainfallAndAddingEmptySectors() =
        runBlocking {
            val context = RuntimeEnvironment.getApplication()
            val name = "agro-v3-migration.db"
            context.deleteDatabase(name)
            val file = context.getDatabasePath(name).also { it.parentFile?.mkdirs() }
            val geoJson =
                """{"type":"Polygon","coordinates":[""" +
                    """[[-58.28,-37.82],[-58.27,-37.82],[-58.27,-37.81],[-58.28,-37.82]]]}"""
            createVersionThreeDatabase(file, geoJson)
            val database = openDatabase(context, name)
            try {
                assertVersionSeven(database)
                val existing = requireNotNull(RoomFieldRepository(database).field(fieldId("legacy")).first())
                assertEquals("Campo legado", existing.name.value)
                assertEquals(hectares("90"), existing.area)
                assertEquals(activities(true, false), existing.activities)
                assertEquals(Instant.ofEpochSecond(1700000000, 123), existing.createdAt)
                assertEquals(Instant.ofEpochSecond(1700000000, 123), existing.modifiedAt)
                val points = listOf(GeoPoint(-37.82, -58.28), GeoPoint(-37.82, -58.27), GeoPoint(-37.81, -58.27))
                assertEquals(FieldBoundary.create(points), existing.boundary)
                val today = LocalDate.of(2026, 12, 29)
                val readings = RoomRainfallRepository(database).readings(null, RainfallRange(today, today)).first()
                assertEquals(
                    listOf(
                        RainfallReading(
                            id = requireNotNull(RainfallId.parse("rain-1")),
                            fieldId = fieldId("legacy"),
                            on = today,
                            amount = requireNotNull(RainfallAmount.fromTenths(120)),
                            notes = "Nota",
                            createdAt = Instant.ofEpochSecond(1700000100, 5),
                            modifiedAt = Instant.ofEpochSecond(1700000100, 5),
                        ),
                    ),
                    readings,
                )
                assertTrue(database.fieldSectorDao().findForField("legacy").isEmpty())
                val sqlite = database.openHelper.readableDatabase
                sqlite
                    .query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'field_sectors'")
                    .use { cursor ->
                        check(cursor.moveToFirst())
                    }
                sqlite
                    .query(
                        "SELECT name FROM sqlite_master WHERE type = 'index' " +
                            "AND name = 'index_field_sectors_fieldId'",
                    ).use { cursor ->
                        check(cursor.moveToFirst())
                    }
            } finally {
                database.close()
                context.deleteDatabase(name)
            }
        }

    private fun createVersionThreeDatabase(
        file: File,
        perimeter: String,
    ) {
        val databaseJson = exportedSchema(3).getJSONObject("database")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.createVersionThreeEntities(databaseJson.getJSONArray("entities"))
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            db.execSQL(
                "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, ?)",
                arrayOf(databaseJson.getString("identityHash")),
            )
            db.execSQL(
                "INSERT INTO `fields` VALUES (" +
                    "'legacy', 'Campo legado', 900000, 1, 0, 1700000000, 123, 1700000000, 123, ?)",
                arrayOf(perimeter),
            )
            db.execSQL(
                "INSERT INTO `rainfall_readings` VALUES (" +
                    "'rain-1', 'legacy', ?, 120, 'Nota', 1700000100, 5, 1700000100, 5)",
                arrayOf(LocalDate.of(2026, 12, 29).toEpochDay()),
            )
            db.version = 3
        }
    }

    private fun SQLiteDatabase.createVersionThreeEntities(entities: JSONArray) {
        for (index in 0 until entities.length()) {
            val entity = entities.getJSONObject(index)
            val table = entity.getString("tableName")
            execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
            createIndices(entity.optJSONArray("indices"), table)
        }
    }

    private fun SQLiteDatabase.createIndices(
        indices: JSONArray?,
        table: String,
    ) {
        if (indices == null) return
        for (index in 0 until indices.length()) {
            execSQL(indices.getJSONObject(index).getString("createSql").replace("\${TABLE_NAME}", table))
        }
    }

    private fun assertVersionSeven(database: AgroDatabase) {
        database.openHelper.readableDatabase.query("PRAGMA user_version").use { cursor ->
            check(cursor.moveToFirst())
            assertEquals(7, cursor.getInt(0))
        }
    }

    private fun exportedSchema(version: Int): JSONObject {
        val relative = "schemas/com.joseslavkis.agro.mobile.core.data.AgroDatabase/$version.json"
        val schemaFile =
            listOf(File(relative), File("core/data/$relative")).firstOrNull { it.isFile }
                ?: fail("schema $version.json not found from ${File("").absolutePath}")
        return JSONObject(schemaFile.readText())
    }
}
