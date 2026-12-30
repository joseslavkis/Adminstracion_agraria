package com.joseslavkis.agro.mobile.rainfall

import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallAmount
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallBatch
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRange
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallReading
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRepository
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallValues
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallWriteResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LargeClass") // Retain a single reusable in-memory fixture for draft and replay behavior.
class RainfallFormViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val today = LocalDate.of(2026, 12, 29)
    private val fieldA = field("field-a")
    private val fieldB = field("field-b")
    private val fieldC = field("field-c")

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun initialSelectionPreservesAllEmptyAndSubsetWhileDroppingMissingFields() {
        val ids = listOf(fieldA, fieldB, fieldC)
        val stale = FieldId.generate()
        assertEquals(ids.toSet(), initialRainfallSelection(ids, RainfallFieldFilter.AllFields))
        assertEquals(emptySet(), initialRainfallSelection(ids, RainfallFieldFilter.SelectedFields(emptySet())))
        assertEquals(setOf(fieldB), initialRainfallSelection(ids, RainfallFieldFilter.SelectedFields(setOf(fieldB))))
        assertEquals(
            setOf(fieldA, fieldC),
            initialRainfallSelection(ids, RainfallFieldFilter.SelectedFields(setOf(fieldC, fieldA))),
        )
        assertEquals(
            setOf(fieldA),
            initialRainfallSelection(ids, RainfallFieldFilter.SelectedFields(setOf(fieldA, stale))),
        )
        assertEquals(emptySet(), initialRainfallSelection(ids, RainfallFieldFilter.SelectedFields(setOf(stale))))
        assertEquals(emptySet(), initialRainfallSelection(emptyList(), RainfallFieldFilter.AllFields))
        assertEquals(
            emptySet(),
            initialRainfallSelection(emptyList(), RainfallFieldFilter.SelectedFields(setOf(fieldA))),
        )
    }

    @Test
    fun allFieldsInitialSelectionTracksLoadedFields() =
        runTest(dispatcher) {
            val model =
                RainfallFormViewModel(
                    FakeRainfallRepository(),
                    initialSelection = RainfallFieldFilter.AllFields,
                    today = { today },
                )
            model.updateAvailableFields(listOf(fieldA, fieldB))
            assertEquals(setOf(fieldA, fieldB), model.uiState.value.selectedFieldIds)
            assertTrue(model.uiState.value.allFieldsSelected)
            model.updateAvailableFields(listOf(fieldA, fieldB, fieldC))
            val state = model.uiState.value
            assertEquals(setOf(fieldA, fieldB, fieldC), state.selectedFieldIds)
            assertTrue(state.allFieldsSelected)
        }

    @Test
    fun singletonInitialSelectionStaysOnThatFieldWhenOtherFieldsExist() =
        runTest(dispatcher) {
            val model =
                RainfallFormViewModel(
                    FakeRainfallRepository(),
                    initialSelection = RainfallFieldFilter.SelectedFields(setOf(fieldB)),
                    today = { today },
                )
            model.updateAvailableFields(listOf(fieldA, fieldB, fieldC))
            val state = model.uiState.value
            assertEquals(setOf(fieldB), state.selectedFieldIds)
            assertFalse(state.allFieldsSelected)
        }

    @Test
    fun subsetInitialSelectionDropsMissingFieldsAndSavesOnlyChosenFields() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            val stale = FieldId.generate()
            val model =
                RainfallFormViewModel(
                    repository,
                    initialSelection = RainfallFieldFilter.SelectedFields(setOf(fieldB, fieldC, stale)),
                    today = { today },
                )
            model.updateAvailableFields(listOf(fieldA, fieldB, fieldC))
            var state = model.uiState.value
            assertEquals(setOf(fieldB, fieldC), state.selectedFieldIds)
            assertFalse(state.allFieldsSelected)
            model.onAmountChange("4,5")
            model.save()
            advanceUntilIdle()
            state = model.uiState.value
            assertEquals(RainfallSaveStatus.SAVED, state.saveStatus)
            val query = repository.readingsQueries.single()
            assertEquals(setOf(fieldB, fieldC), query.fieldIds)
            val batch = repository.recordCalls.single()
            assertEquals(setOf(fieldB, fieldC), batch.fieldIds)
            assertEquals(2, repository.stored.value.size)
            assertEquals(
                setOf(fieldB, fieldC),
                repository.stored.value
                    .map { it.fieldId }
                    .toSet(),
            )
        }

    @Test
    fun emptyOrStaleInitialSelectionsDoNotWidenAndNeverPersist() =
        runTest(dispatcher) {
            val selections =
                listOf(
                    RainfallFieldFilter.SelectedFields(emptySet()),
                    RainfallFieldFilter.SelectedFields(setOf(FieldId.generate())),
                )
            selections.forEach { selection ->
                val repository = FakeRainfallRepository()
                val model =
                    RainfallFormViewModel(
                        repository,
                        initialSelection = selection,
                        today = { today },
                    )
                model.updateAvailableFields(listOf(fieldA, fieldB))
                var state = model.uiState.value
                assertTrue(state.selectedFieldIds.isEmpty(), "selection $selection")
                assertFalse(state.allFieldsSelected, "selection $selection")
                model.onAmountChange("5")
                model.save()
                advanceUntilIdle()
                state = model.uiState.value
                assertTrue(state.selectionError, "selection $selection")
                assertEquals(RainfallSaveStatus.IDLE, state.saveStatus, "selection $selection")
                assertTrue(repository.readingsQueries.isEmpty(), "selection $selection")
                assertTrue(repository.recordCalls.isEmpty(), "selection $selection")
                assertTrue(repository.stored.value.isEmpty(), "selection $selection")
            }
        }

    @Test
    fun restoredDraftSelectionIsPreservedOverInitialSelectionSeed() =
        runTest(dispatcher) {
            val saved = SavedStateHandle()
            val first = RainfallFormViewModel(FakeRainfallRepository(), saved, today = { today })
            first.updateAvailableFields(listOf(fieldA, fieldB, fieldC))
            first.setSelectedFields(setOf(fieldC))
            first.onAmountChange("9")
            val restored =
                RainfallFormViewModel(
                    FakeRainfallRepository(),
                    saved.restoredCopy(),
                    initialSelection = RainfallFieldFilter.AllFields,
                    today = { today },
                )
            restored.updateAvailableFields(listOf(fieldA, fieldB, fieldC))
            var state = restored.uiState.value
            assertEquals(setOf(fieldC), state.selectedFieldIds)
            assertEquals("9", state.amount)

            val emptySaved = SavedStateHandle()
            val emptyFirst = RainfallFormViewModel(FakeRainfallRepository(), emptySaved, today = { today })
            emptyFirst.updateAvailableFields(listOf(fieldA, fieldB))
            emptyFirst.selectAllFields()
            emptyFirst.selectAllFields(false)
            val restoredEmpty =
                RainfallFormViewModel(
                    FakeRainfallRepository(),
                    emptySaved.restoredCopy(),
                    initialSelection = RainfallFieldFilter.AllFields,
                    today = { today },
                )
            restoredEmpty.updateAvailableFields(listOf(fieldA, fieldB))
            state = restoredEmpty.uiState.value
            assertTrue(state.selectedFieldIds.isEmpty())
            assertFalse(state.allFieldsSelected)
        }

    @Test
    fun explicitSubsetEqualToAvailableDoesNotGrowWhenFieldsExpand() =
        runTest(dispatcher) {
            val model =
                RainfallFormViewModel(
                    FakeRainfallRepository(),
                    initialSelection = RainfallFieldFilter.SelectedFields(setOf(fieldA, fieldB)),
                    today = { today },
                )
            model.updateAvailableFields(listOf(fieldA, fieldB))
            assertEquals(setOf(fieldA, fieldB), model.uiState.value.selectedFieldIds)
            model.updateAvailableFields(listOf(fieldA, fieldB, fieldC))
            assertEquals(setOf(fieldA, fieldB), model.uiState.value.selectedFieldIds)
            assertFalse(model.uiState.value.allFieldsSelected)
        }

    @Test
    fun explicitSetEqualToAvailableDoesNotGrowWhenFieldsExpand() =
        runTest(dispatcher) {
            val model = RainfallFormViewModel(FakeRainfallRepository(), today = { today })
            model.updateAvailableFields(listOf(fieldA, fieldB))
            model.setSelectedFields(setOf(fieldA, fieldB))
            model.updateAvailableFields(listOf(fieldA, fieldB, fieldC))
            assertEquals(setOf(fieldA, fieldB), model.uiState.value.selectedFieldIds)
        }

    @Test
    fun explicitSubsetBecomingEqualToAvailableAfterMissingIdIsIntersectedDoesNotGrow() =
        runTest(dispatcher) {
            val stale = FieldId.generate()
            val model =
                RainfallFormViewModel(
                    FakeRainfallRepository(),
                    initialSelection = RainfallFieldFilter.SelectedFields(setOf(fieldA, fieldB, stale)),
                    today = { today },
                )
            model.updateAvailableFields(listOf(fieldA, fieldB))
            assertEquals(setOf(fieldA, fieldB), model.uiState.value.selectedFieldIds)
            model.updateAvailableFields(listOf(fieldA, fieldB, fieldC))
            assertEquals(setOf(fieldA, fieldB), model.uiState.value.selectedFieldIds)
        }

    @Test
    fun recreatedExplicitSubsetEqualToAvailableDoesNotGrow() =
        runTest(dispatcher) {
            val saved = SavedStateHandle()
            val first =
                RainfallFormViewModel(
                    FakeRainfallRepository(),
                    saved,
                    initialSelection = RainfallFieldFilter.SelectedFields(setOf(fieldA, fieldB)),
                    today = { today },
                )
            first.updateAvailableFields(listOf(fieldA, fieldB))
            val restored =
                RainfallFormViewModel(
                    FakeRainfallRepository(),
                    saved.restoredCopy(),
                    initialSelection = RainfallFieldFilter.AllFields,
                    today = { today },
                )
            restored.updateAvailableFields(listOf(fieldA, fieldB, fieldC))
            assertEquals(setOf(fieldA, fieldB), restored.uiState.value.selectedFieldIds)
        }

    @Test
    fun draftTypedBeforeFieldCatalogKeepsRouteSeedAfterRecreation() =
        runTest(dispatcher) {
            val cases =
                listOf(
                    RainfallFieldFilter.AllFields to setOf(fieldA, fieldB, fieldC),
                    RainfallFieldFilter.SelectedFields(setOf(fieldB)) to setOf(fieldB),
                )
            cases.forEach { (seed, expected) ->
                val saved = SavedStateHandle()
                val first =
                    RainfallFormViewModel(
                        FakeRainfallRepository(),
                        saved,
                        initialSelection = seed,
                        today = { today },
                    )
                first.onDateChange("2026-12-20")
                first.onAmountChange("5")
                first.onNotesChange("  nota ")
                val restored =
                    RainfallFormViewModel(
                        FakeRainfallRepository(),
                        saved.restoredCopy(),
                        initialSelection = seed,
                        today = { today },
                    )
                restored.updateAvailableFields(emptyList())
                restored.updateAvailableFields(listOf(fieldA, fieldB, fieldC))
                val state = restored.uiState.value
                assertEquals(expected, state.selectedFieldIds, "seed $seed")
                assertEquals("2026-12-20", state.date, "seed $seed")
                assertEquals("5", state.amount, "seed $seed")
                assertEquals("  nota ", state.notes, "seed $seed")
            }
        }

    @Test
    fun pendingSeedSurvivesTransientEmptyCatalog() =
        runTest(dispatcher) {
            val model =
                RainfallFormViewModel(
                    FakeRainfallRepository(),
                    initialSelection = RainfallFieldFilter.AllFields,
                    today = { today },
                )
            model.onAmountChange("7")
            model.updateAvailableFields(emptyList())
            model.updateAvailableFields(listOf(fieldA, fieldB))
            val state = model.uiState.value
            assertEquals(setOf(fieldA, fieldB), state.selectedFieldIds)
            assertEquals("7", state.amount)
        }

    @Test
    fun explicitEmptySelectionBeforeCatalogSurvivesRestoration() =
        runTest(dispatcher) {
            val saved = SavedStateHandle()
            val first =
                RainfallFormViewModel(
                    FakeRainfallRepository(),
                    saved,
                    initialSelection = RainfallFieldFilter.AllFields,
                    today = { today },
                )
            first.setSelectedFields(emptySet())
            val restored =
                RainfallFormViewModel(
                    FakeRainfallRepository(),
                    saved.restoredCopy(),
                    initialSelection = RainfallFieldFilter.AllFields,
                    today = { today },
                )
            restored.updateAvailableFields(listOf(fieldA, fieldB))
            val state = restored.uiState.value
            assertTrue(state.selectedFieldIds.isEmpty())
        }

    @Test
    fun newFormStartsOnInjectedDayAndRejectsInvalidInputsWithoutPersisting() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            val model = RainfallFormViewModel(repository, today = { today })
            var state = model.uiState.value
            assertEquals("2026-12-29", state.date)
            assertEquals("", state.amount)
            assertEquals("", state.notes)
            assertFalse(state.dateError)
            assertFalse(state.amountError)
            assertFalse(state.selectionError)
            assertEquals(RainfallFormLoadStatus.READY, state.loadStatus)
            assertEquals(RainfallSaveStatus.IDLE, state.saveStatus)
            assertTrue(state.canEdit)
            assertTrue(state.canLeave)

            model.updateAvailableFields(listOf(fieldA, fieldB))
            model.save()
            advanceUntilIdle()
            state = model.uiState.value
            assertFalse(state.dateError)
            assertTrue(state.amountError)
            assertTrue(state.selectionError)
            assertEquals(RainfallSaveStatus.IDLE, state.saveStatus)
            assertTrue(repository.readingsQueries.isEmpty())
            assertTrue(repository.recordCalls.isEmpty())
            assertTrue(repository.stored.value.isEmpty())

            model.onAmountChange("5")
            state = model.uiState.value
            assertFalse(state.amountError)
            assertTrue(state.selectionError)
            model.selectAllFields()
            assertFalse(model.uiState.value.selectionError)
            model.onDateChange("2026-12-30")
            model.save()
            advanceUntilIdle()
            state = model.uiState.value
            assertTrue(state.dateError)
            assertFalse(state.amountError)
            assertFalse(state.selectionError)
            assertEquals("2026-12-30", state.date)
            assertEquals(RainfallSaveStatus.IDLE, state.saveStatus)
            assertTrue(repository.readingsQueries.isEmpty())
            assertTrue(repository.recordCalls.isEmpty())

            model.onDateChange("2026-02-30")
            model.save()
            advanceUntilIdle()
            assertTrue(model.uiState.value.dateError)
            assertTrue(repository.readingsQueries.isEmpty())
            assertTrue(repository.recordCalls.isEmpty())
        }

    @Test
    fun invalidAmountsAreRejectedPreservedAndNeverPersist() =
        runTest(dispatcher) {
            val invalidAmounts =
                listOf("", "-1", "abc", "10,55", "1,23456", "10,5.0", "999999999999999999999", ",")
            invalidAmounts.forEach { raw ->
                val repository = FakeRainfallRepository()
                val model =
                    RainfallFormViewModel(repository, today = { today }).apply {
                        updateAvailableFields(listOf(fieldA))
                        selectAllFields()
                        onAmountChange(raw)
                        save()
                    }
                advanceUntilIdle()
                val state = model.uiState.value
                assertTrue(state.amountError, "amount '$raw' must be rejected")
                assertFalse(state.dateError)
                assertFalse(state.selectionError)
                assertEquals(raw, state.amount)
                assertEquals(RainfallSaveStatus.IDLE, state.saveStatus)
                assertTrue(repository.readingsQueries.isEmpty(), "no check for '$raw'")
                assertTrue(repository.recordCalls.isEmpty(), "no write for '$raw'")
                assertTrue(repository.stored.value.isEmpty(), "nothing stored for '$raw'")
            }
        }

    @Test
    fun acceptedAmountsIncludeCommaDotPastLeapDayAndExplicitZero() =
        runTest(dispatcher) {
            val cases =
                listOf(
                    "10,5" to 105L,
                    "10.50" to 105L,
                    " 0 " to 0L,
                    "0,2" to 2L,
                    "12" to 120L,
                )
            cases.forEachIndexed { index, (raw, tenths) ->
                val repository = FakeRainfallRepository()
                val model =
                    RainfallFormViewModel(repository, today = { today }).apply {
                        updateAvailableFields(listOf(fieldA, fieldB))
                        selectAllFields()
                        onDateChange(if (index == 0) "2024-02-29" else today.toString())
                        onAmountChange(raw)
                        onNotesChange("   ")
                        save()
                    }
                advanceUntilIdle()
                val state = model.uiState.value
                assertEquals(RainfallSaveStatus.SAVED, state.saveStatus, "amount '$raw'")
                assertNull(state.saveError)
                assertFalse(state.dateError)
                assertFalse(state.amountError)
                val batch = repository.recordCalls.single()
                assertEquals(tenths, batch.values.amount.tenths, "amount '$raw'")
                assertNull(batch.values.notes)
                assertEquals(setOf(fieldA, fieldB), batch.fieldIds)
                assertEquals(2, repository.stored.value.size)
                assertEquals(
                    setOf(fieldA, fieldB),
                    repository.stored.value
                        .map { it.fieldId }
                        .toSet(),
                )
            }
        }

    @Test
    fun selectingAllTracksSuppliedFieldsAndSnapshotsThemAtSubmission() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            val fieldD = field("field-d")
            val fieldE = field("field-e")
            val model = RainfallFormViewModel(repository, today = { today })
            model.updateAvailableFields(listOf(fieldA, fieldB, fieldC))
            model.selectAllFields()
            assertTrue(model.uiState.value.allFieldsSelected)
            model.updateAvailableFields(listOf(fieldA, fieldB, fieldC, fieldD))
            assertTrue(model.uiState.value.allFieldsSelected)
            assertEquals(setOf(fieldA, fieldB, fieldC, fieldD), model.uiState.value.selectedFieldIds)
            model.onAmountChange("24,5")

            val gate = CompletableDeferred<Unit>()
            repository.recordGate = gate
            model.save()
            runCurrent()
            assertEquals(RainfallSaveStatus.SAVING, model.uiState.value.saveStatus)
            val batch = repository.recordCalls.single()
            assertEquals(setOf(fieldA, fieldB, fieldC, fieldD), batch.fieldIds)
            assertEquals(RainfallValues(today, requireNotNull(RainfallAmount.parse("24,5")), null), batch.values)

            model.updateAvailableFields(listOf(fieldA, fieldB, fieldC, fieldD, fieldE))
            gate.complete(Unit)
            advanceUntilIdle()
            val state = model.uiState.value
            assertEquals(RainfallSaveStatus.SAVED, state.saveStatus)
            assertEquals(4, repository.stored.value.size)
            assertEquals(
                setOf(fieldA, fieldB, fieldC, fieldD),
                repository.stored.value
                    .map { it.fieldId }
                    .toSet(),
            )
            val outcome = model.consumeSaveOutcome()
            assertEquals(setOf(fieldA, fieldB, fieldC, fieldD), outcome?.fieldIds)
            assertEquals(null, outcome?.editId)
            assertNull(model.consumeSaveOutcome())
            assertNull(model.uiState.value.saveOutcome)
        }

    @Test
    fun subsetSelectionOnlySavesChosenFieldsAndIgnoresUnknownOrNewFields() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            val fieldD = field("field-d")
            val model = RainfallFormViewModel(repository, today = { today })
            model.updateAvailableFields(listOf(fieldA, fieldB, fieldC))
            model.setSelectedFields(setOf(fieldB, fieldC))
            assertFalse(model.uiState.value.allFieldsSelected)
            model.setFieldSelected(fieldB, false)
            assertEquals(setOf(fieldC), model.uiState.value.selectedFieldIds)
            model.updateAvailableFields(listOf(fieldA, fieldB, fieldC, fieldD))
            assertEquals(setOf(fieldC), model.uiState.value.selectedFieldIds)
            model.selectAllFields()
            assertEquals(setOf(fieldA, fieldB, fieldC, fieldD), model.uiState.value.selectedFieldIds)
            assertTrue(model.uiState.value.allFieldsSelected)
            model.selectAllFields(false)
            assertEquals(emptySet(), model.uiState.value.selectedFieldIds)
            assertFalse(model.uiState.value.allFieldsSelected)
            model.selectAllFields()
            model.setFieldSelected(fieldA, false)
            model.setFieldSelected(fieldD, false)
            model.onAmountChange("0")
            model.save()
            advanceUntilIdle()
            val state = model.uiState.value
            assertEquals(RainfallSaveStatus.SAVED, state.saveStatus)
            val batch = repository.recordCalls.single()
            assertEquals(setOf(fieldB, fieldC), batch.fieldIds)
            assertEquals(0L, batch.values.amount.tenths)
            assertEquals(2, repository.stored.value.size)
            assertEquals(
                setOf(fieldB, fieldC),
                repository.stored.value
                    .map { it.fieldId }
                    .toSet(),
            )

            val unknownRepository = FakeRainfallRepository()
            val unknownModel =
                RainfallFormViewModel(unknownRepository, today = { today }).apply {
                    updateAvailableFields(listOf(fieldA))
                    setSelectedFields(setOf(fieldC))
                    onAmountChange("2")
                    save()
                }
            advanceUntilIdle()
            assertTrue(unknownModel.uiState.value.selectionError)
            assertTrue(unknownRepository.readingsQueries.isEmpty())
            assertTrue(unknownRepository.recordCalls.isEmpty())
        }

    @Test
    fun sameDayExistingRecordRequiresExplicitConfirmationBeforeAddingNewMeasurements() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            val existing = repository.seed(fieldA, today, "8")
            val saved = SavedStateHandle()
            val model = RainfallFormViewModel(repository, saved, today = { today })
            model.updateAvailableFields(listOf(fieldA, fieldB))
            model.selectAllFields()
            model.onAmountChange("10,5")
            model.onNotesChange("  lluvia de la tarde  ")
            model.save()
            advanceUntilIdle()

            var state = model.uiState.value
            assertEquals(RainfallSaveStatus.AWAITING_CONFIRMATION, state.saveStatus)
            assertEquals(listOf(existing.id), state.sameDayExistingIds)
            assertFalse(state.canEdit)
            assertEquals("10,5", state.amount)
            assertEquals("  lluvia de la tarde  ", state.notes)
            assertEquals(setOf(fieldA, fieldB), state.selectedFieldIds)
            assertTrue(repository.recordCalls.isEmpty())
            assertEquals(listOf(existing), repository.stored.value)
            val query = repository.readingsQueries.single()
            assertEquals(setOf(fieldA, fieldB), query.fieldIds)
            assertEquals(RainfallRange(today, today), query.range)

            model.save()
            advanceUntilIdle()
            assertEquals(1, repository.readingsQueries.size)
            assertTrue(repository.recordCalls.isEmpty())
            assertEquals(RainfallSaveStatus.AWAITING_CONFIRMATION, model.uiState.value.saveStatus)

            val restored = RainfallFormViewModel(repository, saved.restoredCopy(), today = { today })
            val restoredState = restored.uiState.value
            assertEquals(RainfallSaveStatus.IDLE, restoredState.saveStatus)
            assertEquals(emptyList(), restoredState.sameDayExistingIds)
            assertEquals("10,5", restoredState.amount)
            assertEquals("  lluvia de la tarde  ", restoredState.notes)
            assertEquals(setOf(fieldA, fieldB), restoredState.selectedFieldIds)
            assertTrue(repository.recordCalls.isEmpty())

            model.confirmSave()
            advanceUntilIdle()
            state = model.uiState.value
            assertEquals(RainfallSaveStatus.SAVED, state.saveStatus)
            assertEquals(emptyList(), state.sameDayExistingIds)
            assertNull(state.saveError)
            assertEquals(1, repository.recordCalls.size)
            val batch = repository.recordCalls.single()
            assertEquals(setOf(fieldA, fieldB), batch.fieldIds)
            assertEquals(
                RainfallValues(today, requireNotNull(RainfallAmount.parse("10,5")), "lluvia de la tarde"),
                batch.values,
            )
            assertEquals(3, repository.stored.value.size)
            assertEquals(existing, repository.stored.value.first { it.id == existing.id })
            val outcome = model.consumeSaveOutcome()
            assertEquals(RainfallSaveOutcome(null, setOf(fieldA, fieldB), batch.values), outcome)
            assertNull(model.consumeSaveOutcome())
        }

    @Test
    fun dismissingSameDayConfirmationPreservesDraftAndNeverWrites() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            val existing = repository.seed(fieldA, today, "0")
            val model = RainfallFormViewModel(repository, today = { today })
            model.updateAvailableFields(listOf(fieldA, fieldB))
            model.selectAllFields()
            model.onAmountChange("4,2")
            model.save()
            advanceUntilIdle()
            assertEquals(RainfallSaveStatus.AWAITING_CONFIRMATION, model.uiState.value.saveStatus)
            assertEquals(listOf(existing.id), model.uiState.value.sameDayExistingIds)

            model.dismissSameDayConfirmation()
            var state = model.uiState.value
            assertEquals(RainfallSaveStatus.IDLE, state.saveStatus)
            assertEquals(emptyList(), state.sameDayExistingIds)
            assertNull(state.saveError)
            assertTrue(state.canEdit)
            assertEquals("4,2", state.amount)
            assertEquals(setOf(fieldA, fieldB), state.selectedFieldIds)
            assertTrue(repository.recordCalls.isEmpty())
            assertEquals(1, repository.stored.value.size)

            model.save()
            advanceUntilIdle()
            assertEquals(RainfallSaveStatus.AWAITING_CONFIRMATION, model.uiState.value.saveStatus)
            assertEquals(2, repository.readingsQueries.size)
            assertTrue(repository.recordCalls.isEmpty())
            assertEquals(1, repository.stored.value.size)
        }

    @Test
    fun sameDayCheckFailurePreservesDraftAndAllowsRetry() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            repository.readingsFailure = IOException("query failed")
            val model = RainfallFormViewModel(repository, today = { today })
            model.updateAvailableFields(listOf(fieldA, fieldB))
            model.selectAllFields()
            model.onAmountChange("7,5")
            model.save()
            advanceUntilIdle()
            var state = model.uiState.value
            assertEquals(RainfallSaveStatus.FAILED, state.saveStatus)
            assertEquals(RainfallSaveError.CHECK, state.saveError)
            assertEquals("7,5", state.amount)
            assertEquals(setOf(fieldA, fieldB), state.selectedFieldIds)
            assertTrue(state.canEdit)
            assertTrue(state.saveOutcome == null)
            assertTrue(repository.recordCalls.isEmpty())
            assertTrue(repository.stored.value.isEmpty())

            repository.readingsFailure = null
            model.save()
            advanceUntilIdle()
            state = model.uiState.value
            assertEquals(RainfallSaveStatus.SAVED, state.saveStatus)
            assertNull(state.saveError)
            assertEquals(2, repository.readingsQueries.size)
            assertEquals(1, repository.recordCalls.size)
            assertEquals(2, repository.stored.value.size)
            val outcome = RainfallSaveOutcome(null, setOf(fieldA, fieldB), repository.recordCalls.single().values)
            assertEquals(outcome, model.consumeSaveOutcome())
        }

    @Test
    fun doubleTapWhileSavingIsIgnoredAndSecondSaveAfterSavedDoesNothing() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            val gate = CompletableDeferred<Unit>()
            repository.recordGate = gate
            val model = RainfallFormViewModel(repository, today = { today })
            model.updateAvailableFields(listOf(fieldA, fieldB))
            model.selectAllFields()
            model.onAmountChange("6")
            model.save()
            runCurrent()
            assertEquals(RainfallSaveStatus.SAVING, model.uiState.value.saveStatus)
            assertEquals(1, repository.recordCalls.size)

            model.save()
            runCurrent()
            assertEquals(1, repository.recordCalls.size)
            assertEquals(1, repository.readingsQueries.size)
            assertEquals(RainfallSaveStatus.SAVING, model.uiState.value.saveStatus)

            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(RainfallSaveStatus.SAVED, model.uiState.value.saveStatus)
            assertEquals(2, repository.stored.value.size)
            model.save()
            advanceUntilIdle()
            assertEquals(1, repository.recordCalls.size)
            assertEquals(2, repository.stored.value.size)
            assertEquals(RainfallSaveStatus.SAVED, model.uiState.value.saveStatus)
        }

    @Test
    fun lostResponseRetryReusesExactOperationWithoutDuplicates() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            repository.recordLosesResponse = true
            val model = RainfallFormViewModel(repository, today = { today })
            model.updateAvailableFields(listOf(fieldA))
            model.selectAllFields()
            model.onAmountChange("12")
            model.save()
            advanceUntilIdle()
            var state = model.uiState.value
            assertEquals(RainfallSaveStatus.FAILED, state.saveStatus)
            assertEquals(RainfallSaveError.STORAGE, state.saveError)
            assertEquals("12", state.amount)
            assertEquals(setOf(fieldA), state.selectedFieldIds)
            assertTrue(state.canEdit)
            assertTrue(state.saveOutcome == null)
            assertEquals(1, repository.stored.value.size)
            val first = repository.recordCalls.single()
            assertEquals(1, repository.readingsQueries.size)

            model.save()
            advanceUntilIdle()
            state = model.uiState.value
            assertEquals(RainfallSaveStatus.SAVED, state.saveStatus)
            assertNull(state.saveError)
            assertEquals(1, repository.readingsQueries.size)
            assertEquals(2, repository.recordCalls.size)
            val second = repository.recordCalls[1]
            assertEquals(first.operationId, second.operationId)
            assertEquals(first.fieldIds, second.fieldIds)
            assertEquals(first.values, second.values)
            assertEquals(1, repository.stored.value.size)
            assertEquals(RainfallSaveOutcome(null, setOf(fieldA), first.values), model.consumeSaveOutcome())
        }

    @Test
    fun transientFailureRetryReusesOperationAndCreatesRecordsOnce() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            repository.recordFailure = IOException("disk busy")
            val model = RainfallFormViewModel(repository, today = { today })
            model.updateAvailableFields(listOf(fieldA, fieldB))
            model.selectAllFields()
            model.onAmountChange("3,5")
            model.save()
            advanceUntilIdle()
            assertEquals(RainfallSaveStatus.FAILED, model.uiState.value.saveStatus)
            assertEquals(RainfallSaveError.STORAGE, model.uiState.value.saveError)
            assertTrue(repository.stored.value.isEmpty())
            val first = repository.recordCalls.single()

            repository.recordFailure = null
            model.save()
            advanceUntilIdle()
            assertEquals(RainfallSaveStatus.SAVED, model.uiState.value.saveStatus)
            assertEquals(2, repository.recordCalls.size)
            assertEquals(first.operationId, repository.recordCalls[1].operationId)
            assertEquals(2, repository.stored.value.size)
            assertEquals(1, repository.readingsQueries.size)
            assertNull(model.uiState.value.saveError)
        }

    @Test
    fun recreatedFormRestoresPendingOperationAndRetriesIdempotently() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            val saved = SavedStateHandle()
            repository.recordLosesResponse = true
            val first = RainfallFormViewModel(repository, saved, today = { today })
            first.updateAvailableFields(listOf(fieldA, fieldB))
            first.selectAllFields()
            first.onDateChange("2026-12-20")
            first.onAmountChange("12")
            first.save()
            advanceUntilIdle()
            assertEquals(RainfallSaveStatus.FAILED, first.uiState.value.saveStatus)
            assertEquals(2, repository.stored.value.size)
            val firstBatch = repository.recordCalls.single()
            assertEquals(1, repository.readingsQueries.size)

            val restored = RainfallFormViewModel(repository, saved.restoredCopy(), today = { today })
            var state = restored.uiState.value
            assertEquals("2026-12-20", state.date)
            assertEquals("12", state.amount)
            assertEquals(listOf(fieldA, fieldB), state.availableFieldIds)
            assertEquals(setOf(fieldA, fieldB), state.selectedFieldIds)
            assertEquals(RainfallSaveStatus.IDLE, state.saveStatus)
            assertNull(state.saveError)
            assertNull(state.saveOutcome)
            assertTrue(state.canEdit)

            restored.save()
            advanceUntilIdle()
            state = restored.uiState.value
            assertEquals(RainfallSaveStatus.SAVED, state.saveStatus)
            assertEquals(1, repository.readingsQueries.size)
            assertEquals(2, repository.recordCalls.size)
            assertEquals(firstBatch.operationId, repository.recordCalls[1].operationId)
            assertEquals(firstBatch.values, repository.recordCalls[1].values)
            assertEquals(firstBatch.fieldIds, repository.recordCalls[1].fieldIds)
            assertEquals(2, repository.stored.value.size)
            val outcome = RainfallSaveOutcome(null, setOf(fieldA, fieldB), firstBatch.values)
            assertEquals(outcome, restored.consumeSaveOutcome())
        }

    @Test
    fun changedDraftAfterLostResponseWarnsAboutExistingRecordsAndUsesNewOperation() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            repository.recordLosesResponse = true
            val model = RainfallFormViewModel(repository, today = { today })
            model.updateAvailableFields(listOf(fieldA, fieldB))
            model.selectAllFields()
            model.onAmountChange("12")
            model.save()
            advanceUntilIdle()
            assertEquals(RainfallSaveStatus.FAILED, model.uiState.value.saveStatus)
            assertEquals(2, repository.stored.value.size)
            val firstBatch = repository.recordCalls.single()
            val existingIds =
                repository.stored.value
                    .map { it.id }
                    .toSet()

            model.onAmountChange("13")
            assertEquals(RainfallSaveStatus.IDLE, model.uiState.value.saveStatus)
            assertNull(model.uiState.value.saveError)
            model.save()
            advanceUntilIdle()
            var state = model.uiState.value
            assertEquals(RainfallSaveStatus.AWAITING_CONFIRMATION, state.saveStatus)
            assertEquals(existingIds, state.sameDayExistingIds.toSet())
            assertEquals(1, repository.recordCalls.size)
            assertEquals(2, repository.readingsQueries.size)

            model.confirmSave()
            advanceUntilIdle()
            state = model.uiState.value
            assertEquals(RainfallSaveStatus.SAVED, state.saveStatus)
            assertEquals(4, repository.stored.value.size)
            assertEquals(2, repository.recordCalls.size)
            val secondBatch = repository.recordCalls[1]
            assertNotEquals(firstBatch.operationId, secondBatch.operationId)
            assertEquals(setOf(fieldA, fieldB), secondBatch.fieldIds)
            assertEquals(
                RainfallValues(today, requireNotNull(RainfallAmount.parse("13")), null),
                secondBatch.values,
            )
        }

    @Test
    fun editLoadsExistingRecordAndEditsOnlyThatRecordWithoutSameDayCheck() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            val originalDay = today.minusDays(1)
            val original = repository.seed(fieldA, originalDay, "10,5", notes = "tarde")
            val sibling = repository.seed(fieldA, today, "3")
            val otherField = repository.seed(fieldB, originalDay, "4")
            val model = RainfallFormViewModel(repository, SavedStateHandle(), editId = original.id, today = { today })
            advanceUntilIdle()
            var state = model.uiState.value
            assertEquals(RainfallFormLoadStatus.READY, state.loadStatus)
            assertEquals(original.id, state.editId)
            assertEquals(fieldA, state.editFieldId)
            assertEquals("2026-12-28", state.date)
            assertEquals("10,5", state.amount)
            assertEquals("tarde", state.notes)
            assertEquals(setOf(fieldA), state.selectedFieldIds)
            assertTrue(state.canEdit)

            model.onAmountChange("12,5")
            model.onNotesChange("  ")
            model.save()
            advanceUntilIdle()
            state = model.uiState.value
            assertEquals(RainfallSaveStatus.SAVED, state.saveStatus)
            assertNull(state.saveError)
            assertTrue(repository.readingsQueries.isEmpty())
            assertTrue(repository.recordCalls.isEmpty())
            val call = repository.editCalls.single()
            assertEquals(original.id, call.id)
            assertEquals(RainfallValues(originalDay, requireNotNull(RainfallAmount.parse("12,5")), null), call.values)
            val updated = repository.stored.value.first { it.id == original.id }
            assertEquals(requireNotNull(RainfallAmount.parse("12,5")), updated.amount)
            assertNull(updated.notes)
            assertEquals(fieldA, updated.fieldId)
            assertEquals(original.createdAt, updated.createdAt)
            assertEquals(sibling, repository.stored.value.first { it.id == sibling.id })
            assertEquals(otherField, repository.stored.value.first { it.id == otherField.id })
            assertEquals(
                RainfallSaveOutcome(original.id, setOf(fieldA), call.values),
                model.consumeSaveOutcome(),
            )
            assertNull(model.consumeSaveOutcome())
        }

    @Test
    fun editDoubleTapSavesOnceAndValidationFailureNeverCallsRepository() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            val original = repository.seed(fieldA, today.minusDays(2), "8")
            val model = RainfallFormViewModel(repository, SavedStateHandle(), editId = original.id, today = { today })
            advanceUntilIdle()
            model.onAmountChange("-2")
            model.save()
            advanceUntilIdle()
            var state = model.uiState.value
            assertTrue(state.amountError)
            assertEquals(RainfallSaveStatus.IDLE, state.saveStatus)
            assertEquals("-2", state.amount)
            assertTrue(repository.editCalls.isEmpty())

            model.onAmountChange("9")
            assertFalse(model.uiState.value.amountError)
            val gate = CompletableDeferred<Unit>()
            repository.editGate = gate
            model.save()
            runCurrent()
            assertEquals(RainfallSaveStatus.SAVING, model.uiState.value.saveStatus)
            assertEquals(1, repository.editCalls.size)
            model.save()
            runCurrent()
            assertEquals(1, repository.editCalls.size)
            gate.complete(Unit)
            advanceUntilIdle()
            state = model.uiState.value
            assertEquals(RainfallSaveStatus.SAVED, state.saveStatus)
            assertEquals(1, repository.editCalls.size)
            assertEquals(1, repository.stored.value.size)
            assertEquals(
                requireNotNull(RainfallAmount.parse("9")),
                repository.stored.value
                    .single()
                    .amount,
            )
            model.save()
            advanceUntilIdle()
            assertEquals(1, repository.editCalls.size)
        }

    @Test
    fun editFailurePreservesDraftAndAllowsExactRetry() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            val original = repository.seed(fieldA, today.minusDays(1), "8")
            val model = RainfallFormViewModel(repository, SavedStateHandle(), editId = original.id, today = { today })
            advanceUntilIdle()
            repository.editFailure = IOException("disk full")
            model.onAmountChange("9,5")
            model.save()
            advanceUntilIdle()
            var state = model.uiState.value
            assertEquals(RainfallSaveStatus.FAILED, state.saveStatus)
            assertEquals(RainfallSaveError.STORAGE, state.saveError)
            assertEquals("9,5", state.amount)
            assertTrue(state.canEdit)
            assertEquals(listOf(original), repository.stored.value)

            repository.editFailure = null
            model.save()
            advanceUntilIdle()
            state = model.uiState.value
            assertEquals(RainfallSaveStatus.SAVED, state.saveStatus)
            assertNull(state.saveError)
            assertEquals(2, repository.editCalls.size)
            assertEquals(repository.editCalls[0], repository.editCalls[1])
            assertEquals(
                requireNotNull(RainfallAmount.parse("9,5")),
                repository.stored.value
                    .single()
                    .amount,
            )
        }

    @Test
    fun editLoadNotFoundAndErrorsAreExposedAndErrorCanBeRetried() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            val missingId = requireNotNull(RainfallId.parse("missing"))
            val missing =
                RainfallFormViewModel(repository, SavedStateHandle(), editId = missingId, today = { today })
            advanceUntilIdle()
            assertEquals(RainfallFormLoadStatus.NOT_FOUND, missing.uiState.value.loadStatus)
            assertFalse(missing.uiState.value.canEdit)
            missing.save()
            advanceUntilIdle()
            assertTrue(repository.editCalls.isEmpty())
            assertEquals(listOf(missingId), repository.findCalls)

            repository.findCalls.clear()
            val original = repository.seed(fieldA, today.minusDays(1), "8")
            repository.findFailure = IOException("database locked")
            val broken =
                RainfallFormViewModel(repository, SavedStateHandle(), editId = original.id, today = { today })
            advanceUntilIdle()
            assertEquals(RainfallFormLoadStatus.ERROR, broken.uiState.value.loadStatus)
            assertFalse(broken.uiState.value.canEdit)
            broken.save()
            advanceUntilIdle()
            assertTrue(repository.editCalls.isEmpty())

            repository.findFailure = null
            broken.retryLoad()
            advanceUntilIdle()
            val state = broken.uiState.value
            assertEquals(RainfallFormLoadStatus.READY, state.loadStatus)
            assertTrue(state.canEdit)
            assertEquals("8", state.amount)
            assertEquals(original.id, state.editId)
            assertEquals(2, repository.findCalls.size)
            assertTrue(repository.editCalls.isEmpty())
        }

    @Test
    @Suppress("LongMethod") // Compare equivalent draft preservation across every repository rejection.
    fun repositoryRejectionsSurfaceWithoutThrowingAndPreserveDraft() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            val model = RainfallFormViewModel(repository, today = { today })
            model.updateAvailableFields(listOf(fieldA, fieldB))
            model.selectAllFields()
            model.onAmountChange("5")
            repository.recordResultOverride = RainfallWriteResult.OPERATION_CONFLICT
            model.save()
            advanceUntilIdle()
            var state = model.uiState.value
            assertEquals(RainfallSaveStatus.FAILED, state.saveStatus)
            assertEquals(RainfallSaveError.OPERATION_CONFLICT, state.saveError)
            assertEquals("5", state.amount)
            assertEquals(setOf(fieldA, fieldB), state.selectedFieldIds)
            assertTrue(state.canEdit)
            assertTrue(repository.stored.value.isEmpty())
            val conflictedBatch = repository.recordCalls.single()

            repository.recordResultOverride = null
            model.save()
            advanceUntilIdle()
            state = model.uiState.value
            assertEquals(RainfallSaveStatus.SAVED, state.saveStatus)
            assertEquals(2, repository.stored.value.size)
            assertEquals(2, repository.recordCalls.size)
            assertNotEquals(conflictedBatch.operationId, repository.recordCalls[1].operationId)
            assertEquals(2, repository.readingsQueries.size)

            val futureRepository = FakeRainfallRepository()
            futureRepository.recordResultOverride = RainfallWriteResult.FUTURE_DAY
            val futureModel =
                RainfallFormViewModel(futureRepository, today = { today }).apply {
                    updateAvailableFields(listOf(fieldA))
                    selectAllFields()
                    onAmountChange("4")
                    save()
                }
            advanceUntilIdle()
            state = futureModel.uiState.value
            assertEquals(RainfallSaveStatus.FAILED, state.saveStatus)
            assertEquals(RainfallSaveError.FUTURE_DAY, state.saveError)
            assertEquals("4", state.amount)
            assertTrue(futureRepository.stored.value.isEmpty())

            val editRepository = FakeRainfallRepository()
            val original = editRepository.seed(fieldA, today.minusDays(1), "8")
            val editModel =
                RainfallFormViewModel(editRepository, SavedStateHandle(), editId = original.id, today = { today })
            advanceUntilIdle()
            editModel.onAmountChange("11")
            editRepository.editResultOverride = RainfallWriteResult.NOT_FOUND
            editModel.save()
            advanceUntilIdle()
            state = editModel.uiState.value
            assertEquals(RainfallSaveStatus.FAILED, state.saveStatus)
            assertEquals(RainfallSaveError.NOT_FOUND, state.saveError)
            assertEquals("11", state.amount)
            assertEquals(listOf(original), editRepository.stored.value)

            editRepository.editResultOverride = RainfallWriteResult.FUTURE_DAY
            editModel.save()
            advanceUntilIdle()
            state = editModel.uiState.value
            assertEquals(RainfallSaveStatus.FAILED, state.saveStatus)
            assertEquals(RainfallSaveError.FUTURE_DAY, state.saveError)
            assertEquals("11", state.amount)
            assertEquals(2, editRepository.editCalls.size)
        }

    @Test
    fun recreationPreservesDraftSelectionAndValidationErrorsWithoutRestoringOutcome() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            val saved = SavedStateHandle()
            val first = RainfallFormViewModel(repository, saved, today = { today })
            first.updateAvailableFields(listOf(fieldA, fieldB))
            first.setSelectedFields(setOf(fieldB))
            first.onDateChange("2025-01-15")
            first.onAmountChange("-1")
            first.onNotesChange("  nota ")
            first.save()
            advanceUntilIdle()
            var state = first.uiState.value
            assertTrue(state.amountError)
            assertFalse(state.dateError)
            assertFalse(state.selectionError)
            assertEquals(RainfallSaveStatus.IDLE, state.saveStatus)
            assertNull(state.saveOutcome)

            val restored = RainfallFormViewModel(repository, saved.restoredCopy(), today = { today })
            state = restored.uiState.value
            assertEquals("2025-01-15", state.date)
            assertEquals("-1", state.amount)
            assertEquals("  nota ", state.notes)
            assertEquals(listOf(fieldA, fieldB), state.availableFieldIds)
            assertEquals(setOf(fieldB), state.selectedFieldIds)
            assertTrue(state.amountError)
            assertFalse(state.dateError)
            assertFalse(state.selectionError)
            assertEquals(RainfallSaveStatus.IDLE, state.saveStatus)
            assertNull(state.saveError)
            assertNull(state.saveOutcome)
            assertEquals(RainfallFormLoadStatus.READY, state.loadStatus)
            assertTrue(state.canEdit)
            assertTrue(repository.readingsQueries.isEmpty())
            assertTrue(repository.recordCalls.isEmpty())

            restored.onAmountChange("2,5")
            assertFalse(restored.uiState.value.amountError)
            restored.save()
            advanceUntilIdle()
            state = restored.uiState.value
            assertEquals(RainfallSaveStatus.SAVED, state.saveStatus)
            val batch = repository.recordCalls.single()
            assertEquals(setOf(fieldB), batch.fieldIds)
            assertEquals(
                RainfallValues(LocalDate.of(2025, 1, 15), requireNotNull(RainfallAmount.parse("2,5")), "nota"),
                batch.values,
            )
        }

    @Test
    fun editDraftAndErrorsSurviveRecreationWhileReloadingTheRecord() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            val original = repository.seed(fieldA, today.minusDays(1), "8", notes = "mañana")
            val saved = SavedStateHandle()
            val first = RainfallFormViewModel(repository, saved, editId = original.id, today = { today })
            advanceUntilIdle()
            first.onAmountChange("-3")
            first.onNotesChange("  cambiado ")
            first.save()
            advanceUntilIdle()
            assertEquals(RainfallSaveStatus.IDLE, first.uiState.value.saveStatus)
            assertTrue(first.uiState.value.amountError)
            assertTrue(repository.editCalls.isEmpty())

            val restored =
                RainfallFormViewModel(repository, saved.restoredCopy(), editId = original.id, today = { today })
            advanceUntilIdle()
            val state = restored.uiState.value
            assertEquals(RainfallFormLoadStatus.READY, state.loadStatus)
            assertEquals("-3", state.amount)
            assertEquals("  cambiado ", state.notes)
            assertEquals("2026-12-28", state.date)
            assertEquals(original.id, state.editId)
            assertEquals(fieldA, state.editFieldId)
            assertTrue(state.amountError)
            assertFalse(state.dateError)
            assertFalse(state.selectionError)
            assertEquals(RainfallSaveStatus.IDLE, state.saveStatus)
            assertTrue(state.canEdit)
            assertTrue(repository.editCalls.isEmpty())
            assertEquals(listOf(original), repository.stored.value)

            restored.onAmountChange("9")
            restored.save()
            advanceUntilIdle()
            assertEquals(RainfallSaveStatus.SAVED, restored.uiState.value.saveStatus)
            assertEquals(1, repository.editCalls.size)
            assertEquals(
                requireNotNull(RainfallAmount.parse("9")),
                repository.stored.value
                    .single()
                    .amount,
            )
            assertEquals(
                "cambiado",
                repository.stored.value
                    .single()
                    .notes,
            )
        }

    @Test
    fun savedOutcomeIsConsumedOnceAndNeverRestoredAfterSave() =
        runTest(dispatcher) {
            val repository = FakeRainfallRepository()
            val saved = SavedStateHandle()
            val model = RainfallFormViewModel(repository, saved, today = { today })
            model.updateAvailableFields(listOf(fieldA))
            model.selectAllFields()
            model.onAmountChange("5")
            model.save()
            advanceUntilIdle()
            var state = model.uiState.value
            assertEquals(RainfallSaveStatus.SAVED, state.saveStatus)
            assertFalse(state.canLeave)
            val outcome = requireNotNull(state.saveOutcome)
            assertEquals(RainfallSaveOutcome(null, setOf(fieldA), repository.recordCalls.single().values), outcome)
            assertEquals(outcome, model.consumeSaveOutcome())
            assertNull(model.consumeSaveOutcome())
            assertNull(model.uiState.value.saveOutcome)
            assertEquals(RainfallSaveStatus.SAVED, model.uiState.value.saveStatus)
            assertEquals(1, repository.recordCalls.size)
            assertEquals(1, repository.stored.value.size)

            val restored = RainfallFormViewModel(repository, saved.restoredCopy(), today = { today })
            state = restored.uiState.value
            assertNull(state.saveOutcome)
            assertEquals(RainfallSaveStatus.IDLE, state.saveStatus)
            assertNull(state.saveError)
            assertTrue(state.canEdit)
            assertEquals("5", state.amount)
            assertEquals(setOf(fieldA), state.selectedFieldIds)
            assertTrue(repository.stored.value.size == 1)

            restored.save()
            advanceUntilIdle()
            state = restored.uiState.value
            assertEquals(RainfallSaveStatus.SAVED, state.saveStatus)
            assertEquals(2, repository.recordCalls.size)
            assertEquals(repository.recordCalls[0].operationId, repository.recordCalls[1].operationId)
            assertEquals(1, repository.stored.value.size)
            assertEquals(outcome, restored.consumeSaveOutcome())
        }

    private fun field(value: String): FieldId = requireNotNull(FieldId.parse(value))

    private fun SavedStateHandle.restoredCopy(): SavedStateHandle {
        val entries = keys().associateWith { key -> get<Any>(key) }
        return SavedStateHandle(entries)
    }
}

