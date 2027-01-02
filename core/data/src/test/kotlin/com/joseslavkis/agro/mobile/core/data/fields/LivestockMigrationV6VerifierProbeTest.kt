@file:Suppress("LargeClass", "LongMethod", "NestedBlockDepth", "TooManyFunctions")

package com.joseslavkis.agro.mobile.core.data.fields

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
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
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Independent migration probes for S16/S6/S3/S17: real SQLite files at each published version to Room v7. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@Suppress("TooManyFunctions")
class LivestockMigrationV6VerifierProbeTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val openDatabases = mutableListOf<AgroDatabase>()
    private val databaseNames = mutableSetOf<String>()
    private val clock = MutableClock(Instant.parse("2026-12-31T15:00:00Z"))

    @AfterTest
    fun tearDown() {
        openDatabases.forEach { runCatching { it.close() } }
        openDatabases.clear()
        databaseNames.forEach(context::deleteDatabase)
        databaseNames.clear()
    }

    @Test
    fun `v1 to v6 pre-populated databases migrate to v7 preserving rows and reopen cleanly`() =
        runBlocking {
            for (version in 1..6) {
                verifyVersionMigration(version)
            }
        }

    @Test
    fun `future schema version 8 and unknown identity hash are rejected without downgrade or data loss`() {
        val name = "verify-arc-future.db"
        databaseNames.add(name)
        val seed = openMigrated(name)
        runBlocking {
            val fieldRepo = RoomFieldRepository(seed, clock)
            val savedField =
                fieldRepo.create(
                    fieldId("f-fut"),
                    values("Campo futuro", "90", agriculture = true, livestock = true),
                    boundary(),
                )
            assertTrue(savedField is FieldSaveResult.Saved)
            val created =
                RoomSectorRepository(seed, clock).create(
                    fieldId("f-fut"),
                    sectorPayload(
                        fieldId("f-fut"),
                        "s-fut",
                        SectorClassification.LIVESTOCK,
                        "Futuro",
                        rectGeometry(0),
                    ),
                )
            assertTrue(created is SectorSaveResult.Saved)
        }
        closeTracked(seed)

        val file = context.getDatabasePath(name)
        rawSqlite(file).use { raw -> raw.version = 8 }
        assertFutureOpenRejected(name)
        rawSqlite(file).use { raw ->
            assertEquals(8, raw.version, "schema must not be downgraded")
            assertEquals(1L, rawLong(raw, "SELECT COUNT(*) FROM field_sectors WHERE id = 's-fut'"))
            assertEquals(1L, rawLong(raw, "SELECT COUNT(*) FROM fields WHERE id = 'f-fut'"))
            raw.execSQL("PRAGMA user_version = 7")
            raw.execSQL("UPDATE room_master_table SET identity_hash = 'unknown-hash' WHERE id = 42")
        }
        val unknownHashDb = Room.databaseBuilder(context, AgroDatabase::class.java, name).build()
        try {
            assertFailsWith<IllegalStateException> { unknownHashDb.openHelper.writableDatabase }
        } finally {
            runCatching { unknownHashDb.close() }
        }
        rawSqlite(file).use { raw ->
            assertEquals(7, raw.version)
            assertEquals(1L, rawLong(raw, "SELECT COUNT(*) FROM field_sectors WHERE id = 's-fut'"))
        }
    }

    private fun assertFutureOpenRejected(name: String) {
        val futureDb =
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
        try {
            assertFailsWith<IllegalStateException> { futureDb.openHelper.writableDatabase }
        } finally {
            runCatching { futureDb.close() }
        }
    }

    private suspend fun verifyVersionMigration(version: Int) {
        val name = "verify-arc-mig-v$version.db"
        databaseNames.add(name)
        val file = context.getDatabasePath(name).apply { parentFile?.mkdirs() }
        context.deleteDatabase(name)
        val snapshot = createLegacyPopulatedDb(file, version)
        val fresh = memory()
        try {
            val migrated = openMigrated(name)
            try {
                assertEquals(7, migrated.userVersion(), "user_version v$version")
                assertEquals(schemaSevenIdentity(), migrated.identityHash(), "identityHash v$version")
                assertTableContentsEqual(snapshot, migrated, version, "after migrate v$version")
                assertCleanIntegrity(migrated, "after migrate v$version")
                assertEquals(
                    schemaStructure(fresh.openHelper.readableDatabase),
                    schemaStructure(migrated.openHelper.readableDatabase),
                    "structural parity v$version",
                )
                if (version >= 4) {
                    for (spec in legacySectorSpecs().filter {
                        it.first.startsWith("s-") &&
                            specOwner(it.first) == "f-mix"
                    }) {
                        val live = migrated.sectorField(spec.first)
                        assertEquals(false, live.archived)
                        assertEquals(false, live.wholeField)
                        assertEquals(spec.third.name, live.classification.name)
                        assertEquals(spec.second, live.name?.value)
                        assertEquals(specOwner(spec.first), live.fieldId.value)
                    }
                } else {
                    assertEquals(0, migrated.fieldSectorDao().findForField("f-mix").size)
                }
            } finally {
                closeTracked(migrated)
            }
            verifyPlainReopen(name, snapshot, version)
            if (version >= 5) {
                val reopened = openMigrated(name)
                try {
                    verifyMigratedV5LivestockInvariants(reopened)
                } finally {
                    closeTracked(reopened)
                }
                val afterClose = openPlain(name)
                try {
                    assertEquals(1, archivedFlag(afterClose, "s-live-1"))
                    assertEquals(0, archivedFlag(afterClose, "s-live-2"))
                } finally {
                    closeTracked(afterClose)
                }
            }
        } finally {
            closeTracked(fresh)
        }
    }

    private suspend fun verifyPlainReopen(
        name: String,
        snapshot: Map<String, Pair<List<String>, List<List<String>>>>,
        version: Int,
    ) {
        val plainReopen = openPlain(name)
        try {
            assertEquals(7, plainReopen.userVersion(), "plain reopen version v$version")
            assertTableContentsEqual(snapshot, plainReopen, version, "plain reopen v$version")
            val repo = RoomSectorRepository(plainReopen, clock)
            val active = repo.sectors(fieldId("f-mix")).first()
            assertTrue(active.all { !it.archived })
            if (version >= 4) {
                assertEquals(
                    setOf("LIVESTOCK", "AGRICULTURAL", "NON_PRODUCTIVE"),
                    active.map { it.classification.name }.toSet(),
                )
            }
            assertTrue(repo.archivedSectors(fieldId("f-mix")).first().isEmpty())
        } finally {
            closeTracked(plainReopen)
        }
    }

    private suspend fun verifyMigratedV5LivestockInvariants(database: AgroDatabase) {
        val repo = RoomSectorRepository(database, clock)
        val sqlite = database.openHelper.readableDatabase
        val beforeEntries = rows(sqlite, "livestock_entries", listOf("id", "operationId", "sectorId", "deltaHead"))
        val zeroId = requireNotNull(SectorId.parse("s-live-1"))
        val headId = requireNotNull(SectorId.parse("s-live-2"))
        val r1 = repo.archive(fieldId("f-mix"), zeroId)
        assertTrue(r1 is SectorSaveResult.Saved, "zero-head migrated sector archives: $r1")
        assertEquals(1, archivedFlag(database, "s-live-1"))
        assertEquals(
            beforeEntries,
            rows(sqlite, "livestock_entries", listOf("id", "operationId", "sectorId", "deltaHead")),
        )

        val r2 = repo.archive(fieldId("f-mix"), headId)
        assertEquals(
            SectorSaveResult.Rejected(
                listOf(SectorPartitionIssue.Invalid(headId, SectorProblem.LIVESTOCK_HEAD_REMAINING)),
            ),
            r2,
        )
        assertEquals(0, archivedFlag(database, "s-live-2"))
        assertCleanIntegrity(database, "post-archive v5")
    }

    private suspend fun assertTableContentsEqual(
        snapshot: Map<String, Pair<List<String>, List<List<String>>>>,
        database: AgroDatabase,
        version: Int,
        label: String,
    ) {
        val sqlite = database.openHelper.readableDatabase
        for ((table, pair) in snapshot) {
            val (columns, expectedRows) = pair
            assertEquals(expectedRows, rows(sqlite, table, columns), "$label table $table")
        }
        if (version >= 4) {
            val expectedCount = snapshot.getValue("field_sectors").second.size
            assertEquals(
                expectedCount.toLong(),
                rawLong(sqlite, "SELECT COUNT(*) FROM field_sectors WHERE archived = 0"),
            )
        }
    }

    private fun assertCleanIntegrity(
        database: AgroDatabase,
        label: String,
    ) {
        val sqlite = database.openHelper.readableDatabase
        assertEquals(listOf(listOf("ok")), stringQuery(sqlite, "PRAGMA integrity_check"), label)
        assertTrue(stringQuery(sqlite, "PRAGMA foreign_key_check").isEmpty(), "$label FK violations")
    }

    private fun createLegacyPopulatedDb(
        file: File,
        version: Int,
    ): Map<String, Pair<List<String>, List<List<String>>>> =
        rawSqlite(file).use { db ->
            db.setForeignKeyConstraintsEnabled(true)
            val schema = schemaJson(version).getJSONObject("database")
            createEntities(db, schema)
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
            db.execSQL(
                "INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, ?)",
                arrayOf(schema.getString("identityHash")),
            )
            insertLegacyRows(db, version)
            db.version = version
            assertTrue(
                rawQueryStrings(db, "PRAGMA foreign_key_check").isEmpty(),
                "legacy fixture FK check v$version",
            )
            buildMap {
                for (entity in entities(schema)) {
                    val table = entity.getString("tableName")
                    val columns = tableColumns(db, table)
                    val orderBy = columns.firstOrNull { it == "id" || it == "operationId" } ?: columns.first()
                    put(table, columns to rows(db, table, columns, orderBy))
                }
            }
        }

    private fun insertLegacyRows(
        db: SQLiteDatabase,
        version: Int,
    ) {
        val boundaryJson = FieldBoundaryGeoJson.encode(boundary())
        insertAuto(
            db,
            "fields",
            rowMap(
                "id" to "f-mix",
                "name" to "Campo Mixto",
                "areaSquareMeters" to 1_200_000L,
                "agriculture" to 1,
                "livestock" to 1,
                "createdAtSeconds" to 1_700_000_000L,
                "createdAtNanos" to 11,
                "modifiedAtSeconds" to 1_700_000_100L,
                "modifiedAtNanos" to 12,
                "boundaryGeoJson" to boundaryJson,
            ),
        )
        insertAuto(
            db,
            "fields",
            rowMap(
                "id" to "f-ag",
                "name" to "Campo Agrícola",
                "areaSquareMeters" to 800_000L,
                "agriculture" to 1,
                "livestock" to 0,
                "createdAtSeconds" to 1_700_000_001L,
                "createdAtNanos" to 21,
                "modifiedAtSeconds" to 1_700_000_101L,
                "modifiedAtNanos" to 22,
                "boundaryGeoJson" to boundaryJson,
            ),
        )
        if (version >= 4) {
            legacySectorSpecs().forEachIndexed { index, spec ->
                insertAuto(
                    db,
                    "field_sectors",
                    rowMap(
                        "id" to spec.first,
                        "fieldId" to specOwner(spec.first),
                        "classification" to spec.third.name,
                        "name" to spec.second,
                        "geometryGeoJson" to SectorGeometryGeoJson.encode(rectGeometry(index)),
                        "createdAtSeconds" to (1_700_000_100L + index),
                        "createdAtNanos" to (100 + index),
                        "modifiedAtSeconds" to (1_700_000_200L + index),
                        "modifiedAtNanos" to (200 + index),
                    ),
                )
            }
        }
        if (version >= 3) {
            insertAuto(
                db,
                "rainfall_readings",
                rowMap(
                    "id" to "rain-1",
                    "fieldId" to "f-mix",
                    "epochDay" to LocalDate.of(2026, 12, 20).toEpochDay(),
                    "tenths" to 155L,
                    "notes" to "lluvia",
                    "createdAtSeconds" to 1_700_000_300L,
                    "createdAtNanos" to 1,
                    "modifiedAtSeconds" to 1_700_000_300L,
                    "modifiedAtNanos" to 1,
                ),
            )
            insertAuto(
                db,
                "rainfall_receipts",
                rowMap("operationId" to "rain-op-1", "payloadDigest" to byteArrayOf(0, 1, -1, 127)),
            )
        }
        if (version >= 5) insertLegacyLedger(db)
    }

    private fun insertLegacyLedger(db: SQLiteDatabase) {
        val day0 = LocalDate.of(2026, 12, 24).toEpochDay()
        insertAuto(
            db,
            "livestock_operations",
            rowMap(
                "id" to "op-mig-init",
                "kind" to "initial_load",
                "effectiveOn" to day0,
                "sequenceOrder" to 1L,
                "recordedAtSeconds" to 1_700_000_400L,
                "recordedAtNanos" to 5,
                "observation" to "inicial",
                "correctsOperationId" to null,
                "payloadDigest" to byteArrayOf(10, 20, 30),
            ),
        )
        for (category in CattleCategory.ALL) {
            insertAuto(
                db,
                "livestock_entries",
                rowMap(
                    "id" to "e-init-${category.id}",
                    "operationId" to "op-mig-init",
                    "sectorId" to "s-live-1",
                    "fieldId" to "f-mix",
                    "categoryId" to category.id,
                    "deltaHead" to if (category == CattleCategory.COW) 20L else 0L,
                ),
            )
        }
        insertAuto(
            db,
            "livestock_operations",
            rowMap(
                "id" to "op-mig-out",
                "kind" to "transfer",
                "effectiveOn" to day0 + 1,
                "sequenceOrder" to 2L,
                "recordedAtSeconds" to 1_700_000_401L,
                "recordedAtNanos" to 6,
                "observation" to null,
                "correctsOperationId" to null,
                "payloadDigest" to byteArrayOf(40, 50),
            ),
        )
        insertAuto(
            db,
            "livestock_entries",
            rowMap(
                "id" to "e-out-1",
                "operationId" to "op-mig-out",
                "sectorId" to "s-live-1",
                "fieldId" to "f-mix",
                "categoryId" to "vacas",
                "deltaHead" to -20L,
            ),
        )
        insertAuto(
            db,
            "livestock_entries",
            rowMap(
                "id" to "e-out-2",
                "operationId" to "op-mig-out",
                "sectorId" to "s-live-2",
                "fieldId" to "f-mix",
                "categoryId" to "vacas",
                "deltaHead" to 20L,
            ),
        )
        insertAuto(
            db,
            "livestock_operations",
            rowMap(
                "id" to "op-mig-adj",
                "kind" to "adjustment",
                "effectiveOn" to day0 + 2,
                "sequenceOrder" to 3L,
                "recordedAtSeconds" to 1_700_000_402L,
                "recordedAtNanos" to 7,
                "observation" to null,
                "correctsOperationId" to "op-mig-init",
                "payloadDigest" to byteArrayOf(-128, 0, 127),
            ),
        )
        insertAuto(
            db,
            "livestock_entries",
            rowMap(
                "id" to "e-adj-1",
                "operationId" to "op-mig-adj",
                "sectorId" to "s-live-1",
                "fieldId" to "f-mix",
                "categoryId" to "novillos",
                "deltaHead" to 0L,
            ),
        )
    }

    private fun specOwner(sectorId: String): String =
        if (sectorId == "s-ag-2" ||
            sectorId == "s-np-2"
        ) {
            "f-ag"
        } else {
            "f-mix"
        }

    private fun legacySectorSpecs(): List<Triple<String, String, SectorClassification>> =
        listOf(
            Triple("s-live-1", "Lote Sur", SectorClassification.LIVESTOCK),
            Triple("s-live-2", "Lote Norte", SectorClassification.LIVESTOCK),
            Triple("s-ag-1", "Lote Soja", SectorClassification.AGRICULTURAL),
            Triple("s-np-1", "Bañado", SectorClassification.NON_PRODUCTIVE),
            Triple("s-ag-2", "Lote Maíz", SectorClassification.AGRICULTURAL),
            Triple("s-np-2", "Erial", SectorClassification.NON_PRODUCTIVE),
        )

    private fun sectorPayload(
        owner: com.joseslavkis.agro.mobile.core.domain.fields.FieldId,
        id: String,
        classification: SectorClassification,
        name: String,
        geometry: SectorGeometry,
    ): FieldSector =
        FieldSector(
            id = requireNotNull(SectorId.parse(id)),
            fieldId = owner,
            classification = classification,
            name = requireNotNull(SectorName.parse(name)),
            geometry = geometry,
            createdAt = Instant.parse("2026-12-01T00:00:00Z"),
            modifiedAt = Instant.parse("2026-12-01T00:00:00Z"),
        )

    private fun rectGeometry(index: Int): SectorGeometry {
        val left = -58.28 + (index % 3) * 0.003
        val right = left + 0.002
        val bottom = -37.82 + (index / 3) * 0.004
        val top = bottom + 0.003
        return requireNotNull(
            SectorGeometry.create(
                listOf(
                    SectorPolygon(
                        listOf(
                            GeoPoint(bottom, left),
                            GeoPoint(bottom, right),
                            GeoPoint(top, right),
                            GeoPoint(top, left),
                        ),
                    ),
                ),
            ),
        )
    }

    private fun boundary(): FieldBoundary =
        requireNotNull(
            FieldBoundary.create(
                listOf(
                    GeoPoint(-37.83, -58.29),
                    GeoPoint(-37.83, -58.26),
                    GeoPoint(-37.79, -58.26),
                    GeoPoint(-37.79, -58.29),
                ),
            ),
        )

    private fun schemaStructure(sqlite: SupportSQLiteDatabase): Map<String, Any> {
        val result = linkedMapOf<String, Any>()
        val tables =
            stringQuery(
                sqlite,
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' " +
                    "AND name != 'room_master_table' ORDER BY name",
            ).map { it.single() }
        for (table in tables) {
            result[table] = tableStructure(sqlite, table)
        }
        return result
    }

    private fun tableStructure(
        sqlite: SupportSQLiteDatabase,
        table: String,
    ): List<Any> {
        val columns =
            sqlite.query("PRAGMA table_info(`$table`)").use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(
                            listOf(
                                cursor.getString(1),
                                cursor.getString(2),
                                cursor.getInt(3).toString(),
                                if (cursor.isNull(4)) "NULL" else cursor.getString(4),
                                cursor.getInt(5).toString(),
                            ),
                        )
                    }
                }
            }
        val fks =
            sqlite.query("PRAGMA foreign_key_list(`$table`)").use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(
                            listOf(
                                cursor.getString(2),
                                cursor.getString(3),
                                cursor.getString(4),
                                cursor.getString(5),
                                cursor.getString(6),
                            ),
                        )
                    }
                }.sortedBy { it.joinToString("|") }
            }
        val indices =
            sqlite.query("PRAGMA index_list(`$table`)").use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(1)
                        val cols =
                            sqlite.query("PRAGMA index_info(`$name`)").use { ic ->
                                buildList {
                                    while (ic.moveToNext()) add(ic.getString(2))
                                }
                            }
                        add(listOf(name, cursor.getString(2), cursor.getString(3)) + cols)
                    }
                }.sortedBy { it.joinToString("|") }
            }
        return listOf(columns, fks, indices)
    }

    private fun rows(
        sqlite: SupportSQLiteDatabase,
        table: String,
        columns: List<String>,
    ): List<List<String>> {
        val sql = "SELECT ${columns.joinToString { "`$it`" }} FROM `$table` ORDER BY `${columns.first()}`"
        return sqlite.query(sql).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add((0 until cursor.columnCount).map { index -> cell(cursor, index) })
            }
        }
    }

    private fun rows(
        db: SQLiteDatabase,
        table: String,
        columns: List<String>,
        orderBy: String,
    ): List<List<String>> =
        db
            .rawQuery(
                "SELECT ${columns.joinToString { "`$it`" }} FROM `$table` ORDER BY `$orderBy`",
                null,
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add((0 until cursor.columnCount).map { index -> cell(cursor, index) })
                }
            }

    private fun cell(
        cursor: Cursor,
        index: Int,
    ): String =
        when (cursor.getType(index)) {
            Cursor.FIELD_TYPE_NULL -> "N"
            Cursor.FIELD_TYPE_INTEGER -> "I:${cursor.getLong(index)}"
            Cursor.FIELD_TYPE_FLOAT -> "F:${cursor.getDouble(index)}"
            Cursor.FIELD_TYPE_BLOB -> "B:${cursor.getBlob(index).joinToString("") { b -> "%02x".format(b) }}"
            else -> "S:${cursor.getString(index)}"
        }

    private fun insertAuto(
        db: SQLiteDatabase,
        table: String,
        values: Map<String, Any?>,
    ) {
        val columns = tableColumns(db, table)
        val cv = ContentValues()
        for ((key, value) in values) {
            if (key !in columns) continue
            when (value) {
                null -> cv.putNull(key)
                is String -> cv.put(key, value)
                is Long -> cv.put(key, value)
                is Int -> cv.put(key, value)
                is ByteArray -> cv.put(key, value)
                else -> error("Unsupported value $value")
            }
        }
        db.insertOrThrow(table, null, cv)
    }

    private fun rowMap(vararg pairs: Pair<String, Any?>): Map<String, Any?> = pairs.toMap()

    private fun tableColumns(
        db: SQLiteDatabase,
        table: String,
    ): List<String> =
        db.rawQuery("PRAGMA table_info(`$table`)", null).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(1))
            }
        }

    private fun createEntities(
        db: SQLiteDatabase,
        schema: JSONObject,
    ) {
        for (entity in entities(schema)) {
            val table = entity.getString("tableName")
            db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
            val indices = entity.optJSONArray("indices") ?: continue
            for (i in 0 until indices.length()) {
                db.execSQL(indices.getJSONObject(i).getString("createSql").replace("\${TABLE_NAME}", table))
            }
        }
    }

    private fun entities(schema: JSONObject) =
        (0 until schema.getJSONArray("entities").length()).map { schema.getJSONArray("entities").getJSONObject(it) }

    private fun rawSqlite(file: File): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(file, null)

    private fun memory(): AgroDatabase =
        Room.inMemoryDatabaseBuilder(context, AgroDatabase::class.java).build().also { openDatabases.add(it) }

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
            .also { db ->
                db.openHelper.writableDatabase
                    .query("SELECT 1")
                    .close()
                openDatabases.add(db)
            }

    private fun openPlain(name: String): AgroDatabase =
        Room
            .databaseBuilder(context, AgroDatabase::class.java, name)
            .build()
            .also { db ->
                db.openHelper.writableDatabase
                    .query("SELECT 1")
                    .close()
                openDatabases.add(db)
            }

    private fun closeTracked(db: AgroDatabase) {
        openDatabases.remove(db)
        db.close()
    }

    private fun AgroDatabase.userVersion(): Int =
        rawLong(
            openHelper.readableDatabase,
            "PRAGMA user_version",
        ).toInt()

    private fun AgroDatabase.identityHash(): String =
        openHelper.readableDatabase.query("SELECT identity_hash FROM room_master_table WHERE id = 42").use { cursor ->
            check(cursor.moveToFirst())
            cursor.getString(0)
        }

    private fun schemaSevenIdentity(): String = schemaJson(7).getJSONObject("database").getString("identityHash")

    private fun schemaJson(version: Int): JSONObject {
        val rel = "schemas/com.joseslavkis.agro.mobile.core.data.AgroDatabase/$version.json"
        val file =
            listOf(
                File(rel),
                File("core/data/$rel"),
            ).firstOrNull { it.isFile } ?: error("Missing schema $rel")
        return JSONObject(file.readText())
    }

    private fun stringQuery(
        sqlite: SupportSQLiteDatabase,
        sql: String,
    ): List<List<String>> =
        sqlite.query(sql).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        (0 until cursor.columnCount).map { index ->
                            cursor.getString(index)
                        },
                    )
                }
            }
        }

    private fun rawQueryStrings(
        db: SQLiteDatabase,
        sql: String,
    ): List<List<String>> =
        db.rawQuery(sql, null).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        (0 until cursor.columnCount).map { index ->
                            cursor.getString(index)
                        },
                    )
                }
            }
        }

    private fun rawLong(
        sqlite: SupportSQLiteDatabase,
        sql: String,
    ): Long =
        sqlite.query(sql).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getLong(0)
        }

    private fun rawLong(
        db: SQLiteDatabase,
        sql: String,
    ): Long =
        db.rawQuery(sql, null).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getLong(0)
        }

    private fun archivedFlag(
        db: AgroDatabase,
        id: String,
    ): Int = rawLong(db.openHelper.readableDatabase, "SELECT archived FROM field_sectors WHERE id = '$id'").toInt()

    private suspend fun AgroDatabase.sectorField(id: String): FieldSector {
        val row = requireNotNull(fieldSectorDao().find(id))
        return row.toSector()
    }
}
