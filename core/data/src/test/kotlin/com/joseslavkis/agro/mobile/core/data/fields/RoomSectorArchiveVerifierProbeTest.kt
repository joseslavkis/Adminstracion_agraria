@file:Suppress("LargeClass", "LongMethod", "LongParameterList", "NestedBlockDepth", "TooManyFunctions")

package com.joseslavkis.agro.mobile.core.data.fields

import android.content.Context
import android.database.Cursor
import androidx.room.withTransaction
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.livestock.EntryDraft
import com.joseslavkis.agro.mobile.core.data.livestock.entriesEntity
import com.joseslavkis.agro.mobile.core.data.livestock.insertOperationWithEntries
import com.joseslavkis.agro.mobile.core.data.livestock.operationEntity
import com.joseslavkis.agro.mobile.core.domain.fields.Field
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
import com.joseslavkis.agro.mobile.core.domain.fields.SharedBoundaryEditRequest
import com.joseslavkis.agro.mobile.core.domain.fields.previewSharedBoundaryEdit
import com.joseslavkis.agro.mobile.core.domain.fields.sharedBoundaryBetween
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Independent sector archive and replace probes for S6, S3, S9 and caller integration (item 5). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@Suppress("TooManyFunctions")
class RoomSectorArchiveVerifierProbeTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var databases: TestDatabases
    private val clock = MutableClock(Instant.parse("2026-12-31T12:00:00Z"))
    private val epochDay = LocalDate.of(2026, 12, 20).toEpochDay()

    @BeforeTest
    fun setUp() {
        databases = TestDatabases(context)
    }

    @AfterTest
    fun tearDown() {
        databases.close()
    }

    @Test
    fun `archive allows zero load and moved-out zero and preserves exact row bytes entries and flows`() =
        runBlocking {
            val db = databases.memory()
            val field = seedField(db)
            val sZero =
                createSector(
                    db,
                    field,
                    "s-zero",
                    rect(-58.28, -58.275, -37.82, -37.81),
                    name = "Cero explícito",
                )
            val sMoved = createSector(db, field, "s-moved", rect(-58.275, -58.27, -37.82, -37.81), name = "Movido")
            val sDest = createSector(db, field, "s-dest", rect(-58.27, -58.265, -37.82, -37.81), name = "Destino")
            val otherField = seedField(db, "f-other")
            val foreign = createSector(db, otherField, "s-foreign", rect(-58.28, -58.275, -37.82, -37.81))

            recordEntries(
                db,
                "op-init-zero",
                LivestockMovementType.INITIAL_LOAD,
                1L,
                CattleCategory.ALL.map { EntryDraft(sZero.id.value, field.id.value, it, 0L) },
            )
            recordEntries(
                db,
                "op-moved-in",
                LivestockMovementType.INITIAL_LOAD,
                2L,
                listOf(EntryDraft(sMoved.id.value, field.id.value, CattleCategory.COW, 25L)),
            )
            recordEntries(
                db,
                "op-moved-out",
                LivestockMovementType.TRANSFER,
                3L,
                listOf(
                    EntryDraft(sMoved.id.value, field.id.value, CattleCategory.COW, -25L),
                    EntryDraft(sDest.id.value, sDest.fieldId.value, CattleCategory.COW, 25L),
                ),
            )

            val repo = RoomSectorRepository(db, clock)
            assertEquals(0L, db.livestockDao().headSumForSector(sZero.id.value))
            assertEquals(7, db.livestockDao().countEntriesForSectors(listOf(sZero.id.value)))
            assertEquals(0L, db.livestockDao().headSumForSector(sMoved.id.value))

            val ledgerBefore = ledgerSnapshot(db)
            val zeroRowBefore = sectorRowMap(db, "s-zero")
            val movedRowBefore = sectorRowMap(db, "s-moved")

            assertTrue(repo.archive(field.id, sZero.id) is SectorSaveResult.Saved)
            assertTrue(repo.archive(field.id, sMoved.id) is SectorSaveResult.Saved)

            assertEquals(ledgerBefore, ledgerSnapshot(db), "ledger entries and operations must be untouched")
            assertEquals(zeroRowBefore - "archived", sectorRowMap(db, "s-zero") - "archived")
            assertEquals(movedRowBefore - "archived", sectorRowMap(db, "s-moved") - "archived")
            assertEquals("0", zeroRowBefore.getValue("archived"))
            assertEquals("1", sectorRowMap(db, "s-zero").getValue("archived"))
            assertEquals("1", sectorRowMap(db, "s-moved").getValue("archived"))

            val activeIds = repo.sectors(field.id).first().map { it.id }
            assertFalse(sZero.id in activeIds)
            assertFalse(sMoved.id in activeIds)
            assertTrue(sDest.id in activeIds)
            assertEquals(
                listOf(sMoved.id, sZero.id).toSet(),
                repo
                    .archivedSectors(field.id)
                    .first()
                    .map { it.id }
                    .toSet(),
            )
            assertEquals(2, repo.archivedSectors(field.id).first().size)
            assertEquals(sZero, repo.sector(field.id, sZero.id).first()?.copy(archived = false))
            assertEquals(true, repo.sector(field.id, sMoved.id).first()?.archived)
            assertNull(repo.sector(otherField.id, sMoved.id).first())

            // Idempotency and missing/foreign-field contracts.
            val rowAfterFirstArchive = sectorRowMap(db, "s-zero")
            assertTrue(repo.archive(field.id, sZero.id) is SectorSaveResult.Saved)
            assertEquals(rowAfterFirstArchive, sectorRowMap(db, "s-zero"))
            assertEquals(zeroRowBefore + ("archived" to "1"), rowAfterFirstArchive)
            assertEquals(
                SectorSaveResult.SectorNotFound,
                repo.archive(field.id, requireNotNull(SectorId.parse("s-missing"))),
            )
            assertEquals(SectorSaveResult.FieldNotFound, repo.archive(fieldId("f-missing"), sZero.id))
            assertEquals(SectorSaveResult.SectorNotFound, repo.archive(otherField.id, sZero.id))
            assertEquals(SectorSaveResult.SectorNotFound, repo.archive(field.id, foreign.id))
            assertEquals("0", sectorRowMap(db, "s-foreign").getValue("archived"))
        }

    @Test
    fun `archive rejects positive and negative sums with zero table writes`() =
        runBlocking {
            val db = databases.memory()
            val field = seedField(db)
            val positive = createSector(db, field, "s-pos", rect(-58.28, -58.275, -37.82, -37.81))
            val negative = createSector(db, field, "s-neg", rect(-58.275, -58.27, -37.82, -37.81))
            recordEntries(
                db,
                "op-pos",
                LivestockMovementType.INITIAL_LOAD,
                1L,
                listOf(EntryDraft(positive.id.value, field.id.value, CattleCategory.COW, 5L)),
            )
            recordEntries(
                db,
                "op-neg",
                LivestockMovementType.ADDITION,
                2L,
                listOf(EntryDraft(negative.id.value, field.id.value, CattleCategory.COW, -3L)),
            )
            val repo = RoomSectorRepository(db, clock)
            val before = fullSnapshot(db)
            assertEquals(
                rejectedProblem(SectorProblem.LIVESTOCK_HEAD_REMAINING, positive.id),
                repo.archive(field.id, positive.id),
            )
            assertEquals(
                rejectedProblem(SectorProblem.LIVESTOCK_HEAD_REMAINING, negative.id),
                repo.archive(field.id, negative.id),
            )
            assertEquals(before, fullSnapshot(db))
        }

    @Test
    fun `noncanonical geometry json formatting decodes equal geometry on archive`() =
        runBlocking {
            val db = databases.memory()
            val field = seedField(db)
            val payload =
                sectorPayload(
                    field.id,
                    "s-noncanon",
                    SectorClassification.LIVESTOCK,
                    "No canónico",
                    rect(-58.28, -58.275, -37.82, -37.81),
                )
            val canonical = SectorGeometryGeoJson.encode(payload.geometry)
            val coordsJson = JSONObject(canonical).getJSONArray("coordinates")
            val nonCanonical = "  { \"coordinates\" : $coordsJson, \"type\" : \"MultiPolygon\" }  "
            db.fieldSectorDao().insert(
                FieldSectorEntity(
                    id = payload.id.value,
                    fieldId = field.id.value,
                    classification = "LIVESTOCK",
                    name = "No canónico",
                    geometryGeoJson = nonCanonical,
                    createdAtSeconds = payload.createdAt.epochSecond,
                    createdAtNanos = payload.createdAt.nano,
                    modifiedAtSeconds = payload.modifiedAt.epochSecond,
                    modifiedAtNanos = payload.modifiedAt.nano,
                ),
            )
            val repo = RoomSectorRepository(db, clock)
            val rawBefore = sectorRowMap(db, "s-noncanon").getValue("geometryGeoJson")
            assertTrue(repo.archive(field.id, payload.id) is SectorSaveResult.Saved)
            val rowAfter = sectorRowMap(db, "s-noncanon")
            val decodedAfter = repo.sector(field.id, payload.id).first()
            assertEquals(payload.geometry, decodedAfter?.geometry)
            println("NONCANON_JSON_BYTE_IDENTICAL=" + (rawBefore == rowAfter.getValue("geometryGeoJson")))
        }

    @Test
    fun `delete edit and archive guards on history targets return typed results without crashes`() =
        runBlocking {
            val db = databases.memory()
            val field = seedField(db)
            val histZero = createSector(db, field, "s-hz", rect(-58.28, -58.275, -37.82, -37.81))
            val noEntries = createSector(db, field, "s-none", rect(-58.275, -58.27, -37.82, -37.81))
            val headStock = createSector(db, field, "s-head", rect(-58.27, -58.265, -37.82, -37.81))
            recordEntries(
                db,
                "op-hz",
                LivestockMovementType.INITIAL_LOAD,
                1L,
                CattleCategory.ALL.map {
                    EntryDraft(histZero.id.value, field.id.value, it, 0L)
                },
            )
            recordEntries(
                db,
                "op-head",
                LivestockMovementType.INITIAL_LOAD,
                2L,
                listOf(EntryDraft(headStock.id.value, field.id.value, CattleCategory.COW, 12L)),
            )
            val repo = RoomSectorRepository(db, clock)

            // delete with history (even all-zero deltas) rejects LIVESTOCK_HISTORY.
            assertEquals(
                rejectedProblem(SectorProblem.LIVESTOCK_HISTORY, histZero.id),
                repo.delete(field.id, histZero.id),
            )
            assertNotNull(db.fieldSectorDao().find(histZero.id.value))
            // delete without entries physically deletes.
            assertTrue(repo.delete(field.id, noEntries.id) is SectorSaveResult.Saved)
            assertNull(db.fieldSectorDao().find(noEntries.id.value))
            assertTrue(repo.archivedSectors(field.id).first().isEmpty())

            // reclassification away from LIVESTOCK with history rejected even at head == 0.
            val agFieldSector = histZero.copy(classification = SectorClassification.AGRICULTURAL)
            assertEquals(
                rejectedProblem(SectorProblem.LIVESTOCK_HISTORY, histZero.id),
                repo.edit(field.id, agFieldSector),
            )

            // Geometry/name edit keeping LIVESTOCK with head > 0 succeeds and leaves stock/history unchanged.
            val movedGeom = rect(-58.269, -58.266, -37.819, -37.812)
            val edited = repo.edit(field.id, headStock.copy(geometry = movedGeom, name = sectorName("Renombrado")))
            assertTrue(edited is SectorSaveResult.Saved)
            assertEquals(12L, db.livestockDao().headSumForSector(headStock.id.value))
            assertEquals(movedGeom, repo.sector(field.id, headStock.id).first()?.geometry)

            // edit on archived target returns SectorNotFound and leaves archived bytes untouched.
            assertTrue(repo.archive(field.id, histZero.id) is SectorSaveResult.Saved)
            val archBefore = sectorRowMap(db, histZero.id.value)
            assertEquals(
                SectorSaveResult.SectorNotFound,
                repo.edit(
                    field.id,
                    histZero.copy(classification = SectorClassification.AGRICULTURAL, geometry = movedGeom),
                ),
            )
            assertEquals(archBefore, sectorRowMap(db, histZero.id.value))

            // Reclassification with NO entries still behaves as baseline (allowed on mixed field).
            val agCreate = createSector(db, field, "s-fresh-live", rect(-58.265, -58.262, -37.82, -37.815))
            val toAg = repo.edit(field.id, agCreate.copy(classification = SectorClassification.AGRICULTURAL))
            assertTrue(toAg is SectorSaveResult.Saved)
            assertEquals(
                SectorClassification.AGRICULTURAL,
                repo.sector(field.id, agCreate.id).first()?.classification,
            )

            // delete on archived sector is a no-op on archived row (does not physically delete it).
            assertTrue(repo.delete(field.id, histZero.id) is SectorSaveResult.Saved)
            assertEquals(archBefore, sectorRowMap(db, histZero.id.value))
        }

    @Test
    fun `replace CAS uses active expected and keeps archived rows byte-identical and archives retired ids`() =
        runBlocking {
            val db = databases.memory()
            val field = seedField(db)
            val arch = createSector(db, field, "s-arch", rect(-58.28, -58.275, -37.82, -37.81), name = "Archivado")
            val bystander = createSector(db, field, "s-by", rect(-58.275, -58.27, -37.82, -37.81), name = "Vecino")
            val retired = createSector(db, field, "s-ret", rect(-58.27, -58.265, -37.82, -37.81), name = "Retirado")
            val noHistRemove = createSector(db, field, "s-purge", rect(-58.265, -58.262, -37.82, -37.815))
            recordEntries(
                db,
                "op-arch",
                LivestockMovementType.INITIAL_LOAD,
                1L,
                listOf(EntryDraft(arch.id.value, field.id.value, CattleCategory.COW, 0L)),
            )
            recordEntries(
                db,
                "op-by",
                LivestockMovementType.INITIAL_LOAD,
                2L,
                listOf(EntryDraft(bystander.id.value, field.id.value, CattleCategory.COW, 9L)),
            )
            recordEntries(
                db,
                "op-ret",
                LivestockMovementType.INITIAL_LOAD,
                3L,
                listOf(EntryDraft(retired.id.value, field.id.value, CattleCategory.COW, 0L)),
            )
            val repo = RoomSectorRepository(db, clock)
            assertTrue(repo.archive(field.id, arch.id) is SectorSaveResult.Saved)

            val archRowBefore = sectorRowMap(db, arch.id.value)
            val ledgerBefore = ledgerSnapshot(db)
            val expectedActive = repo.sectors(field.id).first()
            assertEquals(
                listOf(bystander, retired, noHistRemove).map { it.id }.toSet(),
                expectedActive.map { it.id }.toSet(),
            )

            // Split-like replacement retires `retired`, keeps bystander and purges no-history `noHistRemove`.
            val childA =
                sectorPayload(
                    field.id,
                    "s-child-a",
                    SectorClassification.LIVESTOCK,
                    "Hijo A",
                    halfLeftOfRetired(),
                )
            val childB =
                sectorPayload(
                    field.id,
                    "s-child-b",
                    SectorClassification.LIVESTOCK,
                    "Hijo B",
                    halfRightOfRetired(),
                )
            val proposed = expectedActive.filter { it.id == bystander.id } + listOf(childA, childB)
            val result = repo.replace(field.id, expectedActive, proposed)
            assertTrue(result is SectorSaveResult.Saved, "replace split-like failed: $result")

            assertEquals(archRowBefore, sectorRowMap(db, arch.id.value), "pre-existing archived row untouched")
            val retiredAfter = sectorRowMap(db, retired.id.value)
            assertEquals("1", retiredAfter.getValue("archived"))
            assertEquals("Retirado", retiredAfter.getValue("name"))
            assertEquals(retired.createdAt.epochSecond.toString(), retiredAfter.getValue("createdAtSeconds"))
            assertEquals(ledgerBefore, ledgerSnapshot(db), "livestock ledger rows untouched by replace")
            assertNull(
                db.fieldSectorDao().find(noHistRemove.id.value),
                "no-history removed sector physically deleted",
            )
            val activeNow = repo.sectors(field.id).first()
            assertEquals(setOf(bystander.id.value, "s-child-a", "s-child-b"), activeNow.map { it.id.value }.toSet())
            assertEquals(
                setOf("s-arch", "s-ret").map { it }.toSet(),
                repo
                    .archivedSectors(field.id)
                    .first()
                    .map { it.id.value }
                    .toSet(),
            )

            // Passing archived rows inside expected must be Stale.
            assertEquals(
                SectorSaveResult.Stale,
                repo.replace(field.id, activeNow + arch.copy(archived = true), activeNow),
            )
        }

    private fun halfLeftOfRetired(): SectorGeometry = rect(-58.27, -58.2675, -37.82, -37.81)

    private fun halfRightOfRetired(): SectorGeometry = rect(-58.2675, -58.265, -37.82, -37.81)

    @Test
    fun `replace multi-removal and reclassify and overlap failures roll back with zero writes`() =
        runBlocking {
            val db = databases.memory()
            val field = seedField(db)
            val zeroHist = createSector(db, field, "s-z", rect(-58.28, -58.275, -37.82, -37.81))
            val headHist = createSector(db, field, "s-h", rect(-58.275, -58.27, -37.82, -37.81))
            val keep = createSector(db, field, "s-k", rect(-58.27, -58.265, -37.82, -37.81))
            recordEntries(
                db,
                "op-z",
                LivestockMovementType.INITIAL_LOAD,
                1L,
                listOf(EntryDraft(zeroHist.id.value, field.id.value, CattleCategory.COW, 0L)),
            )
            recordEntries(
                db,
                "op-h",
                LivestockMovementType.INITIAL_LOAD,
                2L,
                listOf(EntryDraft(headHist.id.value, field.id.value, CattleCategory.COW, 12L)),
            )
            recordEntries(
                db,
                "op-k",
                LivestockMovementType.INITIAL_LOAD,
                3L,
                listOf(EntryDraft(keep.id.value, field.id.value, CattleCategory.COW, 0L)),
            )
            val repo = RoomSectorRepository(db, clock)
            val active = repo.sectors(field.id).first()
            val before = fullSnapshot(db)

            // A: retiring two sectors where one has head > 0 archives neither.
            val children =
                listOf(
                    sectorPayload(
                        field.id,
                        "c1",
                        SectorClassification.LIVESTOCK,
                        "c1",
                        rect(-58.28, -58.2775, -37.82, -37.81),
                    ),
                    sectorPayload(
                        field.id,
                        "c2",
                        SectorClassification.LIVESTOCK,
                        "c2",
                        rect(-58.2775, -58.275, -37.82, -37.81),
                    ),
                )
            val rA = repo.replace(field.id, active, listOf(keep) + children)
            assertEquals(rejectedProblem(SectorProblem.LIVESTOCK_HEAD_REMAINING, headHist.id), rA)
            assertEquals(before, fullSnapshot(db))

            // B: retiring zeroHist + reclassifying keep out of LIVESTOCK fails LIVESTOCK_HISTORY with no archive.
            val reclassProposed =
                active.filterNot { it.id == zeroHist.id }.map {
                    if (it.id ==
                        keep.id
                    ) {
                        keep.copy(classification = SectorClassification.AGRICULTURAL)
                    } else {
                        it
                    }
                }
            assertEquals(
                rejectedProblem(SectorProblem.LIVESTOCK_HISTORY, keep.id),
                repo.replace(field.id, active, reclassProposed),
            )
            assertEquals(before, fullSnapshot(db))

            // C: retiring zeroHist with invalid overlapping children fails validation and does not archive zeroHist.
            val overlapChildren =
                listOf(
                    sectorPayload(
                        field.id,
                        "ov1",
                        SectorClassification.LIVESTOCK,
                        "o1",
                        rect(-58.28, -58.276, -37.82, -37.81),
                    ),
                    sectorPayload(
                        field.id,
                        "ov2",
                        SectorClassification.LIVESTOCK,
                        "o2",
                        rect(-58.278, -58.274, -37.82, -37.81),
                    ),
                )
            val rC = repo.replace(field.id, active, active.filterNot { it.id == zeroHist.id } + overlapChildren)
            assertTrue(rC is SectorSaveResult.Rejected)
            assertTrue(rC.issues.any { it is SectorPartitionIssue.Overlap }, "unexpected rC=$rC")
            assertEquals(before, fullSnapshot(db))
        }

    @Test
    fun `archived ids cannot be reused and duplicate proposed ids return typed results`() =
        runBlocking {
            val db = databases.memory()
            val f1 = seedField(db, "f1")
            val f2 = seedField(db, "f2")
            val arch = createSector(db, f1, "s-arch", rect(-58.28, -58.275, -37.82, -37.81))
            recordEntries(
                db,
                "op-a",
                LivestockMovementType.INITIAL_LOAD,
                1L,
                listOf(EntryDraft(arch.id.value, f1.id.value, CattleCategory.COW, 0L)),
            )
            val repo = RoomSectorRepository(db, clock)
            assertTrue(repo.archive(f1.id, arch.id) is SectorSaveResult.Saved)
            val active = repo.sectors(f1.id).first()
            val before = fullSnapshot(db)

            // replace proposing archived ID -> Stale.
            assertEquals(SectorSaveResult.Stale, repo.replace(f1.id, active, active + arch.copy(archived = false)))

            // create with archived ID on same field -> DUPLICATE_ID; on another field -> WRONG_FIELD.
            assertEquals(
                rejectedProblem(SectorProblem.DUPLICATE_ID, arch.id),
                repo.create(f1.id, arch.copy(archived = false)),
            )
            val collisionOtherField = arch.copy(fieldId = f2.id, geometry = rect(-58.28, -58.275, -37.82, -37.81))
            assertEquals(
                rejectedProblem(SectorProblem.WRONG_FIELD, arch.id),
                repo.create(f2.id, collisionOtherField),
            )

            // replace with duplicate brand-new IDs -> typed DUPLICATE_ID, never SQLiteConstraintException.
            val dup1 =
                sectorPayload(
                    f1.id,
                    "dup-x",
                    SectorClassification.LIVESTOCK,
                    "d1",
                    rect(-58.27, -58.266, -37.82, -37.81),
                )
            val dup2 = dup1.copy(name = sectorName("d2"), geometry = rect(-58.265, -58.262, -37.82, -37.81))
            assertEquals(
                rejectedProblem(SectorProblem.DUPLICATE_ID, dup1.id),
                repo.replace(f1.id, active, active + listOf(dup1, dup2)),
            )
            assertEquals(before, fullSnapshot(db))
        }

    @Test
    fun `field boundary and activity edits respect active sectors and ignore archived geometry`() =
        runBlocking {
            val db = databases.memory()
            val fields = RoomFieldRepository(db, clock)
            val field = seedField(db)
            val archOutside = createSector(db, field, "s-ao", rect(-58.28, -58.275, -37.82, -37.81), name = "Fuera")
            val activeInside =
                createSector(
                    db,
                    field,
                    "s-ai",
                    rect(-58.266, -58.262, -37.812, -37.808),
                    name = "Dentro",
                )
            recordEntries(
                db,
                "op-ao",
                LivestockMovementType.INITIAL_LOAD,
                1L,
                listOf(EntryDraft(archOutside.id.value, field.id.value, CattleCategory.COW, 0L)),
            )
            recordEntries(
                db,
                "op-ai",
                LivestockMovementType.INITIAL_LOAD,
                2L,
                listOf(EntryDraft(activeInside.id.value, field.id.value, CattleCategory.COW, 7L)),
            )
            val repo = RoomSectorRepository(db, clock)
            assertTrue(repo.archive(field.id, archOutside.id) is SectorSaveResult.Saved)

            val shrunk =
                requireNotNull(
                    FieldBoundary.create(
                        listOf(
                            GeoPoint(-37.815, -58.268),
                            GeoPoint(-37.815, -58.26),
                            GeoPoint(-37.805, -58.26),
                            GeoPoint(-37.805, -58.268),
                        ),
                    ),
                )
            val okShrink = fields.setBoundary(field.id, shrunk)
            assertTrue(okShrink is FieldSaveResult.Saved, "shrink excluding only archived must succeed: $okShrink")
            assertEquals(7L, db.livestockDao().headSumForSector(activeInside.id.value))
            assertEquals(true, repo.sector(field.id, archOutside.id).first()?.archived)
            assertEquals(field.id, repo.sector(field.id, archOutside.id).first()?.fieldId)

            // Active outside proposed new perimeter still rejects field boundary change; archived outside is ignored.
            val f2 = seedField(db, "f-perim")
            createSector(db, f2, "s-f2-arch", rect(-58.28, -58.275, -37.82, -37.81))
            val archF2 = requireNotNull(db.fieldSectorDao().find("s-f2-arch"))
            assertEquals(true, archF2.id == "s-f2-arch")
            assertTrue(repo.archive(f2.id, requireNotNull(archF2.toSector().id)) is SectorSaveResult.Saved)
            val f2ActiveOut = createSector(db, f2, "s-f2-out", rect(-58.28, -58.275, -37.82, -37.81))
            assertTrue(fields.setBoundary(f2.id, shrunk) is FieldSaveResult.Rejected)
            assertTrue(repo.archive(f2.id, f2ActiveOut.id) is SectorSaveResult.Saved)
            assertTrue(fields.setBoundary(f2.id, shrunk) is FieldSaveResult.Saved)

            // Removing field livestock activity once only archived livestock sectors remain preserves fieldId/history.
            recordEntries(
                db,
                "op-ai-out",
                LivestockMovementType.MORTALITY,
                3L,
                listOf(EntryDraft(activeInside.id.value, field.id.value, CattleCategory.COW, -7L)),
            )
            assertEquals(0L, db.livestockDao().headSumForSector(activeInside.id.value))
            assertTrue(repo.archive(field.id, activeInside.id) is SectorSaveResult.Saved)
            val removeLivestock =
                fields.edit(
                    field.id,
                    values("Campo f1", "100", agriculture = true, livestock = false),
                )
            assertTrue(
                removeLivestock is FieldSaveResult.Saved,
                "removing field livestock after archiving: $removeLivestock",
            )
            assertEquals(2, repo.archivedSectors(field.id).first().size)
            assertTrue(repo.archivedSectors(field.id).first().all { it.fieldId == field.id })
            assertTrue(db.livestockDao().hasFieldEntries(field.id.value).first())
        }

    @Test
    fun `caller replace constructions do not falsely reject or archive bystander sectors with stock`() =
        runBlocking {
            val db = databases.memory()
            val fields = RoomFieldRepository(db, clock)
            val field = seedField(db)
            val left = createSector(db, field, "s-left", rect(-58.28, -58.275, -37.82, -37.81), name = "Izq")
            val right = createSector(db, field, "s-right", rect(-58.275, -58.27, -37.82, -37.81), name = "Der")
            val bystander =
                createSector(
                    db,
                    field,
                    "s-by",
                    rect(-58.27, -58.265, -37.81, -37.805),
                    name = "Bystander",
                )
            val target =
                createSector(
                    db,
                    field,
                    "s-target",
                    rect(-58.27, -58.265, -37.82, -37.815),
                    name = "Objetivo",
                )
            recordEntries(
                db,
                "op-by",
                LivestockMovementType.INITIAL_LOAD,
                1L,
                listOf(EntryDraft(bystander.id.value, field.id.value, CattleCategory.COW, 40L)),
            )
            recordEntries(
                db,
                "op-target",
                LivestockMovementType.INITIAL_LOAD,
                2L,
                listOf(EntryDraft(target.id.value, field.id.value, CattleCategory.COW, 0L)),
            )
            val repo = RoomSectorRepository(db, clock)

            // 1) SectorEditorViewModel edit shape: all active IDs kept, target replaced by edited.
            var active = repo.sectors(field.id).first()
            val editedTarget =
                target.edited(
                    target.classification,
                    sectorName("Editado"),
                    rect(-58.269, -58.266, -37.819, -37.816),
                    clock.instant(),
                )
            val neighbors = active.filterNot { it.id == target.id }
            assertTrue(
                repo.replace(
                    field.id,
                    neighbors + target,
                    neighbors +
                        editedTarget,
                ) is SectorSaveResult.Saved,
            )
            assertEquals(40L, db.livestockDao().headSumForSector(bystander.id.value))
            assertEquals(false, repo.sector(field.id, target.id).first()?.archived)

            // 2) SectorEditorViewModel exclusionReplacement shape: affected remainder keeps ID, plus new sector.
            active = repo.sectors(field.id).first()
            val remainder =
                target.edited(
                    target.classification,
                    target.name,
                    rect(-58.27, -58.268, -37.82, -37.815),
                    clock.instant(),
                )
            val carved =
                sectorPayload(
                    field.id,
                    "s-carved",
                    SectorClassification.LIVESTOCK,
                    "Recorte",
                    rect(-58.2678, -58.265, -37.82, -37.815),
                )
            assertTrue(
                repo.replace(
                    field.id,
                    active,
                    active.map {
                        if (it.id ==
                            target.id
                        ) {
                            remainder
                        } else {
                            it
                        }
                    } + carved,
                ) is SectorSaveResult.Saved,
            )
            assertEquals(40L, db.livestockDao().headSumForSector(bystander.id.value))

            // 3) SectorSplitViewModel shape: kept (all except split source) + created children.
            active = repo.sectors(field.id).first()
            val splitTarget = active.single { it.id == target.id }
            val c1 =
                sectorPayload(
                    field.id,
                    "s-sp-1",
                    SectorClassification.LIVESTOCK,
                    "H1",
                    rect(-58.27, -58.269, -37.82, -37.815),
                )
            val c2 =
                sectorPayload(
                    field.id,
                    "s-sp-2",
                    SectorClassification.LIVESTOCK,
                    "H2",
                    rect(-58.269, -58.268, -37.82, -37.815),
                )
            val splitRes =
                repo.replace(
                    field.id,
                    active,
                    active.filterNot { it.id == splitTarget.id } +
                        listOf(c1, c2),
                )
            assertTrue(splitRes is SectorSaveResult.Saved, "split bystanders with head>0 must not fail: $splitRes")
            assertEquals(40L, db.livestockDao().headSumForSector(bystander.id.value))
            assertEquals(true, repo.sector(field.id, target.id).first()?.archived)
            assertEquals(
                "Objetivo",
                repo
                    .sector(field.id, target.id)
                    .first()
                    ?.name
                    ?.value,
            )

            // 4) SharedBoundaryEditorViewModel shape: previewSharedBoundaryEdit then replace on active sectors.
            active = repo.sectors(field.id).first()
            val freshField = fields.field(field.id).first() ?: field
            val currentLeft = active.single { it.id == left.id }
            val currentRight = active.single { it.id == right.id }
            val shared = assertNotNull(sharedBoundaryBetween(currentLeft, currentRight))
            val replacement = listOf(shared.first(), GeoPoint(-37.815, -58.276), shared.last())
            val preview =
                previewSharedBoundaryEdit(
                    SharedBoundaryEditRequest(
                        freshField,
                        active,
                        left.id,
                        right.id,
                        shared,
                        replacement,
                        clock.instant(),
                    ),
                )
            assertNotNull(
                preview,
                "shared boundary preview must be valid with bystanders and no archived interference",
            )
            assertTrue(repo.replace(field.id, active, preview.sectors) is SectorSaveResult.Saved)
            assertEquals(40L, db.livestockDao().headSumForSector(bystander.id.value))
            assertEquals(1, repo.archivedSectors(field.id).first().size)
        }

    @Test
    fun `cancelled coroutine does not archive and propagates CancellationException`() =
        runBlocking {
            val db = databases.memory()
            val field = seedField(db)
            val sector = createSector(db, field, "s-cancel", rect(-58.28, -58.275, -37.82, -37.81))
            val repo = RoomSectorRepository(db, clock)
            val job = kotlinx.coroutines.Job().apply { cancel() }
            assertFailsWith<CancellationException> {
                withContext(job) { repo.archive(field.id, sector.id) }
            }
            assertEquals(false, repo.sector(field.id, sector.id).first()?.archived)
        }

    @Test
    fun `deterministic two-connection lock test blocks archive behind uncommitted head insert`() =
        runBlocking {
            val name = "arc-lock-probe.db"
            val db1 = databases.file(name)
            val db2 = databases.file(name)
            val field = seedField(db1)
            val sector = createSector(db1, field, "s-race", rect(-58.28, -58.275, -37.82, -37.81))
            val repo2 = RoomSectorRepository(db2, clock)
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)

            val writer =
                async(Dispatchers.IO) {
                    db1.withTransaction {
                        db1.livestockDao().insertOperation(
                            operationEntity("op-conc-head", epochDay, 50L, LivestockMovementType.ADDITION),
                        )
                        db1.livestockDao().insertEntries(
                            entriesEntity(
                                "op-conc-head",
                                EntryDraft(sector.id.value, field.id.value, CattleCategory.COW, 5L),
                            ),
                        )
                        entered.countDown()
                        withContext(Dispatchers.IO) { release.await(20, TimeUnit.SECONDS) }
                    }
                }
            assertTrue(entered.await(20, TimeUnit.SECONDS), "writer must enter uncommitted insert")
            val archiveDeferred = async(Dispatchers.Default) { repo2.archive(field.id, sector.id) }
            val early = withTimeoutOrNull(250) { archiveDeferred.await() }
            assertNull(early, "archive must not commit while uncommitted +5 head insert holds write lock")
            release.countDown()
            writer.await()
            val outcome = withTimeout(20_000) { archiveDeferred.await() }
            assertEquals(rejectedProblem(SectorProblem.LIVESTOCK_HEAD_REMAINING, sector.id), outcome)
            assertEquals(5L, db2.livestockDao().headSumForSector(sector.id.value))
            assertEquals(false, repo2.sector(field.id, sector.id).first()?.archived)
        }

    @Test
    fun `concurrent archive attempts on two connections serialize to one archived row`() =
        runBlocking {
            repeat(6) { trial ->
                val name = "arc-multi-$trial.db"
                val db1 = databases.file(name)
                val db2 = databases.file(name)
                val field = seedField(db1, "f-$trial")
                val sector = createSector(db1, field, "s-multi-$trial", rect(-58.28, -58.275, -37.82, -37.81))
                recordEntries(
                    db1,
                    "op-z-$trial",
                    LivestockMovementType.INITIAL_LOAD,
                    (100 + trial).toLong(),
                    listOf(EntryDraft(sector.id.value, field.id.value, CattleCategory.COW, 0L)),
                )
                val r1 = RoomSectorRepository(db1, clock)
                val r2 = RoomSectorRepository(db2, clock)
                val gate = CountDownLatch(1)
                val jobs =
                    List(6) { i ->
                        async(Dispatchers.Default) {
                            gate.await()
                            if (i % 2 == 0) r1.archive(field.id, sector.id) else r2.archive(field.id, sector.id)
                        }
                    }
                gate.countDown()
                val results = withTimeout(20_000) { jobs.awaitAll() }
                assertTrue(results.all { it is SectorSaveResult.Saved })
                assertEquals(0L, db1.livestockDao().headSumForSector(sector.id.value))
                assertEquals(1, r1.archivedSectors(field.id).first().size)
                assertEquals(1, db2.fieldSectorDao().findForField(field.id.value).size)
                assertTrue(
                    db2
                        .fieldSectorDao()
                        .findForField(field.id.value)
                        .single()
                        .archived,
                )
            }
        }

    private suspend fun recordEntries(
        db: AgroDatabase,
        opId: String,
        kind: LivestockMovementType,
        sequence: Long,
        entries: List<EntryDraft>,
    ) {
        db.withTransaction {
            insertOperationWithEntries(
                db,
                operationEntity(opId, epochDay, sequence, kind),
                entriesEntity(opId, *entries.toTypedArray()),
            )
        }
    }

    private suspend fun seedField(
        db: AgroDatabase,
        id: String = "f1",
        boundary: FieldBoundary? = defaultBoundary(),
    ): Field =
        (
            RoomFieldRepository(
                db,
                clock,
            ).create(
                fieldId(id),
                values("Campo $id", "100", agriculture = true, livestock = true),
                boundary,
            ) as FieldSaveResult.Saved
        ).field

    private suspend fun createSector(
        db: AgroDatabase,
        field: Field,
        id: String,
        geometry: SectorGeometry,
        classification: SectorClassification = SectorClassification.LIVESTOCK,
        name: String? = "Lote $id",
    ): FieldSector {
        val payload = sectorPayload(field.id, id, classification, name, geometry)
        val result = RoomSectorRepository(db, clock).create(field.id, payload)
        return assertIsSaved(result).single { it.id == payload.id }
    }

    private fun assertIsSaved(result: SectorSaveResult): List<FieldSector> {
        assertTrue(result is SectorSaveResult.Saved, "expected Saved, got $result")
        return result.sectors
    }

    private fun sectorPayload(
        owner: com.joseslavkis.agro.mobile.core.domain.fields.FieldId,
        id: String,
        classification: SectorClassification,
        name: String?,
        geometry: SectorGeometry,
    ): FieldSector =
        FieldSector(
            id = requireNotNull(SectorId.parse(id)),
            fieldId = owner,
            classification = classification,
            name = name?.let(::sectorName),
            geometry = geometry,
            createdAt = Instant.parse("2026-12-01T00:00:00Z"),
            modifiedAt = Instant.parse("2026-12-01T00:00:00Z"),
        )

    private fun sectorName(raw: String): SectorName = requireNotNull(SectorName.parse(raw))

    private fun defaultBoundary(): FieldBoundary =
        requireNotNull(
            FieldBoundary.create(
                listOf(
                    GeoPoint(-37.82, -58.28),
                    GeoPoint(-37.82, -58.26),
                    GeoPoint(-37.80, -58.26),
                    GeoPoint(-37.80, -58.28),
                ),
            ),
        )

    private fun rect(
        lonMin: Double,
        lonMax: Double,
        latMin: Double,
        latMax: Double,
    ): SectorGeometry =
        requireNotNull(
            SectorGeometry.create(
                listOf(
                    SectorPolygon(
                        listOf(
                            GeoPoint(latMin, lonMin),
                            GeoPoint(latMin, lonMax),
                            GeoPoint(latMax, lonMax),
                            GeoPoint(latMax, lonMin),
                        ),
                    ),
                ),
            ),
        )

    private fun rejectedProblem(
        problem: SectorProblem,
        id: SectorId,
    ): SectorSaveResult.Rejected = SectorSaveResult.Rejected(listOf(SectorPartitionIssue.Invalid(id, problem)))

    private fun fullSnapshot(db: AgroDatabase): Map<String, List<List<String>>> =
        mapOf(
            "fields" to queryRows(db, "SELECT * FROM fields ORDER BY id"),
            "field_sectors" to queryRows(db, "SELECT * FROM field_sectors ORDER BY id"),
            "livestock_operations" to queryRows(db, "SELECT * FROM livestock_operations ORDER BY id"),
            "livestock_entries" to queryRows(db, "SELECT * FROM livestock_entries ORDER BY id"),
        )

    private fun ledgerSnapshot(db: AgroDatabase): Map<String, List<List<String>>> =
        mapOf(
            "operations" to queryRows(db, "SELECT * FROM livestock_operations ORDER BY id"),
            "entries" to queryRows(db, "SELECT * FROM livestock_entries ORDER BY id"),
        )

    private fun sectorRowMap(
        db: AgroDatabase,
        id: String,
    ): Map<String, String> {
        val rows =
            queryRows(
                db,
                "SELECT id, fieldId, classification, name, geometryGeoJson, createdAtSeconds, createdAtNanos, " +
                    "modifiedAtSeconds, modifiedAtNanos, archived FROM field_sectors WHERE id = '$id'",
            )
        assertEquals(1, rows.size)
        val names =
            listOf(
                "id",
                "fieldId",
                "classification",
                "name",
                "geometryGeoJson",
                "createdAtSeconds",
                "createdAtNanos",
                "modifiedAtSeconds",
                "modifiedAtNanos",
                "archived",
            )
        return names.zip(rows.single()).toMap()
    }

    private fun queryRows(
        db: AgroDatabase,
        sql: String,
    ): List<List<String>> =
        db.openHelper.readableDatabase.query(sql).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        (0 until cursor.columnCount).map { i ->
                            when (cursor.getType(i)) {
                                Cursor.FIELD_TYPE_NULL -> {
                                    "N"
                                }

                                Cursor.FIELD_TYPE_BLOB -> {
                                    "B:" +
                                        cursor.getBlob(i).joinToString("") { "%02x".format(it) }
                                }

                                else -> {
                                    cursor.getString(i)
                                }
                            }
                        },
                    )
                }
            }
        }
}