private data class ReadingsQuery(
    val fieldIds: Set<FieldId>?,
    val range: RainfallRange,
)

private data class EditCall(
    val id: RainfallId,
    val values: RainfallValues,
)

private data class RecordedPayload(
    val on: LocalDate,
    val tenths: Long,
    val notes: String?,
    val fieldIds: Set<FieldId>,
)

private class FakeRainfallRepository(
    private val timestamp: Instant = Instant.parse("2026-12-29T12:00:00Z"),
) : RainfallRepository {
    val stored = MutableStateFlow<List<RainfallReading>>(emptyList())
    val recordCalls = mutableListOf<RainfallBatch>()
    val editCalls = mutableListOf<EditCall>()
    val readingsQueries = mutableListOf<ReadingsQuery>()
    val findCalls = mutableListOf<RainfallId>()
    private val receipts = mutableMapOf<String, RecordedPayload>()

    var readingsFailure: Exception? = null
    var findFailure: Exception? = null
    var recordFailure: Exception? = null
    var recordLosesResponse = false
    var recordResultOverride: RainfallWriteResult? = null
    var recordGate: CompletableDeferred<Unit>? = null
    var editFailure: Exception? = null
    var editResultOverride: RainfallWriteResult? = null
    var editGate: CompletableDeferred<Unit>? = null

    fun seed(
        fieldId: FieldId,
        on: LocalDate,
        amount: String,
        notes: String? = null,
        id: RainfallId = RainfallId.generate(),
    ): RainfallReading {
        val reading =
            RainfallReading(
                id = id,
                fieldId = fieldId,
                on = on,
                amount = requireNotNull(RainfallAmount.parse(amount)),
                notes = notes,
                createdAt = timestamp,
                modifiedAt = timestamp,
            )
        stored.value = stored.value + reading
        return reading
    }

    override fun readings(
        fieldIds: Set<FieldId>?,
        range: RainfallRange,
    ): Flow<List<RainfallReading>> =
        flow {
            readingsQueries += ReadingsQuery(fieldIds, range)
            readingsFailure?.let { throw it }
            emit(
                stored.value.filter { reading ->
                    reading.on in range && (fieldIds == null || reading.fieldId in fieldIds)
                },
            )
        }

    override suspend fun find(id: RainfallId): RainfallReading? {
        findCalls += id
        findFailure?.let { throw it }
        return stored.value.firstOrNull { it.id == id }
    }

    override suspend fun record(batch: RainfallBatch): RainfallWriteResult {
        recordCalls += batch
        recordGate?.await()
        recordFailure?.let { throw it }
        val result = recordResultOverride ?: commit(batch)
        if (recordLosesResponse) {
            recordLosesResponse = false
            throw IOException("response lost after commit")
        }
        return result
    }

    override suspend fun edit(
        id: RainfallId,
        values: RainfallValues,
    ): RainfallWriteResult {
        editCalls += EditCall(id, values)
        editGate?.await()
        editFailure?.let { throw it }
        return editResultOverride ?: update(id, values)
    }

    override suspend fun delete(id: RainfallId): Boolean {
        val before = stored.value
        stored.value = before.filterNot { it.id == id }
        return stored.value.size != before.size
    }

    private fun commit(batch: RainfallBatch): RainfallWriteResult {
        val payload = payloadOf(batch)
        val recorded = receipts[batch.operationId]
        if (recorded != null) {
            return if (recorded == payload) RainfallWriteResult.SAVED else RainfallWriteResult.OPERATION_CONFLICT
        }
        receipts[batch.operationId] = payload
        val newReadings =
            batch.fieldIds.map { fieldId ->
                RainfallReading(
                    id = RainfallId.generate(),
                    fieldId = fieldId,
                    on = batch.values.on,
                    amount = batch.values.amount,
                    notes = batch.values.notes,
                    createdAt = timestamp,
                    modifiedAt = timestamp,
                )
            }
        stored.value = stored.value + newReadings
        return RainfallWriteResult.SAVED
    }

    private fun update(
        id: RainfallId,
        values: RainfallValues,
    ): RainfallWriteResult {
        val index = stored.value.indexOfFirst { it.id == id }
        if (index < 0) return RainfallWriteResult.NOT_FOUND
        val previous = stored.value[index]
        val updated =
            previous.copy(
                on = values.on,
                amount = values.amount,
                notes = values.notes,
                modifiedAt = timestamp,
            )
        stored.value = stored.value.toMutableList().also { it[index] = updated }
        return RainfallWriteResult.SAVED
    }

    private fun payloadOf(batch: RainfallBatch) =
        RecordedPayload(
            on = batch.values.on,
            tenths = batch.values.amount.tenths,
            notes = batch.values.notes,
            fieldIds = batch.fieldIds,
        )
}
