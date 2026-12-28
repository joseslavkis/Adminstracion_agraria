package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.displayText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

enum class FieldSaveStatus { IDLE, SAVING, SAVED, FAILED }

enum class FieldFormLoadStatus { LOADING, READY, NOT_FOUND, ERROR }

data class FieldFormUiState(
    val name: String = "",
    val area: String = "",
    val agriculture: Boolean = false,
    val livestock: Boolean = false,
    val nameError: Boolean = false,
    val areaError: Boolean = false,
    val activitiesError: Boolean = false,
    val saveStatus: FieldSaveStatus = FieldSaveStatus.IDLE,
    val loadStatus: FieldFormLoadStatus = FieldFormLoadStatus.READY,
    val baseValues: FieldValues? = null,
) {
    val canEdit: Boolean
        get() =
            loadStatus == FieldFormLoadStatus.READY &&
                saveStatus != FieldSaveStatus.SAVING &&
                saveStatus != FieldSaveStatus.SAVED

    val canLeave: Boolean
        get() = saveStatus != FieldSaveStatus.SAVING && saveStatus != FieldSaveStatus.SAVED

    val isDirty: Boolean
        get() =
            canLeave &&
                if (baseValues == null) {
                    name.isNotEmpty() || area.isNotEmpty() || agriculture || livestock
                } else {
                    parsedValues != baseValues
                }

    val parsedValues: FieldValues?
        get() =
            FieldName.parse(name)?.let { nameValue ->
                Hectares.parse(area)?.let { areaValue ->
                    FieldActivities.of(agriculture, livestock)?.let { activities ->
                        FieldValues(nameValue, areaValue, activities)
                    }
                }
            }
}

