package com.joseslavkis.agro.mobile.core.data.fields

import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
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
import kotlin.test.assertIs
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AgroDatabaseTest {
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
    fun createsVersionSevenSchemaWithoutChangingFieldColumns() {
        val database = databases.memory()
        val sqlite = database.openHelper.readableDatabase
        val columns = mutableMapOf<String, ColumnInfo>()
        sqlite.query("PRAGMA table_info(`fields`)").use { cursor ->
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            val typeIndex = cursor.getColumnIndexOrThrow("type")
            val notNullIndex = cursor.getColumnIndexOrThrow("notnull")
            val primaryKeyIndex = cursor.getColumnIndexOrThrow("pk")
            while (cursor.moveToNext()) {
                columns[cursor.getString(nameIndex)] =
                    ColumnInfo(
                        type = cursor.getString(typeIndex),
                        notNull = cursor.getInt(notNullIndex) != 0,
                        primaryKey = cursor.getInt(primaryKeyIndex) != 0,
                    )
            }
        }

        assertEquals(
            mapOf(
                "id" to ColumnInfo("TEXT", notNull = true, primaryKey = true),
                "name" to ColumnInfo("TEXT", notNull = true, primaryKey = false),
                "areaSquareMeters" to ColumnInfo("INTEGER", notNull = true, primaryKey = false),
                "agriculture" to ColumnInfo("INTEGER", notNull = true, primaryKey = false),
                "livestock" to ColumnInfo("INTEGER", notNull = true, primaryKey = false),
                "createdAtSeconds" to ColumnInfo("INTEGER", notNull = true, primaryKey = false),
                "createdAtNanos" to ColumnInfo("INTEGER", notNull = true, primaryKey = false),
                "modifiedAtSeconds" to ColumnInfo("INTEGER", notNull = true, primaryKey = false),
                "modifiedAtNanos" to ColumnInfo("INTEGER", notNull = true, primaryKey = false),
                "boundaryGeoJson" to ColumnInfo("TEXT", notNull = false, primaryKey = false),
            ),
            columns,
        )
        val version =
            sqlite.query("PRAGMA user_version").use { cursor ->
                check(cursor.moveToFirst())
                cursor.getInt(0)
            }
        assertEquals(7, version)
        val tables = mutableListOf<String>()
        sqlite.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { cursor ->
            while (cursor.moveToNext()) {
                tables.add(cursor.getString(0))
            }
        }
        val systemTables = setOf("android_metadata", "room_master_table")
        assertEquals(
            listOf(
                "field_sectors",
                "fields",
                "livestock_entries",
                "livestock_operations",
                "rainfall_readings",
                "rainfall_receipts",
            ),
            tables.filterNot { it in systemTables }.sorted(),
        )
    }

    @Test
    fun persistsFieldsLosslesslyAcrossCloseAndReopen() =
        runBlocking {
            val createdAt = Instant.parse("2026-12-26T12:00:00.123456789Z")
            val modifiedAt = Instant.parse("2026-12-26T12:05:00.987654321Z")
            val clock = MutableClock(createdAt)
            val name = "agro-fields-reopen-test.db"
            val first = databases.file(name)
            val firstRepository = RoomFieldRepository(first, clock)
            val created =
                assertIs<FieldSaveResult.Saved>(
                    firstRepository.create(
                        fieldId("field-1"),
                        values("Lote Sur", "7,1234", agriculture = true, livestock = true),
                    ),
                ).field
            clock.now = modifiedAt
            val edited =
                assertIs<FieldSaveResult.Saved>(
                    firstRepository.edit(
                        created.id,
                        values("Lote Norte", "8.5", agriculture = false, livestock = true),
                    ),
                ).field

            assertEquals(created.id, edited.id)
            assertEquals(createdAt, edited.createdAt)
            assertEquals(modifiedAt, edited.modifiedAt)
            databases.close(first)

            val reopened = databases.file(name)
            val reopenedRepository = RoomFieldRepository(reopened, clock)

            assertEquals(edited, reopenedRepository.field(edited.id).first())
            assertEquals(listOf(edited), reopenedRepository.fields().first())
            assertEquals(1, reopenedRepository.count().first())
            assertEquals(hectares("8.5"), reopenedRepository.totalArea().first())
            assertEquals(createdAt, reopenedRepository.field(edited.id).first()?.createdAt)
        }

    @Test
    @Suppress("LongMethod")
    fun createsSectorTableWithRestrictFieldForeignKeyAndFieldIndex() {
        val database = databases.memory()
        val sqlite = database.openHelper.readableDatabase
        sqlite.query("PRAGMA foreign_key_list(`field_sectors`)").use { cursor ->
            assertEquals(1, cursor.count)
            check(cursor.moveToFirst())
            assertEquals("fields", cursor.getString(cursor.getColumnIndexOrThrow("table")))
            assertEquals("fieldId", cursor.getString(cursor.getColumnIndexOrThrow("from")))
            assertEquals("id", cursor.getString(cursor.getColumnIndexOrThrow("to")))
            assertEquals("RESTRICT", cursor.getString(cursor.getColumnIndexOrThrow("on_delete")))
            assertEquals("NO ACTION", cursor.getString(cursor.getColumnIndexOrThrow("on_update")))
        }
        sqlite.query("PRAGMA index_list(`field_sectors`)").use { cursor ->
            val names = mutableListOf<String>()
            while (cursor.moveToNext()) names.add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
            assertTrue("index_field_sectors_fieldId" in names)
        }
        sqlite.query("PRAGMA table_info(`field_sectors`)").use { cursor ->
            val names = mutableListOf<String>()
            var archivedType: String? = null
            var archivedNotNull = false
            var archivedDefault: String? = null
            var wholeFieldType: String? = null
            var wholeFieldNotNull = false
            var wholeFieldDefault: String? = null
            while (cursor.moveToNext()) {
                val name = cursor.getString(cursor.getColumnIndexOrThrow("name"))
                names.add(name)
                if (name == "archived") {
                    archivedType = cursor.getString(cursor.getColumnIndexOrThrow("type"))
                    archivedNotNull = cursor.getInt(cursor.getColumnIndexOrThrow("notnull")) != 0
                    archivedDefault = cursor.getString(cursor.getColumnIndexOrThrow("dflt_value"))
                }
                if (name == "wholeField") {
                    wholeFieldType = cursor.getString(cursor.getColumnIndexOrThrow("type"))
                    wholeFieldNotNull = cursor.getInt(cursor.getColumnIndexOrThrow("notnull")) != 0
                    wholeFieldDefault = cursor.getString(cursor.getColumnIndexOrThrow("dflt_value"))
                }
            }
            assertEquals(
                listOf(
                    "id",
                    "fieldId",
                    "classification",
                    "name",
                    "geometryGeoJson",
                    "createdAtSeconds",
                    "createdAtNanos",
                    "modifiedAtSeconds",
                    "modifiedAtNanos",
                    "archived",
                    "wholeField",
                ),
                names,
            )
            assertEquals("INTEGER", archivedType)
            assertTrue(archivedNotNull)
            assertEquals("0", archivedDefault)
            assertEquals("INTEGER", wholeFieldType)
            assertTrue(wholeFieldNotNull)
            assertEquals("0", wholeFieldDefault)
        }
    }

    private data class ColumnInfo(
        val type: String,
        val notNull: Boolean,
        val primaryKey: Boolean,
    )
}
