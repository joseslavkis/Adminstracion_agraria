package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveRejection
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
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
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FieldFormSavedStateTest {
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
    fun draftAndValidationErrorsSurviveRecreation() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository()
            val saved = SavedStateHandle()
            val first = FieldFormViewModel(repository, saved)
            first.onNameChange("   ")
            first.onAreaChange("7,0625")
            first.onAgricultureChange(true)
            first.save()
            runCurrent()
            assertTrue(first.uiState.value.nameError)
            assertFalse(first.uiState.value.areaError)
            assertFalse(first.uiState.value.activitiesError)

            val restored = FieldFormViewModel(repository, saved.restoredCopy())
            val state = restored.uiState.value
            assertEquals("   ", state.name)
            assertEquals("7,0625", state.area)
            assertTrue(state.agriculture)
            assertFalse(state.livestock)
            assertTrue(state.nameError)
            assertFalse(state.areaError)
            assertFalse(state.activitiesError)
            assertTrue(state.isDirty)
            assertEquals(FieldSaveStatus.IDLE, state.saveStatus)
            assertTrue(restored.uiState.value.canEdit)
        }

    @Test
    fun retryAfterRecreationReusesOperationIdAndNeverDuplicatesCreation() =
        runTest(dispatcher) {
            val delegate = FakeFieldRepository()
            var loseResponse = true
            val repository =
                object : FieldRepository by delegate {
                    override suspend fun create(
                        id: FieldId,
                        values: FieldValues,
                        boundary: com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary?,
                    ): FieldSaveResult {
                        val result = delegate.create(id, values, boundary)
                        if (loseResponse) throw IOException("response lost after commit")
                        return result
                    }
                }
            val saved = SavedStateHandle()
            val first = filled(FieldFormViewModel(repository, saved))
            first.save()
            runCurrent()
            assertEquals(FieldSaveStatus.FAILED, first.uiState.value.saveStatus)
            assertTrue(first.uiState.value.isDirty)
            val firstId = delegate.createRequests.single().id
            assertEquals(1, repository.fields().first().size)

            loseResponse = false
            val restored = FieldFormViewModel(repository, saved.restoredCopy())
            assertEquals("Los Aromos", restored.uiState.value.name)
            assertEquals("7,0625", restored.uiState.value.area)
            assertTrue(restored.uiState.value.agriculture)
            assertTrue(restored.uiState.value.livestock)
            restored.save()
            runCurrent()
            assertEquals(FieldSaveStatus.SAVED, restored.uiState.value.saveStatus)
            assertEquals(listOf(firstId, firstId), delegate.createRequests.map { it.id })
            val records = repository.fields().first()
            assertEquals(1, records.size)
            assertEquals(firstId, records.single().id)
        }

    @Test
    fun restoredOperationIdIsReplacedWhenDraftChanges() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository().apply { createFailure = IOException("transient") }
            val saved = SavedStateHandle()
            val first = filled(FieldFormViewModel(repository, saved))
            first.save()
            runCurrent()
            val firstId = repository.createRequests.single().id

            repository.createFailure = null
            val restored = FieldFormViewModel(repository, saved.restoredCopy())
            restored.onNameChange("Lote Nuevo")
            restored.save()
            runCurrent()
            assertEquals(FieldSaveStatus.SAVED, restored.uiState.value.saveStatus)
            assertEquals(2, repository.createRequests.size)
            assertNotEquals(firstId, repository.createRequests[1].id)
            val stored = repository.fields().first().single()
            assertEquals("Lote Nuevo", stored.name.value)
        }

    @Test
    fun liveBackProtectionBlocksExitWhileSavingAndRestoresAfterFailure() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository()
            val gate = CompletableDeferred<FieldSaveResult>()
            repository.createGate = gate
            val form = filled(FieldFormViewModel(repository, SavedStateHandle()))
            form.save()
            assertFalse(form.uiState.value.canLeave)
            assertFalse(form.uiState.value.isDirty)
            runCurrent()
            gate.complete(FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT))
            runCurrent()
            val state = form.uiState.value
            assertEquals(FieldSaveStatus.FAILED, state.saveStatus)
            assertTrue(state.canLeave)
            assertTrue(state.isDirty)
            assertEquals("Los Aromos", state.name)
            assertEquals("7,0625", state.area)
        }

    private fun SavedStateHandle.restoredCopy(): SavedStateHandle {
        val entries = keys().associateWith { key -> get<Any>(key) }
        return SavedStateHandle(entries)
    }

    private fun filled(viewModel: FieldFormViewModel): FieldFormViewModel =
        viewModel.apply {
            onNameChange("Los Aromos")
            onAreaChange("7,0625")
            onAgricultureChange(true)
            onLivestockChange(true)
        }
}
