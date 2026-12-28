package com.joseslavkis.agro.mobile.core.data.fields

import android.database.sqlite.SQLiteException
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveRejection
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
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
import kotlin.test.assertNull
import kotlin.test.fail

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomFieldRepositoryTest {
    private val createdAt = Instant.parse("2026-12-26T12:00:00.123456789Z")
    private val clock = MutableClock(createdAt)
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
    fun emptyDatabaseExposesEmptyQueries() =
        runBlocking {
            val repository = repository(databases.memory())

            assertEquals(emptyList(), repository.fields().first())
            assertNull(repository.field(fieldId("field-1")).first())
            assertEquals(0, repository.count().first())
            assertNull(repository.totalArea().first())
        }

    @Test
    fun createsReadsAndListsAgriculturalLivestockAndMixedFieldsInCreationOrder() =
        runBlocking {
            val repository = repository(databases.memory())

            val agricultural =
                saved(
                    repository.create(
                        fieldId("field-1"),
                        values("Lote Norte", "12,3456", agriculture = true, livestock = false),
                    ),
                )
            clock.now = createdAt.plusNanos(1_000_000_000)
            val livestock =
                saved(
                    repository.create(
                        fieldId("field-2"),
                        values("Puesto Este", "0,0001", agriculture = false, livestock = true),
                    ),
                )
            clock.now = createdAt.plusNanos(2_000_000_000)
            val mixed =
                saved(
                    repository.create(
                        fieldId("field-3"),
                        values("Campo Mixto", "5.5", agriculture = true, livestock = true),
                    ),
                )

            assertEquals(FieldClassification.AGRICULTURAL, agricultural.activities.classification)
            assertEquals(FieldClassification.LIVESTOCK, livestock.activities.classification)
            assertEquals(FieldClassification.MIXED, mixed.activities.classification)
            assertEquals("Lote Norte", agricultural.name.value)
            assertEquals(hectares("12.3456"), agricultural.area)
            assertEquals(createdAt, agricultural.createdAt)
            assertEquals(createdAt, agricultural.modifiedAt)
            assertEquals(listOf(agricultural, livestock, mixed), repository.fields().first())
            assertEquals(livestock, repository.field(livestock.id).first())
            assertEquals(3, repository.count().first())
            assertEquals(hectares("17.8457"), repository.totalArea().first())
        }

    @Test
    fun editUpdatesValuesWhilePreservingIdentityCreationAndListOrder() =
        runBlocking {
            val repository = repository(databases.memory())
            val first =
                saved(
                    repository.create(
                        fieldId("field-1"),
                        values("Primero", "10", agriculture = true, livestock = false),
                    ),
                )
            val originalCreatedAt = first.createdAt
            clock.now = createdAt.plusSeconds(1)
            val second =
                saved(
                    repository.create(
                        fieldId("field-2"),
                        values("Segundo", "2", agriculture = false, livestock = true),
                    ),
                )
            val editedAt = createdAt.plusSeconds(60)
            clock.now = editedAt

            val edited =
                saved(
                    repository.edit(
                        first.id,
                        values("Zzz último", "4,25", agriculture = true, livestock = true),
                    ),
                )

            assertEquals(first.id, edited.id)
            assertEquals(originalCreatedAt, edited.createdAt)
            assertEquals(editedAt, edited.modifiedAt)
            assertEquals("Zzz último", edited.name.value)
            assertEquals(hectares("4.25"), edited.area)
            assertEquals(FieldClassification.MIXED, edited.activities.classification)
            assertEquals(edited, repository.field(first.id).first())
            assertEquals(listOf(edited, second), repository.fields().first())
            assertEquals(2, repository.count().first())
            assertEquals(hectares("6.25"), repository.totalArea().first())
        }

    @Test
    fun createRetryReturnsExistingFieldWithoutChangingStateAndConflictIsRejected() =
        runBlocking {
            val repository = repository(databases.memory())
            val created =
                saved(
                    repository.create(
                        fieldId("field-1"),
                        values("Campo Sur", "10.5", agriculture = true, livestock = false),
                    ),
                )
            clock.now = createdAt.plusSeconds(120)

            val retried =
                saved(
                    repository.create(
                        fieldId("field-1"),
                        values("Campo Sur", "10,50", agriculture = true, livestock = false),
                    ),
                )

            assertEquals(created, retried)
            assertEquals(createdAt, retried.modifiedAt)
            clock.now = createdAt.plusSeconds(300)
            val conflict =
                repository.create(
                    fieldId("field-1"),
                    values("Otro campo", "10.5", agriculture = true, livestock = false),
                )

            assertEquals(FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT), conflict)
            assertEquals(1, repository.count().first())
            assertEquals(created, repository.field(created.id).first())
            assertEquals(listOf(created), repository.fields().first())
        }

    @Test
    fun editRetryIsIdempotentAndMissingFieldIsRejected() =
        runBlocking {
            val repository = repository(databases.memory())
            val created =
                saved(
                    repository.create(
                        fieldId("field-1"),
                        values("Campo Sur", "10.5", agriculture = true, livestock = false),
                    ),
                )
            val editedAt = createdAt.plusSeconds(60)
            clock.now = editedAt
            val edited =
                saved(
                    repository.edit(
                        created.id,
                        values("Campo Norte", "8.25", agriculture = true, livestock = true),
                    ),
                )
            clock.now = createdAt.plusSeconds(120)

            val retried = saved(repository.edit(created.id, values("Campo Norte", "8,25", true, true)))

            assertEquals(edited, retried)
            assertEquals(editedAt, retried.modifiedAt)
            assertEquals(created.id, retried.id)
            assertEquals(created.createdAt, retried.createdAt)
            assertEquals(edited, repository.field(created.id).first())
            val missing =
                repository.edit(
                    fieldId("missing"),
                    values("Fantasma", "1", agriculture = false, livestock = true),
                )

            assertEquals(FieldSaveResult.Rejected(FieldSaveRejection.NOT_FOUND), missing)
            assertEquals(1, repository.count().first())
            assertEquals(listOf(edited), repository.fields().first())
        }

    @Test
    fun observesFlowQueriesReactivelyAfterCreateAndEdit() =
        runBlocking {
            val repository = repository(databases.memory())
            val id = fieldId("field-1")
            val fieldUpdates = Channel<List<Field>>(Channel.UNLIMITED)
            val singleUpdates = Channel<Field?>(Channel.UNLIMITED)
            val countUpdates = Channel<Int>(Channel.UNLIMITED)
            val totalUpdates = Channel<Hectares?>(Channel.UNLIMITED)
            val jobs =
                listOf(
                    launch(Dispatchers.Default) { repository.fields().collect { fieldUpdates.send(it) } },
                    launch(Dispatchers.Default) { repository.field(id).collect { singleUpdates.send(it) } },
                    launch(Dispatchers.Default) { repository.count().collect { countUpdates.send(it) } },
                    launch(Dispatchers.Default) { repository.totalArea().collect { totalUpdates.send(it) } },
                )

            try {
                withTimeout(10_000) {
                    assertEquals(emptyList(), fieldUpdates.receive())
                    assertNull(singleUpdates.receive())
                    assertEquals(0, countUpdates.receive())
                    assertNull(totalUpdates.receive())

                    val created =
                        saved(
                            repository.create(
                                id,
                                values("Campo Sur", "4.25", agriculture = true, livestock = false),
                            ),
                        )
                    assertEquals(listOf(created), fieldUpdates.receive())
                    assertEquals(created, singleUpdates.receive())
                    assertEquals(1, countUpdates.receive())
                    assertEquals(hectares("4.25"), totalUpdates.receive())

                    clock.now = createdAt.plusSeconds(60)
                    val edited =
                        saved(
                            repository.edit(
                                id,
                                values("Campo Norte", "6.5", agriculture = false, livestock = true),
                            ),
                        )
                    assertEquals(listOf(edited), fieldUpdates.receive())
                    assertEquals(edited, singleUpdates.receive())
                    assertEquals(1, countUpdates.receive())
                    assertEquals(hectares("6.5"), totalUpdates.receive())
                }
            } finally {
                jobs.forEach { it.cancelAndJoin() }
            }
        }

    @Test
    fun concurrentCreateAttemptsWithSameIdDoNotDuplicateRecords() =
        runBlocking {
            val repository = repository(databases.memory())
            val requests =
                List(8) {
                    async(Dispatchers.Default) {
                        repository.create(
                            fieldId("field-1"),
                            values("Campo Único", "3.125", agriculture = true, livestock = true),
                        )
                    }
                }

            val results = requests.awaitAll()
            val fields = results.map { assertIs<FieldSaveResult.Saved>(it).field }

            assertEquals(1, fields.distinct().size)
            val created = fields.first()
            assertEquals(createdAt, created.createdAt)
            assertEquals(1, repository.count().first())
            assertEquals(created, repository.field(fieldId("field-1")).first())
            assertEquals(listOf(created), repository.fields().first())
        }

    @Test
    fun failedInsertAndUpdateRollBackWithoutPartialWrites() =
        runBlocking {
            val database = databases.memory()
            val repository = repository(database)
            val sqlite = database.openHelper.writableDatabase
            sqlite.execSQL(
                "CREATE TRIGGER reject_field_insert BEFORE INSERT ON fields " +
                    "BEGIN SELECT RAISE(ABORT, 'reject insert'); END",
            )

            expectSqliteFailure {
                repository.create(
                    fieldId("field-1"),
                    values("Campo", "1", agriculture = true, livestock = false),
                )
            }
            assertEquals(0, repository.count().first())
            assertEquals(emptyList(), repository.fields().first())
            assertNull(repository.totalArea().first())

            sqlite.execSQL("DROP TRIGGER reject_field_insert")
            val created =
                saved(
                    repository.create(
                        fieldId("field-1"),
                        values("Campo", "1", agriculture = true, livestock = false),
                    ),
                )
            sqlite.execSQL(
                "CREATE TRIGGER reject_field_update BEFORE UPDATE ON fields " +
                    "BEGIN SELECT RAISE(ABORT, 'reject update'); END",
            )
            clock.now = createdAt.plusSeconds(60)

            expectSqliteFailure {
                repository.edit(
                    created.id,
                    values("Campo editado", "2", agriculture = false, livestock = true),
                )
            }
            assertEquals(created, repository.field(created.id).first())
            assertEquals(1, repository.count().first())
            assertEquals(created.area, repository.totalArea().first())
        }

    private fun repository(database: AgroDatabase): RoomFieldRepository = RoomFieldRepository(database, clock)

    private fun saved(result: FieldSaveResult): Field = assertIs<FieldSaveResult.Saved>(result).field

    private suspend fun expectSqliteFailure(block: suspend () -> Unit) {
        try {
            block()
        } catch (_: SQLiteException) {
            return
        }
        fail("Expected SQLiteException")
    }
}
