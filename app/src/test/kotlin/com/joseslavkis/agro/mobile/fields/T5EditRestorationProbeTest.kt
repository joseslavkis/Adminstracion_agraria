package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.home.HomeSummary
import com.joseslavkis.agro.mobile.home.HomeViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Test
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class T5EditRestorationProbeTest {
    private fun delayObservation(repository: T5ProbeRepository): CompletableDeferred<Unit> {
        val show = CompletableDeferred<Unit>()
        repository.observe = { id ->
            flow {
                show.await()
                repository.rows.map { list -> list.find { it.id == id } }.collect { emit(it) }
            }
        }
        return show
    }

    @Test
    fun `a stored field edit propagates to detail list and home only after writing`() =
        probe {
            val repository = T5ProbeRepository()
            val field = seed(repository)
            val other = seed(repository, "other")
            val show = delayObservation(repository)
            val detail = FieldDetailViewModel(repository, field.id, FakeSectorRepository())
            val list = FieldsViewModel(repository)
            val home = HomeViewModel(repository)
            val form = FieldFormViewModel(repository, SavedStateHandle(), field.id)
            val subscriptions =
                listOf(detail.uiState, list.uiState, home.uiState).map { state ->
                    backgroundScope.launch { state.collect {} }
                }
            try {
                assertEquals(LoadState.Loading, detail.uiState.value)
                assertEquals(FieldFormLoadStatus.LOADING, form.uiState.value.loadStatus)
                form.save()
                runCurrent()
                assertTrue(repository.edits.isEmpty())
                show.complete(Unit)
                runCurrent()
                assertEquals("12,25", form.uiState.value.area)
                assertFalse(form.uiState.value.isDirty)
                assertEquals(field.toListItem(), (detail.uiState.value as LoadState.Content<FieldListItem>).value)

                val write = CompletableDeferred<Unit>()
                repository.beforeWrite = { write.await() }
                repository.now = repository.now.plusSeconds(49)
                form.onNameChange("  Bajada del Molino  ")
                form.onAreaChange("27,1250")
                form.onLivestockChange(true)
                form.save()
                form.save()
                runCurrent()
                assertEquals(listOf(field.id), repository.edits)
                assertFalse(form.uiState.value.canLeave)
                assertEquals(listOf(field, other), repository.rows.value)
                assertEquals(FieldSaveStatus.SAVING, form.uiState.value.saveStatus)
                write.complete(Unit)
                runCurrent()

                val updated = repository.rows.value.first()
                assertEquals(FieldSaveStatus.SAVED, form.uiState.value.saveStatus)
                assertEquals(field.id, updated.id)
                assertEquals(field.createdAt, updated.createdAt)
                assertEquals(repository.now, updated.modifiedAt)
                assertEquals("Bajada del Molino", updated.name.value)
                assertEquals(FieldClassification.MIXED, updated.activities.classification)
                assertEquals(updated.toListItem(), (detail.uiState.value as LoadState.Content<FieldListItem>).value)
                assertEquals(
                    listOf(updated.toListItem(), other.toListItem()),
                    (list.uiState.value as LoadState.Content<List<FieldListItem>>).value,
                )
                val summary = (home.uiState.value as LoadState.Content<HomeSummary>).value
                assertEquals(HomeSummary(2, area("39,375"), containsUndelimitedFields = true), summary)
            } finally {
                subscriptions.forEach { it.cancel() }
                listOf(detail, list, home, form).forEach { it.viewModelScope.cancel() }
            }
        }

    @Test
    fun `clean fields refresh but invalid dirty drafts are not replaced and survive reconstruction`() =
        probe {
            val repository = T5ProbeRepository()
            val field = seed(repository)
            val handle = SavedStateHandle()
            val original = FieldFormViewModel(repository, handle, field.id)
            runCurrent()
            original.onAreaChange("12.2500")
            assertFalse(original.uiState.value.isDirty)
            val externallyUpdated = field.copy(name = name("Los Ceibos"), area = area("14,75"))
            repository.rows.value = listOf(externallyUpdated)
            runCurrent()
            assertEquals("Los Ceibos", original.uiState.value.name)
            assertEquals("14,75", original.uiState.value.area)
            original.onNameChange("")
            original.onAreaChange("0")
            original.onAgricultureChange(false)
            original.save()
            repository.rows.value = listOf(externallyUpdated.copy(name = name("El Espinillo")))
            runCurrent()
            assertEquals("", original.uiState.value.name)
            assertEquals("0", original.uiState.value.area)
            assertTrue(original.uiState.value.isDirty)
            assertTrue(repository.edits.isEmpty())
            val saved = handle.recreate()
            original.viewModelScope.cancel()

            val restored = FieldFormViewModel(repository, saved, field.id)
            runCurrent()
            val state = restored.uiState.value
            assertEquals("", state.name)
            assertEquals("0", state.area)
            assertTrue(state.nameError && state.areaError && state.activitiesError)
            assertTrue(state.isDirty)
            restored.viewModelScope.cancel()
        }

    @Test
    fun `dirty restored edit still requires discard confirmation after a read error`() =
        probe {
            val repository = T5ProbeRepository()
            val field = seed(repository)
            val handle = SavedStateHandle()
            val first = FieldFormViewModel(repository, handle, field.id)
            runCurrent()
            first.onNameChange("El Molino - borrador")
            val saved = handle.recreate()
            first.viewModelScope.cancel()
            repository.observe = { flow { throw IOException("read temporarily unavailable") } }

            val restored = FieldFormViewModel(repository, saved, field.id)
            runCurrent()
            val state = restored.uiState.value
            restored.viewModelScope.cancel()
            assertEquals(FieldFormLoadStatus.ERROR, state.loadStatus)
            assertEquals("El Molino - borrador", state.name)
            assertEquals(field, repository.rows.value.single())
            assertTrue(state.canLeave)
            assertTrue(state.isDirty, "Back must warn before discarding the restored draft")
        }

    @Test
    fun `edit failure before commit retains draft and retry updates the same record`() =
        probe {
            val repository = T5ProbeRepository()
            val field = seed(repository)
            val handle = SavedStateHandle()
            val first = FieldFormViewModel(repository, handle, field.id)
            runCurrent()
            first.onAreaChange("0,0001")
            repository.beforeWrite = { throw IOException("write failed") }
            first.save()
            runCurrent()
            assertEquals(FieldSaveStatus.FAILED, first.uiState.value.saveStatus)
            assertTrue(first.uiState.value.canLeave && first.uiState.value.isDirty)
            assertEquals(field, repository.rows.value.single())
            val saved = handle.recreate()
            first.viewModelScope.cancel()
            repository.beforeWrite = {}
            repository.now = repository.now.plusSeconds(120)
            val restored = FieldFormViewModel(repository, saved, field.id)
            runCurrent()
            restored.save()
            runCurrent()
            assertEquals(FieldSaveStatus.SAVED, restored.uiState.value.saveStatus)
            assertEquals(listOf(field.id, field.id), repository.edits)
            assertEquals(
                field.createdAt,
                repository.rows.value
                    .single()
                    .createdAt,
            )
            assertEquals(
                repository.now,
                repository.rows.value
                    .single()
                    .modifiedAt,
            )
            assertEquals(
                1L,
                repository.rows.value
                    .single()
                    .area.squareMeters,
            )
            restored.viewModelScope.cancel()
        }

    @Test
    fun `replaying an edit committed before death does not touch either timestamp`() =
        probe {
            val repository = T5ProbeRepository()
            val field = seed(repository)
            val handle = SavedStateHandle()
            val first = FieldFormViewModel(repository, handle, field.id)
            runCurrent()
            first.onAreaChange("18,375")
            repository.now = repository.now.plusSeconds(60)
            val reply = CompletableDeferred<Unit>()
            repository.afterWrite = { reply.await() }
            first.save()
            val saved = handle.recreate()
            runCurrent()
            val committed = repository.rows.value.single()
            assertEquals(FieldSaveStatus.SAVING, first.uiState.value.saveStatus)
            assertEquals(area("18,375"), committed.area)
            first.viewModelScope.cancel()

            repository.afterWrite = {}
            repository.now = repository.now.plusSeconds(60)
            val restored = FieldFormViewModel(repository, saved, field.id)
            runCurrent()
            restored.save()
            runCurrent()
            assertEquals(FieldSaveStatus.SAVED, restored.uiState.value.saveStatus)
            assertEquals(listOf(field.id, field.id), repository.edits)
            assertEquals(committed, repository.rows.value.single())
            restored.viewModelScope.cancel()
        }

    @Test
    fun `creation retains its identity when death occurs before or after commit`() =
        probe {
            for (committedBeforeDeath in listOf(false, true)) {
                val repository = T5ProbeRepository()
                val handle = SavedStateHandle()
                val first = FieldFormViewModel(repository, handle)
                first.onNameChange("Galpón Norte")
                first.onAreaChange("3,1425")
                first.onAgricultureChange(true)
                first.onLivestockChange(true)
                val gate = CompletableDeferred<Unit>()
                if (committedBeforeDeath) {
                    repository.afterWrite = { gate.await() }
                } else {
                    repository.beforeWrite = { gate.await() }
                }
                first.save()
                val saved = handle.recreate()
                runCurrent()
                assertEquals(committedBeforeDeath, repository.rows.value.isNotEmpty())
                assertEquals(FieldSaveStatus.SAVING, first.uiState.value.saveStatus)
                first.viewModelScope.cancel()
                val committed = repository.rows.value.singleOrNull()

                repository.beforeWrite = {}
                repository.afterWrite = {}
                repository.now = repository.now.plusSeconds(600)
                val restored = FieldFormViewModel(repository, saved)
                assertEquals("Galpón Norte", restored.uiState.value.name)
                restored.save()
                restored.save()
                runCurrent()
                assertEquals(FieldSaveStatus.SAVED, restored.uiState.value.saveStatus)
                val row = repository.rows.value.single()
                assertEquals(listOf(row.id, row.id), repository.creates)
                assertEquals(FieldClassification.MIXED, row.activities.classification)
                assertEquals(committed?.createdAt ?: repository.now, row.createdAt)
                assertEquals(row.createdAt, row.modifiedAt)
                restored.viewModelScope.cancel()
            }
        }

    @Test
    fun `unknown field and read errors are distinct and neither can issue an edit`() =
        probe {
            val repository = T5ProbeRepository()
            val id = requireNotNull(FieldId.parse("unknown"))
            val missing = FieldDetailViewModel(repository, id, FakeSectorRepository())
            val missingForm = FieldFormViewModel(repository, SavedStateHandle(), id)
            backgroundScope.launch { missing.uiState.collect {} }
            runCurrent()
            assertEquals(LoadState.Empty, missing.uiState.value)
            assertEquals(FieldFormLoadStatus.NOT_FOUND, missingForm.uiState.value.loadStatus)
            assertFalse(missingForm.uiState.value.canEdit)
            missingForm.save()
            missing.viewModelScope.cancel()
            missingForm.viewModelScope.cancel()

            repository.observe = { flow { throw IOException("read failed") } }
            val failed = FieldDetailViewModel(repository, id, FakeSectorRepository())
            val failedForm = FieldFormViewModel(repository, SavedStateHandle(), id)
            backgroundScope.launch { failed.uiState.collect {} }
            runCurrent()
            assertEquals(LoadState.Error, failed.uiState.value)
            assertEquals(FieldFormLoadStatus.ERROR, failedForm.uiState.value.loadStatus)
            assertFalse(failedForm.uiState.value.canEdit)
            failedForm.save()
            assertTrue(repository.rows.value.isEmpty())
            assertEquals(0, repository.edits.size)
            failed.viewModelScope.cancel()
            failedForm.viewModelScope.cancel()
        }

    private fun probe(check: suspend TestScope.() -> Unit) =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            try {
                check()
            } finally {
                backgroundScope.cancel()
                runCurrent()

                Dispatchers.resetMain()
            }
        }

    private fun seed(
        repository: T5ProbeRepository,
        id: String = "field-1",
    ): Field =
        Field
            .create(
                requireNotNull(FieldId.parse(id)),
                FieldValues(name("El Molino"), area("12,25"), FieldActivities(true, false)),
                repository.now,
            ).also { repository.rows.value += it }

    private fun name(raw: String) = requireNotNull(FieldName.parse(raw))

    private fun area(raw: String) = requireNotNull(Hectares.parse(raw))

    private fun SavedStateHandle.recreate() = SavedStateHandle(keys().associateWith { get<Any?>(it) })
}
