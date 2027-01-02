package com.joseslavkis.agro.mobile.core.data.fields

import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.livestock.RoomLivestockRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveRejection
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.WholeFieldPerimeterAdjustment
import com.joseslavkis.agro.mobile.core.domain.fields.matchesGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.wholeFieldPerimeterAdjustment
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleOperationId
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockCommand
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockDensity
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockWriteResult
import com.joseslavkis.agro.mobile.core.domain.livestock.WholeFieldLivestockLocation
import com.joseslavkis.agro.mobile.core.domain.livestock.summarizeLivestockScope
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
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    @Test
    @Suppress("LongMethod")
    fun consentedWholeFieldAdjustmentPreservesIdentityHistoryStockAndDensity() =
        runBlocking {
            val name = "whole-field-adjust.db"
            val database = databases.file(name)
            val fields = RoomFieldRepository(database, clock)
            val sectors = RoomSectorRepository(database, clock)
            val day = LocalDate.of(2027, 1, 2)
            val livestock = RoomLivestockRepository(database, clock) { day }
            val field =
                assertIs<FieldSaveResult.Saved>(
                    fields.create(
                        fieldId("field-1"),
                        values("Campo Ganadero", "90", agriculture = false, livestock = true),
                        fieldBoundary,
                    ),
                ).field
            val location =
                WholeFieldLivestockLocation(
                    field.id,
                    fieldBoundary,
                    assertNotNull(SectorName.parse("Campo completo")),
                )
            val load =
                LivestockCommand.InitialLoad(
                    assertNotNull(CattleOperationId.parse("op-load")),
                    day,
                    assertNotNull(SectorId.parse("whole")),
                    CattleCategory.entries.associateWith { if (it == CattleCategory.COW) 10L else 0L },
                )
            assertIs<LivestockWriteResult.Saved>(livestock.recordWithWholeField(load, location))
            val sectorBefore = sectors.sectors(field.id).first().single()
            assertEquals(SectorId.parse("whole"), sectorBefore.id)
            assertEquals(SectorName.parse("Campo completo"), sectorBefore.name)
            assertEquals(SectorClassification.LIVESTOCK, sectorBefore.classification)
            assertTrue(sectorBefore.wholeField)
            val historyBefore = livestock.history().first()
            val stockBefore = livestock.sectorStock().first()

            clock.now = createdAt.plusSeconds(30)
            assertEquals(
                FieldSaveResult.Rejected(FieldSaveRejection.INCOMPATIBLE_SECTORS),
                fields.setBoundary(field.id, eastBoundary),
            )
            assertEquals(field, fields.field(field.id).first())
            assertEquals(listOf(sectorBefore), sectors.sectors(field.id).first())

            val current = assertNotNull(fields.field(field.id).first())
            val adjustment =
                assertNotNull(
                    wholeFieldPerimeterAdjustment(
                        current,
                        current.copy(boundary = eastBoundary),
                        sectors.sectors(field.id).first(),
                    ),
                )
            assertEquals(sectorBefore.id, adjustment.sectorId)
            assertEquals(fieldBoundary, adjustment.expectedBoundary)
            assertEquals(eastBoundary, adjustment.boundary)

            clock.now = createdAt.plusSeconds(120)
            val adjusted =
                assertIs<FieldSaveResult.Saved>(fields.setBoundaryWithWholeField(field.id, adjustment)).field
            assertEquals(field.id, adjusted.id)
            assertEquals(field.createdAt, adjusted.createdAt)
            assertEquals(createdAt.plusSeconds(120), adjusted.modifiedAt)
            assertEquals(eastBoundary, adjusted.boundary)
            assertEquals(field.area, adjusted.area)
            val sectorAfter = sectors.sectors(field.id).first().single()
            assertEquals(sectorBefore.id, sectorAfter.id)
            assertEquals(sectorBefore.createdAt, sectorAfter.createdAt)
            assertEquals(createdAt.plusSeconds(120), sectorAfter.modifiedAt)
            assertEquals(sectorBefore.name, sectorAfter.name)
            assertEquals(SectorClassification.LIVESTOCK, sectorAfter.classification)
            assertEquals(sectorBefore.fieldId, sectorAfter.fieldId)
            assertTrue(sectorAfter.wholeField)
            assertFalse(sectorAfter.archived)
            assertTrue(eastBoundary.matchesGeometry(sectorAfter.geometry))
            assertEquals(adjustment.geometry, sectorAfter.geometry)
            assertEquals(historyBefore, livestock.history().first())
            assertEquals(stockBefore, livestock.sectorStock().first())
            val summary =
                summarizeLivestockScope(sectors.sectors(field.id).first(), livestock.sectorStock().first())
            assertEquals(10L, summary.head)
            assertEquals(sectorAfter.areaSquareMeters, summary.areaSquareMeters)
            assertEquals(
                LivestockDensity.Available(10L * 10_000.0 / sectorAfter.areaSquareMeters),
                summary.density,
            )

            clock.now = createdAt.plusSeconds(300)
            val replayed =
                assertIs<FieldSaveResult.Saved>(fields.setBoundaryWithWholeField(field.id, adjustment)).field
            assertEquals(adjusted, replayed)
            assertEquals(sectorAfter, sectors.sectors(field.id).first().single())
            databases.close(database)

            val reopened = databases.file(name)
            assertEquals(adjusted, RoomFieldRepository(reopened, clock).field(field.id).first())
            assertEquals(listOf(sectorAfter), RoomSectorRepository(reopened, clock).sectors(field.id).first())
            val reopenedLivestock = RoomLivestockRepository(reopened, clock) { day }
            assertEquals(historyBefore, reopenedLivestock.history().first())
            assertEquals(stockBefore, reopenedLivestock.sectorStock().first())
        }

    @Test
    fun consentedWholeFieldEditWithBoundaryUpdatesValuesAndSectorAtomically() =
        runBlocking {
            val database = databases.memory()
            val fields = RoomFieldRepository(database, clock)
            val sectors = RoomSectorRepository(database, clock)
            val field = livestockField(fields, "field-1")
            val whole = createWholeFieldSector(sectors, field.id, "whole")
            val newValues = values("Campo Ganadero ajustado", "80", agriculture = false, livestock = true)
            val current = assertNotNull(fields.field(field.id).first())
            val proposed =
                current
                    .edited(newValues, createdAt.plusSeconds(60))
                    .withBoundary(eastBoundary, createdAt.plusSeconds(60))
            val adjustment =
                assertNotNull(wholeFieldPerimeterAdjustment(current, proposed, sectors.sectors(field.id).first()))
            assertEquals(
                FieldSaveResult.Rejected(FieldSaveRejection.INCOMPATIBLE_SECTORS),
                fields.editWithBoundary(field.id, newValues, eastBoundary),
            )
            clock.now = createdAt.plusSeconds(120)
            val edited =
                assertIs<FieldSaveResult.Saved>(
                    fields.editWithBoundaryAndWholeField(field.id, newValues, adjustment),
                ).field
            assertEquals(field.id, edited.id)
            assertEquals(field.createdAt, edited.createdAt)
            assertEquals(createdAt.plusSeconds(120), edited.modifiedAt)
            assertEquals(newValues.name, edited.name)
            assertEquals(newValues.area, edited.area)
            assertEquals(eastBoundary, edited.boundary)
            val sector = sectors.sectors(field.id).first().single()
            assertEquals(whole.id, sector.id)
            assertEquals(whole.createdAt, sector.createdAt)
            assertEquals(createdAt.plusSeconds(120), sector.modifiedAt)
            assertEquals(whole.name, sector.name)
            assertEquals(SectorClassification.LIVESTOCK, sector.classification)
            assertTrue(sector.wholeField)
            assertTrue(eastBoundary.matchesGeometry(sector.geometry))
            clock.now = createdAt.plusSeconds(300)
            val replayed =
                assertIs<FieldSaveResult.Saved>(
                    fields.editWithBoundaryAndWholeField(field.id, newValues, adjustment),
                ).field
            assertEquals(edited, replayed)
            assertEquals(sector, sectors.sectors(field.id).first().single())
        }

    @Test
    fun manualCoincidentSectorIsNeverAdjustedByConsent() =
        runBlocking {
            val database = databases.memory()
            val fields = RoomFieldRepository(database, clock)
            val sectors = RoomSectorRepository(database, clock)
            val field = livestockField(fields, "field-1")
            val manual =
                assertIs<SectorSaveResult.Saved>(
                    sectors.create(
                        field.id,
                        sector(
                            "manual",
                            field.id,
                            SectorClassification.LIVESTOCK,
                            geometry(-58.28, -58.27, -37.82, -37.81),
                            "Manual",
                        ),
                    ),
                ).sectors.single()
            assertFalse(manual.wholeField)
            val current = assertNotNull(fields.field(field.id).first())
            assertNull(
                wholeFieldPerimeterAdjustment(
                    current,
                    current.copy(boundary = eastBoundary),
                    sectors.sectors(field.id).first(),
                ),
            )
            assertEquals(
                FieldSaveResult.Rejected(FieldSaveRejection.INCOMPATIBLE_SECTORS),
                fields.setBoundary(field.id, eastBoundary),
            )
            val fabricated =
                WholeFieldPerimeterAdjustment(
                    manual.id,
                    fieldBoundary,
                    eastBoundary,
                    geometry(-58.276, -58.27, -37.82, -37.81),
                )
            clock.now = createdAt.plusSeconds(120)
            assertEquals(
                FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT),
                fields.setBoundaryWithWholeField(field.id, fabricated),
            )
            assertEquals(field, fields.field(field.id).first())
            assertEquals(listOf(manual), sectors.sectors(field.id).first())
        }

    @Test
    @Suppress("LongMethod")
    fun stalePremiseAndOtherConflictsBlockBothChangesWithoutWrites() =
        runBlocking {
            val database = databases.memory()
            val fields = RoomFieldRepository(database, clock)
            val sectors = RoomSectorRepository(database, clock)
            val first = livestockField(fields, "field-1")
            createWholeFieldSector(sectors, first.id, "whole")
            val adjustment =
                assertNotNull(
                    wholeFieldPerimeterAdjustment(
                        assertNotNull(fields.field(first.id).first()),
                        assertNotNull(fields.field(first.id).first()).copy(boundary = eastBoundary),
                        sectors.sectors(first.id).first(),
                    ),
                )
            val originalSector = sectors.sectors(first.id).first().single()
            val conflictingValues = values("Campo", "90", agriculture = true, livestock = false)
            clock.now = createdAt.plusSeconds(30)
            assertEquals(
                FieldSaveResult.Rejected(FieldSaveRejection.INCOMPATIBLE_SECTORS),
                fields.editWithBoundaryAndWholeField(first.id, conflictingValues, adjustment),
            )
            assertEquals(first, fields.field(first.id).first())
            assertEquals(listOf(originalSector), sectors.sectors(first.id).first())

            clock.now = createdAt.plusSeconds(60)
            val moved = assertIs<FieldSaveResult.Saved>(fields.setBoundary(first.id, largerBoundary)).field
            val sectorAfterMove = sectors.sectors(first.id).first().single()
            clock.now = createdAt.plusSeconds(90)
            assertEquals(
                FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT),
                fields.setBoundaryWithWholeField(first.id, adjustment),
            )
            assertEquals(
                FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT),
                fields.editWithBoundaryAndWholeField(first.id, values("Campo", "90", false, true), adjustment),
            )
            assertEquals(moved, fields.field(first.id).first())
            assertEquals(listOf(sectorAfterMove), sectors.sectors(first.id).first())

            val second = livestockField(fields, "field-2")
            val secondWhole = createWholeFieldSector(sectors, second.id, "whole-2")
            val secondField = assertNotNull(fields.field(second.id).first())
            val secondAdjustment =
                assertNotNull(
                    wholeFieldPerimeterAdjustment(
                        secondField,
                        secondField.copy(boundary = eastBoundary),
                        sectors.sectors(second.id).first(),
                    ),
                )
            database
                .fieldSectorDao()
                .insert(
                    FieldSectorEntity(
                        id = "other",
                        fieldId = second.id.value,
                        classification = "LIVESTOCK",
                        name = "Otro",
                        geometryGeoJson =
                            SectorGeometryGeoJson.encode(geometry(-58.28, -58.277, -37.82, -37.81)),
                        createdAtSeconds = createdAt.epochSecond,
                        createdAtNanos = createdAt.nano,
                        modifiedAtSeconds = createdAt.epochSecond,
                        modifiedAtNanos = createdAt.nano,
                    ),
                )
            val secondSectorsBefore = sectors.sectors(second.id).first()
            clock.now = createdAt.plusSeconds(120)
            assertEquals(
                FieldSaveResult.Rejected(FieldSaveRejection.INCOMPATIBLE_SECTORS),
                fields.setBoundaryWithWholeField(second.id, secondAdjustment),
            )
            assertEquals(secondField, fields.field(second.id).first())
            assertEquals(secondSectorsBefore, sectors.sectors(second.id).first())
            assertEquals(
                SectorClassification.LIVESTOCK,
                secondSectorsBefore.single { it.id == secondWhole.id }.classification,
            )
        }

    private suspend fun livestockField(
        fields: RoomFieldRepository,
        id: String,
    ) = assertIs<FieldSaveResult.Saved>(
        fields.create(
            fieldId(id),
            values("Campo $id", "90", agriculture = false, livestock = true),
            fieldBoundary,
        ),
    ).field

    private suspend fun createWholeFieldSector(
        sectors: SectorRepository,
        fieldId: FieldId,
        id: String,
    ): FieldSector =
        assertIs<SectorSaveResult.Saved>(
            sectors.create(
                fieldId,
                sector(
                    id,
                    fieldId,
                    SectorClassification.LIVESTOCK,
                    geometry(-58.28, -58.27, -37.82, -37.81),
                    "Campo completo",
                    wholeField = true,
                ),
            ),
        ).sectors.single { it.id == sectorId(id) }

    @Suppress("LongParameterList")
    private fun sector(
        id: String,
        owner: FieldId,
        classification: SectorClassification,
        geometry: SectorGeometry,
        name: String? = null,
        wholeField: Boolean = false,
    ): FieldSector =
        FieldSector(
            id = sectorId(id),
            fieldId = owner,
            classification = classification,
            name = name?.let { assertNotNull(SectorName.parse(it)) },
            geometry = geometry,
            createdAt = createdAt,
            modifiedAt = createdAt,
            wholeField = wholeField,
        )

    private fun sectorId(raw: String): SectorId = assertNotNull(SectorId.parse(raw))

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
