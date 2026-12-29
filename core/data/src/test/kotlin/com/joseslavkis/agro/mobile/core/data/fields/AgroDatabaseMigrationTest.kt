package com.joseslavkis.agro.mobile.core.data.fields

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.rainfall.RoomRainfallRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRange
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
            val database =
                Room
                    .databaseBuilder(context, AgroDatabase::class.java, name)
                    .addMigrations(AgroDatabase.MIGRATION_2_3)
                    .build()
            try {
                assertVersionThree(database)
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
            val database =
                Room
                    .databaseBuilder(context, AgroDatabase::class.java, name)
                    .addMigrations(AgroDatabase.MIGRATION_1_2, AgroDatabase.MIGRATION_2_3)
                    .build()
            try {
                verifyAndPersistBoundary(database, context, name)
            } finally {
                database.close()
                context.deleteDatabase(name)
            }
        }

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
        assertVersionThree(database)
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
        val reopened =
            Room
                .databaseBuilder(context, AgroDatabase::class.java, name)
                .addMigrations(AgroDatabase.MIGRATION_1_2, AgroDatabase.MIGRATION_2_3)
                .build()
        try {
            val stored = requireNotNull(RoomFieldRepository(reopened).field(legacy.id).first())
            assertEquals(boundary, stored.boundary)
            assertEquals(legacy.area, stored.area)
            assertEquals(legacy.createdAt, stored.createdAt)
        } finally {
            reopened.close()
        }
    }

    private fun assertVersionThree(database: AgroDatabase) {
        database.openHelper.readableDatabase.query("PRAGMA user_version").use { cursor ->
            check(cursor.moveToFirst())
            assertEquals(3, cursor.getInt(0))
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
