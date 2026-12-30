package com.joseslavkis.agro.mobile.rainfall

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallReading
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallValues

internal fun initialRainfallSelection(
    fieldIds: List<FieldId>,
    selection: RainfallFieldFilter,
): Set<FieldId> =
    when (selection) {
        RainfallFieldFilter.AllFields -> {
            fieldIds.toSet()
        }

        is RainfallFieldFilter.SelectedFields -> {
            fieldIds.filterTo(LinkedHashSet()) { it in selection.fieldIds }
        }
    }

enum class RainfallSaveStatus { IDLE, AWAITING_CONFIRMATION, SAVING, SAVED, FAILED }

enum class RainfallFormLoadStatus { LOADING, READY, NOT_FOUND, ERROR }

enum class RainfallSaveError { STORAGE, CHECK, FUTURE_DAY, NOT_FOUND, OPERATION_CONFLICT }

data class RainfallSaveOutcome(
    val editId: RainfallId?,
    val fieldIds: Set<FieldId>,
    val values: RainfallValues,
)

data class RainfallFormUiState(
    val date: String = "",
    val amount: String = "",
    val notes: String = "",
    val availableFieldIds: List<FieldId> = emptyList(),
    val selectedFieldIds: Set<FieldId> = emptySet(),
    val dateError: Boolean = false,
    val amountError: Boolean = false,
    val selectionError: Boolean = false,
    val loadStatus: RainfallFormLoadStatus = RainfallFormLoadStatus.READY,
    val saveStatus: RainfallSaveStatus = RainfallSaveStatus.IDLE,
    val saveError: RainfallSaveError? = null,
    val sameDayExisting: List<RainfallReading> = emptyList(),
    val editId: RainfallId? = null,
    val editFieldId: FieldId? = null,
    val saveOutcome: RainfallSaveOutcome? = null,
) {
    val sameDayExistingIds: List<RainfallId>
        get() = sameDayExisting.map { it.id }

    val canEdit: Boolean
        get() =
            loadStatus == RainfallFormLoadStatus.READY &&
                (saveStatus == RainfallSaveStatus.IDLE || saveStatus == RainfallSaveStatus.FAILED)
    val canLeave: Boolean
        get() =
            saveStatus != RainfallSaveStatus.SAVING &&
                saveStatus != RainfallSaveStatus.AWAITING_CONFIRMATION &&
                saveStatus != RainfallSaveStatus.SAVED
    val allFieldsSelected: Boolean
        get() = availableFieldIds.isNotEmpty() && selectedFieldIds == availableFieldIds.toSet()
}
