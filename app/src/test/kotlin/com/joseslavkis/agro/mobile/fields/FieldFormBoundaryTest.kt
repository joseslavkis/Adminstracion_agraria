package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.displayText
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
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FieldFormBoundaryTest {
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
    fun newFieldSuggestsMeasuredAreaOnlyWhenBlankAndSavesBoundaryAtomically() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository()
            val form = FieldFormViewModel(repository, SavedStateHandle())
            form.onNameChange("Los Aromos")
            form.onAgricultureChange(true)
            val boundary = boundary(squarePoints)
            form.applyDraftBoundary(boundary)
            assertEquals(boundary.area.displayText(), form.uiState.value.area)
            assertTrue(form.uiState.value.isDirty)
            form.onAreaChange("10")
            form.applyDraftBoundary(boundary)
            assertEquals("10", form.uiState.value.area)
            form.useMeasuredArea()
            assertEquals(boundary.area.displayText(), form.uiState.value.area)

            form.save()
            runCurrent()
            assertEquals(FieldSaveStatus.SAVED, form.uiState.value.saveStatus)
            val request = repository.createRequests.single()
            assertEquals(boundary, request.boundary)
            assertEquals(boundary.area, request.values.area)
            val stored = repository.fields().first().single()
            assertEquals(boundary, stored.boundary)
            assertEquals(boundary.area, stored.area)
        }

    @Test
    fun newFieldWithoutBoundaryStillWorksAndManualAreaSurvivesRemovingDraft() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository()
            val form = FieldFormViewModel(repository, SavedStateHandle())
            form.onNameChange("El Bajo")
            form.onAreaChange("7,5")
            form.onAgricultureChange(true)
            form.applyDraftBoundary(boundary(squarePoints))
            form.clearDraftBoundary()
            val state = form.uiState.value
            assertEquals(null, state.boundary)
            assertEquals("7,5", state.area)
            assertTrue(state.isDirty)
            form.save()
            runCurrent()
            val stored = repository.fields().first().single()
            assertEquals(null, stored.boundary)
            assertEquals(requireNotNull(Hectares.parse("7.5")), stored.area)
        }

    @Test
    fun failedCreationRetryReusesOperationAndBoundaryAndRestoresDraft() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository().apply { createFailure = IOException("transient") }
            val saved = SavedStateHandle()
            val boundary = boundary(squarePoints)
            val form = FieldFormViewModel(repository, saved)
            form.onNameChange("Los Aromos")
            form.onAreaChange("10")
            form.onAgricultureChange(true)
            form.applyDraftBoundary(boundary)
            form.save()
            runCurrent()
            assertEquals(FieldSaveStatus.FAILED, form.uiState.value.saveStatus)
            val firstId = repository.createRequests.single().id
            assertEquals(boundary, repository.createRequests.single().boundary)

            repository.createFailure = null
            val restored = FieldFormViewModel(repository, saved.restoredCopy())
            assertEquals(boundary, restored.uiState.value.boundary)
            assertEquals("10", restored.uiState.value.area)
            restored.save()
            runCurrent()
            assertEquals(FieldSaveStatus.SAVED, restored.uiState.value.saveStatus)
            assertEquals(listOf(firstId, firstId), repository.createRequests.map { it.id })
            assertEquals(
                boundary,
                repository
                    .fields()
                    .first()
                    .single()
                    .boundary,
            )
        }

    @Test
    fun changingBoundaryAfterFailedCreationUsesNewOperationId() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository().apply { createFailure = IOException("transient") }
            val form = FieldFormViewModel(repository, SavedStateHandle())
            form.onNameChange("Los Aromos")
            form.onAreaChange("10")
            form.onAgricultureChange(true)
            form.applyDraftBoundary(boundary(squarePoints))
            form.save()
            runCurrent()
            repository.createFailure = null
            val firstId = repository.createRequests.single().id

            form.applyDraftBoundary(boundary(otherPoints))
            form.save()
            runCurrent()
            assertEquals(FieldSaveStatus.SAVED, form.uiState.value.saveStatus)
            assertNotEquals(firstId, repository.createRequests.last().id)
            assertEquals(
                boundary(otherPoints),
                repository
                    .fields()
                    .first()
                    .single()
                    .boundary,
            )
        }

    @Test
    fun existingFieldPreservesDeclaredAreaUntilUserChoosesMeasuredAreaAndKeepsBoundary() =
        runTest(dispatcher) {
            val stored = fieldWithBoundary("field-1", "Lote Norte", "12,5", boundary(squarePoints))
            val repository = FakeFieldRepository(listOf(stored))
            val form = FieldFormViewModel(repository, SavedStateHandle(), stored.id)
            runCurrent()
            var state = form.uiState.value
            assertEquals(stored.boundary, state.boundary)
            assertEquals(stored.boundary, state.baseBoundary)
            assertEquals("12,5", state.area)
            assertFalse(state.isDirty)

            form.onNameChange("Lote Sur")
            form.onAreaChange("12,5")
            form.useMeasuredArea()
            state = form.uiState.value
            assertEquals(stored.boundary?.area?.displayText(), state.area)
            assertTrue(state.isDirty)
            form.save()
            runCurrent()
            assertEquals(FieldSaveStatus.SAVED, form.uiState.value.saveStatus)
            val savedField = repository.fields().first().single()
            assertEquals("Lote Sur", savedField.name.value)
            assertEquals(stored.boundary?.area, savedField.area)
            assertEquals(stored.boundary, savedField.boundary)
        }

    @Test
    fun boundarySavedFromEditorUpdatesDirtyFormWithoutOverwritingDraft() =
        runTest(dispatcher) {
            val stored = fieldWithBoundary("field-1", "Lote Norte", "12,5", boundary(squarePoints))
            val repository = FakeFieldRepository(listOf(stored))
            val form = FieldFormViewModel(repository, SavedStateHandle(), stored.id)
            runCurrent()
            form.onNameChange("Borrador")
            val replacement = boundary(otherPoints)
            repository.replaceStored(stored.withBoundary(replacement, Instant.parse("2026-12-27T12:00:00Z")))
            runCurrent()
            val state = form.uiState.value
            assertEquals("Borrador", state.name)
            assertEquals(replacement, state.boundary)
            assertEquals(replacement, state.baseBoundary)
            assertTrue(state.isDirty)
            form.save()
            runCurrent()
            val savedField = repository.fields().first().single()
            assertEquals("Borrador", savedField.name.value)
            assertEquals(replacement, savedField.boundary)
        }

    @Test
    fun existingFormKeepsBoundaryDraftAndMapsStoredBoundaryIntoDetailItem() =
        runTest(dispatcher) {
            val stored = fieldWithBoundary("field-1", "Lote Norte", "12,5", boundary(squarePoints))
            val repository = FakeFieldRepository(listOf(stored))
            val form =
                FieldFormViewModel(
                    repository,
                    SavedStateHandle(),
                    stored.id,
                )
            runCurrent()
            val replacement = boundary(otherPoints)
            form.applyDraftBoundary(replacement)
            assertEquals(replacement, form.uiState.value.boundary)
            assertEquals(stored.boundary, form.uiState.value.baseBoundary)
            assertTrue(form.uiState.value.isDirty)
            assertEquals(stored.boundary, stored.toListItem().boundary)
        }

    @Test
    fun existingFormSavesBoundaryDraftOnConfirmWithoutTouchingDeclaredArea() =
        runTest(dispatcher) {
            val stored = fieldWithBoundary("field-1", "Lote Norte", "12,5", boundary(squarePoints))
            val repository = FakeFieldRepository(listOf(stored))
            val form = FieldFormViewModel(repository, SavedStateHandle(), stored.id)
            runCurrent()
            val replacement = boundary(otherPoints)
            form.applyDraftBoundary(replacement)
            assertEquals(replacement, form.uiState.value.boundary)
            assertEquals(stored.boundary, form.uiState.value.baseBoundary)
            assertEquals("12,5", form.uiState.value.area)
            assertTrue(form.uiState.value.isDirty)
            runCurrent()
            assertEquals(stored, repository.fields().first().single())
            assertTrue(repository.editWithBoundaryRequests.isEmpty())

            form.save()
            runCurrent()
            val state = form.uiState.value
            assertEquals(FieldSaveStatus.SAVED, state.saveStatus)
            assertFalse(state.isDirty)
            val saved = repository.fields().first().single()
            assertEquals(stored.id, saved.id)
            assertEquals(stored.createdAt, saved.createdAt)
            assertEquals("Lote Norte", saved.name.value)
            assertEquals(stored.area, saved.area)
            assertEquals(replacement, saved.boundary)
            assertEquals(listOf(stored.id), repository.editWithBoundaryRequests.map { it.id })
            assertEquals(replacement, repository.editWithBoundaryRequests.single().boundary)
            assertTrue(repository.editRequests.isEmpty())
        }

    @Test
    fun existingFormBoundaryDraftAndRemovalAreDiscardedUntilFormConfirms() =
        runTest(dispatcher) {
            val stored = fieldWithBoundary("field-1", "Lote Norte", "12,5", boundary(squarePoints))
            val repository = FakeFieldRepository(listOf(stored))
            val form = FieldFormViewModel(repository, SavedStateHandle(), stored.id)
            runCurrent()
            form.applyDraftBoundary(boundary(otherPoints))
            form.clearDraftBoundary()
            val draft = form.uiState.value
            assertNull(draft.boundary)
            assertEquals(stored.boundary, draft.baseBoundary)
            assertEquals("12,5", draft.area)
            assertTrue(draft.isDirty)
            runCurrent()
            assertEquals(stored, repository.fields().first().single())
            assertTrue(repository.editWithBoundaryRequests.isEmpty())

            form.save()
            runCurrent()
            val state = form.uiState.value
            assertEquals(FieldSaveStatus.SAVED, state.saveStatus)
            assertFalse(state.isDirty)
            val saved = repository.fields().first().single()
            assertNull(saved.boundary)
            assertEquals(stored.area, saved.area)
            assertEquals(listOf(stored.id), repository.editWithBoundaryRequests.map { it.id })
            assertNull(repository.editWithBoundaryRequests.single().boundary)
            assertTrue(repository.editRequests.isEmpty())
        }

    @Test
    fun existingFormBoundaryDraftPreservesDeclaredAreaUntilExplicitMeasuredChoice() =
        runTest(dispatcher) {
            val stored = fieldWithBoundary("field-1", "Lote Norte", "12,5", boundary(squarePoints))
            val repository = FakeFieldRepository(listOf(stored))
            val form = FieldFormViewModel(repository, SavedStateHandle(), stored.id)
            runCurrent()
            val replacement = boundary(otherPoints)
            form.applyDraftBoundary(replacement)
            assertEquals("12,5", form.uiState.value.area)
            assertEquals(replacement, form.uiState.value.boundary)
            form.save()
            runCurrent()
            val preserved = repository.fields().first().single()
            assertEquals(stored.area, preserved.area)
            assertEquals(replacement, preserved.boundary)

            val choiceRepository = FakeFieldRepository(listOf(stored))
            val choice = FieldFormViewModel(choiceRepository, SavedStateHandle(), stored.id)
            runCurrent()
            choice.applyDraftBoundary(replacement)
            choice.useMeasuredArea()
            assertEquals(replacement.area.displayText(), choice.uiState.value.area)
            choice.save()
            runCurrent()
            val measured = choiceRepository.fields().first().single()
            assertEquals(replacement.area, measured.area)
            assertEquals(replacement, measured.boundary)
            assertEquals(replacement, choiceRepository.editWithBoundaryRequests.single().boundary)
        }

    @Test
    @Suppress("LongMethod")
    fun existingFormWithUnchangedBoundaryUsesOrdinaryEditAndPreservesBoundary() =
        runTest(dispatcher) {
            val stored = fieldWithBoundary("field-1", "Lote Norte", "12,5", boundary(squarePoints))
            val repository = FakeFieldRepository(listOf(stored))
            val form = FieldFormViewModel(repository, SavedStateHandle(), stored.id)
            runCurrent()
            form.onNameChange("Lote Sur")
            form.onAreaChange("14")
            form.save()
            runCurrent()
            assertEquals(FieldSaveStatus.SAVED, form.uiState.value.saveStatus)
            assertTrue(repository.editWithBoundaryRequests.isEmpty())
            assertEquals(listOf(stored.id), repository.editRequests.map { it.id })
            val saved = repository.fields().first().single()
            assertEquals("Lote Sur", saved.name.value)
            assertEquals(requireNotNull(Hectares.parse("14")), saved.area)
            assertEquals(stored.boundary, saved.boundary)
        }

    @Test
    fun failedAtomicBoundaryEditKeepsDraftAndStoredPerimeterForRetry() =
        runTest(dispatcher) {
            val stored = fieldWithBoundary("field-1", "Lote Norte", "12,5", boundary(squarePoints))
            val repository = FakeFieldRepository(listOf(stored))
            val form = FieldFormViewModel(repository, SavedStateHandle(), stored.id)
            runCurrent()
            val replacement = boundary(otherPoints)
            form.applyDraftBoundary(replacement)
            repository.editFailure = IOException("disk full")
            form.save()
            runCurrent()
            var state = form.uiState.value
            assertEquals(FieldSaveStatus.FAILED, state.saveStatus)
            assertEquals(replacement, state.boundary)
            assertTrue(state.isDirty)
            assertEquals(stored, repository.fields().first().single())
            assertEquals(listOf(stored.id), repository.editWithBoundaryRequests.map { it.id })
            assertTrue(repository.editRequests.isEmpty())
            repository.editFailure = null
            form.save()
            runCurrent()
            state = form.uiState.value
            assertEquals(FieldSaveStatus.SAVED, state.saveStatus)
            assertEquals(
                replacement,
                repository
                    .fields()
                    .first()
                    .single()
                    .boundary,
            )
            assertEquals(listOf(stored.id, stored.id), repository.editWithBoundaryRequests.map { it.id })
            assertTrue(repository.editRequests.isEmpty())
        }

    @Test
    fun editBoundaryDraftAndRemovalSurviveRecreationWithoutPersisting() =
        runTest(dispatcher) {
            val storedBoundary = boundary(squarePoints)
            val stored = fieldWithBoundary("field-1", "Lote Norte", "12,5", storedBoundary)
            val repository = FakeFieldRepository(listOf(stored))
            val saved = SavedStateHandle()
            val first = FieldFormViewModel(repository, saved, stored.id)
            runCurrent()
            val replacement = boundary(otherPoints)
            first.applyDraftBoundary(replacement)
            assertEquals(replacement, first.uiState.value.boundary)
            val restored = FieldFormViewModel(repository, saved.restoredCopy(), stored.id)
            runCurrent()
            val restoredState = restored.uiState.value
            assertEquals(replacement, restoredState.boundary)
            assertEquals(storedBoundary, restoredState.baseBoundary)
            assertTrue(restoredState.isDirty)
            assertEquals(stored, repository.fields().first().single())

            val removalHandle = SavedStateHandle()
            val removal = FieldFormViewModel(repository, removalHandle, stored.id)
            runCurrent()
            removal.clearDraftBoundary()
            assertNull(removal.uiState.value.boundary)
            val restoredRemoval = FieldFormViewModel(repository, removalHandle.restoredCopy(), stored.id)
            runCurrent()
            val removalState = restoredRemoval.uiState.value
            assertNull(removalState.boundary)
            assertEquals(storedBoundary, removalState.baseBoundary)
            assertTrue(removalState.isDirty)
            assertEquals(stored, repository.fields().first().single())
        }

    private fun SavedStateHandle.restoredCopy(): SavedStateHandle {
        val entries = keys().associateWith { key -> get<Any>(key) }
        return SavedStateHandle(entries)
    }

    private fun boundary(points: List<GeoPoint>): FieldBoundary =
        requireNotNull(FieldBoundary.create(points)) { "test fixture must be valid" }

    private fun fieldWithBoundary(
        id: String,
        name: String,
        area: String,
        boundary: FieldBoundary?,
    ): Field =
        Field.create(
            id = requireNotNull(FieldId.parse(id)),
            values =
                FieldValues(
                    name = requireNotNull(FieldName.parse(name)),
                    area = requireNotNull(Hectares.parse(area)),
                    activities = requireNotNull(FieldActivities.of(agriculture = true, livestock = false)),
                ),
            at = Instant.parse("2026-12-26T12:00:00Z"),
            boundary = boundary,
        )

    private companion object {
        val squarePoints =
            listOf(
                GeoPoint(-37.82, -58.28),
                GeoPoint(-37.82, -58.27),
                GeoPoint(-37.81, -58.27),
                GeoPoint(-37.81, -58.28),
            )
        val otherPoints =
            listOf(
                GeoPoint(-37.83, -58.29),
                GeoPoint(-37.83, -58.28),
                GeoPoint(-37.82, -58.28),
                GeoPoint(-37.82, -58.29),
            )
    }
}