class FieldFormViewModel(
    private val fieldRepository: FieldRepository,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val editFieldId: FieldId? = null,
) : ViewModel() {
    private val _uiState: MutableStateFlow<FieldFormUiState>
    val uiState: StateFlow<FieldFormUiState>
    private var validationAttempted: Boolean
    private var pendingOperation: PendingOperation?

    init {
        validationAttempted = savedStateHandle.get<Boolean>(KEY_VALIDATION_ATTEMPTED) ?: false
        val base =
            fieldValuesOf(
                savedStateHandle.get<String>(KEY_BASE_NAME),
                savedStateHandle.get<String>(KEY_BASE_AREA),
                savedStateHandle.get<Boolean>(KEY_BASE_AGRICULTURE),
                savedStateHandle.get<Boolean>(KEY_BASE_LIVESTOCK),
            )
        val pendingId = savedStateHandle.get<String>(KEY_OPERATION_ID)?.let(FieldId::parse)
        val pendingValues =
            fieldValuesOf(
                savedStateHandle.get<String>(KEY_OPERATION_NAME),
                savedStateHandle.get<String>(KEY_OPERATION_AREA),
                savedStateHandle.get<Boolean>(KEY_OPERATION_AGRICULTURE),
                savedStateHandle.get<Boolean>(KEY_OPERATION_LIVESTOCK),
            )
        pendingOperation =
            if (pendingId != null && pendingValues != null) PendingOperation(pendingId, pendingValues) else null
        val hasDraft = savedStateHandle.contains(KEY_NAME)
        val restored =
            when {
                hasDraft -> {
                    val loadStatus =
                        if (editFieldId == null || base != null) {
                            FieldFormLoadStatus.READY
                        } else {
                            FieldFormLoadStatus.LOADING
                        }
                    FieldFormUiState(
                        name = savedStateHandle.get<String>(KEY_NAME) ?: "",
                        area = savedStateHandle.get<String>(KEY_AREA) ?: "",
                        agriculture = savedStateHandle.get<Boolean>(KEY_AGRICULTURE) ?: false,
                        livestock = savedStateHandle.get<Boolean>(KEY_LIVESTOCK) ?: false,
                        loadStatus = loadStatus,
                        baseValues = base,
                    )
                }

                editFieldId == null -> {
                    FieldFormUiState()
                }

                else -> {
                    FieldFormUiState(loadStatus = FieldFormLoadStatus.LOADING)
                }
            }
        _uiState = MutableStateFlow(if (validationAttempted) validate(restored).first else restored)
        uiState = _uiState.asStateFlow()
        editFieldId?.let(::observeField)
    }

    fun onNameChange(value: String) = edit { it.copy(name = value) }

    fun onAreaChange(value: String) = edit { it.copy(area = value) }

    fun onAgricultureChange(checked: Boolean) = edit { it.copy(agriculture = checked) }

    fun onLivestockChange(checked: Boolean) = edit { it.copy(livestock = checked) }

    fun save() {
        val current = _uiState.value
        if (!current.canEdit) return
        validationAttempted = true
        val (validated, values) = validate(current)
        if (values == null) {
            setState(validated.copy(saveStatus = FieldSaveStatus.IDLE))
            return
        }
        setState(validated.copy(saveStatus = FieldSaveStatus.SAVING))
        val targetId = editFieldId
        val createOperation =
            if (targetId == null) {
                pendingOperation?.takeIf { it.values == values }
                    ?: PendingOperation(FieldId.generate(), values).also { operation ->
                        pendingOperation = operation
                        savedStateHandle[KEY_OPERATION_ID] = operation.id.value
                        savedStateHandle[KEY_OPERATION_NAME] = operation.values.name.value
                        savedStateHandle[KEY_OPERATION_AREA] = operation.values.area.toString()
                        savedStateHandle[KEY_OPERATION_AGRICULTURE] = operation.values.activities.agriculture
                        savedStateHandle[KEY_OPERATION_LIVESTOCK] = operation.values.activities.livestock
                    }
            } else {
                null
            }
        viewModelScope.launch {
            val status =
                try {
                    val result =
                        if (targetId != null) {
                            fieldRepository.edit(targetId, values)
                        } else {
                            fieldRepository.create(requireNotNull(createOperation).id, values)
                        }
                    when (result) {
                        is FieldSaveResult.Saved -> FieldSaveStatus.SAVED
                        is FieldSaveResult.Rejected -> FieldSaveStatus.FAILED
                    }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    FieldSaveStatus.FAILED
                }
            val latest = _uiState.value
            if (latest.saveStatus == FieldSaveStatus.SAVING) {
                val base = if (status == FieldSaveStatus.SAVED && targetId != null) values else latest.baseValues
                setState(latest.copy(saveStatus = status, baseValues = base))
            }
        }
    }

    private fun edit(transform: (FieldFormUiState) -> FieldFormUiState) {
        val current = _uiState.value
        if (!current.canEdit) return
        val transformed = transform(current)
        val next =
            if (transformed.saveStatus == FieldSaveStatus.FAILED) {
                transformed.copy(saveStatus = FieldSaveStatus.IDLE)
            } else {
                transformed
            }
        setState(if (validationAttempted) validate(next).first else next)
    }

    private fun observeField(fieldId: FieldId) {
        viewModelScope.launch {
            fieldRepository
                .field(fieldId)
                .catch { _uiState.value = _uiState.value.copy(loadStatus = FieldFormLoadStatus.ERROR) }
                .collect { field -> applyField(field) }
        }
    }

    private fun applyField(field: Field?) {
        val current = _uiState.value
        if (field == null) {
            _uiState.value = current.copy(loadStatus = FieldFormLoadStatus.NOT_FOUND)
            return
        }
        val loaded = FieldValues(field.name, field.area, field.activities)
        if (current.loadStatus != FieldFormLoadStatus.READY) {
            val keepDraft =
                current.name.isNotEmpty() || current.area.isNotEmpty() || current.agriculture || current.livestock
            val next =
                if (keepDraft) {
                    current.copy(baseValues = loaded, loadStatus = FieldFormLoadStatus.READY)
                } else {
                    current.copy(
                        name = field.name.value,
                        area = field.area.displayText(),
                        agriculture = field.activities.agriculture,
                        livestock = field.activities.livestock,
                        baseValues = loaded,
                        loadStatus = FieldFormLoadStatus.READY,
                    )
                }
            setState(if (validationAttempted) validate(next).first else next)
            return
        }
        val settled = current.saveStatus != FieldSaveStatus.SAVING && current.saveStatus != FieldSaveStatus.SAVED
        val clean = settled && current.baseValues != null && current.parsedValues == current.baseValues
        if (clean) {
            setState(
                current.copy(
                    name = field.name.value,
                    area = field.area.displayText(),
                    agriculture = field.activities.agriculture,
                    livestock = field.activities.livestock,
                    baseValues = loaded,
                    nameError = false,
                    areaError = false,
                    activitiesError = false,
                ),
            )
        }
    }

    private fun setState(state: FieldFormUiState) {
        _uiState.value = state
        savedStateHandle[KEY_NAME] = state.name
        savedStateHandle[KEY_AREA] = state.area
        savedStateHandle[KEY_AGRICULTURE] = state.agriculture
        savedStateHandle[KEY_LIVESTOCK] = state.livestock
        savedStateHandle[KEY_VALIDATION_ATTEMPTED] = validationAttempted
        state.baseValues?.let { base ->
            savedStateHandle[KEY_BASE_NAME] = base.name.value
            savedStateHandle[KEY_BASE_AREA] = base.area.toString()
            savedStateHandle[KEY_BASE_AGRICULTURE] = base.activities.agriculture
            savedStateHandle[KEY_BASE_LIVESTOCK] = base.activities.livestock
        }
    }

    private fun validate(state: FieldFormUiState): Pair<FieldFormUiState, FieldValues?> {
        val name = FieldName.parse(state.name)
        val area = Hectares.parse(state.area)
        val activities = FieldActivities.of(state.agriculture, state.livestock)
        val values =
            if (name != null && area != null && activities != null) FieldValues(name, area, activities) else null
        val validated =
            state.copy(nameError = name == null, areaError = area == null, activitiesError = activities == null)
        return validated to values
    }
}

