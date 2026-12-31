package com.joseslavkis.agro.mobile.core.data.livestock

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LivestockMigrationReopenAndFkUpdateTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val names = mutableListOf<String>()

    @AfterTest
    fun tearDown() {
        names.forEach { context.deleteDatabase(it) }
    }

    private fun openMigrated(name: String): AgroDatabase =
        Room
            .databaseBuilder(context, AgroDatabase::class.java, name)
            .addMigrations(
                AgroDatabase.MIGRATION_1_2,
                AgroDatabase.MIGRATION_2_3,
                AgroDatabase.MIGRATION_3_4,
                AgroDatabase.MIGRATION_4_5,
            ).build()

    @Test
    fun livestockSurvivesMigrationCloseAndReopenFromAllLegacyVersions() =
        runBlocking {
            for (version in 1..4) {
                val name = "reopen-v$version.db"
                names.add(name)
                context.deleteDatabase(name)
                val json =
                    JSONObject(File("schemas/com.joseslavkis.agro.mobile.core.data.AgroDatabase/$version.json").readText())
                        .getJSONObject("database")
                val path = context.getDatabasePath(name).also { it.parentFile?.mkdirs() }
                SQLiteDatabase.openOrCreateDatabase(path, null).use { raw ->
                    val entities = json.getJSONArray("entities")
                    for (i in 0 until entities.length()) {
                        val e = entities.getJSONObject(i)
                        val table = e.getString("tableName")
                        raw.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
                        val indices = e.optJSONArray("indices")
                        if (indices != null) {
                            for (j in 0 until indices.length()) {
                                raw.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                            }
                        }
                    }
                    raw.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
                    raw.execSQL(
                        "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, ?)",
                        arrayOf(json.getString("identityHash")),
                    )
                    val cols = "`id`, `name`, `areaSquareMeters`, `agriculture`, `livestock`, `createdAtSeconds`, `createdAtNanos`, `modifiedAtSeconds`, `modifiedAtNanos`"
                    val vals = "'f1', 'Campo', 900000, 1, 1, 1, 0, 1, 0"
                    if (version >= 2) {
                        raw.execSQL("INSERT INTO fields ($cols, boundaryGeoJson) VALUES ($vals, NULL)")
                    } else {
                        raw.execSQL("INSERT INTO fields ($cols) VALUES ($vals)")
                    }
                    raw.version = version
                }
                val sectorId = "sec-$version"
                var db = openMigrated(name)
                db.fieldSectorDao().insert(sectorEntity(sectorId, "f1"))
                insertOperationWithEntries(
                    db,
                    operationEntity("op-init", 20454L, 1L, LivestockMovementType.INITIAL_LOAD).copy(payloadDigest = byteArrayOf(4, 5)),
                    entriesEntity("op-init", EntryDraft(sectorId, "f1", CattleCategory.COW, 12)),
                )
                db.close()

                db = openMigrated(name)
                try {
                    val dao = db.livestockDao()
                    assertEquals(listOf(SectorCategorySumRow(sectorId, "f1", CattleCategory.COW.id, 12)), dao.sectorCategorySums().first())
                    assertEquals(listOf(sectorId), dao.baselineSectorIds().first())
                    assertTrue(dao.operationDigest("op-init")!!.contentEquals(byteArrayOf(4, 5)))
                    assertEquals(1, dao.countEntriesForSectors(listOf(sectorId)))
                    db.openHelper.readableDatabase
                        .query("PRAGMA foreign_key_check")
                        .use { assertFalse(it.moveToFirst()) }

                    // ON UPDATE NO ACTION on parent keys referenced by livestock entries
                    val raw = db.openHelper.writableDatabase
                    assertFailsWith<SQLiteConstraintException> {
                        raw.execSQL(
                            "UPDATE livestock_operations SET id = 'x' WHERE id = 'op-init'",
                        )
                    }
                    assertFailsWith<SQLiteConstraintException> { raw.execSQL("UPDATE field_sectors SET id = 'y' WHERE id = '$sectorId'") }
                } finally {
                    db.close()
                }
            }
        }
}
