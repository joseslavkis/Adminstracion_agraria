package com.joseslavkis.agro.mobile.core.data.livestock

import android.database.sqlite.SQLiteConstraintException
import androidx.sqlite.db.SupportSQLiteDatabase
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.fields.TestDatabases
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HISTORY_LIMIT = 50

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LivestockDaoTest {
    private lateinit var databases: TestDatabases
    private lateinit var database: AgroDatabase
    private lateinit var dao: LivestockDao

    @BeforeTest
    fun setUp() {
        databases = TestDatabases(RuntimeEnvironment.getApplication())
        database = databases.memory()
        dao = database.livestockDao()
    }

    @AfterTest
    fun tearDown() {
        databases.close()
    }

    @Test
    fun createsLivestockTablesWithRestrictForeignKeysAndIndices() {
        val sqlite = database.openHelper.readableDatabase
        assertEquals(
            mapOf(
                "correctsOperationId" to ForeignKeyTarget("livestock_operations", "id"),
            ),
            foreignKeys(sqlite, "livestock_operations"),
        )
        assertEquals(
            mapOf(
                "operationId" to ForeignKeyTarget("livestock_operations", "id"),
                "sectorId" to ForeignKeyTarget("field_sectors", "id"),
            ),
            foreignKeys(sqlite, "livestock_entries"),
        )
        assertEquals(
            mapOf(
                "index_livestock_operations_sequenceOrder" to true,
                "index_livestock_operations_effectiveOn_sequenceOrder" to false,
                "index_livestock_operations_correctsOperationId" to false,
            ),
            indices(sqlite, "livestock_operations"),
        )
        assertEquals(
            mapOf(
                "index_livestock_entries_operationId" to false,
                "index_livestock_entries_sectorId_categoryId" to false,
                "index_livestock_entries_fieldId" to false,
            ),
            indices(sqlite, "livestock_entries"),
        )
        sqlite.query("PRAGMA foreign_key_check").use { cursor ->
            assertFalse(cursor.moveToFirst())
        }
    }

    @Test
    fun rejectsEntriesAndCorrectionsWithMissingParents() =
        runBlocking {
            insertField(database, "field-1")
            insertSector(database, "s-1", "field-1")
            assertFailsWith<SQLiteConstraintException> {
                dao.insertEntries(
                    entriesEntity("missing-op", EntryDraft("s-1", "field-1", CattleCategory.COW, 1)),
                )
            }
            val operation = operationEntity("op-1", epochDay = 10, sequenceOrder = 1)
            dao.insertOperation(operation)
            assertFailsWith<SQLiteConstraintException> {
                dao.insertEntries(
                    entriesEntity(
                        "op-1",
                        EntryDraft("missing-sector", "field-1", CattleCategory.COW, 1),
                    ),
                )
            }
            val badCorrection =
                operationEntity("op-bad-correction", epochDay = 10, sequenceOrder = 2)
                    .copy(correctsOperationId = "missing-operation")
            assertFailsWith<SQLiteConstraintException> {
                dao.insertOperation(badCorrection)
            }
            assertEquals(0, dao.countEntriesForField("field-1"))
            assertEquals(2L, dao.nextSequenceOrder())
            assertNotNull(dao.findOperation("op-1"))
            assertNull(dao.findOperation("op-bad-correction"))
            assertTrue(dao.sectorCategorySums().first().isEmpty())
        }

    @Test
    fun restrictsDeletingReferencedOperationsAndSectors() =
        runBlocking {
            insertField(database, "field-1")
            insertSector(database, "s-1", "field-1")
            insertOperationWithEntries(
                database,
                operationEntity("op-base", epochDay = 10, sequenceOrder = 1),
                entriesEntity("op-base", EntryDraft("s-1", "field-1", CattleCategory.COW, 4)),
            )
            dao.insertOperation(
                operationEntity("op-correction", epochDay = 10, sequenceOrder = 2)
                    .copy(correctsOperationId = "op-base"),
            )
            val sqlite = database.openHelper.writableDatabase
            withContext(Dispatchers.IO) {
                assertFailsWith<SQLiteConstraintException> {
                    sqlite.execSQL("DELETE FROM livestock_operations WHERE id = ?", arrayOf("op-base"))
                }
                assertFailsWith<SQLiteConstraintException> {
                    sqlite.execSQL("DELETE FROM field_sectors WHERE id = ?", arrayOf("s-1"))
                }
            }
            assertEquals(1, dao.countEntriesForField("field-1"))
            assertNotNull(dao.findOperation("op-base"))
            assertNotNull(dao.findOperation("op-correction"))
            assertEquals(
                listOf(SectorCategorySumRow("s-1", "field-1", CattleCategory.COW.id, 4)),
                dao.sectorCategorySums().first(),
            )
        }

    @Test
    fun aggregatesSectorCategorySumsBaselinesAndHasFieldEntries() =
        runBlocking {
            insertField(database, "field-1")
            insertField(database, "field-2")
            insertField(database, "field-3")
            insertSector(database, "s-1", "field-1")
            insertSector(database, "s-2", "field-1")
            insertSector(database, "s-3", "field-2")
            insertSector(database, "s-4", "field-3")
            seedSumOperations()
            assertFalse(dao.hasFieldEntries("field-4").first())
            assertTrue(dao.hasFieldEntries("field-1").first())
            assertTrue(dao.hasFieldEntries("field-2").first())
            assertFalse(dao.hasFieldEntries("field-3").first())
            insertOperationWithEntries(
                database,
                operationEntity("op-add-zero", epochDay = 3, sequenceOrder = 7),
                entriesEntity("op-add-zero", EntryDraft("s-4", "field-3", CattleCategory.COW, 1)),
            )
            insertOperationWithEntries(
                database,
                operationEntity(
                    "op-remove-zero",
                    epochDay = 4,
                    sequenceOrder = 8,
                    kind = LivestockMovementType.MORTALITY,
                ),
                entriesEntity("op-remove-zero", EntryDraft("s-4", "field-3", CattleCategory.COW, -1)),
            )
            assertTrue(dao.hasFieldEntries("field-3").first())
            assertEquals(
                listOf(
                    SectorCategorySumRow("s-1", "field-1", "terneros", 3),
                    SectorCategorySumRow("s-1", "field-1", "vacas", 6),
                    SectorCategorySumRow("s-2", "field-1", "novillos", 0),
                    SectorCategorySumRow("s-2", "field-1", "vacas", 5),
                    SectorCategorySumRow("s-3", "field-2", "vacas", 7),
                    SectorCategorySumRow("s-4", "field-3", "vacas", 0),
                ),
                dao.sectorCategorySums().first(),
            )
            assertEquals(listOf("s-1", "s-3"), dao.baselineSectorIds().first())
        }

    @Test
    fun historyFiltersByScopeDateRangeAndLimit() =
        runBlocking {
            seedHistoryOperations()
            assertEquals(
                listOf("op-4", "op-2", "op-1", "op-5", "op-3"),
                historyIds(HistoryQuery()),
            )
            assertEquals(listOf("op-4", "op-2"), historyIds(HistoryQuery(limit = 2)))
            assertEquals(listOf("op-2", "op-1"), historyIds(HistoryQuery(sectorId = "s-1")))
            assertEquals(listOf("op-5", "op-3"), historyIds(HistoryQuery(fieldId = "field-2")))
            assertEquals(listOf("op-1", "op-5", "op-3"), historyIds(HistoryQuery(categoryId = "vacas")))
            assertEquals(
                listOf("op-2", "op-1", "op-5"),
                historyIds(HistoryQuery(fromEpoch = 9L, toEpoch = 10L)),
            )
            assertEquals(listOf("op-3"), historyIds(HistoryQuery(toEpoch = 8L)))
            assertEquals(listOf("op-4"), historyIds(HistoryQuery(fromEpoch = 12L)))
            assertEquals(
                listOf("op-2"),
                historyIds(HistoryQuery(fieldId = "field-1", categoryId = "terneros")),
            )
            assertEquals(
                listOf("op-2"),
                historyIds(HistoryQuery(sectorId = "s-1", limit = 1)),
            )
        }

    @Test
    fun entriesBatchDigestAndSequenceStayConsistent() =
        runBlocking {
            insertField(database, "field-1")
            insertSector(database, "s-1", "field-1")
            insertSector(database, "s-2", "field-1")
            assertEquals(1L, dao.nextSequenceOrder())
            val digest = byteArrayOf(1, 2, 3)
            val first = operationEntity("op-1", epochDay = 10, sequenceOrder = 1).copy(payloadDigest = digest)
            insertOperationWithEntries(
                database,
                first,
                entriesEntity(
                    "op-1",
                    EntryDraft("s-1", "field-1", CattleCategory.COW, 5),
                    EntryDraft("s-2", "field-1", CattleCategory.COW, 2),
                ),
            )
            assertEquals(2L, dao.nextSequenceOrder())
            insertOperationWithEntries(
                database,
                operationEntity("op-2", epochDay = 11, sequenceOrder = 2),
                entriesEntity("op-2", EntryDraft("s-1", "field-1", CattleCategory.HEIFER, 3)),
            )
            assertEquals(3L, dao.nextSequenceOrder())
            assertTrue(requireNotNull(dao.operationDigest("op-1")).contentEquals(digest))
            assertNull(dao.operationDigest("missing"))
            val stored = requireNotNull(dao.findOperation("op-1"))
            assertEquals("op-1", stored.id)
            assertEquals(LivestockMovementType.ADDITION.storageKey, stored.kind)
            assertEquals(10L, stored.effectiveOn)
            assertEquals(1L, stored.sequenceOrder)
            assertEquals(
                Instant.parse("2026-12-30T12:00:00.123456789Z"),
                Instant.ofEpochSecond(stored.recordedAtSeconds, stored.recordedAtNanos.toLong()),
            )
            assertNull(stored.observation)
            assertNull(stored.correctsOperationId)
            assertEquals(listOf("op-1:0", "op-1:1"), dao.entriesForOperation("op-1").map { it.id })
            assertTrue(dao.entriesForOperation("missing").isEmpty())
            assertEquals(
                listOf("op-1:0", "op-1:1", "op-2:0"),
                dao.entriesForOperations(listOf("op-1", "op-2")).map { it.id },
            )
            assertEquals(3, dao.countEntriesForField("field-1"))
        }

    @Test
    fun ledgerRowsJoinOperationsAndCountsPerScope() =
        runBlocking {
            insertField(database, "field-1")
            insertField(database, "field-2")
            insertSector(database, "s-1", "field-1")
            insertSector(database, "s-2", "field-1")
            insertSector(database, "s-3", "field-2")
            insertOperationWithEntries(
                database,
                operationEntity("op-1", epochDay = 5, sequenceOrder = 1),
                entriesEntity(
                    "op-1",
                    EntryDraft("s-1", "field-1", CattleCategory.COW, 2),
                    EntryDraft("s-2", "field-1", CattleCategory.COW, 3),
                ),
            )
            insertOperationWithEntries(
                database,
                operationEntity("op-2", epochDay = 4, sequenceOrder = 2),
                entriesEntity("op-2", EntryDraft("s-1", "field-1", CattleCategory.MALE_CALF, 1)),
            )
            val rows = dao.ledgerRowsForSectors(listOf("s-1"))
            assertEquals(listOf("op-2:0", "op-1:0"), rows.map { it.entry.id })
            assertEquals(listOf(4L, 5L), rows.map { it.effectiveOn })
            assertEquals(listOf(2L, 1L), rows.map { it.sequenceOrder })
            assertEquals(
                listOf("op-2:0", "op-1:0", "op-1:1"),
                dao.ledgerRowsForSectors(listOf("s-1", "s-2")).map { it.entry.id },
            )
            assertEquals(3, dao.countEntriesForSectors(listOf("s-1", "s-2")))
            assertEquals(0, dao.countEntriesForSectors(listOf("s-3")))
            assertEquals(3, dao.countEntriesForField("field-1"))
            assertEquals(0, dao.countEntriesForField("field-2"))
        }

    @Test
    fun dailyDeltasAggregateNetMovementWithFilters() =
        runBlocking {
            insertField(database, "field-1")
            insertField(database, "field-2")
            insertSector(database, "s-1", "field-1")
            insertSector(database, "s-2", "field-1")
            insertSector(database, "s-3", "field-2")
            insertOperationWithEntries(
                database,
                operationEntity("op-a", epochDay = 1, sequenceOrder = 1),
                entriesEntity(
                    "op-a",
                    EntryDraft("s-1", "field-1", CattleCategory.COW, 10),
                    EntryDraft("s-2", "field-1", CattleCategory.COW, 5),
                ),
            )
            insertOperationWithEntries(
                database,
                operationEntity("op-b", epochDay = 2, sequenceOrder = 2),
                entriesEntity(
                    "op-b",
                    EntryDraft("s-1", "field-1", CattleCategory.COW, -3),
                    EntryDraft("s-1", "field-1", CattleCategory.MALE_CALF, 2),
                ),
            )
            insertOperationWithEntries(
                database,
                operationEntity("op-c", epochDay = 2, sequenceOrder = 3),
                entriesEntity("op-c", EntryDraft("s-3", "field-2", CattleCategory.COW, 4)),
            )
            insertOperationWithEntries(
                database,
                operationEntity("op-d", epochDay = 3, sequenceOrder = 4),
                entriesEntity("op-d", EntryDraft("s-1", "field-1", CattleCategory.COW, 1)),
            )
            insertOperationWithEntries(
                database,
                operationEntity("op-e", epochDay = 4, sequenceOrder = 5),
                entriesEntity("op-e", EntryDraft("s-1", "field-1", CattleCategory.COW, 99)),
            )
            assertEquals(
                listOf(DailyDeltaRow(1, 15), DailyDeltaRow(2, 3), DailyDeltaRow(3, 1)),
                dao.dailyDeltas(null, null, null, 3L).first(),
            )
            assertEquals(
                listOf(DailyDeltaRow(1, 15), DailyDeltaRow(2, -1), DailyDeltaRow(3, 1)),
                dao.dailyDeltas(null, "field-1", null, 3L).first(),
            )
            assertEquals(
                listOf(DailyDeltaRow(1, 10), DailyDeltaRow(2, -1), DailyDeltaRow(3, 1)),
                dao.dailyDeltas("s-1", null, null, 3L).first(),
            )
            assertEquals(listOf(DailyDeltaRow(2, 4)), dao.dailyDeltas("s-3", null, null, 4L).first())
            assertEquals(
                listOf(DailyDeltaRow(1, 15), DailyDeltaRow(2, 1)),
                dao.dailyDeltas(null, null, "vacas", 2L).first(),
            )
            assertEquals(listOf(DailyDeltaRow(2, 2)), dao.dailyDeltas(null, null, "terneros", 4L).first())
            assertTrue(dao.dailyDeltas(null, null, null, 0L).first().isEmpty())
        }

    private suspend fun seedSumOperations() {
        insertOperationWithEntries(
            database,
            operationEntity("op-1", epochDay = 1, sequenceOrder = 1, kind = LivestockMovementType.INITIAL_LOAD),
            entriesEntity("op-1", EntryDraft("s-1", "field-1", CattleCategory.COW, 10)),
        )
        insertOperationWithEntries(
            database,
            operationEntity("op-2", epochDay = 2, sequenceOrder = 2),
            entriesEntity(
                "op-2",
                EntryDraft("s-1", "field-1", CattleCategory.COW, -4),
                EntryDraft("s-1", "field-1", CattleCategory.MALE_CALF, 3),
            ),
        )
        insertOperationWithEntries(
            database,
            operationEntity("op-3", epochDay = 2, sequenceOrder = 3),
            entriesEntity("op-3", EntryDraft("s-2", "field-1", CattleCategory.COW, 5)),
        )
        insertOperationWithEntries(
            database,
            operationEntity("op-4", epochDay = 2, sequenceOrder = 4, kind = LivestockMovementType.ADJUSTMENT),
            entriesEntity("op-4", EntryDraft("s-2", "field-1", CattleCategory.STEER, 2)),
        )
        insertOperationWithEntries(
            database,
            operationEntity("op-5", epochDay = 3, sequenceOrder = 5, kind = LivestockMovementType.MORTALITY),
            entriesEntity("op-5", EntryDraft("s-2", "field-1", CattleCategory.STEER, -2)),
        )
        insertOperationWithEntries(
            database,
            operationEntity("op-6", epochDay = 3, sequenceOrder = 6, kind = LivestockMovementType.INITIAL_LOAD),
            entriesEntity("op-6", EntryDraft("s-3", "field-2", CattleCategory.COW, 7)),
        )
    }

    private suspend fun seedHistoryOperations() {
        insertField(database, "field-1")
        insertField(database, "field-2")
        insertSector(database, "s-1", "field-1")
        insertSector(database, "s-2", "field-2")
        insertSector(database, "s-3", "field-1")
        insertOperationWithEntries(
            database,
            operationEntity("op-1", epochDay = 10, sequenceOrder = 1),
            entriesEntity("op-1", EntryDraft("s-1", "field-1", CattleCategory.COW, 5)),
        )
        insertOperationWithEntries(
            database,
            operationEntity("op-2", epochDay = 10, sequenceOrder = 2),
            entriesEntity("op-2", EntryDraft("s-1", "field-1", CattleCategory.MALE_CALF, 2)),
        )
        insertOperationWithEntries(
            database,
            operationEntity("op-3", epochDay = 8, sequenceOrder = 3),
            entriesEntity("op-3", EntryDraft("s-2", "field-2", CattleCategory.COW, 4)),
        )
        insertOperationWithEntries(
            database,
            operationEntity("op-4", epochDay = 12, sequenceOrder = 4),
            entriesEntity("op-4", EntryDraft("s-3", "field-1", CattleCategory.STEER, 6)),
        )
        insertOperationWithEntries(
            database,
            operationEntity("op-5", epochDay = 9, sequenceOrder = 5),
            entriesEntity("op-5", EntryDraft("s-2", "field-2", CattleCategory.COW, -1)),
        )
    }

    private suspend fun historyIds(query: HistoryQuery): List<String> =
        dao
            .historyOperations(
                query.sectorId,
                query.fieldId,
                query.categoryId,
                query.fromEpoch,
                query.toEpoch,
                query.limit,
            ).first()
            .map { it.id }

    private fun foreignKeys(
        sqlite: SupportSQLiteDatabase,
        table: String,
    ): Map<String, ForeignKeyTarget> {
        val result = mutableMapOf<String, ForeignKeyTarget>()
        sqlite.query("PRAGMA foreign_key_list(`$table`)").use { cursor ->
            while (cursor.moveToNext()) {
                assertEquals("RESTRICT", cursor.getString(cursor.getColumnIndexOrThrow("on_delete")))
                assertEquals("NO ACTION", cursor.getString(cursor.getColumnIndexOrThrow("on_update")))
                result[cursor.getString(cursor.getColumnIndexOrThrow("from"))] =
                    ForeignKeyTarget(
                        table = cursor.getString(cursor.getColumnIndexOrThrow("table")),
                        to = cursor.getString(cursor.getColumnIndexOrThrow("to")),
                    )
            }
        }
        return result
    }

    private fun indices(
        sqlite: SupportSQLiteDatabase,
        table: String,
    ): Map<String, Boolean> {
        val result = mutableMapOf<String, Boolean>()
        sqlite.query("PRAGMA index_list(`$table`)").use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(cursor.getColumnIndexOrThrow("name"))
                if (!name.startsWith("sqlite_autoindex_")) {
                    result[name] = cursor.getInt(cursor.getColumnIndexOrThrow("unique")) != 0
                }
            }
        }
        return result
    }

    private data class HistoryQuery(
        val sectorId: String? = null,
        val fieldId: String? = null,
        val categoryId: String? = null,
        val fromEpoch: Long? = null,
        val toEpoch: Long? = null,
        val limit: Int = HISTORY_LIMIT,
    )

    private data class ForeignKeyTarget(
        val table: String,
        val to: String,
    )
}
