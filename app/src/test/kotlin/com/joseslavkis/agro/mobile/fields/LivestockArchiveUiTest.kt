@file:Suppress("MaxLineLength")

package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.LoadState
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
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPartitionIssue
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.SectorProblem
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
import com.joseslavkis.agro.mobile.livestock.history.FakeLivestockRepository
import com.joseslavkis.agro.mobile.livestock.history.LivestockHistoryScope
import com.joseslavkis.agro.mobile.livestock.history.testSector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LivestockArchiveViewModelTest {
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
    private val westRing =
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
    fun archiveSectorMovesSectorIntoArchivedSectorsAndClearsSelection() =
        runTest(dispatcher) {
            val field = testField("f1", "La Esperanza", "90", agriculture = true, livestock = true)
            val sector = testSector("s-1", "f1", "Potrero Viejo")
            val sectors = FakeSectorRepository(listOf(sector), historySectorIds = setOf(sector.id))
            val viewModel =
                FieldDetailViewModel(FakeFieldRepository(listOf(field)), field.id, sectors, dispatcher)
            val states = mutableListOf<LoadState<FieldListItem>>()
            backgroundScope.launch { viewModel.uiState.collect { states += it } }
            val archivedStates = mutableListOf<List<FieldSector>>()
            backgroundScope.launch { viewModel.archivedSectors.collect { archivedStates += it } }
            runCurrent()
            assertEquals(listOf(sector), assertIs<LoadState.Content<FieldListItem>>(states.last()).value.sectors)
            assertEquals(emptyList(), archivedStates.last())

            viewModel.select(SectorSelection.Sector(sector.id))
            viewModel.archiveSector(sector.id)
            runCurrent()

            val status = viewModel.sectorAdminStatus.value
            assertEquals(SectorAdminOperation.ARCHIVED, status.completed)
            assertFalse(status.failed)
            assertFalse(status.livestockHeadRemaining)
            assertFalse(status.livestockHistory)
            assertEquals(SectorSelection.Field, viewModel.selection.value)
            assertEquals(emptyList(), assertIs<LoadState.Content<FieldListItem>>(states.last()).value.sectors)
            val archived = archivedStates.last()
            assertEquals(1, archived.size)
            val stored = archived.single()
            assertEquals(sector.id, stored.id)
            assertEquals(sector.name, stored.name)
            assertEquals(sector.classification, stored.classification)
            assertEquals(sector.geometry, stored.geometry)
            assertTrue(stored.archived)
            assertEquals(emptyList(), sectors.sectors(field.id).first())
        }

    @Test
    fun archiveSectorWithRemainingHeadReportsSpecificStatusWithoutArchiving() =
        runTest(dispatcher) {
            val field = testField("f1", "La Esperanza", "90", agriculture = true, livestock = true)
            val sector = testSector("s-1", "f1", "Potrero Viejo")
            val sectors =
                FakeSectorRepository(
                    initialSectors = listOf(sector),
                    historySectorIds = setOf(sector.id),
                    headBySector = mapOf(sector.id to 2L),
                )
            val viewModel =
                FieldDetailViewModel(FakeFieldRepository(listOf(field)), field.id, sectors, dispatcher)
            viewModel.select(SectorSelection.Sector(sector.id))
            viewModel.archiveSector(sector.id)
            runCurrent()

            val status = viewModel.sectorAdminStatus.value
            assertTrue(status.failed)
            assertTrue(status.livestockHeadRemaining)
            assertFalse(status.livestockHistory)
            assertNull(status.completed)
            assertEquals(SectorSelection.Sector(sector.id), viewModel.selection.value)
            assertEquals(listOf(sector), sectors.sectors(field.id).first())
            assertEquals(emptyList(), sectors.archivedSectors(field.id).first())
        }

    @Test
    fun archivedDeletionAndActiveReclassificationPreserveLivestockHistory() =
        runTest(dispatcher) {
            val field = testField("f1", "La Esperanza", "90", agriculture = true, livestock = true)
            val sector = testSector("s-1", "f1", "Potrero Viejo")
            val sectors = FakeSectorRepository(listOf(sector), historySectorIds = setOf(sector.id))
            val viewModel =
                FieldDetailViewModel(FakeFieldRepository(listOf(field)), field.id, sectors, dispatcher)
            viewModel.uiState.first { it is LoadState.Content }

            assertIs<SectorSaveResult.Saved>(sectors.archive(field.id, sector.id))
            val deleted = assertIs<SectorSaveResult.Rejected>(viewModel.deleteArchived(sector.id))
            assertEquals(
                listOf(SectorPartitionIssue.Invalid(sector.id, SectorProblem.LIVESTOCK_HISTORY)),
                deleted.issues,
            )
            assertEquals(listOf(sector.copy(archived = true)), sectors.archivedSectors(field.id).first())
            sectors.replaceStored(listOf(sector))
            runCurrent()
            assertFalse(viewModel.sectorAdminStatus.value.failed)
            assertFalse(viewModel.sectorAdminStatus.value.livestockHistory)

            viewModel.updateSector(sector.id, SectorClassification.NON_PRODUCTIVE, "Potrero Viejo")
            runCurrent()
            val reclassified = viewModel.sectorAdminStatus.value
            assertTrue(reclassified.failed)
            assertTrue(reclassified.livestockHistory)
            assertFalse(reclassified.livestockHeadRemaining)
            assertNull(reclassified.completed)
            assertEquals(listOf(sector), sectors.sectors(field.id).first())
        }

    @Test
    fun splitRejectedWithRemainingHeadSetsBlockedFlagAndClearsOnEdit() =
        runTest(dispatcher) {
            val field =
                Field.create(
                    id = requireNotNull(FieldId.parse("f1")),
                    values =
                        FieldValues(
                            name = requireNotNull(FieldName.parse("La Esperanza")),
                            area = requireNotNull(Hectares.parse("90")),
                            activities = requireNotNull(FieldActivities.of(false, true)),
                        ),
                    at = at,
                    boundary = boundary,
                )
            val sector =
                FieldSector(
                    id = requireNotNull(SectorId.parse("s-1")),
                    fieldId = field.id,
                    classification = SectorClassification.LIVESTOCK,
                    name = requireNotNull(SectorName.parse("Potrero Viejo")),
                    geometry = requireNotNull(SectorGeometry.create(listOf(SectorPolygon(westRing)))),
                    createdAt = at,
                    modifiedAt = at,
                )
            val sectors =
                FakeSectorRepository(
                    initialSectors = listOf(sector),
                    historySectorIds = setOf(sector.id),
                    headBySector = mapOf(sector.id to 3L),
                )
            val split =
                SectorSplitViewModel(
                    fieldRepository = FakeFieldRepository(listOf(field)),
                    sectorRepository = sectors,
                    fieldId = field.id,
                    sectorId = sector.id,
                    calculationDispatcher = dispatcher,
                )
            runCurrent()
            assertEquals(SectorSplitLoadStatus.READY, split.uiState.value.loadStatus)
            split.addVertex(GeoPoint(-37.82, -58.2775))
            split.addVertex(GeoPoint(-37.81, -58.2775))
            runCurrent()
            assertNotNull(split.uiState.value.preview)
            assertTrue(split.uiState.value.canConfirm)

            split.save()
            runCurrent()
            val blocked = split.uiState.value
            assertTrue(blocked.livestockStockBlocked)
            assertFalse(blocked.saveFailed)
            assertFalse(blocked.saved)
            assertFalse(blocked.saving)
            assertEquals(listOf(sector), sectors.sectors(field.id).first())
            assertEquals(emptyList(), sectors.archivedSectors(field.id).first())

            split.selectClassification(0, SectorClassification.NON_PRODUCTIVE)
            assertFalse(split.uiState.value.livestockStockBlocked)
            assertFalse(split.uiState.value.saveFailed)
        }

    @Test
    fun splitRejectedWithLivestockHistoryAlsoSetsBlockedFlag() =
        runTest(dispatcher) {
            val field =
                Field.create(
                    id = requireNotNull(FieldId.parse("f1")),
                    values =
                        FieldValues(
                            name = requireNotNull(FieldName.parse("La Esperanza")),
                            area = requireNotNull(Hectares.parse("90")),
                            activities = requireNotNull(FieldActivities.of(false, true)),
                        ),
                    at = at,
                    boundary = boundary,
                )
            val sector =
                FieldSector(
                    id = requireNotNull(SectorId.parse("s-1")),
                    fieldId = field.id,
                    classification = SectorClassification.LIVESTOCK,
                    name = requireNotNull(SectorName.parse("Potrero Viejo")),
                    geometry = requireNotNull(SectorGeometry.create(listOf(SectorPolygon(westRing)))),
                    createdAt = at,
                    modifiedAt = at,
                )
            val base = FakeSectorRepository(listOf(sector))
            val rejecting =
                object : SectorRepository by base {
                    override suspend fun replace(
                        fieldId: FieldId,
                        expected: List<FieldSector>,
                        proposed: List<FieldSector>,
                    ): SectorSaveResult =
                        SectorSaveResult.Rejected(
                            listOf(SectorPartitionIssue.Invalid(sector.id, SectorProblem.LIVESTOCK_HISTORY)),
                        )
                }
            val split =
                SectorSplitViewModel(
                    fieldRepository = FakeFieldRepository(listOf(field)),
                    sectorRepository = rejecting,
                    fieldId = field.id,
                    sectorId = sector.id,
                    calculationDispatcher = dispatcher,
                )
            runCurrent()
            split.addVertex(GeoPoint(-37.82, -58.2775))
            split.addVertex(GeoPoint(-37.81, -58.2775))
            runCurrent()
            split.save()
            runCurrent()
            assertTrue(split.uiState.value.livestockStockBlocked)
            assertFalse(split.uiState.value.saveFailed)
            assertFalse(split.uiState.value.saved)
        }

    @Test
    fun archiveSectorRethrowsCancellationInsteadOfReportingFailure() =
        runTest(dispatcher) {
            val field = testField("f1", "La Esperanza", "90", agriculture = true, livestock = true)
            val sector = testSector("s-1", "f1", "Potrero Viejo")
            val base = FakeSectorRepository(listOf(sector))
            val cancelling =
                object : SectorRepository by base {
                    override suspend fun archive(
                        fieldId: FieldId,
                        sectorId: SectorId,
                    ): SectorSaveResult = throw CancellationException("archive cancelled")
                }
            val viewModel =
                FieldDetailViewModel(FakeFieldRepository(listOf(field)), field.id, cancelling, dispatcher)
            viewModel.archiveSector(sector.id)
            runCurrent()
            val status = viewModel.sectorAdminStatus.value
            assertFalse(status.failed)
            assertFalse(status.livestockHeadRemaining)
            assertFalse(status.livestockHistory)
            assertNull(status.completed)
        }

    @Test
    fun sectorEditorMapsLivestockRejectionsToSpecificDraftProblems() =
        runTest(dispatcher) {
            val field =
                Field.create(
                    id = requireNotNull(FieldId.parse("f1")),
                    values =
                        FieldValues(
                            name = requireNotNull(FieldName.parse("La Esperanza")),
                            area = requireNotNull(Hectares.parse("90")),
                            activities = requireNotNull(FieldActivities.of(true, true)),
                        ),
                    at = at,
                    boundary = boundary,
                )
            val sector =
                FieldSector(
                    id = requireNotNull(SectorId.parse("s-1")),
                    fieldId = field.id,
                    classification = SectorClassification.LIVESTOCK,
                    name = null,
                    geometry = requireNotNull(SectorGeometry.create(listOf(SectorPolygon(westRing)))),
                    createdAt = at,
                    modifiedAt = at,
                )

            fun editorWith(issue: SectorPartitionIssue): SectorEditorViewModel {
                val base = FakeSectorRepository(listOf(sector))
                val repository =
                    object : SectorRepository by base {
                        override suspend fun replace(
                            fieldId: FieldId,
                            expected: List<FieldSector>,
                            proposed: List<FieldSector>,
                        ): SectorSaveResult = SectorSaveResult.Rejected(listOf(issue))
                    }
                return SectorEditorViewModel(
                    FakeFieldRepository(listOf(field)),
                    repository,
                    field.id,
                    savedStateHandle = SavedStateHandle(),
                    calculationDispatcher = dispatcher,
                    sectorId = sector.id,
                )
            }

            val head =
                editorWith(SectorPartitionIssue.Invalid(sector.id, SectorProblem.LIVESTOCK_HEAD_REMAINING))
            runCurrent()
            head.updateName("Nuevo nombre")
            head.save()
            runCurrent()
            assertTrue(head.uiState.value.saveFailed)
            assertEquals(SectorDraftProblem.LIVESTOCK_HEAD_REMAINING, head.uiState.value.problem)

            val history =
                editorWith(SectorPartitionIssue.Invalid(sector.id, SectorProblem.LIVESTOCK_HISTORY))
            runCurrent()
            history.updateName("Nuevo nombre")
            history.save()
            runCurrent()
            assertTrue(history.uiState.value.saveFailed)
            assertEquals(SectorDraftProblem.LIVESTOCK_HISTORY, history.uiState.value.problem)

            history.selectClassification(SectorClassification.AGRICULTURAL)
            assertNull(history.uiState.value.problem)
            assertTrue(history.uiState.value.canConfirm)
        }

    @Test
    fun sectorHistoryViewModelRequiresLivestockRepositoryAndScopesToSector() =
        runTest(dispatcher) {
            val field = testField("f1", "La Esperanza", "90", agriculture = true, livestock = true)
            val sector = testSector("s-1", "f1", "Potrero Viejo")
            val fieldRepository = FakeFieldRepository(listOf(field))
            val sectorRepository = FakeSectorRepository(listOf(sector))
            val without =
                FieldDetailViewModel(fieldRepository, field.id, sectorRepository, dispatcher)
            assertNull(without.sectorHistoryViewModel(sector.id))
            assertNull(without.sectorHistoryFactory)

            val with =
                FieldDetailViewModel(
                    fieldRepository,
                    field.id,
                    sectorRepository,
                    dispatcher,
                    livestockRepository = FakeLivestockRepository(),
                )
            val history = assertNotNull(with.sectorHistoryViewModel(sector.id))
            assertEquals(LivestockHistoryScope.SectorScope(sector.id), history.scope)
            assertNotNull(with.sectorHistoryFactory)
        }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArchiveProblemStringsTest {
    @Test
    fun livestockProblemsResolveToSpecificSpanishMessages() {
        val app = RuntimeEnvironment.getApplication()
        val headRes = draftProblemRes(SectorDraftProblem.LIVESTOCK_HEAD_REMAINING)
        val historyRes = draftProblemRes(SectorDraftProblem.LIVESTOCK_HISTORY)
        val invalidRes = draftProblemRes(SectorDraftProblem.INVALID_GEOMETRY)
        assertTrue(listOf(headRes, historyRes, invalidRes).all { it != 0 })
        assertEquals(2, setOf(headRes, historyRes).size)
        assertNotEquals(invalidRes, headRes)
        assertNotEquals(invalidRes, historyRes)
        assertEquals(
            "El sector todavía tiene animales. Trasladá los animales a otro sector o registrá su salida antes de continuar.",
            app.getString(headRes),
        )
        assertEquals(
            "Este sector tiene historial ganadero: usá Archivar sector para conservar sus movimientos sin eliminarlo.",
            app.getString(historyRes),
        )
        assertNotEquals(app.getString(invalidRes), app.getString(headRes))
    }
}
