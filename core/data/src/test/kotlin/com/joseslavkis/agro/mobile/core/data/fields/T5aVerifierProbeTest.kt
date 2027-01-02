@file:Suppress("LongMethod", "MaxLineLength")

package com.joseslavkis.agro.mobile.core.data.fields

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.livestock.RoomLivestockRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveRejection
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.WholeFieldPerimeterAdjustment
import com.joseslavkis.agro.mobile.core.domain.fields.matchesGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.wholeFieldPerimeterAdjustment
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleOperationId
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockCommand
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockWriteResult
import com.joseslavkis.agro.mobile.core.domain.livestock.WholeFieldLivestockLocation
import com.joseslavkis.agro.mobile.core.domain.livestock.summarizeLivestockScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class T5aVerifierProbeTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val t0 = Instant.parse("2026-12-30T12:00:00.123456789Z")
    private val clock = MutableClock(t0)
    private val b0: FieldBoundary = boundary(-58.28, -58.27, -37.82, -37.81)
    private val b1: FieldBoundary = boundary(-58.276, -58.27, -37.82, -37.81)
    private val b2: FieldBoundary = boundary(-58.277, -58.27, -37.819, -37.81)

    @Test
    fun migration6to7PreservesAllSectorColumnsAndFlags(): Unit =
        runBlocking {
            val dbName = "t5a-v6-probe.db"
            context.deleteDatabase(dbName)
            val file = context.getDatabasePath(dbName)
            val schema6 = schemaJson(6).getJSONObject("database")
            SQLiteDatabase.openOrCreateDatabase(file, null).use { raw ->
                val entities = schema6.getJSONArray("entities")
                for (i in 0 until entities.length()) {
                    val e = entities.getJSONObject(i)
                    val tname = e.getString("tableName")
                    raw.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", tname))
                    val indices = e.optJSONArray("indices")
                    if (indices != null) {
                        for (j in 0 until indices.length()) {
                            val idx = indices.optJSONObject(j)
                            if (idx != null) raw.execSQL(idx.getString("createSql").replace("\${TABLE_NAME}", tname))
                        }
                    }
                }
                raw.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
                raw.execSQL(
                    "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES (42, ?)",
                    arrayOf(schema6.getString("identityHash")),
                )
                raw.execSQL(
                    "INSERT INTO `fields` (`id`,`name`,`areaSquareMeters`,`agriculture`,`livestock`," +
                        "`createdAtSeconds`,`createdAtNanos`,`modifiedAtSeconds`,`modifiedAtNanos`,`boundaryGeoJson`) " +
                        "VALUES ('f1','F',900000,0,1,100,0,100,0,?)",
                    arrayOf(FieldBoundaryGeoJson.encode(b0)),
                )
                val geo = SectorGeometryGeoJson.encode(geometry(-58.28, -58.27, -37.82, -37.81))
                raw.execSQL(
                    "INSERT INTO `field_sectors` (`id`,`fieldId`,`classification`,`name`,`geometryGeoJson`," +
                        "`createdAtSeconds`,`createdAtNanos`,`modifiedAtSeconds`,`modifiedAtNanos`,`archived`) " +
                        "VALUES ('s-act','f1','LIVESTOCK','Activo',?,10,1,11,2,0)",
                    arrayOf(geo),
                )
                raw.execSQL(
                    "INSERT INTO `field_sectors` (`id`,`fieldId`,`classification`,`name`,`geometryGeoJson`," +
                        "`createdAtSeconds`,`createdAtNanos`,`modifiedAtSeconds`,`modifiedAtNanos`,`archived`) " +
                        "VALUES ('s-arch','f1','LIVESTOCK','Arch',?,10,3,12,4,1)",
                    arrayOf(geo),
                )
                raw.version = 6
            }
            val room =
                Room
                    .databaseBuilder(context, AgroDatabase::class.java, dbName)
                    .addMigrations(AgroDatabase.MIGRATION_6_7)
                    .build()
            try {
                val sqlite = room.openHelper.writableDatabase
                assertEquals(7, sqlite.version)
                val rows = room.fieldSectorDao().findForField("f1")
                assertEquals(2, rows.size)
                val act = rows.single { it.id == "s-act" }
                assertEquals("Activo", act.name)
                assertEquals(false, act.archived)
                assertEquals(false, act.wholeField)
                assertEquals(10L, act.createdAtSeconds)
                assertEquals(1, act.createdAtNanos)
                assertEquals(11L, act.modifiedAtSeconds)
                assertEquals(2, act.modifiedAtNanos)
                val arch = rows.single { it.id == "s-arch" }
                assertEquals(true, arch.archived)
                assertEquals(false, arch.wholeField)
                assertEquals(
                    listOf("ok"),
                    sqlite.query("PRAGMA integrity_check").use { c ->
                        listOf<String>().let { _ -> if (c.moveToFirst()) listOf(c.getString(0)) else emptyList() }
                    },
                )
                assertEquals(false, sqlite.query("PRAGMA foreign_key_check").use { it.moveToNext() })
                runBlocking {
                    assertEquals(listOf(act.toSector().id), RoomSectorRepository(room).sectors(FieldId.parse("f1")!!).first().map { it.id })
                }
            } finally {
                room.close()
                context.deleteDatabase(dbName)
            }
        }

    @Test
    fun midTransactionFailureRollsBackFieldAndSectorWrites(): Unit =
        runBlocking {
            val databases = TestDatabases(context)
            val db = databases.memory()
            try {
                val fields = RoomFieldRepository(db, clock)
                val sectors = RoomSectorRepository(db, clock)
                val f = createFieldWithWhole(fields, sectors)
                val beforeField = dumpTable(db, "fields")
                val beforeSector = dumpTable(db, "field_sectors")
                val adj = offer(fields, sectors, f, b1)
                val sqlite = db.openHelper.writableDatabase
                sqlite.execSQL(
                    "CREATE TRIGGER t5a_fail_sector BEFORE UPDATE ON field_sectors WHEN OLD.wholeField = 1 " +
                        "BEGIN SELECT RAISE(ABORT, 'forced sector update failure'); END",
                )
                clock.now = t0.plusSeconds(50)
                val failed = runCatching { fields.setBoundaryWithWholeField(f.id, adj) }
                assertTrue(failed.isFailure, "expected sector update trigger to abort transaction")
                assertEquals(beforeField, dumpTable(db, "fields"), "field write must roll back with sector failure")
                assertEquals(beforeSector, dumpTable(db, "field_sectors"))

                sqlite.execSQL("DROP TRIGGER t5a_fail_sector")
                sqlite.execSQL(
                    "CREATE TRIGGER t5a_fail_field BEFORE UPDATE ON fields BEGIN SELECT RAISE(ABORT, 'forced field failure'); END",
                )
                val failedField = runCatching { fields.setBoundaryWithWholeField(f.id, adj) }
                assertTrue(failedField.isFailure)
                assertEquals(beforeField, dumpTable(db, "fields"))
                assertEquals(beforeSector, dumpTable(db, "field_sectors"))
                sqlite.execSQL("DROP TRIGGER t5a_fail_field")

                clock.now = t0.plusSeconds(60)
                assertIs<FieldSaveResult.Saved>(fields.setBoundaryWithWholeField(f.id, adj))
            } finally {
                databases.close()
            }
        }

    @Test
    fun concurrentAdjustmentsOnSamePremiseCommitAtMostOneTargetConsistently(): Unit =
        runBlocking {
            val databases = TestDatabases(context)
            val db = databases.memory()
            try {
                val fields = RoomFieldRepository(db, clock)
                val sectors = RoomSectorRepository(db, clock)
                val f = createFieldWithWhole(fields, sectors)
                val adj1 = offer(fields, sectors, f, b1)
                val adj2 = offer(fields, sectors, f, b2)
                clock.now = t0.plusSeconds(90)
                val results =
                    coroutineScope {
                        listOf(adj1, adj2)
                            .map { adj ->
                                async(Dispatchers.Default) { fields.setBoundaryWithWholeField(f.id, adj) }
                            }.awaitAll()
                    }
                val savedCount = results.count { it is FieldSaveResult.Saved }
                assertEquals(1, savedCount, "exactly one distinct target may commit: $results")
                val loser = results.single { it !is FieldSaveResult.Saved }
                assertEquals(FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT), loser)
                val stored = fields.field(f.id).first()!!
                val storedSector = sectors.sectors(f.id).first().single()
                assertTrue(b1 == stored.boundary || b2 == stored.boundary)
                assertTrue(stored.boundary!!.matchesGeometry(storedSector.geometry))
                assertTrue(storedSector.wholeField)
                val winnerAdj = if (stored.boundary == b1) adj1 else adj2
                clock.now = t0.plusSeconds(200)
                assertEquals(stored, assertIs<FieldSaveResult.Saved>(fields.setBoundaryWithWholeField(f.id, winnerAdj)).field)
                assertEquals(storedSector, sectors.sectors(f.id).first().single())
            } finally {
                databases.close()
            }
        }

    @Test
    fun sectorReclassifiedOrArchivedAfterOfferIsNeverAdjustedByStaleConsent(): Unit =
        runBlocking {
            val databases = TestDatabases(context)
            val db = databases.memory()
            try {
                val fields = RoomFieldRepository(db, clock)
                val sectors = RoomSectorRepository(db, clock)
                val f = createFieldWithWhole(fields, sectors)
                val adj = offer(fields, sectors, f, b1)
                val originalSector = sectors.sectors(f.id).first().single()

                // Reclassify via direct entity update to simulate stale/non-livestock reclassification with history guard bypassed
                db.fieldSectorDao().find(originalSector.id.value)!!.let { row ->
                    db.fieldSectorDao().update(row.copy(classification = "NON_PRODUCTIVE"))
                }
                val afterReclass = sectors.sectors(f.id).first().single()
                clock.now = t0.plusSeconds(30)
                val r1 = fields.setBoundaryWithWholeField(f.id, adj)
                assertEquals(FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT), r1)
                assertEquals(f.boundary, fields.field(f.id).first()!!.boundary)
                assertEquals(afterReclass, sectors.sectors(f.id).first().single())

                // Archive the whole-field sector: old consent must not touch it or perimeter
                db.fieldSectorDao().update(
                    db.fieldSectorDao().find(originalSector.id.value)!!.copy(classification = "LIVESTOCK", archived = true),
                )
                val afterArchive = db.fieldSectorDao().findForField(f.id.value).map { it.toSector() }
                val r2 = fields.setBoundaryWithWholeField(f.id, adj)
                assertEquals(FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT), r2)
                assertEquals(f.boundary, fields.field(f.id).first()!!.boundary)
                assertEquals(afterArchive, db.fieldSectorDao().findForField(f.id.value).map { it.toSector() })
            } finally {
                databases.close()
            }
        }

    @Test
    fun canonicalDigestReplaySurvivesMigrationAndWholeFieldFlagAndDensitiesUpdate(): Unit =
        runBlocking {
            val databases = TestDatabases(context)
            val db = databases.file("t5a-replay.db")
            try {
                val fields = RoomFieldRepository(db, clock)
                val sectors = RoomSectorRepository(db, clock)
                val livestock = RoomLivestockRepository(db, clock) { LocalDate.of(2027, 1, 2) }
                val f =
                    assertIs<FieldSaveResult.Saved>(
                        fields.create(fId("f1"), values("Campo Ganadero", "90"), b0),
                    ).field
                val loc = WholeFieldLivestockLocation(f.id, b0, SectorName.parse("Campo completo")!!)
                val cmd =
                    LivestockCommand.InitialLoad(
                        CattleOperationId.parse("op-1")!!,
                        LocalDate.of(2027, 1, 2),
                        SectorId.parse("s-whole")!!,
                        CattleCategory.entries.associateWith { if (it == CattleCategory.COW) 10L else 0L },
                    )
                assertIs<LivestockWriteResult.Saved>(livestock.recordWithWholeField(cmd, loc))
                // Simulate a v6-migrated whole-field sector (wholeField=false) having the same ledger digest:
                val storedRow = db.fieldSectorDao().find("s-whole")!!
                db.fieldSectorDao().update(storedRow.copy(wholeField = false))
                val replay = livestock.recordWithWholeField(cmd, loc)
                assertIs<LivestockWriteResult.Saved>(replay)
                assertTrue(replay.alreadyExisted)
                assertEquals(
                    false,
                    sectors
                        .sectors(f.id)
                        .first()
                        .single()
                        .wholeField,
                )
                // Restore flag and verify adjustment updates densities at all scopes without touching stock/history
                db.fieldSectorDao().update(storedRow.copy(wholeField = true))
                val beforeStock = livestock.sectorStock().first()
                val beforeHistory = livestock.history().first()
                val sBefore = sectors.sectors(f.id).first().single()
                val summaryBefore = summarizeLivestockScope(listOf(sBefore), beforeStock)
                val adj = offer(fields, sectors, fields.field(f.id).first()!!, b1)
                clock.now = t0.plusSeconds(120)
                val updated = assertIs<FieldSaveResult.Saved>(fields.setBoundaryWithWholeField(f.id, adj)).field
                val sAfter = sectors.sectors(f.id).first().single()
                assertEquals(b1, updated.boundary)
                assertTrue(b1.matchesGeometry(sAfter.geometry))
                assertEquals(sBefore.id, sAfter.id)
                assertEquals(beforeStock, livestock.sectorStock().first())
                assertEquals(beforeHistory, livestock.history().first())
                val summaryAfter = summarizeLivestockScope(listOf(sAfter), livestock.sectorStock().first())
                assertEquals(summaryBefore.head, summaryAfter.head)
                assertEquals(summaryBefore.isPartial, summaryAfter.isPartial)
                assertEquals(sAfter.areaSquareMeters, summaryAfter.areaSquareMeters)
                assertTrue(summaryAfter.areaSquareMeters < summaryBefore.areaSquareMeters)
            } finally {
                databases.close()
            }
        }

    private suspend fun createFieldWithWhole(
        fields: RoomFieldRepository,
        sectors: RoomSectorRepository,
    ) = assertIs<FieldSaveResult.Saved>(
        fields.create(fId("f1"), values("Campo Ganadero", "90"), b0),
    ).field.also { f ->
        assertIs<com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult.Saved>(
            sectors.create(
                f.id,
                FieldSector(
                    fIdSector("s-whole"),
                    f.id,
                    SectorClassification.LIVESTOCK,
                    SectorName.parse("Campo completo"),
                    geometry(-58.28, -58.27, -37.82, -37.81),
                    t0,
                    t0,
                    wholeField = true,
                ),
            ),
        )
    }

    private suspend fun offer(
        fields: RoomFieldRepository,
        sectors: RoomSectorRepository,
        f: com.joseslavkis.agro.mobile.core.domain.fields.Field,
        target: FieldBoundary,
    ): WholeFieldPerimeterAdjustment =
        assertNotNull(
            wholeFieldPerimeterAdjustment(
                fields.field(f.id).first() ?: f,
                f.copy(boundary = target),
                sectors.sectors(f.id).first(),
            ),
        )

    private fun dumpTable(
        db: AgroDatabase,
        table: String,
    ): List<List<String?>> {
        val out = mutableListOf<List<String?>>()
        db.openHelper.readableDatabase.query("SELECT * FROM $table ORDER BY 1").use { c ->
            while (c.moveToNext()) {
                out.add((0 until c.columnCount).map { i -> if (c.isNull(i)) null else c.getString(i) })
            }
        }
        return out
    }

    private fun schemaJson(v: Int): JSONObject {
        val rel = "schemas/com.joseslavkis.agro.mobile.core.data.AgroDatabase/$v.json"
        val file = listOf(File(rel), File("core/data/$rel")).first { it.isFile }
        return JSONObject(file.readText())
    }

    private fun values(
        name: String,
        area: String,
    ) = com.joseslavkis.agro.mobile.core.domain.fields.FieldValues(
        FieldName.parse(name)!!,
        com.joseslavkis.agro.mobile.core.domain.fields.Hectares
            .parse(area)!!,
        com.joseslavkis.agro.mobile.core.domain.fields
            .FieldActivities(false, true),
    )

    private fun fId(raw: String) = FieldId.parse(raw)!!

    private fun fIdSector(raw: String) = SectorId.parse(raw)!!

    private fun geometry(
        lonMin: Double,
        lonMax: Double,
        latMin: Double,
        latMax: Double,
    ) = SectorGeometry.create(
        listOf(
            SectorPolygon(
                listOf(GeoPoint(latMin, lonMin), GeoPoint(latMin, lonMax), GeoPoint(latMax, lonMax), GeoPoint(latMax, lonMin)),
            ),
        ),
    )!!

    private fun boundary(
        lonMin: Double,
        lonMax: Double,
        latMin: Double,
        latMax: Double,
    ) = FieldBoundary.create(
        listOf(GeoPoint(latMin, lonMin), GeoPoint(latMin, lonMax), GeoPoint(latMax, lonMax), GeoPoint(latMax, lonMin)),
    )!!
}
