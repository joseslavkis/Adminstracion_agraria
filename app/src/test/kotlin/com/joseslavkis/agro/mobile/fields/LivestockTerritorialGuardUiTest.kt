package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.R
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
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPartitionIssue
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.SectorProblem
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LivestockTerritorialGuardUiTest {
    private val dispatcher = StandardTestDispatcher()
    private val at = Instant.parse("2026-12-30T12:00:00Z")
    private val fieldIdValue: FieldId = requireNotNull(FieldId.parse("field-1"))
    private val boundary: FieldBoundary =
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
    private val westGeometry: SectorGeometry =
        requireNotNull(
            SectorGeometry.create(
                listOf(
                    SectorPolygon(
                        listOf(
                            GeoPoint(-37.82, -58.28),
                            GeoPoint(-37.82, -58.275),
                            GeoPoint(-37.81, -58.275),
                            GeoPoint(-37.81, -58.28),
                        ),
                    ),
                ),
            ),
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
    fun fieldDetailMarksLivestockProtectedRejectionsAndKeepsGenericFailuresDistinct() =
        runTest(dispatcher) {
            val field = field()
            val sector = sector()
            val repository = StubSectorRepository(listOf(sector))
            val viewModel =
                FieldDetailViewModel(FakeFieldRepository(listOf(field)), fieldIdValue, repository, dispatcher)
            assertIs<LoadState.Content<FieldListItem>>(viewModel.uiState.first { it is LoadState.Content })

            repository.editResult = rejected(SectorProblem.LIVESTOCK_HISTORY)
            viewModel.updateSector(sector.id, SectorClassification.AGRICULTURAL, "")
            runCurrent()
            val blockedEdit = viewModel.sectorAdminStatus.value
            assertTrue(blockedEdit.failed)
            assertTrue(blockedEdit.livestockProtected)
            assertFalse(blockedEdit.saving)
            assertNull(blockedEdit.completed)

            repository.deleteResult = rejected(SectorProblem.LIVESTOCK_HISTORY)
            viewModel.deleteSector(sector.id)
            runCurrent()
            val blockedDelete = viewModel.sectorAdminStatus.value
            assertTrue(blockedDelete.failed)
            assertTrue(blockedDelete.livestockProtected)
            assertNull(blockedDelete.completed)

            repository.editResult = rejected(SectorProblem.OUTSIDE_PERIMETER)
            viewModel.updateSector(sector.id, SectorClassification.AGRICULTURAL, "")
            runCurrent()
            val genericFailure = viewModel.sectorAdminStatus.value
            assertTrue(genericFailure.failed)
            assertFalse(genericFailure.livestockProtected)

            repository.editResult = SectorSaveResult.Saved(listOf(sector))
            viewModel.updateSector(sector.id, SectorClassification.AGRICULTURAL, "Potrero")
            runCurrent()
            assertEquals(SectorAdminOperation.UPDATED, viewModel.sectorAdminStatus.value.completed)
            assertFalse(viewModel.sectorAdminStatus.value.failed)
            assertFalse(viewModel.sectorAdminStatus.value.livestockProtected)

            repository.deleteResult = SectorSaveResult.Saved(emptyList())
            viewModel.deleteSector(sector.id)
            runCurrent()
            assertEquals(SectorAdminOperation.DELETED, viewModel.sectorAdminStatus.value.completed)
        }

    @Test
    fun sectorEditorMapsLivestockHistoryRejectionAndPreservesStaleBehavior() =
        runTest(dispatcher) {
            val field = field()
            val original = sector()
            val repository =
                StubSectorRepository(listOf(original)).apply {
                    replaceResult = rejected(SectorProblem.LIVESTOCK_HISTORY)
                }
            val editor = editor(field, repository, original.id)
            runCurrent()
            assertEquals(SectorEditorLoadStatus.READY, editor.uiState.value.loadStatus)
            assertTrue(editor.uiState.value.canConfirm)
            editor.selectClassification(SectorClassification.AGRICULTURAL)
            editor.save()
            runCurrent()
            val failed = editor.uiState.value
            assertTrue(failed.saveFailed)
            assertFalse(failed.saving)
            assertEquals(SectorDraftProblem.LIVESTOCK_HISTORY, failed.problem)

            repository.replaceResult = SectorSaveResult.Stale
            val stale = editor(field, repository, original.id)
            runCurrent()
            assertTrue(stale.uiState.value.canConfirm)
            stale.selectClassification(SectorClassification.AGRICULTURAL)
            stale.save()
            runCurrent()
            assertEquals(SectorEditorLoadStatus.STALE, stale.uiState.value.loadStatus)
        }

    @Test
    fun splitMarksLivestockHistoryRejectionBlockedAndClearsOnNextSave() =
        runTest(dispatcher) {
            val field = field()
            val source = sector()
            val repository =
                StubSectorRepository(listOf(source)).apply {
                    replaceResult = rejected(SectorProblem.LIVESTOCK_HISTORY)
                }
            val split = split(field, repository, source.id)
            runCurrent()
            prepareSplit(split)
            split.save()
            val starting = split.uiState.value
            assertTrue(starting.saving)
            assertFalse(starting.saveFailed)
            assertFalse(starting.livestockBlocked)
            runCurrent()
            val blocked = split.uiState.value
            assertFalse(blocked.saving)
            assertFalse(blocked.saved)
            assertTrue(blocked.saveFailed)
            assertTrue(blocked.livestockBlocked)

            repository.replaceResult = SectorSaveResult.Saved(emptyList())
            split.save()
            val retrying = split.uiState.value
            assertTrue(retrying.saving)
            assertFalse(retrying.saveFailed)
            assertFalse(retrying.livestockBlocked)
            runCurrent()
            val done = split.uiState.value
            assertTrue(done.saved)
            assertFalse(done.saveFailed)
            assertFalse(done.livestockBlocked)
        }

    @Test
    fun splitGenericSaveFailureStaysUnblocked() =
        runTest(dispatcher) {
            val field = field()
            val source = sector()
            val repository =
                StubSectorRepository(listOf(source)).apply {
                    replaceResult = rejected(SectorProblem.OUTSIDE_PERIMETER)
                }
            val split = split(field, repository, source.id)
            runCurrent()
            prepareSplit(split)
            split.save()
            runCurrent()
            val failed = split.uiState.value
            assertTrue(failed.saveFailed)
            assertFalse(failed.livestockBlocked)
            assertFalse(failed.saved)
        }

    private fun editor(
        field: Field,
        repository: StubSectorRepository,
        sectorId: SectorId,
    ): SectorEditorViewModel =
        SectorEditorViewModel(
            FakeFieldRepository(listOf(field)),
            repository,
            fieldIdValue,
            calculationDispatcher = dispatcher,
            sectorId = sectorId,
        )

    private fun split(
        field: Field,
        repository: StubSectorRepository,
        sectorId: SectorId,
    ): SectorSplitViewModel =
        SectorSplitViewModel(
            FakeFieldRepository(listOf(field)),
            repository,
            fieldIdValue,
            sectorId,
            calculationDispatcher = dispatcher,
        )

    private fun TestScope.prepareSplit(split: SectorSplitViewModel) {
        split.addVertex(GeoPoint(-37.82, -58.2775))
        split.addVertex(GeoPoint(-37.81, -58.2775))
        runCurrent()
        assertTrue(split.uiState.value.canConfirm)
    }

    private fun rejected(problem: SectorProblem): SectorSaveResult.Rejected =
        SectorSaveResult.Rejected(listOf(SectorPartitionIssue.Invalid(sectorId("s-1"), problem)))

    private fun field(): Field =
        Field.create(
            id = fieldIdValue,
            values =
                FieldValues(
                    name = requireNotNull(FieldName.parse("La Esperanza")),
                    area = requireNotNull(Hectares.parse("90")),
                    activities = requireNotNull(FieldActivities.of(true, true)),
                ),
            at = at,
            boundary = boundary,
        )

    private fun sector(): FieldSector =
        FieldSector(
            id = sectorId("s-1"),
            fieldId = fieldIdValue,
            classification = SectorClassification.LIVESTOCK,
            name = null,
            geometry = westGeometry,
            createdAt = at,
            modifiedAt = at,
        )

    private fun sectorId(raw: String): SectorId = requireNotNull(SectorId.parse(raw))

    private class StubSectorRepository(
        initial: List<FieldSector>,
    ) : SectorRepository {
        private val stored = MutableStateFlow(initial)
        var editResult: SectorSaveResult? = null
        var deleteResult: SectorSaveResult? = null
        var replaceResult: SectorSaveResult? = null

        override fun sectors(fieldId: FieldId): Flow<List<FieldSector>> =
            stored.map { list ->
                list
                    .filter { it.fieldId == fieldId }
                    .sortedWith(compareBy<FieldSector> { it.createdAt }.thenBy { it.id.value })
            }

        override fun sector(
            fieldId: FieldId,
            sectorId: SectorId,
        ): Flow<FieldSector?> = stored.map { list -> list.firstOrNull { it.fieldId == fieldId && it.id == sectorId } }

        override suspend fun create(
            fieldId: FieldId,
            sector: FieldSector,
        ): SectorSaveResult = SectorSaveResult.Saved(stored.value.filter { it.fieldId == fieldId })

        override suspend fun edit(
            fieldId: FieldId,
            sector: FieldSector,
        ): SectorSaveResult = editResult ?: SectorSaveResult.Saved(stored.value.filter { it.fieldId == fieldId })

        override suspend fun delete(
            fieldId: FieldId,
            sectorId: SectorId,
        ): SectorSaveResult =
            deleteResult
                ?: SectorSaveResult.Saved(stored.value.filter { it.fieldId == fieldId && it.id != sectorId })

        override suspend fun replace(
            fieldId: FieldId,
            expected: List<FieldSector>,
            proposed: List<FieldSector>,
        ): SectorSaveResult = replaceResult ?: SectorSaveResult.Saved(stored.value.filter { it.fieldId == fieldId })
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LivestockTerritorialGuardStringsTest {
    @Test
    fun livestockHistoryGuardMessageIsActionableAndDistinctFromGenericErrors() {
        val context = RuntimeEnvironment.getApplication()
        val guard = context.getString(R.string.sector_livestock_history_guard)
        assertEquals(
            "Este sector tiene historial ganadero: podés editar su geometría, " +
                "pero no eliminarlo, dividirlo ni reclasificarlo como no ganadero.",
            guard,
        )
        assertNotEquals(context.getString(R.string.sector_admin_error), guard)
        assertNotEquals(context.getString(R.string.sector_editor_save_error), guard)
        assertNotEquals(context.getString(R.string.sector_split_save_error), guard)
    }
}
