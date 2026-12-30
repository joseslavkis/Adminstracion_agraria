package com.joseslavkis.agro.mobile.core.data.rainfall

import android.database.sqlite.SQLiteConstraintException
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.fields.MutableClock
import com.joseslavkis.agro.mobile.core.data.fields.RoomFieldRepository
import com.joseslavkis.agro.mobile.core.data.fields.TestDatabases
import com.joseslavkis.agro.mobile.core.data.fields.fieldId
import com.joseslavkis.agro.mobile.core.data.fields.values
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallAmount
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallBatch
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallGranularity
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRange
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallValues
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallWriteResult
import com.joseslavkis.agro.mobile.core.domain.rainfall.summarizeRainfall
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomRainfallRepositoryTest {
    private val a = fieldId("A")
    private val b = fieldId("B")
    private val c = fieldId("C")
    private val day = LocalDate.of(2026, 12, 29)
    private val range = RainfallRange(day, day)
    private val clock = MutableClock(Instant.parse("2026-12-29T14:00:00.123456789Z"))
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
    fun commonRainfallCreatesOneRowPerSelectedFieldAndReplaysAfterReopen() =
        runBlocking {
            val name = "rainfall-reopen.db"
            val database = databases.file(name)
            createFields(database, listOf(a, b, c))
            val store = repository(database)
            val operation = RainfallBatch("shared", setOf(a, b), measurement(on = day, amount = "24,5"))
            assertEquals(RainfallWriteResult.SAVED, store.record(operation))
            val saved = store.readings(null, range).first()
            assertEquals(setOf(a, b), saved.map { it.fieldId }.toSet())
            assertEquals(2, saved.size)
            assertTrue(saved.all { it.amount.tenths == 245L })
            assertTrue(saved.all { it.createdAt == clock.now && it.modifiedAt == clock.now })
            databases.close(database)

            val restarted = repository(databases.file(name))
            assertEquals(RainfallWriteResult.SAVED, restarted.record(operation))
            assertEquals(saved, restarted.readings(null, range).first())
            assertTrue(restarted.readings(emptySet(), range).first().isEmpty())
            assertTrue(restarted.delete(saved.first().id))
            assertNull(restarted.find(saved.first().id))
            assertEquals(RainfallWriteResult.SAVED, restarted.record(operation))
            assertEquals(listOf(saved.last()), restarted.readings(null, range).first())
        }

    @Test
    fun changedRetryPayloadDoesNotReportSuccess() =
        runBlocking {
            val database = databases.memory()
            createFields(database, listOf(a, b))
            val store = repository(database)
            val original = RainfallBatch("draft", setOf(a), measurement(day, "12,5"))
            assertEquals(RainfallWriteResult.SAVED, store.record(original))
            val around = RainfallRange(day.minusDays(1), day.plusDays(1))
            val before = store.readings(null, around).first()
            val conflicts =
                listOf(
                    RainfallBatch("draft", setOf(a), measurement(day, "17")),
                    RainfallBatch("draft", setOf(a), measurement(day.minusDays(1), "12,5")),
                    RainfallBatch("draft", setOf(a), measurement(day, "12,5", "Corrección")),
                    RainfallBatch("draft", setOf(a, b), measurement(day, "12,5")),
                    RainfallBatch("draft", setOf(a), measurement(day.plusDays(1), "12,5")),
                )
            conflicts.forEach { changed ->
                assertEquals(RainfallWriteResult.OPERATION_CONFLICT, store.record(changed))
                assertEquals(before, store.readings(null, around).first())
            }
            assertEquals(RainfallWriteResult.SAVED, store.record(original))
            assertEquals(before, store.readings(null, range).first())
        }

    @Test
    fun validatedBatchPreservesItsSelectionWhenDraftChanges() =
        runBlocking {
            val database = databases.memory()
            createFields(database, listOf(a, b, c))
            val store = repository(database)
            val selected = linkedSetOf(a, b)
            val operation = RainfallBatch("snapshot", selected, measurement(day, "0"))
            selected.clear()

            assertEquals(RainfallWriteResult.SAVED, store.record(operation))
            val saved = store.readings(null, range).first()
            assertEquals(2, saved.size)
            assertEquals(setOf(a, b), saved.map { it.fieldId }.toSet())
            assertTrue(saved.all { it.amount.tenths == 0L })
            assertEquals(
                RainfallWriteResult.SAVED,
                store.record(RainfallBatch("snapshot", linkedSetOf(b, a), measurement(day, "0,0"))),
            )
            selected.add(c)
            assertEquals(RainfallWriteResult.SAVED, store.record(operation))
            assertEquals(saved, store.readings(null, range).first())
        }

    @Test
    fun missingForeignKeyRollsBackTheBatchAndItsRetryMarker() =
        runBlocking {
            val database = databases.memory()
            createFields(database, listOf(a))
            val store = repository(database)
            val operation = RainfallBatch("retry", linkedSetOf(a, b), measurement(on = day, amount = "5"))
            assertFailsWith<SQLiteConstraintException> { store.record(operation) }
            assertTrue(store.readings(null, range).first().isEmpty())
            createFields(database, listOf(b))
            assertEquals(RainfallWriteResult.SAVED, store.record(operation))
            assertEquals(
                setOf(a, b),
                store
                    .readings(null, range)
                    .first()
                    .map { it.fieldId }
                    .toSet(),
            )
        }

    @Test
    fun independentReadingsShareTheDayAndEditingAndDeletingAffectOnlyTheTarget() =
        runBlocking {
            val database = databases.memory()
            createFields(database, listOf(a, b))
            val store = repository(database)
            store.record(RainfallBatch("first", setOf(a, b), measurement(on = day, amount = "10,5")))
            store.record(RainfallBatch("second", setOf(a), measurement(on = day, amount = "12,5")))
            store.record(RainfallBatch("earlier", setOf(a), measurement(on = day.minusDays(1), amount = "8")))
            val records = store.readings(setOf(a), range).first()
            assertEquals(2, records.size)
            val summary = summarizeRainfall(listOf(a), range, records, RainfallGranularity.DAY).single()
            assertEquals(230.toBigInteger(), summary.totalTenths)

            val first = records.single { it.amount.tenths == 105L }
            val otherField = store.readings(setOf(b), range).first().single()
            clock.now = clock.now.plusSeconds(1)
            val correction = measurement(on = day, amount = "0", notes = "Sin lluvia")
            assertEquals(RainfallWriteResult.SAVED, store.edit(first.id, correction))
            val changed = requireNotNull(store.find(first.id))
            assertEquals(first.createdAt, changed.createdAt)
            assertEquals(clock.now, changed.modifiedAt)
            assertEquals("Sin lluvia", changed.notes)
            assertEquals(0L, changed.amount.tenths)
            assertEquals(otherField, store.find(otherField.id))
            assertTrue(store.delete(first.id))
            assertNull(store.find(first.id))
            assertEquals(
                125L,
                store
                    .readings(setOf(a), range)
                    .first()
                    .single()
                    .amount.tenths,
            )
        }

    @Test
    fun futureBusinessDateIsRejectedForBothCreateAndEdit() =
        runBlocking {
            val database = databases.memory()
            createFields(database, listOf(a))
            val store = repository(database)
            val future = measurement(on = day.plusDays(1), amount = "3")
            assertEquals(RainfallWriteResult.FUTURE_DAY, store.record(RainfallBatch("future", setOf(a), future)))
            assertTrue(store.readings(null, RainfallRange(day, future.on)).first().isEmpty())
            store.record(RainfallBatch("valid", setOf(a), measurement(on = day, amount = "1")))
            val current = store.readings(setOf(a), range).first().single()
            assertEquals(RainfallWriteResult.FUTURE_DAY, store.edit(current.id, future))
            assertEquals(current, store.find(current.id))
        }

    private fun repository(database: AgroDatabase) = RoomRainfallRepository(database, clock) { day }

    private suspend fun createFields(
        database: AgroDatabase,
        ids: List<FieldId>,
    ) {
        val fields = RoomFieldRepository(database, clock)
        ids.forEach { id -> assertIs<FieldSaveResult.Saved>(fields.create(id, values(id.value, "60", true, false))) }
    }

    private fun measurement(
        on: LocalDate,
        amount: String,
        notes: String? = null,
    ) = RainfallValues(on, requireNotNull(RainfallAmount.parse(amount)), notes)
}
