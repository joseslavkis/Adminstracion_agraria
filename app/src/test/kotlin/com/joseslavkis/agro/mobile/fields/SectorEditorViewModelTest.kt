package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.io.IOException
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SectorEditorViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val at = Instant.parse("2026-12-30T12:00:00Z")
    private val boundary =
        requireNotNull(
            FieldBoundary.create(
                listOf(
                    GeoPoint(-37.82, -58.28),
                    GeoPoint(-37.82, -58.27),
                    GeoPoint(-37.81, -58.27),
                    GeoPoint(-37.81, -58.28),
                ),
            ),
        )
    private val westPoints =
        listOf(
            GeoPoint(-37.82, -58.28),
            GeoPoint(-37.82, -58.275),
            GeoPoint(-37.81, -58.275),
            GeoPoint(-37.81, -58.28),
        )

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun loadsFieldAndDetectsMissingPerimeterOrField() =
        runTest(dispatcher) {
            val editor = editor(FakeFieldRepository(listOf(field())), FakeSectorRepository())
            runCurrent()
            val ready = editor.uiState.value
            assertEquals(SectorEditorLoadStatus.READY, ready.loadStatus)
            assertEquals(boundary, ready.fieldBoundary)

            val noPerimeter =
                editor(
                    FakeFieldRepository(listOf(field(boundaryValue = null))),
                    FakeSectorRepository(),
                )
            runCurrent()
            assertEquals(SectorEditorLoadStatus.NO_PERIMETER, noPerimeter.uiState.value.loadStatus)

            val missing =
                editor(FakeFieldRepository(emptyList()), FakeSectorRepository())
            runCurrent()
            assertEquals(SectorEditorLoadStatus.NOT_FOUND, missing.uiState.value.loadStatus)

            val failedFields = FakeFieldRepository(listOf(field())).apply { fieldsFailure = IOException("boom") }
            val failed = editor(failedFields, FakeSectorRepository())
            runCurrent()
            assertEquals(SectorEditorLoadStatus.ERROR, failed.uiState.value.loadStatus)
        }

    @Test
    fun drawsAndClosesValidSectorGeometry() =
        runTest(dispatcher) {
            val editor = editor(FakeFieldRepository(listOf(field())), FakeSectorRepository())
            runCurrent()
            westPoints.forEach(editor::addVertex)
            runCurrent()
            assertTrue(editor.uiState.value.openPathValid == true)
            assertTrue(editor.uiState.value.canClose)
            editor.closeShape()
            runCurrent()
            val closed = editor.uiState.value
            assertFalse(closed.drawing)
            assertTrue(closed.closedValid)
            assertNull(closed.problem)
            assertNotNull(closed.estimatedArea)
            assertFalse(closed.canConfirm)
            editor.selectClassification(SectorClassification.AGRICULTURAL)
            assertTrue(editor.uiState.value.canConfirm)
        }

    @Test
    @Suppress("LongMethod") // One end-to-end draft, reopen and save scenario.
    fun editsExistingSectorInPlaceAndPreservesOtherRings() =
        runTest(dispatcher) {
            val hole =
                listOf(
                    GeoPoint(-37.818, -58.279),
                    GeoPoint(-37.818, -58.278),
                    GeoPoint(-37.817, -58.278),
                    GeoPoint(-37.817, -58.279),
                )
            val geometry = requireNotNull(SectorGeometry.create(listOf(SectorPolygon(westPoints, listOf(hole)))))
            val original = sector("existing", geometry)
            val fields = FakeFieldRepository(listOf(field()))
            val sectors = FakeSectorRepository(listOf(original))
            val draft = SavedStateHandle()

            fun open() =
                SectorEditorViewModel(
                    fields,
                    sectors,
                    fieldId(),
                    savedStateHandle = draft,
                    calculationDispatcher = dispatcher,
                    sectorId = original.id,
                )
            val editor = open()
            runCurrent()
            assertEquals(westPoints, editor.uiState.value.vertices)
            assertFalse(editor.uiState.value.drawing)
            assertFalse(editor.uiState.value.isDirty)
            assertTrue(editor.uiState.value.closedValid)
            assertEquals(2, editor.uiState.value.editRingCount)
            editor.selectRing(1)
            assertEquals(hole, editor.uiState.value.vertices)
            val point = GeoPoint(-37.8185, -58.279)
            editor.startDrag(BoundaryHit.Vertex(0))
            editor.updateDrag(point)
            runCurrent()
            editor.finishDrag(point)
            runCurrent()
            editor.selectRing(0)
            editor.updateName("Lote ajustado")
            assertTrue(editor.uiState.value.isDirty)
            assertEquals(listOf(original), sectors.sectors(fieldId()).first())
            val reopened = editor(fields, sectors, sectorId = original.id)
            runCurrent()
            assertFalse(reopened.uiState.value.isDirty)
            assertEquals("", reopened.uiState.value.sectorName)
            reopened.selectRing(1)
            assertEquals(hole, reopened.uiState.value.vertices)

            val restored = open()
            runCurrent()
            assertTrue(restored.uiState.value.canConfirm)
            restored.save()
            runCurrent()
            val saved = sectors.sectors(fieldId()).first().single()
            assertEquals(original.id, restored.uiState.value.savedSectorId)
            assertEquals(original.id, saved.id)
            assertEquals(original.fieldId, saved.fieldId)
            assertEquals(original.createdAt, saved.createdAt)
            assertEquals("Lote ajustado", saved.name?.value)
            assertEquals(
                westPoints,
                saved.geometry.polygons
                    .single()
                    .shell,
            )
            assertEquals(
                listOf(point) + hole.drop(1),
                saved.geometry.polygons
                    .single()
                    .holes
                    .single(),
            )
        }

    @Test
    fun refusesToRestoreAnEditOverAnExternallyChangedSector() =
        runTest(dispatcher) {
            val original = sector("existing", requireNotNull(SectorGeometry.create(listOf(SectorPolygon(westPoints)))))
            val fields = FakeFieldRepository(listOf(field()))
            val sectors = FakeSectorRepository(listOf(original))
            val saved = SavedStateHandle()
            val opened = editor(fields, sectors, saved, original.id)
            runCurrent()
            opened.updateName("Borrador")
            val newer = original.copy(name = SectorName.parse("Actualización"))
            sectors.replaceStored(listOf(newer))
            runCurrent()
            val restored = editor(fields, sectors, saved, original.id)
            runCurrent()
            assertEquals(SectorEditorLoadStatus.STALE, opened.uiState.value.loadStatus)
            assertEquals(SectorEditorLoadStatus.STALE, restored.uiState.value.loadStatus)
            assertFalse(restored.uiState.value.canConfirm)
            restored.save()
            runCurrent()
            assertEquals(listOf(newer), sectors.sectors(fieldId()).first())
        }

    @Test
    fun reportsOutsidePerimeterOverlapAndOpenPathProblems() =
        runTest(dispatcher) {
            val field = field()
            val overlapping =
                sector(
                    "existing",
                    requireNotNull(SectorGeometry.create(listOf(SectorPolygon(westPoints)))),
                )
            val overlapEditor = editor(FakeFieldRepository(listOf(field)), FakeSectorRepository(listOf(overlapping)))
            runCurrent()
            assertEquals(listOf(overlapping), overlapEditor.uiState.value.contextSectors)
            westPoints.forEach(overlapEditor::addVertex)
            runCurrent()
            overlapEditor.closeShape()
            runCurrent()
            assertEquals(SectorDraftProblem.OVERLAP, overlapEditor.uiState.value.problem)
            assertFalse(overlapEditor.uiState.value.closedValid)
            assertFalse(overlapEditor.uiState.value.closedValid)

            val outsideEditor = editor(FakeFieldRepository(listOf(field)), FakeSectorRepository())
            runCurrent()
            outsideEditor.addVertex(GeoPoint(-37.82, -58.28))
            outsideEditor.addVertex(GeoPoint(-37.82, -58.275))
            outsideEditor.addVertex(GeoPoint(-37.90, -58.275))
            runCurrent()
            assertEquals(SectorDraftProblem.OUTSIDE_PERIMETER, outsideEditor.uiState.value.problem)
            assertFalse(outsideEditor.uiState.value.canClose)

            val invalidEditor = editor(FakeFieldRepository(listOf(field)), FakeSectorRepository())
            runCurrent()
            invalidEditor.addVertex(GeoPoint(-37.82, -58.28))
            invalidEditor.addVertex(GeoPoint(-37.81, -58.275))
            invalidEditor.addVertex(GeoPoint(-37.82, -58.275))
            invalidEditor.addVertex(GeoPoint(-37.81, -58.28))
            runCurrent()
            assertFalse(invalidEditor.uiState.value.openPathValid == true)
            assertEquals(SectorDraftProblem.INVALID_GEOMETRY, invalidEditor.uiState.value.problem)
        }

    @Test
    fun dragPreviewValidatesAndUndoRestoresSingleOperation() =
        runTest(dispatcher) {
            val editor = editor(FakeFieldRepository(listOf(field())), FakeSectorRepository())
            runCurrent()
            westPoints.forEach(editor::addVertex)
            runCurrent()
            editor.closeShape()
            runCurrent()
            assertTrue(editor.uiState.value.closedValid)
            editor.startDrag(BoundaryHit.Vertex(0))
            editor.updateDrag(GeoPoint(-37.819, -58.279))
            assertFalse(
                editor.uiState.value.drag
                    ?.valid == true,
            )
            runCurrent()
            assertTrue(
                editor.uiState.value.drag
                    ?.valid == true,
            )
            editor.finishDrag(GeoPoint(-37.819, -58.279))
            runCurrent()
            assertEquals(
                GeoPoint(-37.819, -58.279),
                editor.uiState.value.vertices
                    .first(),
            )
            assertTrue(editor.uiState.value.closedValid)
            editor.undo()
            runCurrent()
            assertEquals(westPoints, editor.uiState.value.vertices)
            assertTrue(editor.uiState.value.closedValid)
        }

    @Test
    fun cancelDragRevalidatesAfterInvalidPreview() =
        runTest(dispatcher) {
            val editor = editor(FakeFieldRepository(listOf(field())), FakeSectorRepository())
            runCurrent()
            westPoints.forEach(editor::addVertex)
            runCurrent()
            editor.closeShape()
            runCurrent()
            editor.startDrag(BoundaryHit.Vertex(0))
            editor.updateDrag(GeoPoint(-37.90, -58.90))
            runCurrent()
            assertEquals(SectorDraftProblem.OUTSIDE_PERIMETER, editor.uiState.value.dragProblem)
            editor.cancelDrag()
            runCurrent()
            val state = editor.uiState.value
            assertNull(state.drag)
            assertNull(state.dragProblem)
            assertTrue(state.closedValid)
            assertEquals(westPoints, state.vertices)
        }

    @Test
    fun deleteSelectedVertexRemovesPointAndUndoRestoresIt() =
        runTest(dispatcher) {
            val editor = editor(FakeFieldRepository(listOf(field())), FakeSectorRepository())
            runCurrent()
            westPoints.forEach(editor::addVertex)
            runCurrent()
            editor.selectVertex(1)
            editor.deleteSelectedVertex()
            runCurrent()
            assertEquals(3, editor.uiState.value.vertices.size)
            assertEquals(westPoints - westPoints[1], editor.uiState.value.vertices)
            assertTrue(editor.uiState.value.openPathValid == true)
            editor.undo()
            runCurrent()
            assertEquals(westPoints, editor.uiState.value.vertices)
        }

    @Test
    fun externalPerimeterChangeRevalidatesAndPreservesDraft() =
        runTest(dispatcher) {
            val fields = FakeFieldRepository(listOf(field()))
            val editor = editor(fields, FakeSectorRepository())
            runCurrent()
            westPoints.forEach(editor::addVertex)
            runCurrent()
            editor.closeShape()
            runCurrent()
            assertTrue(editor.uiState.value.closedValid)
            val eastBoundary =
                requireNotNull(
                    FieldBoundary.create(
                        listOf(
                            GeoPoint(-37.82, -58.276),
                            GeoPoint(-37.82, -58.27),
                            GeoPoint(-37.81, -58.27),
                            GeoPoint(-37.81, -58.276),
                        ),
                    ),
                )
            fields.replaceStored(field().copy(boundary = eastBoundary))
            runCurrent()
            val state = editor.uiState.value
            assertEquals(westPoints, state.vertices)
            assertEquals(SectorDraftProblem.OUTSIDE_PERIMETER, state.problem)
            assertFalse(state.closedValid)
            assertFalse(state.closedValid)
        }

    @Test
    fun allowsOnlyCompatibleClassifications() =
        runTest(dispatcher) {
            val editor = editor(FakeFieldRepository(listOf(field())), FakeSectorRepository())
            runCurrent()
            assertEquals(
                listOf(SectorClassification.AGRICULTURAL, SectorClassification.NON_PRODUCTIVE),
                editor.uiState.value.allowedClassifications,
            )
            editor.selectClassification(SectorClassification.LIVESTOCK)
            assertNull(editor.uiState.value.classification)
            editor.selectClassification(SectorClassification.NON_PRODUCTIVE)
            assertEquals(SectorClassification.NON_PRODUCTIVE, editor.uiState.value.classification)
        }

    @Test
    fun savesSectorWithClassificationAndOptionalName() =
        runTest(dispatcher) {
            val field = field()
            val fields = FakeFieldRepository(listOf(field))
            val sectors = FakeSectorRepository()
            val editor = editor(fields, sectors)
            runCurrent()
            westPoints.forEach(editor::addVertex)
            runCurrent()
            editor.closeShape()
            runCurrent()
            editor.selectClassification(SectorClassification.AGRICULTURAL)
            editor.updateName("  Lote Norte  ")
            assertTrue(editor.uiState.value.canConfirm)
            editor.save()
            runCurrent()
            val saved = editor.uiState.value
            assertNotNull(saved.savedSectorId)
            assertFalse(saved.saving)
            assertFalse(saved.saveFailed)
            val stored = sectors.sectors(field.id).first().single()
            assertEquals(saved.savedSectorId, stored.id)
            assertEquals(SectorClassification.AGRICULTURAL, stored.classification)
            assertEquals("Lote Norte", stored.name?.value)
            assertEquals(
                westPoints,
                stored.geometry.polygons
                    .single()
                    .shell,
            )
        }

    @Test
    fun restoresPersistedDraftAndRevalidatesIt() =
        runTest(dispatcher) {
            val saved = SavedStateHandle()
            saved["sectorEditor.vertices"] = encodePoints(westPoints)
            saved["sectorEditor.drawing"] = false
            saved["sectorEditor.classification"] = "AGRICULTURAL"
            saved["sectorEditor.name"] = "Borrador"
            val editor = editor(FakeFieldRepository(listOf(field())), FakeSectorRepository(), saved)
            runCurrent()
            val restored = editor.uiState.value
            assertEquals(westPoints, restored.vertices)
            assertFalse(restored.drawing)
            assertEquals(SectorClassification.AGRICULTURAL, restored.classification)
            assertEquals("Borrador", restored.sectorName)
            assertTrue(restored.closedValid)
            assertTrue(restored.canConfirm)
            assertTrue(restored.isDirty)
        }

    @Test
    fun incompatibleSelectedClassificationIsClearedWhenFieldChanges() =
        runTest(dispatcher) {
            val fields = FakeFieldRepository(listOf(field()))
            val editor = editor(fields, FakeSectorRepository())
            runCurrent()
            editor.selectClassification(SectorClassification.AGRICULTURAL)
            fields.replaceStored(field(agriculture = false, livestock = true))
            runCurrent()
            assertNull(editor.uiState.value.classification)
            assertEquals(
                listOf(SectorClassification.LIVESTOCK, SectorClassification.NON_PRODUCTIVE),
                editor.uiState.value.allowedClassifications,
            )
        }

    @Test
    fun offersExclusionPreviewInsideExistingSectorAndReassignsAtomically() =
        runTest(dispatcher) {
            val field = field()
            val existing =
                sector("existing", requireNotNull(SectorGeometry.create(listOf(SectorPolygon(westPoints))))).copy(
                    name = requireNotNull(SectorName.parse("Potrero Oeste")),
                )
            val sectors = FakeSectorRepository(listOf(existing))
            val editor = editor(FakeFieldRepository(listOf(field)), sectors)
            runCurrent()
            val draftPoints =
                listOf(
                    GeoPoint(-37.82, -58.28),
                    GeoPoint(-37.82, -58.2775),
                    GeoPoint(-37.815, -58.2775),
                    GeoPoint(-37.815, -58.28),
                )
            draftPoints.forEach(editor::addVertex)
            runCurrent()
            editor.closeShape()
            runCurrent()
            val closed = editor.uiState.value
            assertNull(closed.problem)
            assertTrue(closed.closedValid)
            val plan = assertNotNull(closed.exclusion)
            assertEquals(existing.id, plan.affected.id)
            assertTrue(
                assertNotNull(plan.remainingArea).squareMeters < assertNotNull(plan.affectedArea).squareMeters,
            )
            assertEquals(plan.newArea, closed.estimatedArea)
            assertFalse(closed.canConfirm)
            editor.selectClassification(SectorClassification.NON_PRODUCTIVE)
            assertTrue(editor.uiState.value.canConfirm)
            editor.save()
            runCurrent()
            val saved = editor.uiState.value
            val savedId = assertNotNull(saved.savedSectorId)
            assertFalse(saved.saveFailed)
            val stored = sectors.sectors(field.id).first()
            assertEquals(2, stored.size)
            val remained = stored.single { it.id == existing.id }
            assertEquals(existing.createdAt, remained.createdAt)
            assertEquals(existing.name, remained.name)
            assertEquals(SectorClassification.AGRICULTURAL, remained.classification)
            assertEquals(plan.remainder, remained.geometry)
            val created = stored.single { it.id == savedId }
            assertEquals(SectorClassification.NON_PRODUCTIVE, created.classification)
            assertEquals(
                draftPoints,
                created.geometry.polygons
                    .single()
                    .shell,
            )
        }

    @Test
    fun partialOverlapStaysRejectedWithoutExclusionPlan() =
        runTest(dispatcher) {
            val existing = sector("existing", requireNotNull(SectorGeometry.create(listOf(SectorPolygon(westPoints)))))
            val editor =
                editor(
                    FakeFieldRepository(listOf(field())),
                    FakeSectorRepository(listOf(existing)),
                )
            runCurrent()
            listOf(
                GeoPoint(-37.82, -58.278),
                GeoPoint(-37.82, -58.272),
                GeoPoint(-37.815, -58.272),
                GeoPoint(-37.815, -58.278),
            ).forEach(editor::addVertex)
            runCurrent()
            editor.closeShape()
            runCurrent()
            val state = editor.uiState.value
            assertEquals(SectorDraftProblem.OVERLAP, state.problem)
            assertNull(state.exclusion)
            assertFalse(state.closedValid)
        }

    @Test
    fun failedSaveCannotRebaseDraftOntoNewerTarget() =
        runTest(dispatcher) {
            val original = sector("existing", requireNotNull(SectorGeometry.create(listOf(SectorPolygon(westPoints)))))
            val newer = original.copy(name = SectorName.parse("Newer name"))
            val stored = FakeSectorRepository(listOf(original))
            val releaseFailure = CompletableDeferred<Unit>()
            val repository =
                object : SectorRepository by stored {
                    var calls = 0

                    override suspend fun replace(
                        fieldId: FieldId,
                        expected: List<FieldSector>,
                        proposed: List<FieldSector>,
                    ): SectorSaveResult {
                        if (++calls == 1) {
                            releaseFailure.await()
                            throw IOException("First attempt failed")
                        }
                        return stored.replace(fieldId, expected, proposed)
                    }
                }
            val vm =
                SectorEditorViewModel(
                    FakeFieldRepository(listOf(field())),
                    repository,
                    fieldId(),
                    calculationDispatcher = dispatcher,
                    sectorId = original.id,
                )
            runCurrent()
            vm.updateName("Old draft")
            vm.save()
            runCurrent()
            assertTrue(vm.uiState.value.saving)
            stored.replaceStored(listOf(newer))
            runCurrent()
            releaseFailure.complete(Unit)
            runCurrent()
            assertEquals(listOf(newer), stored.sectors(fieldId()).first())
            vm.save()
            runCurrent()
            assertEquals(listOf(newer), stored.sectors(fieldId()).first())
            assertEquals(1, repository.calls)
            assertEquals(SectorEditorLoadStatus.STALE, vm.uiState.value.loadStatus)
        }

    private fun editor(
        fields: FakeFieldRepository,
        sectors: FakeSectorRepository,
        saved: SavedStateHandle = SavedStateHandle(),
        sectorId: SectorId? = null,
    ): SectorEditorViewModel =
        SectorEditorViewModel(
            fields,
            sectors,
            fieldId(),
            savedStateHandle = saved,
            calculationDispatcher = dispatcher,
            sectorId = sectorId,
        )

    private fun fieldId(): FieldId = requireNotNull(FieldId.parse("field-1"))

    private fun field(
        agriculture: Boolean = true,
        livestock: Boolean = false,
        boundaryValue: FieldBoundary? = boundary,
    ): Field =
        Field.create(
            id = fieldId(),
            values =
                FieldValues(
                    name = requireNotNull(FieldName.parse("La Esperanza")),
                    area = requireNotNull(Hectares.parse("90")),
                    activities = requireNotNull(FieldActivities.of(agriculture, livestock)),
                ),
            at = at,
            boundary = boundaryValue,
        )

    private fun sector(
        id: String,
        geometry: SectorGeometry,
    ): FieldSector =
        FieldSector(
            id = requireNotNull(SectorId.parse(id)),
            fieldId = fieldId(),
            classification = SectorClassification.AGRICULTURAL,
            name = null,
            geometry = geometry,
            createdAt = at,
            modifiedAt = at,
        )
}
