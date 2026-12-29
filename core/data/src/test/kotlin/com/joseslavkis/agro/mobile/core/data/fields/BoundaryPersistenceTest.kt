package com.joseslavkis.agro.mobile.core.data.fields

import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveRejection
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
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
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BoundaryPersistenceTest {
    private val createdAt = Instant.parse("2026-12-28T12:00:00Z")
    private val clock = MutableClock(createdAt)
    private val boundary = boundary(4)
    private val triangle = boundary(3)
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
    fun persistsBoundaryAndPreservesDeclaredAreaAcrossManualEditAndReopen() =
        runBlocking {
            val name = "agro-boundary-reopen.db"
            val database = databases.file(name)
            val first = RoomFieldRepository(database, clock)
            val created =
                assertIs<FieldSaveResult.Saved>(
                    first.create(
                        fieldId("field-1"),
                        values("Campo Sur", "90", agriculture = true, livestock = false),
                        boundary,
                    ),
                ).field
            assertEquals(boundary, created.boundary)
            assertEquals(hectares("90"), created.area)

            clock.now = createdAt.plusSeconds(60)
            val edited =
                assertIs<FieldSaveResult.Saved>(
                    first.edit(
                        created.id,
                        values("Campo Sur editado", "87.42", agriculture = true, livestock = false),
                    ),
                ).field
            assertEquals(edited.boundary, boundary)
            assertEquals(hectares("87.42"), edited.area)
            assertEquals(created.createdAt, edited.createdAt)
            databases.close(database)

            val reopened = RoomFieldRepository(databases.file(name), clock)
            assertEquals(edited, reopened.field(created.id).first())
            assertEquals(boundary, reopened.field(created.id).first()?.boundary)
        }

    @Test
    @Suppress("LongMethod")
    fun editsValuesAndBoundaryTogetherWithoutOverwritingDeclaredAreaOrNoOpTimes() =
        runBlocking {
            val name = "agro-boundary-edit.db"
            val database = databases.file(name)
            val repository = RoomFieldRepository(database, clock)
            val created =
                assertIs<FieldSaveResult.Saved>(
                    repository.create(
                        fieldId("field-1"),
                        values("Campo Sur", "90", agriculture = true, livestock = false),
                        boundary,
                    ),
                ).field
            val changedValues = values("Campo Sur editado", "87.42", agriculture = true, livestock = false)
            clock.now = createdAt.plusSeconds(60)
            val edited =
                assertIs<FieldSaveResult.Saved>(
                    repository.editWithBoundary(created.id, changedValues, triangle),
                ).field
            assertEquals(created.id, edited.id)
            assertEquals(created.createdAt, edited.createdAt)
            assertEquals(createdAt.plusSeconds(60), edited.modifiedAt)
            assertEquals(triangle, edited.boundary)
            assertEquals(changedValues.area, edited.area)
            val retried =
                assertIs<FieldSaveResult.Saved>(
                    repository.editWithBoundary(created.id, changedValues, triangle),
                ).field
            assertEquals(edited, retried)

            clock.now = createdAt.plusSeconds(180)
            val cleared =
                assertIs<FieldSaveResult.Saved>(
                    repository.editWithBoundary(created.id, changedValues, null),
                ).field
            assertNull(cleared.boundary)
            assertEquals(changedValues.area, cleared.area)
            assertEquals(created.createdAt, cleared.createdAt)
            assertEquals(createdAt.plusSeconds(180), cleared.modifiedAt)
            val clearedAgain =
                assertIs<FieldSaveResult.Saved>(
                    repository.editWithBoundary(created.id, changedValues, null),
                ).field
            assertEquals(cleared, clearedAgain)

            clock.now = createdAt.plusSeconds(240)
            val boundaryOnly =
                assertIs<FieldSaveResult.Saved>(
                    repository.editWithBoundary(created.id, changedValues, boundary),
                ).field
            assertEquals(changedValues.area, boundaryOnly.area)
            assertEquals(boundary, boundaryOnly.boundary)
            assertEquals(createdAt.plusSeconds(240), boundaryOnly.modifiedAt)
            val boundaryRetry =
                assertIs<FieldSaveResult.Saved>(
                    repository.editWithBoundary(created.id, changedValues, boundary),
                ).field
            assertEquals(boundaryOnly, boundaryRetry)
            val notFound = FieldSaveResult.Rejected(FieldSaveRejection.NOT_FOUND)
            assertEquals(notFound, repository.editWithBoundary(fieldId("missing"), changedValues, boundary))
            databases.close(database)

            val reopened = RoomFieldRepository(databases.file(name), clock)
            assertEquals(boundaryOnly, reopened.field(created.id).first())
        }

    @Test
    fun replacesClearsAndRejectsMissingBoundary() =
        runBlocking {
            val repository = RoomFieldRepository(databases.memory(), clock)
            val created =
                assertIs<FieldSaveResult.Saved>(
                    repository.create(
                        fieldId("field-1"),
                        values("Campo Sur", "90", agriculture = true, livestock = false),
                        boundary,
                    ),
                ).field
            clock.now = createdAt.plusSeconds(120)
            val replaced = assertIs<FieldSaveResult.Saved>(repository.setBoundary(created.id, triangle)).field
            assertEquals(triangle, replaced.boundary)
            assertEquals(created.area, replaced.area)
            clock.now = createdAt.plusSeconds(180)
            val cleared = assertIs<FieldSaveResult.Saved>(repository.clearBoundary(created.id)).field
            assertNull(cleared.boundary)
            assertEquals(created.area, cleared.area)
            assertEquals(created.createdAt, cleared.createdAt)
            val notFound = FieldSaveResult.Rejected(FieldSaveRejection.NOT_FOUND)
            assertEquals(notFound, repository.setBoundary(fieldId("missing"), boundary))
            assertEquals(notFound, repository.clearBoundary(fieldId("missing")))
        }

    private fun boundary(vertices: Int): FieldBoundary =
        requireNotNull(
            FieldBoundary.create(
                listOf(
                    GeoPoint(-37.82, -58.28),
                    GeoPoint(-37.82, -58.27),
                    GeoPoint(-37.81, -58.27),
                    GeoPoint(-37.81, -58.28),
                ).take(vertices),
            ),
        )
}
