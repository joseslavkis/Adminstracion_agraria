package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class FieldSaveStatus { IDLE, SAVING, SAVED, FAILED }

data class FieldFormUiState(
    val name: String = "",
    val area: String = "",
    val agriculture: Boolean = false,
    val livestock: Boolean = false,
    val nameError: Boolean = false,
    val areaError: Boolean = false,
    val activitiesError: Boolean = false,
    val saveStatus: FieldSaveStatus = FieldSaveStatus.IDLE,
) {
    val isDirty: Boolean
        get() =
            saveStatus != FieldSaveStatus.SAVED &&
                (name.isNotEmpty() || area.isNotEmpty() || agriculture || livestock)
}

class FieldFormViewModel(
    private val fieldRepository: FieldRepository,
) : ViewModel() {
    private val _uiState = MutableStateFlow(FieldFormUiState())
    val uiState: StateFlow<FieldFormUiState> = _uiState.asStateFlow()
    private var validationAttempted = false
    private var pendingOperation: PendingOperation? = null

    fun onNameChange(value: String) = edit { it.copy(name = value) }

    fun onAreaChange(value: String) = edit { it.copy(area = value) }

    fun onAgricultureChange(checked: Boolean) = edit { it.copy(agriculture = checked) }

    fun onLivestockChange(checked: Boolean) = edit { it.copy(livestock = checked) }

    fun save() {
        val current = _uiState.value
        if (current.saveStatus == FieldSaveStatus.SAVING || current.saveStatus == FieldSaveStatus.SAVED) return
        validationAttempted = true
        val (validated, values) = validate(current)
        _uiState.value =
            validated.copy(saveStatus = if (values == null) FieldSaveStatus.IDLE else FieldSaveStatus.SAVING)
        if (values == null) return
        val operation = pendingOperation?.takeIf { it.values == values } ?: PendingOperation(FieldId.generate(), values)
        pendingOperation = operation
        viewModelScope.launch {
            val status =
                try {
                    when (fieldRepository.create(operation.id, values)) {
                        is FieldSaveResult.Saved -> FieldSaveStatus.SAVED
                        is FieldSaveResult.Rejected -> FieldSaveStatus.FAILED
                    }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    FieldSaveStatus.FAILED
                }
            _uiState.update { if (it.saveStatus == FieldSaveStatus.SAVING) it.copy(saveStatus = status) else it }
        }
    }

    private fun edit(transform: (FieldFormUiState) -> FieldFormUiState) {
        val current = _uiState.value
        if (current.saveStatus == FieldSaveStatus.SAVING || current.saveStatus == FieldSaveStatus.SAVED) return
        val transformed = transform(current)
        val next =
            if (transformed.saveStatus == FieldSaveStatus.FAILED) {
                transformed.copy(saveStatus = FieldSaveStatus.IDLE)
            } else {
                transformed
            }
        _uiState.value = if (validationAttempted) validate(next).first else next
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

    private data class PendingOperation(
        val id: FieldId,
        val values: FieldValues,
    )
}
