package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldEditWithBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveRejection
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.FieldWholeFieldPerimeterRepository
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.fields.WholeFieldPerimeterAdjustment
import com.joseslavkis.agro.mobile.core.domain.fields.wholeFieldPerimeterAdjustment
import com.joseslavkis.agro.mobile.displayText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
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
    val boundary: FieldBoundary? = null,
    val baseBoundary: FieldBoundary? = null,
    val blockedSectors: List<FieldSector> = emptyList(),
    val wholeFieldAdjustment: WholeFieldPerimeterAdjustment? = null,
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
                    name.isNotEmpty() || area.isNotEmpty() || agriculture || livestock || boundary != null
                } else {
                    parsedValues != baseValues || boundary != baseBoundary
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

@Suppress("TooManyFunctions") // Form, draft and suggested-area actions share one state machine.
class FieldFormViewModel(
    private val fieldRepository: FieldRepository,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val editFieldId: FieldId? = null,
    private val sectorRepository: SectorRepository? = null,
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
        val pendingBoundary = boundaryFromEncoded(savedStateHandle.get(KEY_OPERATION_BOUNDARY))
        pendingOperation =
            if (pendingId != null && pendingValues != null) {
                PendingOperation(pendingId, pendingValues, pendingBoundary)
            } else {
                null
            }
        val restoredBoundary = boundaryFromEncoded(savedStateHandle.get(KEY_BOUNDARY))
        val restoredBaseBoundary = boundaryFromEncoded(savedStateHandle.get(KEY_BASE_BOUNDARY))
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
                        boundary = restoredBoundary,
                        baseBoundary = restoredBaseBoundary,
                    )
                }

                editFieldId == null -> {
                    FieldFormUiState(boundary = restoredBoundary)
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

    fun applyDraftBoundary(boundary: FieldBoundary?) {
        val current = _uiState.value
        if (!current.canEdit) return
        val prefilledArea =
            if (boundary != null && current.area.isBlank()) boundary.area.displayText() else current.area
        val saveStatus =
            if (current.saveStatus == FieldSaveStatus.FAILED) FieldSaveStatus.IDLE else current.saveStatus
        val next =
            current.copy(
                area = prefilledArea,
                boundary = boundary,
                saveStatus = saveStatus,
                wholeFieldAdjustment = null,
            )
        setState(if (validationAttempted) validate(next).first else next)
    }

    fun clearDraftBoundary() = applyDraftBoundary(null)

    fun useMeasuredArea() {
        val boundary = _uiState.value.boundary ?: return
        onAreaChange(boundary.area.displayText())
    }

    fun save() {
        val current = _uiState.value
        if (!current.canEdit) return
        validationAttempted = true
        val (validated, values) = validate(current)
        if (values == null) {
            setState(validated.copy(saveStatus = FieldSaveStatus.IDLE))
            return
        }
        setState(validated.copy(saveStatus = FieldSaveStatus.SAVING, wholeFieldAdjustment = null))
        val targetId = editFieldId
        val boundary = validated.boundary
        val createOperation = if (targetId == null) resolveCreateOperation(values, boundary) else null
        viewModelScope.launch {
            val outcome = persistField(targetId, values, boundary, validated.baseBoundary, createOperation)
            val blocked = blockedSectorsFor(outcome, targetId, values, boundary, validated.baseBoundary)
            val adjustment = wholeFieldAdjustmentFor(outcome.reason, targetId, values, boundary, validated.baseBoundary)
            finishSave(outcome.status, targetId, values, boundary, blocked)
            if (adjustment != null) setState(_uiState.value.copy(wholeFieldAdjustment = adjustment))
        }
    }

    fun dismissBlockedSectors() {
        val current = _uiState.value
        if (current.blockedSectors.isEmpty() && current.wholeFieldAdjustment == null) return
        _uiState.value =
            current.copy(
                blockedSectors = emptyList(),
                wholeFieldAdjustment = null,
                saveStatus = FieldSaveStatus.IDLE,
            )
    }

    fun cancelWholeFieldAdjustment() {
        val current = _uiState.value
        if (current.wholeFieldAdjustment != null) _uiState.value = current.copy(wholeFieldAdjustment = null)
    }

    fun confirmWholeFieldAdjustment() {
        val current = _uiState.value
        val adjustment = current.wholeFieldAdjustment
        if (!current.canEdit || adjustment == null) return
        val targetId = editFieldId
        val values = current.parsedValues
        val capability = fieldRepository as? FieldWholeFieldPerimeterRepository
        if (targetId == null || values == null || capability == null) return
        setState(
            current.copy(
                saveStatus = FieldSaveStatus.SAVING,
                wholeFieldAdjustment = null,
                blockedSectors = emptyList(),
            ),
        )
        viewModelScope.launch {
            val outcome = persistWholeFieldAdjustment(capability, targetId, values, adjustment)
            val blocked = blockedSectorsFor(outcome, targetId, values, adjustment.boundary, current.baseBoundary)
            finishSave(outcome.status, targetId, values, adjustment.boundary, blocked)
        }
    }

    private suspend fun blockedSectorsFor(
        outcome: SaveOutcome,
        targetId: FieldId?,
        values: FieldValues,
        boundary: FieldBoundary?,
        baseBoundary: FieldBoundary?,
    ): List<FieldSector> {
        val repository = sectorRepository
        val conflicted = outcome.reason == FieldSaveRejection.INCOMPATIBLE_SECTORS
        if (!conflicted || targetId == null || repository == null) return emptyList()
        val allowed = SectorClassification.allowedFor(values.activities)
        return try {
            repository.sectors(targetId).first().filter { sector ->
                val classificationConflict = sector.classification !in allowed
                val boundaryConflict =
                    boundary != baseBoundary && (boundary == null || !sector.geometry.isWithin(boundary))
                classificationConflict || boundaryConflict
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Suppress("ReturnCount", "ComplexCondition")
    private suspend fun wholeFieldAdjustmentFor(
        reason: FieldSaveRejection?,
        targetId: FieldId?,
        values: FieldValues,
        boundary: FieldBoundary?,
        baseBoundary: FieldBoundary?,
    ): WholeFieldPerimeterAdjustment? {
        val repository = sectorRepository
        val id = targetId
        val selected = boundary
        if (reason != FieldSaveRejection.INCOMPATIBLE_SECTORS || id == null || selected == null || repository == null ||
            selected == baseBoundary || fieldRepository !is FieldWholeFieldPerimeterRepository
        ) {
            return null
        }
        return try {
            val current = fieldRepository.field(id).first()
            val sectors = repository.sectors(id).first()
            if (current == null) {
                null
            } else {
                val proposed = current.edited(values, current.modifiedAt).withBoundary(selected, current.modifiedAt)
                wholeFieldPerimeterAdjustment(current, proposed, sectors)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun persistWholeFieldAdjustment(
        capability: FieldWholeFieldPerimeterRepository,
        targetId: FieldId,
        values: FieldValues,
        adjustment: WholeFieldPerimeterAdjustment,
    ): SaveOutcome =
        try {
            when (val result = capability.editWithBoundaryAndWholeField(targetId, values, adjustment)) {
                is FieldSaveResult.Saved -> SaveOutcome(FieldSaveStatus.SAVED, null)
                is FieldSaveResult.Rejected -> SaveOutcome(FieldSaveStatus.FAILED, result.reason)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            SaveOutcome(FieldSaveStatus.FAILED, null)
        }

    private fun resolveCreateOperation(
        values: FieldValues,
        boundary: FieldBoundary?,
    ): PendingOperation {
        pendingOperation?.takeIf { it.values == values && it.boundary == boundary }?.let { existing ->
            return existing
        }
        val operation = PendingOperation(FieldId.generate(), values, boundary)
        pendingOperation = operation
        savedStateHandle[KEY_OPERATION_ID] = operation.id.value
        savedStateHandle[KEY_OPERATION_NAME] = operation.values.name.value
        savedStateHandle[KEY_OPERATION_AREA] = operation.values.area.toString()
        savedStateHandle[KEY_OPERATION_AGRICULTURE] = operation.values.activities.agriculture
        savedStateHandle[KEY_OPERATION_LIVESTOCK] = operation.values.activities.livestock
        savedStateHandle[KEY_OPERATION_BOUNDARY] = operation.boundary.encodedVertices()
        return operation
    }

    private suspend fun persistField(
        targetId: FieldId?,
        values: FieldValues,
        boundary: FieldBoundary?,
        baseBoundary: FieldBoundary?,
        createOperation: PendingOperation?,
    ): SaveOutcome =
        try {
            val result =
                when {
                    targetId == null -> {
                        fieldRepository.create(requireNotNull(createOperation).id, values, boundary)
                    }

                    boundary == baseBoundary -> {
                        fieldRepository.edit(targetId, values)
                    }

                    else -> {
                        (fieldRepository as? FieldEditWithBoundary)
                            ?.editWithBoundary(targetId, values, boundary)
                            ?: FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT)
                    }
                }
            when (result) {
                is FieldSaveResult.Saved -> SaveOutcome(FieldSaveStatus.SAVED, null)
                is FieldSaveResult.Rejected -> SaveOutcome(FieldSaveStatus.FAILED, result.reason)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            SaveOutcome(FieldSaveStatus.FAILED, null)
        }

    private fun finishSave(
        status: FieldSaveStatus,
        targetId: FieldId?,
        values: FieldValues,
        boundary: FieldBoundary?,
        blockedSectors: List<FieldSector>,
    ) {
        val latest = _uiState.value
        if (latest.saveStatus == FieldSaveStatus.SAVING) {
            val saved = status == FieldSaveStatus.SAVED && targetId != null
            setState(
                latest.copy(
                    saveStatus = status,
                    baseValues = if (saved) values else latest.baseValues,
                    baseBoundary = if (saved) boundary else latest.baseBoundary,
                    blockedSectors = if (status == FieldSaveStatus.FAILED) blockedSectors else emptyList(),
                ),
            )
        }
    }

    private fun edit(transform: (FieldFormUiState) -> FieldFormUiState) {
        val current = _uiState.value
        if (!current.canEdit) return
        val transformed = transform(current)
        val status =
            if (transformed.saveStatus == FieldSaveStatus.FAILED) {
                FieldSaveStatus.IDLE
            } else {
                transformed.saveStatus
            }
        val next = transformed.copy(saveStatus = status, blockedSectors = emptyList(), wholeFieldAdjustment = null)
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

    // A repository refresh reconciles a dirty draft through related state flags.
    @Suppress("CyclomaticComplexMethod")
    private fun applyField(field: Field?) {
        val current = _uiState.value
        if (field == null) {
            _uiState.value = current.copy(loadStatus = FieldFormLoadStatus.NOT_FOUND)
            return
        }
        val loaded = FieldValues(field.name, field.area, field.activities)
        val boundaryDraftDirty = current.boundary != current.baseBoundary
        if (current.loadStatus != FieldFormLoadStatus.READY) {
            val keepDraft =
                current.name.isNotEmpty() || current.area.isNotEmpty() || current.agriculture || current.livestock
            val next =
                if (keepDraft) {
                    current.copy(
                        baseValues = loaded,
                        loadStatus = FieldFormLoadStatus.READY,
                        boundary = if (boundaryDraftDirty) current.boundary else field.boundary,
                        baseBoundary = field.boundary,
                    )
                } else {
                    current.copy(
                        name = field.name.value,
                        area = field.area.displayText(),
                        agriculture = field.activities.agriculture,
                        livestock = field.activities.livestock,
                        baseValues = loaded,
                        loadStatus = FieldFormLoadStatus.READY,
                        boundary = field.boundary,
                        baseBoundary = field.boundary,
                    )
                }
            setState(if (validationAttempted) validate(next).first else next)
            return
        }
        val settled = current.saveStatus != FieldSaveStatus.SAVING && current.saveStatus != FieldSaveStatus.SAVED
        val valuesClean = settled && current.baseValues != null && current.parsedValues == current.baseValues
        if (valuesClean) {
            val next =
                current.copy(
                    name = field.name.value,
                    area = field.area.displayText(),
                    agriculture = field.activities.agriculture,
                    livestock = field.activities.livestock,
                    baseValues = loaded,
                    boundary = if (boundaryDraftDirty) current.boundary else field.boundary,
                    baseBoundary = field.boundary,
                    nameError = false,
                    areaError = false,
                    activitiesError = false,
                )
            setState(if (validationAttempted) validate(next).first else next)
        } else if (boundaryDraftDirty && current.baseBoundary != field.boundary) {
            setState(current.copy(baseBoundary = field.boundary))
        } else if (!boundaryDraftDirty &&
            (current.boundary != field.boundary || current.baseBoundary != field.boundary)
        ) {
            setState(current.copy(boundary = field.boundary, baseBoundary = field.boundary))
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
        saveBoundary(KEY_BOUNDARY, state.boundary)
        saveBoundary(KEY_BASE_BOUNDARY, state.baseBoundary)
    }

    private fun saveBoundary(
        key: String,
        boundary: FieldBoundary?,
    ) {
        if (boundary == null) {
            savedStateHandle.remove<DoubleArray>(key)
        } else {
            savedStateHandle[key] = boundary.encodedVertices()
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

private data class SaveOutcome(
    val status: FieldSaveStatus,
    val reason: FieldSaveRejection?,
)

private data class PendingOperation(
    val id: FieldId,
    val values: FieldValues,
    val boundary: FieldBoundary?,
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
private const val KEY_OPERATION_BOUNDARY = "fieldForm.operation.boundary"
internal const val FIELD_FORM_BOUNDARY_KEY = "fieldForm.boundary"
private const val KEY_BOUNDARY = FIELD_FORM_BOUNDARY_KEY
private const val KEY_BASE_BOUNDARY = "fieldForm.baseBoundary"
