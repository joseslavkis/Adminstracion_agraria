package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveRejection
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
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
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FieldFormViewModelTest {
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
    fun validSubmitMapsDomainValuesAllowingBothActivitiesAndCommaOrDot() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository()
            val viewModel = filledViewModel(repository)
            viewModel.save()
            advanceUntilIdle()

            assertEquals(FieldSaveStatus.SAVED, viewModel.uiState.value.saveStatus)
            assertEquals(1, repository.createRequests.size)
            val request = repository.createRequests.single()
            assertEquals(fieldValues("Lote Sur", "10.5", agriculture = true, livestock = true), request.values)
            assertEquals(FieldClassification.MIXED, request.values.activities.classification)

            val dotRepository = FakeFieldRepository()
            val dotViewModel =
                FieldFormViewModel(dotRepository).apply {
                    onNameChange("Lote Este")
                    onAreaChange("0.0001")
                    onAgricultureChange(false)
                    onLivestockChange(true)
                }
            dotViewModel.save()
            advanceUntilIdle()
            assertEquals(FieldSaveStatus.SAVED, dotViewModel.uiState.value.saveStatus)
            assertEquals(
                fieldValues("Lote Este", "0.0001", agriculture = false, livestock = true),
                dotRepository.createRequests.single().values,
            )
        }

    @Test
    fun invalidInputsShowFieldErrorsPreserveValuesAndNeverPersist() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository()
            val viewModel = FieldFormViewModel(repository)
            viewModel.onNameChange("   ")
            viewModel.onAreaChange("0")
            viewModel.save()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertTrue(state.nameError)
            assertTrue(state.areaError)
            assertTrue(state.activitiesError)
            assertEquals(FieldSaveStatus.IDLE, state.saveStatus)
            assertEquals("   ", state.name)
            assertEquals("0", state.area)
            assertFalse(state.agriculture)
            assertFalse(state.livestock)
            assertTrue(repository.createRequests.isEmpty())

            val invalidAreas = listOf("", "-1", "abc", "1,23456", "1.23456", "999999999999999999999", "10,5.0", ",")
            invalidAreas.forEach { invalidArea ->
                val areaRepository = FakeFieldRepository()
                val areaViewModel =
                    FieldFormViewModel(areaRepository).apply {
                        onNameChange("Campo")
                        onAreaChange(invalidArea)
                        onAgricultureChange(true)
                    }
                areaViewModel.save()
                runCurrent()
                val areaState = areaViewModel.uiState.value
                assertFalse(areaState.nameError, "name should be valid for '$invalidArea'")
                assertTrue(areaState.areaError, "area should be invalid for '$invalidArea'")
                assertFalse(areaState.activitiesError, "activities should be valid for '$invalidArea'")
                assertEquals(FieldSaveStatus.IDLE, areaState.saveStatus)
                assertEquals(invalidArea, areaState.area)
                assertTrue(areaRepository.createRequests.isEmpty())
            }
        }

    @Test
    fun fixingValidatedInputClearsItsError() =
        runTest(dispatcher) {
            val viewModel = FieldFormViewModel(FakeFieldRepository())
            viewModel.save()
            assertTrue(viewModel.uiState.value.nameError)
            assertTrue(viewModel.uiState.value.areaError)
            assertTrue(viewModel.uiState.value.activitiesError)

            viewModel.onNameChange("Campo")
            viewModel.onAreaChange("2,5")
            viewModel.onLivestockChange(true)
            val state = viewModel.uiState.value
            assertFalse(state.nameError)
            assertFalse(state.areaError)
            assertFalse(state.activitiesError)
        }

    @Test
    fun duplicateSaveWhileSavingOrSavedOnlyPersistsOnceAndSignalsSuccessAfterRepository() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository()
            val gate = CompletableDeferred<FieldSaveResult>()
            repository.createGate = gate
            val viewModel = filledViewModel(repository)
            viewModel.save()
            runCurrent()
            assertEquals(FieldSaveStatus.SAVING, viewModel.uiState.value.saveStatus)
            assertEquals(1, repository.createRequests.size)

            viewModel.save()
            runCurrent()
            assertEquals(1, repository.createRequests.size)
            assertEquals(FieldSaveStatus.SAVING, viewModel.uiState.value.saveStatus)

            val request = repository.createRequests.single()
            val saved = Field.create(request.id, request.values, Instant.parse("2026-12-26T12:00:00Z"))
            gate.complete(FieldSaveResult.Saved(saved))
            advanceUntilIdle()
            assertEquals(FieldSaveStatus.SAVED, viewModel.uiState.value.saveStatus)

            viewModel.save()
            advanceUntilIdle()
            assertEquals(1, repository.createRequests.size)
            assertEquals(FieldSaveStatus.SAVED, viewModel.uiState.value.saveStatus)
        }

    @Test
    fun saveExceptionAndRejectionNeverClaimSuccessAndPreserveValues() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository()
            repository.createFailure = IOException("disk full")
            val viewModel = filledViewModel(repository)
            viewModel.save()
            advanceUntilIdle()
            var state = viewModel.uiState.value
            assertEquals(FieldSaveStatus.FAILED, state.saveStatus)
            assertEquals("  Lote Sur  ", state.name)
            assertEquals("10,5", state.area)
            assertTrue(state.agriculture)
            assertTrue(state.livestock)
            assertFalse(state.nameError)
            assertFalse(state.areaError)
            assertFalse(state.activitiesError)

            repository.createFailure = null
            repository.rejection = FieldSaveRejection.CONFLICT
            viewModel.save()
            advanceUntilIdle()
            state = viewModel.uiState.value
            assertEquals(FieldSaveStatus.FAILED, state.saveStatus)
            assertEquals("  Lote Sur  ", state.name)
            assertEquals("10,5", state.area)
            assertTrue(state.agriculture)
            assertTrue(state.livestock)
            assertEquals(2, repository.createRequests.size)
        }

    @Test
    fun retryOfUnchangedInputReusesOperationIdAndChangedInputUsesNewId() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository()
            repository.createFailure = IOException("transient")
            val viewModel = filledViewModel(repository)
            viewModel.save()
            advanceUntilIdle()
            val firstId = repository.createRequests.single().id

            repository.createFailure = null
            viewModel.save()
            advanceUntilIdle()
            assertEquals(FieldSaveStatus.SAVED, viewModel.uiState.value.saveStatus)
            assertEquals(2, repository.createRequests.size)
            assertEquals(firstId, repository.createRequests[1].id)
            assertEquals(
                1,
                repository.createRequests
                    .map { it.id }
                    .distinct()
                    .size,
            )

            val changedRepository = FakeFieldRepository()
            changedRepository.createFailure = IOException("transient")
            val changedViewModel = filledViewModel(changedRepository)
            changedViewModel.save()
            advanceUntilIdle()
            val retryIdBeforeChange = changedRepository.createRequests.single().id
            changedRepository.createFailure = null
            changedViewModel.onNameChange("Lote Nuevo")
            changedViewModel.save()
            advanceUntilIdle()
            assertEquals(2, changedRepository.createRequests.size)
            assertNotEquals(retryIdBeforeChange, changedRepository.createRequests[1].id)
            assertEquals(FieldSaveStatus.SAVED, changedViewModel.uiState.value.saveStatus)
        }

    @Test
    fun unsavedChangeStateTracksInputsAndClearsAfterSave() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository()
            val viewModel = FieldFormViewModel(repository)
            assertFalse(viewModel.uiState.value.isDirty)

            viewModel.onNameChange(" ")
            assertTrue(viewModel.uiState.value.isDirty)
            viewModel.onNameChange("")
            assertFalse(viewModel.uiState.value.isDirty)

            viewModel.onAgricultureChange(true)
            assertTrue(viewModel.uiState.value.isDirty)

            val other = FieldFormViewModel(FakeFieldRepository())
            other.onAreaChange("1")
            assertTrue(other.uiState.value.isDirty)

            val savedViewModel = filledViewModel(repository)
            assertTrue(savedViewModel.uiState.value.isDirty)
            savedViewModel.save()
            advanceUntilIdle()
            assertEquals(FieldSaveStatus.SAVED, savedViewModel.uiState.value.saveStatus)
            assertFalse(savedViewModel.uiState.value.isDirty)
        }

    @Test
    @Suppress("LongMethod")
    fun incompatibleActivityChangeListsAffectedSectorsWithoutSaving() =
        runTest(dispatcher) {
            val field = testField("field-1", "Campo Mixto", "10", agriculture = true, livestock = true)
            val repository =
                FakeFieldRepository(listOf(field)).apply {
                    editRejection = FieldSaveRejection.INCOMPATIBLE_SECTORS
                }
            val livestockSector = fieldSector(field.id, "s1", SectorClassification.LIVESTOCK)
            val agriculturalSector = fieldSector(field.id, "s2", SectorClassification.AGRICULTURAL)
            val sectors = FakeSectorRepository(listOf(agriculturalSector, livestockSector))
            val form = FieldFormViewModel(repository, SavedStateHandle(), field.id, sectors)
            advanceUntilIdle()
            form.onLivestockChange(false)
            form.save()
            advanceUntilIdle()
            val state = form.uiState.value
            assertEquals(FieldSaveStatus.FAILED, state.saveStatus)
            assertEquals(listOf(livestockSector), state.blockedSectors)
            assertEquals(1, repository.editRequests.size)
            assertEquals(field.activities, repository.field(field.id).first()?.activities)
            form.dismissBlockedSectors()
            assertEquals(emptyList(), form.uiState.value.blockedSectors)
            assertEquals(FieldSaveStatus.IDLE, form.uiState.value.saveStatus)
            repository.editRejection = null
            form.onLivestockChange(true)
            form.save()
            advanceUntilIdle()
            assertEquals(FieldSaveStatus.SAVED, form.uiState.value.saveStatus)
            assertTrue(
                form.uiState.value.blockedSectors
                    .isEmpty(),
            )
        }

    private fun fieldSector(
        fieldId: FieldId,
        id: String,
        classification: SectorClassification,
    ): FieldSector =
        FieldSector(
            id = requireNotNull(SectorId.parse(id)),
            fieldId = fieldId,
            classification = classification,
            name = null,
            geometry =
                requireNotNull(
                    SectorGeometry.create(
                        listOf(
                            SectorPolygon(
                                listOf(
                                    GeoPoint(-37.82, -58.28),
                                    GeoPoint(-37.82, -58.27),
                                    GeoPoint(-37.81, -58.27),
                                    GeoPoint(-37.81, -58.28),
                                ),
                            ),
                        ),
                    ),
                ),
            createdAt = Instant.parse("2026-12-30T12:00:00Z"),
            modifiedAt = Instant.parse("2026-12-30T12:00:00Z"),
        )

    private fun filledViewModel(repository: FakeFieldRepository): FieldFormViewModel =
        FieldFormViewModel(repository).apply {
            onNameChange("  Lote Sur  ")
            onAreaChange("10,5")
            onAgricultureChange(true)
            onLivestockChange(true)
        }

    private fun fieldValues(
        name: String,
        area: String,
        agriculture: Boolean,
        livestock: Boolean,
    ): FieldValues =
        FieldValues(
            name = requireNotNull(FieldName.parse(name)),
            area = requireNotNull(Hectares.parse(area)),
            activities = requireNotNull(FieldActivities.of(agriculture, livestock)),
        )
}
