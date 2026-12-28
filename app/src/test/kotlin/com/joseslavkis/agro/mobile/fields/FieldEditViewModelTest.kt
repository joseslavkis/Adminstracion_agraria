package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveRejection
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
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
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FieldEditViewModelTest {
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
    fun existingFieldLoadsPrefilledAndPristine() =
        runTest(dispatcher) {
            val repository =
                FakeFieldRepository(
                    listOf(testField("field-1", "Lote Norte", "12,5", agriculture = true, livestock = true)),
                )
            val viewModel = editViewModel(repository, "field-1")
            assertEquals(FieldFormLoadStatus.LOADING, viewModel.uiState.value.loadStatus)
            runCurrent()
            val state = viewModel.uiState.value
            assertEquals(FieldFormLoadStatus.READY, state.loadStatus)
            assertEquals("Lote Norte", state.name)
            assertEquals("12,5", state.area)
            assertTrue(state.agriculture)
            assertTrue(state.livestock)
            assertFalse(state.nameError)
            assertFalse(state.areaError)
            assertFalse(state.activitiesError)
            assertFalse(state.isDirty)
            assertTrue(state.canEdit)
            assertTrue(state.canLeave)
        }

    @Test
    fun saveEditsExistingFieldPreservingIdentityAndCreationTimestamp() =
        runTest(dispatcher) {
            val repository =
                FakeFieldRepository(
                    initialFields =
                        listOf(testField("field-1", "Lote Norte", "12,5", agriculture = true, livestock = false)),
                    clock = Clock.fixed(Instant.parse("2026-12-27T09:30:00Z"), ZoneOffset.UTC),
                )
            val viewModel = editViewModel(repository, "field-1")
            runCurrent()
            viewModel.onNameChange("Lote Sur")
            viewModel.onAreaChange("15,75")
            viewModel.onLivestockChange(true)
            assertTrue(viewModel.uiState.value.isDirty)

            viewModel.save()
            val saving = viewModel.uiState.value
            assertEquals(FieldSaveStatus.SAVING, saving.saveStatus)
            assertFalse(saving.canEdit)
            assertFalse(saving.canLeave)
            assertFalse(saving.isDirty)
            runCurrent()
            assertEquals(FieldSaveStatus.SAVED, viewModel.uiState.value.saveStatus)

            assertTrue(repository.createRequests.isEmpty())
            val request = repository.editRequests.single()
            assertEquals("field-1", request.id.value)
            assertEquals(fieldValues("Lote Sur", "15.75", agriculture = true, livestock = true), request.values)
            val stored = requireNotNull(repository.field(request.id).first())
            assertEquals("field-1", stored.id.value)
            assertEquals(Instant.parse("2026-12-26T12:00:00Z"), stored.createdAt)
            assertEquals(Instant.parse("2026-12-27T09:30:00Z"), stored.modifiedAt)
            assertEquals("Lote Sur", stored.name.value)
            assertEquals(requireNotNull(Hectares.parse("15.75")), stored.area)
            assertTrue(stored.activities.agriculture && stored.activities.livestock)
        }

    @Test
    fun pendingEditIgnoresRepeatedSavesAndInputChanges() =
        runTest(dispatcher) {
            val repository =
                FakeFieldRepository(
                    listOf(testField("field-1", "Lote Norte", "12,5", agriculture = true, livestock = false)),
                )
            val gate = CompletableDeferred<FieldSaveResult>()
            repository.editGate = gate
            val viewModel = editViewModel(repository, "field-1")
            runCurrent()
            viewModel.onNameChange("Lote Sur")
            viewModel.onAreaChange("20")
            viewModel.save()
            runCurrent()
            repeat(5) { viewModel.save() }
            viewModel.onAreaChange("99")
            runCurrent()
            val pending = viewModel.uiState.value
            assertEquals(FieldSaveStatus.SAVING, pending.saveStatus)
            assertEquals("20", pending.area)
            assertFalse(pending.canLeave)
            assertEquals(1, repository.editRequests.size)

            gate.complete(FieldSaveResult.Saved(storedField(repository, "field-1")))
            runCurrent()
            viewModel.save()
            runCurrent()
            assertEquals(FieldSaveStatus.SAVED, viewModel.uiState.value.saveStatus)
            assertEquals(1, repository.editRequests.size)
        }

    @Test
    fun failedOrRejectedEditRetainsDraftAndRetriesSameField() =
        runTest(dispatcher) {
            val repository =
                FakeFieldRepository(
                    listOf(testField("field-1", "Lote Norte", "12,5", agriculture = true, livestock = false)),
                )
            val viewModel = editViewModel(repository, "field-1")
            runCurrent()
            viewModel.onNameChange("Lote Sur")
            repository.editFailure = IOException("disk full")
            viewModel.save()
            runCurrent()
            var state = viewModel.uiState.value
            assertEquals(FieldSaveStatus.FAILED, state.saveStatus)
            assertEquals("Lote Sur", state.name)
            assertEquals("12,5", state.area)
            assertTrue(state.agriculture)
            assertTrue(state.isDirty)
            assertTrue(state.canLeave)
            assertEquals("Lote Norte", storedField(repository, "field-1").name.value)

            repository.editFailure = null
            repository.editRejection = FieldSaveRejection.NOT_FOUND
            viewModel.save()
            runCurrent()
            state = viewModel.uiState.value
            assertEquals(FieldSaveStatus.FAILED, state.saveStatus)
            assertEquals("Lote Sur", state.name)
            assertEquals(2, repository.editRequests.size)

            repository.editRejection = null
            viewModel.save()
            runCurrent()
            assertEquals(FieldSaveStatus.SAVED, viewModel.uiState.value.saveStatus)
            assertEquals(listOf("field-1", "field-1", "field-1"), repository.editRequests.map { it.id.value })
            assertEquals("Lote Sur", storedField(repository, "field-1").name.value)
        }

    @Test
    fun invalidEditShowsFieldErrorsWithoutTouchingRepository() =
        runTest(dispatcher) {
            val repository =
                FakeFieldRepository(
                    listOf(testField("field-1", "Lote Norte", "12,5", agriculture = true, livestock = false)),
                )
            val viewModel = editViewModel(repository, "field-1")
            runCurrent()
            viewModel.onNameChange("   ")
            viewModel.onAreaChange("0")
            viewModel.onLivestockChange(false)
            viewModel.onAgricultureChange(false)
            viewModel.save()
            runCurrent()
            val state = viewModel.uiState.value
            assertTrue(state.nameError)
            assertTrue(state.areaError)
            assertTrue(state.activitiesError)
            assertEquals(FieldSaveStatus.IDLE, state.saveStatus)
            assertEquals("   ", state.name)
            assertEquals("0", state.area)
            assertTrue(state.isDirty)
            assertTrue(repository.editRequests.isEmpty())
        }

    @Test
    fun emissionsRefreshPristineFormButNeverOverwriteDirtyEdits() =
        runTest(dispatcher) {
            val repository =
                FakeFieldRepository(
                    listOf(testField("field-1", "Lote Norte", "12,5", agriculture = true, livestock = false)),
                )
            val viewModel = editViewModel(repository, "field-1")
            runCurrent()
            repository.replaceStored(
                testField("field-1", "Lote Este", "13", agriculture = false, livestock = true),
            )
            runCurrent()
            var state = viewModel.uiState.value
            assertEquals("Lote Este", state.name)
            assertEquals("13", state.area)
            assertFalse(state.agriculture)
            assertTrue(state.livestock)
            assertFalse(state.isDirty)

            viewModel.onNameChange("Borrador")
            assertTrue(viewModel.uiState.value.isDirty)
            repository.replaceStored(
                testField("field-1", "Otro Nombre", "20", agriculture = true, livestock = false),
            )
            runCurrent()
            state = viewModel.uiState.value
            assertEquals("Borrador", state.name)
            assertEquals("13", state.area)
            assertFalse(state.agriculture)
            assertTrue(state.livestock)
            assertTrue(state.isDirty)
        }

    @Test
    fun missingFieldShowsNotFoundAndCannotSave() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository()
            val viewModel = editViewModel(repository, "missing-field")
            assertEquals(FieldFormLoadStatus.LOADING, viewModel.uiState.value.loadStatus)
            runCurrent()
            val state = viewModel.uiState.value
            assertEquals(FieldFormLoadStatus.NOT_FOUND, state.loadStatus)
            assertFalse(state.canEdit)
            assertTrue(state.canLeave)
            assertFalse(state.isDirty)
            viewModel.save()
            runCurrent()
            assertTrue(repository.editRequests.isEmpty())
        }

    @Test
    fun readFailureShowsErrorStateAndAllowsLeaving() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository().apply { fieldsFailure = IOException("unreadable") }
            val viewModel = editViewModel(repository, "field-1")
            runCurrent()
            val state = viewModel.uiState.value
            assertEquals(FieldFormLoadStatus.ERROR, state.loadStatus)
            assertFalse(state.canEdit)
            assertTrue(state.canLeave)
            viewModel.save()
            runCurrent()
            assertTrue(repository.editRequests.isEmpty())
        }

    @Test
    fun recreationRestoresDirtyDraftWithoutEmissionOverwrite() =
        runTest(dispatcher) {
            val repository =
                FakeFieldRepository(
                    listOf(testField("field-1", "Lote Norte", "12,5", agriculture = true, livestock = false)),
                )
            val saved = SavedStateHandle()
            val first = editViewModel(repository, "field-1", saved)
            runCurrent()
            first.onNameChange("Borrador Sur")
            first.onAreaChange("99,5")
            first.onLivestockChange(true)

            val restoredEntries = saved.keys().associateWith { saved.get<Any>(it) }
            val restored = editViewModel(repository, "field-1", SavedStateHandle(restoredEntries))
            val immediate = restored.uiState.value
            assertEquals(FieldFormLoadStatus.READY, immediate.loadStatus)
            assertEquals("Borrador Sur", immediate.name)
            assertEquals("99,5", immediate.area)
            assertTrue(immediate.livestock)
            assertTrue(immediate.isDirty)

            runCurrent()
            val afterEmission = restored.uiState.value
            assertEquals("Borrador Sur", afterEmission.name)
            assertEquals("99,5", afterEmission.area)
            assertTrue(afterEmission.isDirty)

            restored.save()
            runCurrent()
            assertEquals(FieldSaveStatus.SAVED, restored.uiState.value.saveStatus)
            val stored = requireNotNull(repository.field(requireNotNull(FieldId.parse("field-1"))).first())
            assertEquals("Borrador Sur", stored.name.value)
            assertEquals(requireNotNull(Hectares.parse("99.5")), stored.area)
            assertEquals(Instant.parse("2026-12-26T12:00:00Z"), stored.createdAt)
        }

    private fun editViewModel(
        repository: FakeFieldRepository,
        id: String,
        savedStateHandle: SavedStateHandle = SavedStateHandle(),
    ): FieldFormViewModel = FieldFormViewModel(repository, savedStateHandle, requireNotNull(FieldId.parse(id)))

    private suspend fun storedField(
        repository: FakeFieldRepository,
        id: String,
    ): Field {
        val fieldId = requireNotNull(FieldId.parse(id))
        return requireNotNull(repository.field(fieldId).first())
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
