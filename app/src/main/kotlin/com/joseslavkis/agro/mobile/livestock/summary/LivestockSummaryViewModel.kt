package com.joseslavkis.agro.mobile.livestock.summary

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.FLOW_STOP_TIMEOUT_MS
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockDensity
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockRepository
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockScopeSummary
import com.joseslavkis.agro.mobile.core.domain.livestock.SectorLivestockStock
import com.joseslavkis.agro.mobile.core.domain.livestock.canUseWholeFieldForLivestock
import com.joseslavkis.agro.mobile.core.domain.livestock.eligibleLivestockSectors
import com.joseslavkis.agro.mobile.core.domain.livestock.summarizeLivestockScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.util.Locale

sealed interface LivestockSummaryScope {
    data class Sector(
        val sectorId: SectorId,
    ) : LivestockSummaryScope

    data class Field(
        val fieldId: FieldId,
    ) : LivestockSummaryScope

    data object Global : LivestockSummaryScope
}

data class SectorStockRow(
    val sector: FieldSector,
    val stock: SectorLivestockStock?,
)

data class FieldSummaryRow(
    val field: Field,
    val summary: LivestockScopeSummary,
)

data class LivestockSummaryUiState(
    val scope: LivestockSummaryScope,
    val isLoading: Boolean = false,
    val sector: FieldSector? = null,
    val field: Field? = null,
    val sectorFound: Boolean = false,
    val fieldSupportsLivestock: Boolean = false,
    val livestockSectors: List<FieldSector> = emptyList(),
    val summary: LivestockScopeSummary =
        LivestockScopeSummary(0L, 0.0, emptyMap(), LivestockDensity.Unavailable, false, false),
    val sectorStock: SectorLivestockStock? = null,
    val sectorRows: List<SectorStockRow> = emptyList(),
    val fieldRows: List<FieldSummaryRow> = emptyList(),
    val canStartWholeField: Boolean = false,
) {
    val sectorHasKnownStock: Boolean get() = sectorStock?.hasHistory == true
    val hasRecordedStock: Boolean
        get() = if (scope is LivestockSummaryScope.Sector) sectorHasKnownStock else summary.byCategory.isNotEmpty()

    companion object {
        fun loading(scope: LivestockSummaryScope) = LivestockSummaryUiState(scope, isLoading = true)
    }
}

@Suppress("ReturnCount")
internal fun buildLivestockSummaryState(
    scope: LivestockSummaryScope,
    stockBySector: Map<SectorId, SectorLivestockStock>,
    fields: List<Field>,
    allSectors: List<FieldSector>,
): LivestockSummaryUiState {
    if (scope is LivestockSummaryScope.Sector) {
        val sector = allSectors.firstOrNull { it.id == scope.sectorId }
        val field = sector?.let { own -> fields.firstOrNull { it.id == own.fieldId } }
        val eligible =
            if (sector != null && field != null) eligibleLivestockSectors(field, listOf(sector)) else emptyList()
        return LivestockSummaryUiState(
            scope = scope,
            sector = sector,
            field = field,
            sectorFound = sector != null,
            fieldSupportsLivestock = field?.activities?.livestock == true,
            livestockSectors = eligible,
            summary = summarizeLivestockScope(eligible, stockBySector),
            sectorStock = eligible.firstOrNull()?.let { stockBySector[it.id] },
        )
    }
    if (scope is LivestockSummaryScope.Field) {
        val field = fields.firstOrNull { it.id == scope.fieldId }
        val eligible = field?.let { eligibleLivestockSectors(it, allSectors) }.orEmpty()
        return LivestockSummaryUiState(
            scope = scope,
            field = field,
            fieldSupportsLivestock = field?.activities?.livestock == true,
            livestockSectors = eligible,
            summary = summarizeLivestockScope(eligible, stockBySector),
            sectorRows = eligible.map { SectorStockRow(it, stockBySector[it.id]) },
            canStartWholeField = field?.canUseWholeFieldForLivestock(allSectors) == true,
        )
    }
    val eligibleByField =
        fields.filter { it.activities.livestock }.map { field -> field to eligibleLivestockSectors(field, allSectors) }
    val allEligible = eligibleByField.flatMap { it.second }
    return LivestockSummaryUiState(
        scope = LivestockSummaryScope.Global,
        fieldSupportsLivestock = fields.any { it.activities.livestock },
        livestockSectors = allEligible,
        canStartWholeField = fields.any { it.canUseWholeFieldForLivestock(allSectors) },
        summary = summarizeLivestockScope(allEligible, stockBySector),
        fieldRows =
            eligibleByField.mapNotNull { (field, sectors) ->
                sectors.takeIf { it.isNotEmpty() }?.let { present ->
                    FieldSummaryRow(field, summarizeLivestockScope(present, stockBySector))
                }
            },
    )
}

fun formatDensityNumber(
    density: LivestockDensity,
    locale: Locale = Locale.forLanguageTag("es-AR"),
): String? {
    val value = (density as? LivestockDensity.Available)?.headsPerHectare ?: return null
    return if (value.isFinite()) String.format(locale, "%.2f", value) else null
}

@OptIn(ExperimentalCoroutinesApi::class)
class LivestockSummaryViewModel(
    val scope: LivestockSummaryScope,
    livestockRepository: LivestockRepository,
    fieldRepository: FieldRepository,
    sectorRepository: SectorRepository,
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val allSectors: Flow<List<FieldSector>> =
        fieldRepository.fields().flatMapLatest { fields ->
            if (fields.isEmpty()) {
                flowOf(emptyList())
            } else {
                combine(fields.map { sectorRepository.sectors(it.id) }) { it.toList().flatten() }
            }
        }

    val uiState: StateFlow<LivestockSummaryUiState> =
        combine(livestockRepository.sectorStock(), fieldRepository.fields(), allSectors) { stock, fields, sectors ->
            buildLivestockSummaryState(scope, stock, fields, sectors)
        }.flowOn(computeDispatcher)
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(FLOW_STOP_TIMEOUT_MS),
                LivestockSummaryUiState.loading(scope),
            )
}
