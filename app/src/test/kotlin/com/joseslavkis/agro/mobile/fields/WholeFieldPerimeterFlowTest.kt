package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldEditWithBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveRejection
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.FieldWholeFieldPerimeterRepository
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.WholeFieldPerimeterAdjustment
import com.joseslavkis.agro.mobile.core.domain.fields.clearFieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.createField
import com.joseslavkis.agro.mobile.core.domain.fields.editField
import com.joseslavkis.agro.mobile.core.domain.fields.editFieldWithBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.setFieldBoundary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WholeFieldPerimeterFlowTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun boundaryEditorOffersConsentOnlyForExplicitWholeFieldAndSavesOnlyOnConfirm() =
        runTest(dispatcher) {
            val field = livestockField()
            val whole = wholeFieldSector(field.id)
            val repository =
                AdjustableFieldRepository(listOf(field)).apply {
                    boundaryRejection = FieldSaveRejection.INCOMPATIBLE_SECTORS
                }
            val sectors = FakeSectorRepository(listOf(whole))
            val viewModel =
                FieldBoundaryEditorViewModel(
                    repository,
                    SavedStateHandle(),
                    field.id,
                    calculationDispatcher = dispatcher,
                    sectorRepository = sectors,
                )
            runCurrent()
            viewModel.moveVertex(0, newCorner)
            runCurrent()
            val proposed = assertNotNull(viewModel.uiState.value.boundary)
            viewModel.saveExisting()
            runCurrent()
            val offered = viewModel.uiState.value
            assertFalse(offered.saved)
            val adjustment = assertNotNull(offered.wholeFieldAdjustment)
            assertEquals(whole.id, adjustment.sectorId)
            assertEquals(oldBoundary, adjustment.expectedBoundary)
            assertEquals(proposed, adjustment.boundary)
            assertEquals(listOf(whole), offered.blockedSectors)
            assertTrue(repository.boundaryAdjustmentRequests.isEmpty())
            assertEquals(field, repository.field(field.id).first())

            viewModel.cancelWholeFieldAdjustment()
            assertNull(viewModel.uiState.value.wholeFieldAdjustment)
            assertEquals(listOf(whole), viewModel.uiState.value.blockedSectors)
            assertFalse(viewModel.uiState.value.saved)
            assertTrue(repository.boundaryAdjustmentRequests.isEmpty())
            assertEquals(field, repository.field(field.id).first())

            viewModel.saveExisting()
            runCurrent()
            assertNotNull(viewModel.uiState.value.wholeFieldAdjustment)
            viewModel.confirmWholeFieldAdjustment()
            runCurrent()
            val saved = viewModel.uiState.value
            assertTrue(saved.saved)
            assertNull(saved.wholeFieldAdjustment)
            assertFalse(saved.isDirty)
            assertTrue(saved.blockedSectors.isEmpty())
            val request = repository.boundaryAdjustmentRequests.single()
            assertEquals(field.id, request.id)
            assertEquals(proposed, request.adjustment.boundary)
            assertEquals(proposed, repository.field(field.id).first()?.boundary)
        }

    @Test
    fun boundaryEditorKeepsConflictForManualCoincidentSectorAndMissingCapability() =
        runTest(dispatcher) {
            val field = livestockField()
            val manual = wholeFieldSector(field.id, wholeField = false, name = "Manual")
            val repository =
                AdjustableFieldRepository(listOf(field)).apply {
                    boundaryRejection = FieldSaveRejection.INCOMPATIBLE_SECTORS
                }
            val viewModel =
                FieldBoundaryEditorViewModel(
                    repository,
                    SavedStateHandle(),
                    field.id,
                    calculationDispatcher = dispatcher,
                    sectorRepository = FakeSectorRepository(listOf(manual)),
                )
            runCurrent()
            viewModel.moveVertex(0, newCorner)
            runCurrent()
            viewModel.saveExisting()
            runCurrent()
            assertNull(viewModel.uiState.value.wholeFieldAdjustment)
            assertEquals(listOf(manual), viewModel.uiState.value.blockedSectors)
            assertFalse(viewModel.uiState.value.saveFailed)
            assertTrue(repository.boundaryAdjustmentRequests.isEmpty())

            val plainRepository =
                FakeFieldRepository(listOf(field)).apply {
                    boundaryRejection = FieldSaveRejection.INCOMPATIBLE_SECTORS
                }
            val plainViewModel =
                FieldBoundaryEditorViewModel(
                    plainRepository,
                    SavedStateHandle(),
                    field.id,
                    calculationDispatcher = dispatcher,
                    sectorRepository = FakeSectorRepository(listOf(wholeFieldSector(field.id))),
                )
            runCurrent()
            plainViewModel.moveVertex(0, newCorner)
            runCurrent()
            plainViewModel.saveExisting()
            runCurrent()
            assertNull(plainViewModel.uiState.value.wholeFieldAdjustment)
            assertEquals(1, plainViewModel.uiState.value.blockedSectors.size)
        }

    @Test
    fun boundaryEditorConsentRejectionKeepsStoredPerimeterAndShowsConflict() =
        runTest(dispatcher) {
            val field = livestockField()
            val whole = wholeFieldSector(field.id)
            val repository =
                AdjustableFieldRepository(listOf(field)).apply {
                    boundaryRejection = FieldSaveRejection.INCOMPATIBLE_SECTORS
                    adjustmentRejection = FieldSaveRejection.INCOMPATIBLE_SECTORS
                }
            val viewModel =
                FieldBoundaryEditorViewModel(
                    repository,
                    SavedStateHandle(),
                    field.id,
                    calculationDispatcher = dispatcher,
                    sectorRepository = FakeSectorRepository(listOf(whole)),
                )
            runCurrent()
            viewModel.moveVertex(0, newCorner)
            runCurrent()
            viewModel.saveExisting()
            runCurrent()
            assertNotNull(viewModel.uiState.value.wholeFieldAdjustment)
            viewModel.confirmWholeFieldAdjustment()
            runCurrent()
            val state = viewModel.uiState.value
            assertFalse(state.saved)
            assertNull(state.wholeFieldAdjustment)
            assertEquals(listOf(whole), state.blockedSectors)
            assertEquals(field, repository.field(field.id).first())
        }

    @Test
    fun fieldFormOffersConsentOnBoundaryChangeAndAppliesOnlyOnConfirm() =
        runTest(dispatcher) {
            val field = livestockField()
            val whole = wholeFieldSector(field.id)
            val repository =
                AdjustableFieldRepository(listOf(field)).apply {
                    editRejection = FieldSaveRejection.INCOMPATIBLE_SECTORS
                }
            val form =
                FieldFormViewModel(
                    repository,
                    SavedStateHandle(),
                    field.id,
                    FakeSectorRepository(listOf(whole)),
                )
            runCurrent()
            val selectedBoundary = shrunkBoundary()
            form.applyDraftBoundary(selectedBoundary)
            form.save()
            runCurrent()
            val failed = form.uiState.value
            assertEquals(FieldSaveStatus.FAILED, failed.saveStatus)
            val adjustment = assertNotNull(failed.wholeFieldAdjustment)
            assertEquals(whole.id, adjustment.sectorId)
            assertEquals(oldBoundary, adjustment.expectedBoundary)
            assertEquals(selectedBoundary, adjustment.boundary)
            assertEquals(listOf(whole), failed.blockedSectors)
            assertTrue(repository.editAdjustmentRequests.isEmpty())
            assertEquals(field, repository.field(field.id).first())

            form.cancelWholeFieldAdjustment()
            assertNull(form.uiState.value.wholeFieldAdjustment)
            assertEquals(listOf(whole), form.uiState.value.blockedSectors)
            assertEquals(FieldSaveStatus.FAILED, form.uiState.value.saveStatus)
            assertTrue(repository.editAdjustmentRequests.isEmpty())
            assertEquals(field, repository.field(field.id).first())

            form.save()
            runCurrent()
            assertNotNull(form.uiState.value.wholeFieldAdjustment)
            form.confirmWholeFieldAdjustment()
            runCurrent()
            val saved = form.uiState.value
            assertEquals(FieldSaveStatus.SAVED, saved.saveStatus)
            assertNull(saved.wholeFieldAdjustment)
            assertTrue(saved.blockedSectors.isEmpty())
            assertFalse(saved.isDirty)
            val request = repository.editAdjustmentRequests.single()
            assertEquals(field.id, request.id)
            assertEquals(selectedBoundary, request.adjustment.boundary)
            assertEquals("Campo Ganadero", request.values.name.value)
            assertEquals(selectedBoundary, repository.field(field.id).first()?.boundary)
        }

    @Test
    fun fieldFormDoesNotOfferConsentWhenClassificationAlsoConflicts() =
        runTest(dispatcher) {
            val field = livestockField()
            val whole = wholeFieldSector(field.id)
            val repository =
                AdjustableFieldRepository(listOf(field)).apply {
                    editRejection = FieldSaveRejection.INCOMPATIBLE_SECTORS
                }
            val form =
                FieldFormViewModel(
                    repository,
                    SavedStateHandle(),
                    field.id,
                    FakeSectorRepository(listOf(whole)),
                )
            runCurrent()
            form.applyDraftBoundary(shrunkBoundary())
            form.onLivestockChange(false)
            form.onAgricultureChange(true)
            form.save()
            runCurrent()
            val state = form.uiState.value
            assertEquals(FieldSaveStatus.FAILED, state.saveStatus)
            assertNull(state.wholeFieldAdjustment)
            assertEquals(listOf(whole), state.blockedSectors)
            assertTrue(repository.editAdjustmentRequests.isEmpty())
            assertEquals(field, repository.field(field.id).first())
        }

    private fun livestockField(): Field =
        Field.create(
            id = requireNotNull(FieldId.parse("field-1")),
            values =
                FieldValues(
                    name = requireNotNull(FieldName.parse("Campo Ganadero")),
                    area = requireNotNull(Hectares.parse("90")),
                    activities = FieldActivities(agriculture = false, livestock = true),
                ),
            at = Instant.parse("2027-01-02T12:00:00Z"),
            boundary = oldBoundary,
        )

    private fun wholeFieldSector(
        fieldId: FieldId,
        wholeField: Boolean = true,
        name: String = "Campo completo",
    ): FieldSector =
        FieldSector(
            id = requireNotNull(SectorId.parse("whole")),
            fieldId = fieldId,
            classification = SectorClassification.LIVESTOCK,
            name = requireNotNull(SectorName.parse(name)),
            geometry = requireNotNull(SectorGeometry.create(listOf(SectorPolygon(oldPoints)))),
            createdAt = Instant.parse("2027-01-02T12:00:00Z"),
            modifiedAt = Instant.parse("2027-01-02T12:00:00Z"),
            wholeField = wholeField,
        )

    private fun shrunkBoundary(): FieldBoundary = requireNotNull(FieldBoundary.create(shrunkPoints))

    private data class BoundaryAdjustmentRequest(
        val id: FieldId,
        val adjustment: WholeFieldPerimeterAdjustment,
    )

    private data class EditAdjustmentRequest(
        val id: FieldId,
        val values: FieldValues,
        val adjustment: WholeFieldPerimeterAdjustment,
    )

    private class AdjustableFieldRepository(
        initialFields: List<Field>,
        private val clock: Clock = Clock.fixed(Instant.parse("2027-01-02T12:00:00Z"), ZoneOffset.UTC),
    ) : FieldRepository,
        FieldEditWithBoundary,
        FieldWholeFieldPerimeterRepository {
        private val stored = MutableStateFlow(initialFields)
        val boundaryAdjustmentRequests = mutableListOf<BoundaryAdjustmentRequest>()
        val editAdjustmentRequests = mutableListOf<EditAdjustmentRequest>()
        var boundaryRejection: FieldSaveRejection? = null
        var editRejection: FieldSaveRejection? = null
        var adjustmentRejection: FieldSaveRejection? = null

        override fun fields(): Flow<List<Field>> = stored

        override fun field(id: FieldId): Flow<Field?> = stored.map { rows -> rows.firstOrNull { it.id == id } }

        override fun count(): Flow<Int> = stored.map { it.size }

        override fun totalArea(): Flow<Hectares?> =
            stored.map { rows ->
                rows.takeIf { it.isNotEmpty() }?.map { it.area }?.reduce(Hectares::plus)
            }

        override suspend fun create(
            id: FieldId,
            values: FieldValues,
            boundary: FieldBoundary?,
        ): FieldSaveResult {
            val existing = stored.value.firstOrNull { it.id == id }
            return createField(existing, id, values, clock.instant(), boundary).also { result ->
                if (result is FieldSaveResult.Saved && existing == null) stored.value = stored.value + result.field
            }
        }

        override suspend fun edit(
            id: FieldId,
            values: FieldValues,
        ): FieldSaveResult {
            editRejection?.let { return FieldSaveResult.Rejected(it) }
            val existing = stored.value.firstOrNull { it.id == id }
            return editField(existing, id, values, clock.instant()).also { result ->
                replace(id, existing, result)
            }
        }

        override suspend fun setBoundary(
            id: FieldId,
            boundary: FieldBoundary,
        ): FieldSaveResult {
            boundaryRejection?.let { return FieldSaveResult.Rejected(it) }
            val existing = stored.value.firstOrNull { it.id == id }
            return setFieldBoundary(existing, id, boundary, clock.instant()).also { result ->
                replace(id, existing, result)
            }
        }

        override suspend fun clearBoundary(id: FieldId): FieldSaveResult {
            boundaryRejection?.let { return FieldSaveResult.Rejected(it) }
            val existing = stored.value.firstOrNull { it.id == id }
            return clearFieldBoundary(existing, id, clock.instant()).also { result ->
                replace(id, existing, result)
            }
        }

        override suspend fun editWithBoundary(
            id: FieldId,
            values: FieldValues,
            boundary: FieldBoundary?,
        ): FieldSaveResult {
            editRejection?.let { return FieldSaveResult.Rejected(it) }
            val existing = stored.value.firstOrNull { it.id == id }
            return editFieldWithBoundary(existing, id, values, boundary, clock.instant()).also { result ->
                replace(id, existing, result)
            }
        }

        override suspend fun setBoundaryWithWholeField(
            id: FieldId,
            adjustment: WholeFieldPerimeterAdjustment,
        ): FieldSaveResult {
            boundaryAdjustmentRequests += BoundaryAdjustmentRequest(id, adjustment)
            adjustmentRejection?.let { return FieldSaveResult.Rejected(it) }
            val existing = stored.value.firstOrNull { it.id == id }
            return setFieldBoundary(existing, id, adjustment.boundary, clock.instant()).also { result ->
                replace(id, existing, result)
            }
        }

        override suspend fun editWithBoundaryAndWholeField(
            id: FieldId,
            values: FieldValues,
            adjustment: WholeFieldPerimeterAdjustment,
        ): FieldSaveResult {
            editAdjustmentRequests += EditAdjustmentRequest(id, values, adjustment)
            adjustmentRejection?.let { return FieldSaveResult.Rejected(it) }
            val existing = stored.value.firstOrNull { it.id == id }
            return editFieldWithBoundary(existing, id, values, adjustment.boundary, clock.instant()).also { result ->
                replace(id, existing, result)
            }
        }

        private fun replace(
            id: FieldId,
            previous: Field?,
            result: FieldSaveResult,
        ) {
            if (result is FieldSaveResult.Saved && result.field != previous) {
                stored.value = stored.value.map { if (it.id == id) result.field else it }
            }
        }
    }

    private companion object {
        val oldPoints: List<GeoPoint> =
            listOf(
                GeoPoint(-37.82, -58.28),
                GeoPoint(-37.82, -58.27),
                GeoPoint(-37.81, -58.27),
                GeoPoint(-37.81, -58.28),
            )
        val oldBoundary: FieldBoundary = requireNotNull(FieldBoundary.create(oldPoints))
        val newCorner: GeoPoint = GeoPoint(-37.817, -58.277)
        val shrunkPoints: List<GeoPoint> =
            listOf(
                GeoPoint(-37.818, -58.278),
                GeoPoint(-37.818, -58.272),
                GeoPoint(-37.812, -58.272),
                GeoPoint(-37.812, -58.278),
            )
    }
}
