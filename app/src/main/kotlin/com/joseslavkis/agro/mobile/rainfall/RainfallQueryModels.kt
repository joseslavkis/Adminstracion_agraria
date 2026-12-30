package com.joseslavkis.agro.mobile.rainfall

import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.rainfall.FieldRainfallSummary
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallGranularity
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallPeriod
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRange
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallReading

data class RainfallFieldOption(
    val id: FieldId,
    val name: String,
)

enum class RainfallTab {
    SUMMARY,
    HISTORY,
}

sealed interface RainfallFieldFilter {
    data object AllFields : RainfallFieldFilter

    data class SelectedFields(
        val fieldIds: Set<FieldId>,
    ) : RainfallFieldFilter
}

sealed interface RainfallPeriodFilter {
    data class Preset(
        val period: RainfallPeriod,
    ) : RainfallPeriodFilter

    data class Custom(
        val range: RainfallRange,
    ) : RainfallPeriodFilter
}

internal sealed interface RainfallQueryState {
    data object Loading : RainfallQueryState

    data object Error : RainfallQueryState

    data class Ready(
        val readings: List<RainfallReading>,
        val fieldSummaries: List<FieldRainfallSummary>,
        val periodChart: RainfallChartModel?,
        val accumulatedChart: RainfallChartModel?,
    ) : RainfallQueryState {
        /** Fields without measurements in the queried range; an explicit zero reading is present. */
        val fieldsWithoutReadings: List<FieldId>
            get() = fieldSummaries.filter { it.totalTenths == null }.map { it.fieldId }
    }
}

internal data class RainfallUiState(
    val fieldChoices: LoadState<List<RainfallFieldOption>>,
    val fieldFilter: RainfallFieldFilter,
    val periodFilter: RainfallPeriodFilter,
    val range: RainfallRange,
    val tab: RainfallTab,
    val suggestedGranularity: RainfallGranularity,
    val granularity: RainfallGranularity,
    val granularityIsCustom: Boolean,
    val query: RainfallQueryState,
) {
    /** True when an explicit selection contains no fields; distinct from [RainfallFieldFilter.AllFields]. */
    val isEmptySelection: Boolean
        get() = (fieldFilter as? RainfallFieldFilter.SelectedFields)?.fieldIds?.isEmpty() == true

    val hasNoFields: Boolean
        get() = fieldChoices == LoadState.Empty

    val readings: List<RainfallReading>
        get() = (query as? RainfallQueryState.Ready)?.readings.orEmpty()

    val fieldSummaries: List<FieldRainfallSummary>
        get() = (query as? RainfallQueryState.Ready)?.fieldSummaries.orEmpty()
}
