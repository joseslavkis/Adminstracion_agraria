package com.joseslavkis.agro.mobile.core.data.fields

import android.database.sqlite.SQLiteConstraintException
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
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
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomSectorRepositoryTest {
    private val createdAt = Instant.parse("2026-12-30T12:00:00.123456789Z")
    private val clock = MutableClock(createdAt)
    private val square =
        listOf(
            GeoPoint(-37.82, -58.28),
            GeoPoint(-37.82, -58.27),
            GeoPoint(-37.81, -58.27),
            GeoPoint(-37.81, -58.28),
        )
    private val fieldBoundary: FieldBoundary = requireNotNull(FieldBoundary.create(square))
    private val westHalf: SectorGeometry = geometry(-58.28, -58.275)
    private val eastHalf: SectorGeometry = geometry(-58.275, -58.27)
    private val inset: SectorGeometry = geometry(-58.278, -58.277, -37.818, -37.817)
    private val outside: SectorGeometry = geometry(-58.30, -58.29)
    private val westMoved: SectorGeometry = geometry(-58.28, -58.276)
    private val eastMoved: SectorGeometry = geometry(-58.276, -58.27)
    private val withHole: SectorGeometry =
        requireNotNull(
            SectorGeometry.create(
                listOf(
                    SectorPolygon(
                        eastHalf.polygons.single().shell,
                        listOf(
                            listOf(
                                GeoPoint(-37.818, -58.274),
                                GeoPoint(-37.817, -58.274),
                                GeoPoint(-37.817, -58.273),
                                GeoPoint(-37.818, -58.273),
                            ),
                        ),
                    ),
                ),
            ),
        )
    private lateinit var databases: TestDatabases
    private lateinit var database: AgroDatabase
    private lateinit var fields: RoomFieldRepository
    private lateinit var sectors: RoomSectorRepository

    @BeforeTest
    fun setUp() {
        databases = TestDatabases(RuntimeEnvironment.getApplication())
        database = databases.memory()
        fields = RoomFieldRepository(database, clock)
        sectors = RoomSectorRepository(database, clock)
    }

    @AfterTest
    fun tearDown() {
        databases.close()
    }

    @Test
    fun persistsSectorsWithHolesLosslesslyAcrossReopen() =
        runBlocking {
            val name = "agro-sectors-reopen.db"
            val firstDatabase = databases.file(name)
            val firstFields = RoomFieldRepository(firstDatabase, clock)
            val firstSectors = RoomSectorRepository(firstDatabase, clock)
            val field =
                assertIs<FieldSaveResult.Saved>(
                    firstFields.create(
                        fieldId("field-1"),
                        values("Campo Sur", "90", agriculture = true, livestock = false),
                        fieldBoundary,
                    ),
                ).field
            val first =
                assertIs<SectorSaveResult.Saved>(
                    firstSectors.create(
                        field.id,
                        sector("s-1", field.id, name = "Lote A", geometry = westHalf),
                    ),
                ).sectors.single()
            assertEquals(createdAt, first.createdAt)
            assertEquals(createdAt, first.modifiedAt)
            clock.now = createdAt.plusSeconds(60)
            val second =
                assertIs<SectorSaveResult.Saved>(
                    firstSectors.create(
                        field.id,
                        sector(
                            "s-2",
                            field.id,
                            classification = SectorClassification.NON_PRODUCTIVE,
                            geometry = withHole,
                        ),
                    ),
                ).sectors.single { it.id == sectorId("s-2") }
            assertEquals(createdAt.plusSeconds(60), second.createdAt)
            databases.close(firstDatabase)

            val reopened = databases.file(name)
            val restarted = RoomSectorRepository(reopened, clock)
            assertEquals(listOf(first, second), restarted.sectors(field.id).first())
            assertEquals(second, restarted.sector(field.id, second.id).first())
            assertNull(restarted.sector(fieldId("other"), second.id).first())
            assertEquals(field, RoomFieldRepository(reopened, clock).field(field.id).first())
        }

    @Test
    @Suppress("LongMethod")
    fun wholeFieldFlagPersistsSurvivesEditReplaceAndArchiveAndStaysUniqueAmongActiveSectors() =
        runBlocking {
            val field =
                assertIs<FieldSaveResult.Saved>(
                    fields.create(
                        fieldId("field-1"),
                        values("Campo Ganadero", "90", agriculture = true, livestock = true),
                        fieldBoundary,
                    ),
                ).field
            val whole =
                createSector(
                    field.id,
                    sector(
                        "s-whole",
                        field.id,
                        classification = SectorClassification.LIVESTOCK,
                        name = "Campo completo",
                        geometry = geometry(-58.28, -58.27),
                        wholeField = true,
                    ),
                )
            assertTrue(whole.wholeField)
            assertEquals(whole, sectors.sector(field.id, whole.id).first())
            val second =
                sector(
                    "s-manual",
                    field.id,
                    classification = SectorClassification.LIVESTOCK,
                    name = "Manual",
                    geometry = geometry(-58.28, -58.27),
                    wholeField = true,
                )
            val rejected = assertIs<SectorSaveResult.Rejected>(sectors.create(field.id, second))
            assertEquals(
                setOf(
                    SectorPartitionIssue.Invalid(whole.id, SectorProblem.DUPLICATE_WHOLE_FIELD),
                    SectorPartitionIssue.Invalid(second.id, SectorProblem.DUPLICATE_WHOLE_FIELD),
                ),
                rejected.issues.toSet(),
            )
            assertEquals(listOf(whole), sectors.sectors(field.id).first())

            clock.now = createdAt.plusSeconds(60)
            val renamed =
                saved(
                    sectors.edit(
                        field.id,
                        whole.copy(
                            name = requireNotNull(SectorName.parse("Renombrado")),
                            wholeField = false,
                        ),
                    ),
                ).single()
            assertEquals(whole.id, renamed.id)
            assertEquals(whole.createdAt, renamed.createdAt)
            assertEquals(createdAt.plusSeconds(60), renamed.modifiedAt)
            assertEquals("Renombrado", renamed.name?.value)
            assertTrue(renamed.wholeField)

            clock.now = createdAt.plusSeconds(120)
            val replaced =
                saved(
                    sectors.replace(
                        field.id,
                        listOf(renamed),
                        listOf(
                            renamed.copy(
                                name = requireNotNull(SectorName.parse("Reemplazado")),
                                wholeField = false,
                            ),
                        ),
                    ),
                ).single()
            assertEquals(renamed.id, replaced.id)
            assertEquals(renamed.createdAt, replaced.createdAt)
            assertEquals("Reemplazado", replaced.name?.value)
            assertTrue(replaced.wholeField)

            clock.now = createdAt.plusSeconds(180)
            assertIs<SectorSaveResult.Saved>(sectors.archive(field.id, replaced.id))
            val archived = sectors.archivedSectors(field.id).first().single()
            assertEquals(replaced.id, archived.id)
            assertTrue(archived.archived)
            assertTrue(archived.wholeField)
            assertTrue(sectors.sectors(field.id).first().isEmpty())
            val manual =
                createSector(
                    field.id,
                    sector(
                        "s-after",
                        field.id,
                        classification = SectorClassification.AGRICULTURAL,
                        geometry = inset,
                    ),
                )
            assertFalse(manual.wholeField)
        }

    @Test
    fun createIsIdempotentAndRejectsDuplicateIdentityWithDifferentContent() =
        runBlocking {
            val field = createField()
            val request = sector("s-1", field.id, name = "Norte")
            val created = createSector(field.id, request)
            clock.now = createdAt.plusSeconds(30)
            assertEquals(listOf(created), saved(sectors.create(field.id, request)))
            assertEquals(created, sectors.sector(field.id, created.id).first())
            clock.now = createdAt.plusSeconds(60)
            val rejected =
                assertIs<SectorSaveResult.Rejected>(
                    sectors.create(
                        field.id,
                        sector("s-1", field.id, classification = SectorClassification.NON_PRODUCTIVE),
                    ),
                )
            assertEquals(
                listOf(SectorPartitionIssue.Invalid(created.id, SectorProblem.DUPLICATE_ID)),
                rejected.issues,
            )
            assertEquals(listOf(created), sectors.sectors(field.id).first())
        }

    @Test
    fun createRejectsMissingFieldWrongFieldAndIncompatibleClassification() =
        runBlocking {
            val field = createField()
            createField(id = "field-2", boundary = null)
            assertEquals(
                SectorSaveResult.FieldNotFound,
                sectors.create(fieldId("missing"), sector("s-1", fieldId("missing"))),
            )
            assertEquals(
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(sectorId("s-1"), SectorProblem.WRONG_FIELD)),
                ),
                sectors.create(field.id, sector("s-1", fieldId("field-2"))),
            )
            assertEquals(
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(sectorId("s-1"), SectorProblem.INCOMPATIBLE_CLASSIFICATION)),
                ),
                sectors.create(field.id, sector("s-1", field.id, classification = SectorClassification.LIVESTOCK)),
            )
            assertEquals(emptyList(), sectors.sectors(field.id).first())
        }

    @Test
    fun createRejectsMissingPerimeterOutsideGeometryAndOverlap() =
        runBlocking {
            val field = createField()
            val noBoundary = createField(id = "field-2", boundary = null)
            assertEquals(
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(sectorId("s-1"), SectorProblem.MISSING_PERIMETER)),
                ),
                sectors.create(noBoundary.id, sector("s-1", noBoundary.id)),
            )
            assertEquals(
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(sectorId("s-1"), SectorProblem.OUTSIDE_PERIMETER)),
                ),
                sectors.create(field.id, sector("s-1", field.id, geometry = outside)),
            )
            val west = createSector(field.id, sector("s-1", field.id, geometry = westHalf))
            assertEquals(
                SectorSaveResult.Rejected(listOf(SectorPartitionIssue.Overlap(west.id, sectorId("s-2")))),
                sectors.create(field.id, sector("s-2", field.id, geometry = westHalf)),
            )
            assertEquals(listOf(west), sectors.sectors(field.id).first())
        }

    @Test
    fun allowsPartialCoverageAndTouchingEdgesButRejectsAreaOverlap() =
        runBlocking {
            val field = createField()
            val west = createSector(field.id, sector("s-1", field.id, geometry = westHalf))
            assertEquals(1, sectors.sectors(field.id).first().size)
            val east = createSector(field.id, sector("s-2", field.id, geometry = eastHalf))
            assertEquals(listOf(west, east), sectors.sectors(field.id).first())
            val overlapGeometry = geometry(-58.274, -58.27)
            assertEquals(
                SectorSaveResult.Rejected(listOf(SectorPartitionIssue.Overlap(east.id, sectorId("s-3")))),
                sectors.create(field.id, sector("s-3", field.id, geometry = overlapGeometry)),
            )
            assertEquals(listOf(west, east), sectors.sectors(field.id).first())
        }

    @Test
    fun editPreservesIdentityAndCreationAndDoesNotTouchNoOpTimestamps() =
        runBlocking {
            val field = createField()
            createField(id = "field-2")
            val original = createSector(field.id, sector("s-1", field.id, name = "Norte", geometry = westHalf))
            clock.now = createdAt.plusSeconds(60)
            val edited =
                saved(
                    sectors.edit(
                        field.id,
                        sector(
                            "s-1",
                            field.id,
                            classification = SectorClassification.NON_PRODUCTIVE,
                            geometry = inset,
                        ),
                    ),
                ).single()
            assertEquals(original.id, edited.id)
            assertEquals(original.fieldId, edited.fieldId)
            assertEquals(original.createdAt, edited.createdAt)
            assertEquals(clock.now, edited.modifiedAt)
            assertEquals(SectorClassification.NON_PRODUCTIVE, edited.classification)
            assertNull(edited.name)
            assertEquals(inset, edited.geometry)
            assertEquals(listOf(edited), sectors.sectors(field.id).first())

            clock.now = createdAt.plusSeconds(120)
            val retried =
                saved(
                    sectors.edit(
                        field.id,
                        sector(
                            "s-1",
                            field.id,
                            classification = SectorClassification.NON_PRODUCTIVE,
                            geometry = inset,
                        ),
                    ),
                ).single()
            assertEquals(edited, retried)
            assertEquals(SectorSaveResult.SectorNotFound, sectors.edit(field.id, sector("missing", field.id)))
            assertEquals(
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(sectorId("s-1"), SectorProblem.WRONG_FIELD)),
                ),
                sectors.edit(field.id, sector("s-1", fieldId("field-2"))),
            )
            assertEquals(
                SectorSaveResult.FieldNotFound,
                sectors.edit(fieldId("missing"), sector("s-1", fieldId("missing"))),
            )
        }

    @Test
    fun editRejectsIncompatibleClassificationAndOverlapWithoutChangingStoredSectors() =
        runBlocking {
            val field = createField()
            val west = createSector(field.id, sector("s-1", field.id, geometry = westHalf))
            val east = createSector(field.id, sector("s-2", field.id, geometry = eastHalf))
            clock.now = createdAt.plusSeconds(60)
            assertEquals(
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(west.id, SectorProblem.INCOMPATIBLE_CLASSIFICATION)),
                ),
                sectors.edit(
                    field.id,
                    sector("s-1", field.id, classification = SectorClassification.LIVESTOCK, geometry = westHalf),
                ),
            )
            assertEquals(
                SectorSaveResult.Rejected(listOf(SectorPartitionIssue.Overlap(west.id, east.id))),
                sectors.edit(field.id, sector("s-1", field.id, geometry = geometry(-58.274, -58.27))),
            )
            assertEquals(listOf(west, east), sectors.sectors(field.id).first())
        }

    @Test
    fun deleteRemovesIdempotentlyAndNeverTouchesAnotherField() =
        runBlocking {
            val field = createField()
            val otherField = createField(id = "field-2")
            val first = createSector(field.id, sector("s-1", field.id, geometry = westHalf))
            val second = createSector(field.id, sector("s-2", field.id, geometry = eastHalf))
            val foreign = createSector(otherField.id, sector("s-foreign", otherField.id))
            assertEquals(listOf(second), saved(sectors.delete(field.id, first.id)))
            assertEquals(listOf(second), saved(sectors.delete(field.id, first.id)))
            assertEquals(listOf(second), saved(sectors.delete(field.id, foreign.id)))
            assertEquals(listOf(second), sectors.sectors(field.id).first())
            assertEquals(listOf(foreign), sectors.sectors(otherField.id).first())
            assertEquals(SectorSaveResult.FieldNotFound, sectors.delete(fieldId("missing"), first.id))
        }

    @Test
    @Suppress("LongMethod")
    fun replaceMovesSharedBoundaryPreservingIdentityAndRejectsStaleExpectedSet() =
        runBlocking {
            val field = createField()
            createSector(field.id, sector("s-1", field.id, name = "Oeste", geometry = westHalf))
            clock.now = createdAt.plusSeconds(1)
            createSector(field.id, sector("s-2", field.id, name = "Este", geometry = eastHalf))
            val current = sectors.sectors(field.id).first()
            clock.now = createdAt.plusSeconds(120)
            val proposed =
                listOf(
                    current[0].copy(geometry = westMoved),
                    current[1].copy(geometry = eastMoved),
                )
            val updated = saved(sectors.replace(field.id, current, proposed))
            assertEquals(2, updated.size)
            assertEquals(current[0].id, updated[0].id)
            assertEquals("Oeste", updated[0].name?.value)
            assertEquals(current[0].createdAt, updated[0].createdAt)
            assertEquals(clock.now, updated[0].modifiedAt)
            assertEquals(westMoved, updated[0].geometry)
            assertEquals(current[1].id, updated[1].id)
            assertEquals("Este", updated[1].name?.value)
            assertEquals(current[1].createdAt, updated[1].createdAt)
            assertEquals(clock.now, updated[1].modifiedAt)
            assertEquals(eastMoved, updated[1].geometry)
            assertEquals(updated, sectors.sectors(field.id).first())
            assertEquals(SectorSaveResult.Stale, sectors.replace(field.id, current, proposed))
            assertEquals(updated, sectors.sectors(field.id).first())
        }

    @Test
    @Suppress("LongMethod")
    fun replaceRemovesAddsAndKeepsUnchangedSectorsWithoutTouchingRetriedTimestamps() =
        runBlocking {
            val field = createField()
            createSector(field.id, sector("s-1", field.id, name = "Oeste", geometry = westMoved))
            clock.now = createdAt.plusSeconds(1)
            createSector(field.id, sector("s-2", field.id, name = "Este", geometry = eastMoved))
            val before = sectors.sectors(field.id).first()
            clock.now = createdAt.plusSeconds(180)
            val unchangedEast = before[1].copy()
            val replacement =
                sector(
                    "s-3",
                    field.id,
                    name = "Nuevo",
                    geometry = westMoved,
                )
            val result = saved(sectors.replace(field.id, before.reversed(), listOf(unchangedEast, replacement)))
            assertEquals(2, result.size)
            assertEquals(unchangedEast, result[0])
            assertEquals(sectorId("s-3"), result[1].id)
            assertEquals(clock.now, result[1].createdAt)
            assertEquals(clock.now, result[1].modifiedAt)
            assertEquals(westMoved, result[1].geometry)
            assertEquals(result, sectors.sectors(field.id).first())
            assertNull(sectors.sector(field.id, sectorId("s-1")).first())
        }

    @Test
    fun replaceRejectsWrongFieldForeignIdentityAndInvalidProposedSets() =
        runBlocking {
            val field = createField()
            val current = createSector(field.id, sector("s-1", field.id, geometry = westHalf))
            val otherField = createField(id = "field-2")
            val foreign = createSector(otherField.id, sector("s-foreign", otherField.id))
            assertEquals(
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(sectorId("s-2"), SectorProblem.WRONG_FIELD)),
                ),
                sectors.replace(field.id, listOf(current), listOf(sector("s-2", otherField.id))),
            )
            assertEquals(
                SectorSaveResult.Stale,
                sectors.replace(
                    field.id,
                    listOf(current),
                    listOf(sector("s-foreign", field.id, geometry = inset)),
                ),
            )
            assertEquals(
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Overlap(current.id, sectorId("s-2"))),
                ),
                sectors.replace(field.id, listOf(current), listOf(current, sector("s-2", field.id, geometry = inset))),
            )
            assertEquals(
                SectorSaveResult.Rejected(
                    listOf(SectorPartitionIssue.Invalid(current.id, SectorProblem.INCOMPATIBLE_CLASSIFICATION)),
                ),
                sectors.replace(
                    field.id,
                    listOf(current),
                    listOf(current.copy(classification = SectorClassification.LIVESTOCK)),
                ),
            )
            assertEquals(listOf(current), sectors.sectors(field.id).first())
            assertEquals(listOf(foreign), sectors.sectors(otherField.id).first())
        }

    @Test
    fun replaceRejectsStaleExpectationsAndTamperedCreationTimestamps() =
        runBlocking {
            val field = createField()
            val created = createSector(field.id, sector("s-1", field.id, name = "Norte", geometry = westHalf))
            clock.now = createdAt.plusSeconds(60)
            val edited =
                saved(sectors.edit(field.id, sector("s-1", field.id, name = "Sur", geometry = westHalf))).single()
            val current = sectors.sectors(field.id).first()
            assertEquals(SectorSaveResult.Stale, sectors.replace(field.id, emptyList(), current))
            assertEquals(SectorSaveResult.Stale, sectors.replace(field.id, listOf(created), listOf(edited)))
            val tampered = listOf(current.single().copy(createdAt = createdAt.plusSeconds(1)))
            assertEquals(SectorSaveResult.Stale, sectors.replace(field.id, current, tampered))
            val duplicatedExpectation = listOf(current.single(), current.single())
            assertEquals(SectorSaveResult.Stale, sectors.replace(field.id, duplicatedExpectation, current))
            assertEquals(current, sectors.sectors(field.id).first())
        }

    @Test
    fun deletingFieldWithStoredSectorsIsRestrictedByForeignKey() =
        runBlocking {
            val field = createField()
            createSector(field.id, sector("s-1", field.id, geometry = westHalf))
            withContext(Dispatchers.IO) {
                assertFailsWith<SQLiteConstraintException> {
                    database.openHelper.writableDatabase.execSQL(
                        "DELETE FROM `fields` WHERE `id` = ?",
                        arrayOf(field.id.value),
                    )
                }
            }
            assertEquals(field, fields.field(field.id).first())
            assertEquals(1, sectors.sectors(field.id).first().size)
        }

    private suspend fun createField(
        id: String = "field-1",
        boundary: FieldBoundary? = fieldBoundary,
    ): Field =
        assertIs<FieldSaveResult.Saved>(
            fields.create(
                fieldId(id),
                values("Campo $id", "90", agriculture = true, livestock = false),
                boundary,
            ),
        ).field

    private suspend fun createSector(
        owner: FieldId,
        request: FieldSector,
    ): FieldSector = saved(sectors.create(owner, request)).single { it.id == request.id }

    private fun saved(result: SectorSaveResult): List<FieldSector> = assertIs<SectorSaveResult.Saved>(result).sectors

    @Suppress("LongParameterList")
    private fun sector(
        id: String,
        owner: FieldId,
        classification: SectorClassification = SectorClassification.AGRICULTURAL,
        name: String? = null,
        geometry: SectorGeometry = westHalf,
        wholeField: Boolean = false,
    ): FieldSector =
        FieldSector(
            id = sectorId(id),
            fieldId = owner,
            classification = classification,
            name = name?.let { requireNotNull(SectorName.parse(it)) },
            geometry = geometry,
            createdAt = Instant.EPOCH,
            modifiedAt = Instant.EPOCH,
            wholeField = wholeField,
        )

    private fun sectorId(raw: String): SectorId = requireNotNull(SectorId.parse(raw))

    private fun geometry(
        longitudeMin: Double,
        longitudeMax: Double,
        latitudeMin: Double = -37.82,
        latitudeMax: Double = -37.81,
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
}
