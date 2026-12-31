package com.joseslavkis.agro.mobile.core.data.fields

import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveRejection
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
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
class SectorCompatibilityGuardTest {
    private val createdAt = Instant.parse("2026-12-30T12:00:00.123456789Z")
    private val clock = MutableClock(createdAt)
    private val fieldBoundary: FieldBoundary =
        boundary(-58.28, -58.27, -37.82, -37.81)
    private val eastBoundary: FieldBoundary = boundary(-58.276, -58.27, -37.82, -37.81)
    private val largerBoundary: FieldBoundary = boundary(-58.29, -58.26, -37.83, -37.80)
    private val westHalf: SectorGeometry = geometry(-58.28, -58.275, -37.82, -37.81)
    private lateinit var databases: TestDatabases
    private lateinit var database: AgroDatabase
    private lateinit var fields: RoomFieldRepository

    @BeforeTest
    fun setUp() {
        databases = TestDatabases(RuntimeEnvironment.getApplication())
        database = databases.memory()
        fields = RoomFieldRepository(database, clock)
    }

    @AfterTest
    fun tearDown() {
        databases.close()
    }

    @Test
    @Suppress("LongMethod")
    fun fieldChangesRejectStoredSectorIncompatibilityAndAllowCompatibleEdits() =
        runBlocking {
            val field =
                assertIs<FieldSaveResult.Saved>(
                    fields.create(
                        fieldId("field-1"),
                        values("Campo field-1", "90", agriculture = true, livestock = false),
                        fieldBoundary,
                    ),
                ).field
            database
                .fieldSectorDao()
                .insert(
                    FieldSectorEntity(
                        id = "s-1",
                        fieldId = field.id.value,
                        classification = "AGRICULTURAL",
                        name = null,
                        geometryGeoJson = SectorGeometryGeoJson.encode(westHalf),
                        createdAtSeconds = createdAt.epochSecond,
                        createdAtNanos = createdAt.nano,
                        modifiedAtSeconds = createdAt.epochSecond,
                        modifiedAtNanos = createdAt.nano,
                    ),
                )
            clock.now = createdAt.plusSeconds(60)
            val incompatible = values("Campo field-1", "90", agriculture = false, livestock = true)
            assertEquals(
                FieldSaveResult.Rejected(FieldSaveRejection.INCOMPATIBLE_SECTORS),
                fields.edit(field.id, incompatible),
            )
            assertEquals(
                FieldSaveResult.Rejected(FieldSaveRejection.INCOMPATIBLE_SECTORS),
                fields.setBoundary(field.id, eastBoundary),
            )
            assertEquals(
                FieldSaveResult.Rejected(FieldSaveRejection.INCOMPATIBLE_SECTORS),
                fields.clearBoundary(field.id),
            )
            assertEquals(
                FieldSaveResult.Rejected(FieldSaveRejection.INCOMPATIBLE_SECTORS),
                fields.editWithBoundary(field.id, values("Campo field-1", "90", true, false), eastBoundary),
            )
            assertEquals(
                FieldSaveResult.Rejected(FieldSaveRejection.INCOMPATIBLE_SECTORS),
                fields.editWithBoundary(field.id, values("Campo field-1", "90", true, false), null),
            )
            assertEquals(field, fields.field(field.id).first())
            assertEquals(1, database.fieldSectorDao().findForField(field.id.value).size)

            clock.now = createdAt.plusSeconds(120)
            val renamed =
                assertIs<FieldSaveResult.Saved>(
                    fields.edit(field.id, values("Campo editado", "80", agriculture = true, livestock = false)),
                ).field
            clock.now = createdAt.plusSeconds(180)
            val expanded =
                assertIs<FieldSaveResult.Saved>(
                    fields.edit(renamed.id, values("Campo editado", "80", agriculture = true, livestock = true)),
                ).field
            assertEquals(activities(true, true), expanded.activities)
            clock.now = createdAt.plusSeconds(240)
            val rebounded =
                assertIs<FieldSaveResult.Saved>(fields.setBoundary(expanded.id, largerBoundary)).field
            assertEquals(largerBoundary, rebounded.boundary)
            assertEquals(1, database.fieldSectorDao().findForField(field.id.value).size)

            assertEquals(1, database.fieldSectorDao().delete("s-1"))
            clock.now = createdAt.plusSeconds(300)
            val cleared = assertIs<FieldSaveResult.Saved>(fields.clearBoundary(field.id)).field
            assertNull(cleared.boundary)
        }

    private fun geometry(
        longitudeMin: Double,
        longitudeMax: Double,
        latitudeMin: Double,
        latitudeMax: Double,
    ): SectorGeometry =
        requireNotNull(
            SectorGeometry.create(
                listOf(
                    SectorPolygon(
                        listOf(
                            GeoPoint(latitudeMin, longitudeMin),
                            GeoPoint(latitudeMin, longitudeMax),
                            GeoPoint(latitudeMax, longitudeMax),
                            GeoPoint(latitudeMax, longitudeMin),
                        ),
                    ),
                ),
            ),
        )

    private fun boundary(
        longitudeMin: Double,
        longitudeMax: Double,
        latitudeMin: Double,
        latitudeMax: Double,
    ): FieldBoundary =
        requireNotNull(
            FieldBoundary.create(
                listOf(
                    GeoPoint(latitudeMin, longitudeMin),
                    GeoPoint(latitudeMin, longitudeMax),
                    GeoPoint(latitudeMax, longitudeMax),
                    GeoPoint(latitudeMax, longitudeMin),
                ),
            ),
        )
}
