package com.joseslavkis.agro.mobile.rainfall

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallAmount
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallBatch
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRange
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallReading
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRepository
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallValues
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallWriteResult
import com.joseslavkis.agro.mobile.core.domain.rainfall.parseRainfallDay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.UUID

/** Draft and save state machine for one new rainfall batch or the edit of an existing reading. */
@Suppress("TooManyFunctions") // Draft, field selection and the preconfirmed save share one state machine.
class RainfallFormViewModel(
    private val rainfallRepository: RainfallRepository,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val editId: RainfallId? = null,
    private val today: () -> LocalDate = LocalDate::now,
    initialSelection: RainfallFieldFilter = RainfallFieldFilter.SelectedFields(emptySet()),
) : ViewModel() {
    private val _uiState: MutableStateFlow<RainfallFormUiState>
    val uiState: StateFlow<RainfallFormUiState>
    private var validationAttempted: Boolean
    private var pendingBatch: RainfallBatch? = null
    private var confirmationSubmission: Submission? = null
    private var loadToken = 0L
    private var saveAttempt = 0L
    private var pendingInitialSelection: RainfallFieldFilter? = null
    private var selectionInitialized = false
    private var selectionTracksAll = false

    init {
        validationAttempted = savedStateHandle[KEY_VALIDATION_ATTEMPTED] ?: false
        pendingBatch = if (editId == null) restorePendingBatch() else null
        val available = restoreFieldIds(KEY_AVAILABLE).orEmpty()
        val selected = restoreFieldIds(KEY_SELECTED).orEmpty().toCollection(LinkedHashSet())
        val availableSet = available.toSet()
        val savedInitialized = savedStateHandle.get<Boolean>(KEY_SELECTION_INITIALIZED)
        val restoredDraft = savedStateHandle.contains(KEY_SELECTED) || savedStateHandle.contains(KEY_AVAILABLE)
        selectionInitialized =
            if (editId != null) {
                true
            } else {
                savedInitialized ?: restoredDraft
            }
        val restoredTracksAll = savedStateHandle.get<Boolean>(KEY_SELECTION_TRACKS_ALL)
        val inferredTracksAll = selectionInitialized && availableSet.isNotEmpty() && selected == availableSet
        selectionTracksAll = editId == null && (restoredTracksAll ?: inferredTracksAll)
        pendingInitialSelection =
            if (editId == null && !selectionInitialized) {
                initialSelection
            } else {
                null
            }
        val savedDate = savedText(KEY_DATE)
        val initial =
            if (editId != null) {
                RainfallFormUiState(
                    date = savedDate ?: "",
                    amount = savedText(KEY_AMOUNT) ?: "",
                    notes = savedText(KEY_NOTES) ?: "",
                    availableFieldIds = available,
                    selectedFieldIds = selected,
                    loadStatus = RainfallFormLoadStatus.LOADING,
                    editId = editId,
                )
            } else {
                RainfallFormUiState(
                    date = savedDate ?: today().toString(),
                    amount = savedText(KEY_AMOUNT) ?: "",
                    notes = savedText(KEY_NOTES) ?: "",
                    availableFieldIds = available,
                    selectedFieldIds =
                        if (availableSet.isEmpty()) {
                            selected
                        } else {
                            selected.filterTo(LinkedHashSet()) { it in availableSet }
                        },
                )
            }
        val starting =
            if (validationAttempted && initial.loadStatus == RainfallFormLoadStatus.READY) {
                validate(initial).first
            } else {
                initial
            }
        _uiState = MutableStateFlow(starting)
        uiState = _uiState.asStateFlow()
        if (starting.loadStatus == RainfallFormLoadStatus.LOADING) loadExisting()
    }

    fun onDateChange(value: String) = applyChange { it.copy(date = value) }

    fun onAmountChange(value: String) = applyChange { it.copy(amount = value) }

    fun onNotesChange(value: String) = applyChange { it.copy(notes = value) }

    fun updateAvailableFields(fieldIds: Collection<FieldId>) {
        val unique = fieldIds.distinct()
        val current = _uiState.value
        if (editId != null || !current.canEdit) {
            if (current.availableFieldIds != unique) _uiState.value = current.copy(availableFieldIds = unique)
            return
        }
        // A transient empty catalog must not clear a pending seed or an initialized selection.
        if (unique.isNotEmpty()) {
            val (selected, nextTracksAll) = reconciledSelection(current.selectedFieldIds, unique)
            val modeChanged =
                !selectionInitialized ||
                    selectionTracksAll != nextTracksAll ||
                    pendingInitialSelection != null
            if (current.availableFieldIds != unique || current.selectedFieldIds != selected || modeChanged) {
                selectionInitialized = true
                selectionTracksAll = nextTracksAll
                pendingInitialSelection = null
                applyEdit(current.copy(availableFieldIds = unique, selectedFieldIds = selected))
            }
        }
    }

    private fun reconciledSelection(
        currentSelected: Set<FieldId>,
        available: List<FieldId>,
    ): Pair<Set<FieldId>, Boolean> {
        val nextTracksAll =
            if (selectionInitialized) {
                selectionTracksAll
            } else {
                pendingInitialSelection == RainfallFieldFilter.AllFields
            }
        val selected =
            when {
                !selectionInitialized -> {
                    val seed = pendingInitialSelection ?: RainfallFieldFilter.SelectedFields(emptySet())
                    initialRainfallSelection(available, seed)
                }

                nextTracksAll -> {
                    available.toCollection(LinkedHashSet())
                }

                else -> {
                    orderedSelection(currentSelected.intersect(available.toSet()), available)
                }
            }
        return selected to nextTracksAll
    }

    fun selectAllFields(enabled: Boolean = true) =
        updateSelection(tracksAll = enabled) {
            val selected = if (enabled) it.availableFieldIds.toCollection(LinkedHashSet()) else emptySet()
            it.copy(selectedFieldIds = selected)
        }

    fun setSelectedFields(fieldIds: Set<FieldId>) =
        updateSelection(tracksAll = false) {
            it.copy(selectedFieldIds = selectionFor(fieldIds, it.availableFieldIds))
        }

    fun setFieldSelected(
        fieldId: FieldId,
        selected: Boolean,
    ) = updateSelection(tracksAll = false) { state ->
        if (fieldId !in state.availableFieldIds) {
            state
        } else {
            val next = LinkedHashSet(state.selectedFieldIds)
            if (selected) next.add(fieldId) else next.remove(fieldId)
            state.copy(selectedFieldIds = orderedSelection(next, state.availableFieldIds))
        }
    }

    @Suppress("ReturnCount") // Each early exit leaves a distinct validated draft state.
    fun save() {
        val current = _uiState.value
        if (current.loadStatus != RainfallFormLoadStatus.READY) return
        if (current.saveStatus != RainfallSaveStatus.IDLE && current.saveStatus != RainfallSaveStatus.FAILED) return
        validationAttempted = true
        val (validated, submission) = validate(current)
        if (submission == null) {
            setState(validated.transition(RainfallSaveStatus.IDLE))
            return
        }
        val targetEdit = editId
        if (targetEdit != null) {
            val fieldId = submission.fieldIds.singleOrNull() ?: return
            val token = ++saveAttempt
            setState(validated.transition(RainfallSaveStatus.SAVING))
            viewModelScope.launch { persistEdit(targetEdit, fieldId, submission.values, token) }
            return
        }
        val pending = pendingBatch
        val token = ++saveAttempt
        setState(validated.transition(RainfallSaveStatus.SAVING))
        if (pending != null && pending.matches(submission)) {
            viewModelScope.launch { persistRecord(pending, token) }
        } else {
            viewModelScope.launch { checkAndRecord(submission, token) }
        }
    }

    fun confirmSave() {
        val current = _uiState.value
        if (current.saveStatus != RainfallSaveStatus.AWAITING_CONFIRMATION) return
        val submission = confirmationSubmission ?: return
        confirmationSubmission = null
        val batch = createPendingBatch(submission)
        val token = ++saveAttempt
        setState(current.transition(RainfallSaveStatus.SAVING))
        viewModelScope.launch { persistRecord(batch, token) }
    }

    fun dismissSameDayConfirmation() {
        val current = _uiState.value
        if (current.saveStatus != RainfallSaveStatus.AWAITING_CONFIRMATION) return
        confirmationSubmission = null
        saveAttempt++
        val cleared = current.transition(RainfallSaveStatus.IDLE)
        setState(if (validationAttempted) validate(cleared).first else cleared)
    }

    fun consumeSaveOutcome(): RainfallSaveOutcome? {
        val outcome = _uiState.value.saveOutcome ?: return null
        _uiState.value = _uiState.value.copy(saveOutcome = null)
        return outcome
    }

    fun retryLoad() {
        if (editId != null && _uiState.value.loadStatus == RainfallFormLoadStatus.ERROR) loadExisting()
    }

    private fun applyChange(transform: (RainfallFormUiState) -> RainfallFormUiState) {
        val current = _uiState.value
        if (!current.canEdit) return
        val transformed = transform(current)
        if (transformed != current) applyEdit(transformed)
    }

    private fun updateSelection(
        tracksAll: Boolean,
        transform: (RainfallFormUiState) -> RainfallFormUiState,
    ) {
        val current = _uiState.value
        if (editId == null && current.canEdit) {
            val transformed = transform(current)
            val modeChanged =
                !selectionInitialized || selectionTracksAll != tracksAll || pendingInitialSelection != null
            if (transformed != current || modeChanged) {
                selectionInitialized = true
                selectionTracksAll = tracksAll
                pendingInitialSelection = null
                applyEdit(transformed)
            }
        }
    }

    private fun applyEdit(transformed: RainfallFormUiState) {
        val cleared = transformed.transition(RainfallSaveStatus.IDLE)
        setState(if (validationAttempted) validate(cleared).first else cleared)
    }

    @Suppress("ReturnCount") // Cancel stale responses before changing the draft or committing.
    private suspend fun checkAndRecord(
        submission: Submission,
        token: Long,
    ) {
        val existing =
            attempt {
                rainfallRepository
                    .readings(submission.fieldIds, RainfallRange(submission.values.on, submission.values.on))
                    .first()
            }
        if (existing == null) return failSave(token, RainfallSaveError.CHECK)
        if (token != saveAttempt) return
        val current = _uiState.value
        if (current.saveStatus != RainfallSaveStatus.SAVING) return
        if (existing.isEmpty()) return persistRecord(createPendingBatch(submission), token)
        confirmationSubmission = submission
        setState(current.awaiting(existing))
    }

    private suspend fun persistRecord(
        batch: RainfallBatch,
        token: Long,
    ) = persist(
        token,
        call = { rainfallRepository.record(batch) },
        onSaved = { it.saved(RainfallSaveOutcome(null, batch.fieldIds, batch.values)) },
        onConflict = ::clearPendingBatch,
    )

    private suspend fun persistEdit(
        targetId: RainfallId,
        fieldId: FieldId,
        values: RainfallValues,
        token: Long,
    ) = persist(
        token,
        call = { rainfallRepository.edit(targetId, values) },
        onSaved = { it.saved(RainfallSaveOutcome(targetId, setOf(fieldId), values)) },
    )

    @Suppress("ReturnCount") // Repository failure and stale completion must not publish save outcomes.
    private suspend fun persist(
        token: Long,
        call: suspend () -> RainfallWriteResult,
        onSaved: (RainfallFormUiState) -> RainfallFormUiState,
        onConflict: () -> Unit = {},
    ) {
        val result = attempt(call)
        if (result == null) return failSave(token, RainfallSaveError.STORAGE)
        if (token != saveAttempt) return
        val latest = _uiState.value
        if (latest.saveStatus != RainfallSaveStatus.SAVING) return
        val error = result.errorOrNull()
        if (error == null) return setState(onSaved(latest))
        if (result == RainfallWriteResult.OPERATION_CONFLICT) onConflict()
        setState(latest.failed(error))
    }

    private fun failSave(
        token: Long,
        error: RainfallSaveError,
    ) {
        if (token != saveAttempt) return
        val latest = _uiState.value
        if (latest.saveStatus != RainfallSaveStatus.SAVING) return
        setState(latest.failed(error))
    }

    private fun loadExisting() {
        val targetId = editId ?: return
        val token = ++loadToken
        _uiState.value = _uiState.value.copy(loadStatus = RainfallFormLoadStatus.LOADING, saveError = null)
        viewModelScope.launch {
            val reading =
                try {
                    rainfallRepository.find(targetId)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    if (token == loadToken) {
                        _uiState.value = _uiState.value.copy(loadStatus = RainfallFormLoadStatus.ERROR)
                    }
                    return@launch
                }
            if (token != loadToken) return@launch
            if (reading == null) {
                _uiState.value = _uiState.value.copy(loadStatus = RainfallFormLoadStatus.NOT_FOUND)
                return@launch
            }
            val draft = _uiState.value
            val preserve = savedStateHandle.contains(KEY_DATE)
            val next =
                draft.copy(
                    date = if (preserve) draft.date else reading.on.toString(),
                    amount = if (preserve) draft.amount else reading.amount.inputText(),
                    notes = if (preserve) draft.notes else reading.notes.orEmpty(),
                    selectedFieldIds = setOf(reading.fieldId),
                    loadStatus = RainfallFormLoadStatus.READY,
                    editId = reading.id,
                    editFieldId = reading.fieldId,
                )
            setState(if (validationAttempted) validate(next).first else next)
        }
    }

    private fun validate(state: RainfallFormUiState): Pair<RainfallFormUiState, Submission?> {
        val on = parseRainfallDay(state.date, today())
        val amount = RainfallAmount.parse(state.amount)
        val fields =
            if (editId != null) {
                state.editFieldId?.let(::setOf)
            } else {
                state.selectedFieldIds.intersect(state.availableFieldIds.toSet()).takeIf { it.isNotEmpty() }
            }
        val next = state.copy(dateError = on == null, amountError = amount == null, selectionError = fields == null)
        val values =
            if (on != null && amount != null) RainfallValues(on, amount, normalizedNotes(state.notes)) else null
        return next to if (values != null && fields != null) Submission(values, LinkedHashSet(fields)) else null
    }

    private fun setState(state: RainfallFormUiState) {
        _uiState.value = state
        savedStateHandle[KEY_VALIDATION_ATTEMPTED] = validationAttempted
        savedStateHandle[KEY_DATE] = state.date
        savedStateHandle[KEY_AMOUNT] = state.amount
        savedStateHandle[KEY_NOTES] = state.notes
        savedStateHandle[KEY_SELECTED] = ArrayList(state.selectedFieldIds.map { it.value })
        savedStateHandle[KEY_AVAILABLE] = ArrayList(state.availableFieldIds.map { it.value })
        savedStateHandle[KEY_SELECTION_INITIALIZED] = selectionInitialized
        savedStateHandle[KEY_SELECTION_TRACKS_ALL] = selectionTracksAll
        state.editFieldId?.let { savedStateHandle[KEY_EDIT_FIELD_ID] = it.value }
    }

    private fun createPendingBatch(submission: Submission): RainfallBatch {
        val batch = RainfallBatch(UUID.randomUUID().toString(), submission.fieldIds, submission.values)
        pendingBatch = batch
        savedStateHandle[KEY_OPERATION_ID] = batch.operationId
        savedStateHandle[KEY_OPERATION_FIELDS] = ArrayList(batch.fieldIds.map { it.value })
        savedStateHandle[KEY_OPERATION_DATE] = batch.values.on.toString()
        savedStateHandle[KEY_OPERATION_AMOUNT] = batch.values.amount.tenths
        saveOptional(KEY_OPERATION_NOTES, batch.values.notes)
        return batch
    }

    private fun clearPendingBatch() {
        pendingBatch = null
        savedStateHandle.remove<Any>(KEY_OPERATION_ID)
        savedStateHandle.remove<Any>(KEY_OPERATION_FIELDS)
        savedStateHandle.remove<Any>(KEY_OPERATION_DATE)
        savedStateHandle.remove<Any>(KEY_OPERATION_AMOUNT)
        savedStateHandle.remove<Any>(KEY_OPERATION_NOTES)
    }

    @Suppress("ReturnCount") // A damaged saved payload must never be replayed partially.
    private fun restorePendingBatch(): RainfallBatch? {
        val operationId = savedText(KEY_OPERATION_ID)?.takeIf { it.isNotBlank() } ?: return null
        val rawFields = savedStateHandle.get<ArrayList<String>>(KEY_OPERATION_FIELDS) ?: return null
        val parsedFields = rawFields.map { FieldId.parse(it) }
        if (parsedFields.any { it == null }) return null
        val fieldIds = parsedFields.filterNotNull()
        if (fieldIds.isEmpty()) return null
        val day = parseStoredDay(savedText(KEY_OPERATION_DATE) ?: return null) ?: return null
        val tenths = savedStateHandle.get<Long>(KEY_OPERATION_AMOUNT) ?: return null
        val amount = RainfallAmount.fromTenths(tenths) ?: return null
        val notes = savedText(KEY_OPERATION_NOTES)
        return RainfallBatch(operationId, LinkedHashSet(fieldIds), RainfallValues(day, amount, notes))
    }

    @Suppress("ReturnCount") // Distinguish an absent, malformed and explicitly empty snapshot.
    private fun restoreFieldIds(key: String): List<FieldId>? {
        val raw = savedStateHandle.get<ArrayList<String>>(key) ?: return null
        return raw.map { FieldId.parse(it) ?: return null }
    }

    private fun savedText(key: String): String? = savedStateHandle.get(key)

    private fun parseStoredDay(raw: String): LocalDate? =
        try {
            LocalDate.parse(raw)
        } catch (_: DateTimeParseException) {
            null
        }

    private fun saveOptional(
        key: String,
        value: String?,
    ) {
        if (value == null) savedStateHandle.remove<String>(key) else savedStateHandle[key] = value
    }

    private fun orderedSelection(
        selected: Set<FieldId>,
        available: List<FieldId>,
    ): Set<FieldId> = available.filterTo(LinkedHashSet()) { it in selected }

    private fun selectionFor(
        selected: Set<FieldId>,
        available: List<FieldId>,
    ): Set<FieldId> = if (available.isEmpty()) LinkedHashSet(selected) else orderedSelection(selected, available)

    private suspend fun <T : Any> attempt(block: suspend () -> T): T? =
        try {
            block()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }

    private fun RainfallBatch.matches(submission: Submission): Boolean {
        val sameValues = values == submission.values && fieldIds == submission.fieldIds
        return sameValues
    }

    private fun RainfallAmount.inputText(): String = toString().replace('.', ',')

    private fun normalizedNotes(raw: String): String? = raw.trim().takeIf { it.isNotEmpty() }

    private fun RainfallFormUiState.transition(status: RainfallSaveStatus): RainfallFormUiState =
        copy(saveStatus = status, saveError = null, sameDayExisting = emptyList())

    private fun RainfallFormUiState.awaiting(readings: List<RainfallReading>): RainfallFormUiState =
        copy(saveStatus = RainfallSaveStatus.AWAITING_CONFIRMATION, sameDayExisting = readings)

    private fun RainfallFormUiState.failed(error: RainfallSaveError): RainfallFormUiState =
        copy(saveStatus = RainfallSaveStatus.FAILED, saveError = error, sameDayExisting = emptyList())

    private fun RainfallFormUiState.saved(outcome: RainfallSaveOutcome): RainfallFormUiState =
        copy(saveStatus = RainfallSaveStatus.SAVED, saveError = null, saveOutcome = outcome)

    private fun RainfallWriteResult.errorOrNull(): RainfallSaveError? =
        when (this) {
            RainfallWriteResult.SAVED -> null
            RainfallWriteResult.FUTURE_DAY -> RainfallSaveError.FUTURE_DAY
            RainfallWriteResult.NOT_FOUND -> RainfallSaveError.NOT_FOUND
            RainfallWriteResult.OPERATION_CONFLICT -> RainfallSaveError.OPERATION_CONFLICT
        }
}

private data class Submission(
    val values: RainfallValues,
    val fieldIds: Set<FieldId>,
)

private const val KEY_VALIDATION_ATTEMPTED = "rainfallForm.validationAttempted"
private const val KEY_DATE = "rainfallForm.date"
private const val KEY_AMOUNT = "rainfallForm.amount"
private const val KEY_NOTES = "rainfallForm.notes"
private const val KEY_SELECTED = "rainfallForm.selectedFields"
private const val KEY_AVAILABLE = "rainfallForm.availableFields"
private const val KEY_SELECTION_INITIALIZED = "rainfallForm.selectionInitialized"
private const val KEY_SELECTION_TRACKS_ALL = "rainfallForm.selectionTracksAll"
private const val KEY_EDIT_FIELD_ID = "rainfallForm.editFieldId"
private const val KEY_OPERATION_ID = "rainfallForm.operation.id"
private const val KEY_OPERATION_FIELDS = "rainfallForm.operation.fields"
private const val KEY_OPERATION_DATE = "rainfallForm.operation.date"
private const val KEY_OPERATION_AMOUNT = "rainfallForm.operation.amount"
private const val KEY_OPERATION_NOTES = "rainfallForm.operation.notes"