private fun fieldValuesOf(
    name: String?,
    area: String?,
    agriculture: Boolean?,
    livestock: Boolean?,
): FieldValues? {
    val parsedName = name?.let(FieldName::parse)
    val parsedArea = area?.let(Hectares::parse)
    val activities = if (agriculture != null && livestock != null) FieldActivities.of(agriculture, livestock) else null
    return if (parsedName != null && parsedArea != null && activities != null) {
        FieldValues(parsedName, parsedArea, activities)
    } else {
        null
    }
}

private data class PendingOperation(
    val id: FieldId,
    val values: FieldValues,
)

private const val KEY_NAME = "fieldForm.name"
private const val KEY_AREA = "fieldForm.area"
private const val KEY_AGRICULTURE = "fieldForm.agriculture"
private const val KEY_LIVESTOCK = "fieldForm.livestock"
private const val KEY_VALIDATION_ATTEMPTED = "fieldForm.validationAttempted"
private const val KEY_BASE_NAME = "fieldForm.baseName"
private const val KEY_BASE_AREA = "fieldForm.baseArea"
private const val KEY_BASE_AGRICULTURE = "fieldForm.baseAgriculture"
private const val KEY_BASE_LIVESTOCK = "fieldForm.baseLivestock"
private const val KEY_OPERATION_ID = "fieldForm.operation.id"
private const val KEY_OPERATION_NAME = "fieldForm.operation.name"
private const val KEY_OPERATION_AREA = "fieldForm.operation.area"
private const val KEY_OPERATION_AGRICULTURE = "fieldForm.operation.agriculture"
private const val KEY_OPERATION_LIVESTOCK = "fieldForm.operation.livestock"
