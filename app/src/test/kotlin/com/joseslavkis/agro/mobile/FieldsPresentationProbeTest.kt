package com.joseslavkis.agro.mobile

import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveRejection
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.createField
import com.joseslavkis.agro.mobile.fields.FieldFormViewModel
import com.joseslavkis.agro.mobile.fields.FieldListItem
import com.joseslavkis.agro.mobile.fields.FieldSaveStatus
import com.joseslavkis.agro.mobile.fields.FieldsViewModel
import com.joseslavkis.agro.mobile.home.HomeSummary
import com.joseslavkis.agro.mobile.home.HomeViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.io.IOException
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FieldsPresentationProbeTest {
    @Test
    fun homeAndListObserveExactValuesForAllThreeClassifications() =
        probe {
            val repo = Recorder()
            val home = HomeViewModel(repo).uiState
            val list = FieldsViewModel(repo).uiState
            assertEquals(LoadState.Loading, home.value)
            assertEquals(LoadState.Loading, list.value)
            backgroundScope.launch { home.collect() }
            backgroundScope.launch { list.collect() }
            runCurrent()
            assertEquals(LoadState.Empty, home.value)
            assertEquals(LoadState.Empty, list.value)

            filled(repo, "El Bajo", "0,0001", true, false).save()
            filled(repo, "La Loma", "8,1249", false, true).save()
            filled(repo, "Los Sauces", "2.8750", true, true).save()
            runCurrent()
            val summary = assertIs<LoadState.Content<HomeSummary>>(home.value).value
            assertEquals(3, summary.fieldCount)
            assertEquals("11", summary.totalArea.displayText())
            val items = assertIs<LoadState.Content<List<FieldListItem>>>(list.value).value
            assertEquals(listOf("El Bajo", "La Loma", "Los Sauces"), items.map { it.name })
            assertEquals(listOf("0,0001", "8,1249", "2,875"), items.map { it.area.displayText() })
            assertEquals(
                listOf(FieldClassification.AGRICULTURAL, FieldClassification.LIVESTOCK, FieldClassification.MIXED),
                items.map { it.classification },
            )
        }

    @Test
    fun asynchronousObservationFailureIsNotAnEmptyState() =
        probe {
            val failure = CompletableDeferred<Unit>()
            val repo =
                object : Recorder() {
                    override fun count() =
                        flow {
                            emit(0)
                            failure.await()
                            throw IOException("count read")
                        }

                    override fun fields() =
                        flow<List<Field>> {
                            emit(emptyList())
                            failure.await()
                            throw IOException("list read")
                        }
                }
            val home = HomeViewModel(repo).uiState
            val list = FieldsViewModel(repo).uiState
            backgroundScope.launch { home.collect() }
            backgroundScope.launch { list.collect() }
            runCurrent()
            assertEquals(LoadState.Empty, home.value)
            assertEquals(LoadState.Empty, list.value)
            failure.complete(Unit)
            runCurrent()
            assertEquals(LoadState.Error, home.value)
            assertEquals(LoadState.Error, list.value)
        }

    @Test
    fun invalidInputRetainsDraftAndNeverReachesRepository() =
        probe {
            val repo = Recorder()
            val form = filled(repo, " \t ", "0", false, false)
            val invalidAreas = listOf("", "0", "-0,2", "3,5.7", "0,00001", "922337203685477,5808")
            for (area in invalidAreas) {
                form.onAreaChange(area)
                form.save()
                runCurrent()
                val state = form.uiState.value
                assertEquals(" \t ", state.name)
                assertEquals(area, state.area)
                assertTrue(state.nameError && state.areaError && state.activitiesError)
                assertEquals(FieldSaveStatus.IDLE, state.saveStatus)
            }
            assertEquals(emptyList(), repo.calls)
            assertEquals(emptyList(), repo.records.value)
        }

    @Test
    fun pendingSaveDoesNotOfferDiscard() =
        probe {
            val form = filled(Recorder())
            assertTrue(form.uiState.value.isDirty)
            form.save()
            assertEquals(FieldSaveStatus.SAVING, form.uiState.value.saveStatus)
            assertFalse(form.uiState.value.isDirty)
            runCurrent()
            assertFalse(form.uiState.value.isDirty)
        }

    @Test
    fun aPendingSaveIgnoresRepeatedTapsAndDoesNotSignalSuccessEarly() =
        probe {
            val finish = CompletableDeferred<Unit>()
            val repo =
                object : Recorder() {
                    override suspend fun create(
                        id: FieldId,
                        values: FieldValues,
                        boundary: com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary?,
                    ): FieldSaveResult {
                        finish.await()
                        return super.create(id, values, boundary)
                    }
                }
            val form = filled(repo)
            form.save()
            runCurrent()
            repeat(10) { form.save() }
            form.onAreaChange("19")
            runCurrent()
            assertEquals(FieldSaveStatus.SAVING, form.uiState.value.saveStatus)
            assertEquals("7,0625", form.uiState.value.area)
            assertEquals(emptyList(), repo.records.value)
            finish.complete(Unit)
            runCurrent()
            form.save()
            runCurrent()
            assertEquals(FieldSaveStatus.SAVED, form.uiState.value.saveStatus)
            assertEquals(1, repo.calls.size)
            assertEquals(1, repo.records.value.size)
        }

    @Test
    fun retryAfterLostResponseReusesIdAndDoesNotDuplicateCommittedRecord() =
        probe {
            val repo =
                object : Recorder() {
                    override suspend fun create(
                        id: FieldId,
                        values: FieldValues,
                        boundary: com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary?,
                    ): FieldSaveResult {
                        val saved = super.create(id, values, boundary)
                        if (calls.size == 1) throw IOException("response lost after commit")
                        return saved
                    }
                }
            val form = filled(repo)
            form.save()
            runCurrent()
            assertEquals(FieldSaveStatus.FAILED, form.uiState.value.saveStatus)
            assertEquals("Los Aromos", form.uiState.value.name)
            assertEquals("7,0625", form.uiState.value.area)
            assertTrue(form.uiState.value.isDirty)
            val committed = repo.records.value.single()
            form.onAreaChange("7.0625")
            form.save()
            runCurrent()
            assertEquals(FieldSaveStatus.SAVED, form.uiState.value.saveStatus)
            assertEquals(listOf(committed.id, committed.id), repo.calls)
            assertEquals(listOf(committed), repo.records.value)
        }

    @Test
    fun rejectedSaveKeepsDraftWithoutWritingAndEditedRetryGetsNewId() =
        probe {
            val allowed = CompletableDeferred<Unit>()
            val repo =
                object : Recorder() {
                    override suspend fun create(
                        id: FieldId,
                        values: FieldValues,
                        boundary: com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary?,
                    ): FieldSaveResult {
                        if (calls.isEmpty()) {
                            calls += id
                            allowed.await()
                            return FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT)
                        }
                        return super.create(id, values, boundary)
                    }
                }
            val form = filled(repo)
            form.save()
            runCurrent()
            assertEquals(FieldSaveStatus.SAVING, form.uiState.value.saveStatus)
            allowed.complete(Unit)
            runCurrent()
            assertEquals(FieldSaveStatus.FAILED, form.uiState.value.saveStatus)
            assertTrue(form.uiState.value.livestock)
            assertEquals(emptyList(), repo.records.value)
            form.onNameChange("La Esquina")
            form.save()
            runCurrent()
            assertNotEquals(repo.calls[0], repo.calls[1])
            assertEquals(
                "La Esquina",
                repo.records.value
                    .single()
                    .name.value,
            )
        }

    @Test
    fun homeDoesNotPairNewCountWithOldTotalDuringAnUpdate() =
        probe {
            val counts = MutableStateFlow(1)
            val totals = MutableStateFlow(Hectares.parse("7,0625"))
            val repo =
                object : Recorder() {
                    override fun count() = counts

                    override fun totalArea() = totals
                }
            filled(repo).save()
            runCurrent()
            val home = HomeViewModel(repo).uiState
            val visible = mutableListOf<HomeSummary>()
            backgroundScope.launch { home.collect { if (it is LoadState.Content) visible += it.value } }
            runCurrent()
            counts.value = 2
            filled(repo, "El Alto", "5,4375").save()
            runCurrent()
            totals.value = Hectares.parse("12,5")
            runCurrent()
            val observed = visible.map { it.fieldCount to it.totalArea.displayText() }
            assertEquals(listOf(1 to "7,0625", 2 to "12,5"), observed)
        }

    private fun probe(block: suspend TestScope.() -> Unit) {
        val scheduler = TestCoroutineScheduler()
        Dispatchers.setMain(StandardTestDispatcher(scheduler))
        try {
            runTest(scheduler) { block() }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun filled(
        repo: FieldRepository,
        name: String = "Los Aromos",
        area: String = "7,0625",
        agriculture: Boolean = true,
        livestock: Boolean = true,
    ) = FieldFormViewModel(repo).apply {
        onNameChange(name)
        onAreaChange(area)
        onAgricultureChange(agriculture)
        onLivestockChange(livestock)
    }

    private open class Recorder : FieldRepository {
        val records = MutableStateFlow<List<Field>>(emptyList())
        val calls = mutableListOf<FieldId>()

        override fun fields(): Flow<List<Field>> = records

        override fun field(id: FieldId) = records.map { fields -> fields.firstOrNull { it.id == id } }

        override fun count() = records.map { it.size }

        override fun totalArea() =
            records.map { fields ->
                fields.map { it.area }.reduceOrNull(Hectares::plus)
            }

        override suspend fun create(
            id: FieldId,
            values: FieldValues,
            boundary: com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary?,
        ): FieldSaveResult {
            calls += id
            val existing = records.value.firstOrNull { it.id == id }
            val result = createField(existing, id, values, Instant.EPOCH, boundary)
            if (existing == null && result is FieldSaveResult.Saved) records.value += result.field
            return result
        }

        override suspend fun edit(
            id: FieldId,
            values: FieldValues,
        ): FieldSaveResult = error("Unexpected edit")

        override suspend fun setBoundary(
            id: FieldId,
            boundary: com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary,
        ): FieldSaveResult = error("Unexpected boundary update")

        override suspend fun clearBoundary(id: FieldId): FieldSaveResult = error("Unexpected boundary clear")
    }
}
