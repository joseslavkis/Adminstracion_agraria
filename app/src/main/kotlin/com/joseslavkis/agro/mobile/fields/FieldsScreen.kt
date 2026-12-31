@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.fields

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.FLOW_STOP_TIMEOUT_MS
import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroDelayedLoading
import com.joseslavkis.agro.mobile.core.designsystem.AgroEmptyState
import com.joseslavkis.agro.mobile.core.designsystem.AgroErrorState
import com.joseslavkis.agro.mobile.core.designsystem.AgroFieldRow
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroListSkeleton
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreenHeader
import com.joseslavkis.agro.mobile.core.designsystem.AgroSnackbarHost
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPartitionIssue
import com.joseslavkis.agro.mobile.core.domain.fields.SectorProblem
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.sectorDistribution
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockRepository
import com.joseslavkis.agro.mobile.displayText
import com.joseslavkis.agro.mobile.livestock.LivestockFieldNotice
import com.joseslavkis.agro.mobile.livestock.LivestockNoticeDismissal
import com.joseslavkis.agro.mobile.livestock.history.LivestockHistoryScope
import com.joseslavkis.agro.mobile.livestock.history.LivestockHistoryViewModel
import com.joseslavkis.agro.mobile.livestock.resolveLivestockFieldNotice
import com.joseslavkis.agro.mobile.ui.SavedFieldSnackbarEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class FieldListItem(
    val id: FieldId,
    val name: String,
    val area: Hectares,
    val classification: FieldClassification,
    val boundary: FieldBoundary? = null,
    val sectors: List<FieldSector> = emptyList(),
    val distribution: FieldSectorDistribution? = null,
)

internal fun Field.toListItem(
    sectors: List<FieldSector> = emptyList(),
    distribution: FieldSectorDistribution? = null,
): FieldListItem {
    val boundary = boundary
    return FieldListItem(id, name.value, area, activities.classification, boundary, sectors, distribution)
}

class FieldsViewModel(
    fieldRepository: FieldRepository,
) : ViewModel() {
    val uiState: StateFlow<LoadState<List<FieldListItem>>> =
        fieldRepository
            .fields()
            .map { fields ->
                if (fields.isEmpty()) {
                    LoadState.Empty
                } else {
                    LoadState.Content(fields.map { it.toListItem() })
                }
            }.catch { emit(LoadState.Error) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(FLOW_STOP_TIMEOUT_MS), LoadState.Loading)
}

enum class SectorAdminOperation { UPDATED, DELETED, ARCHIVED }

data class SectorAdminStatus(
    val saving: Boolean = false,
    val failed: Boolean = false,
    val completed: SectorAdminOperation? = null,
    val livestockHeadRemaining: Boolean = false,
    val livestockHistory: Boolean = false,
)

private data class LivestockNoticeConditions(
    val sectorPostponed: Boolean,
    val sectorDismissed: Boolean?,
    val livestockPostponed: Boolean,
    val livestockDismissed: Boolean?,
    val sectorNoticeVisible: Boolean,
)

@Suppress("LongParameterList", "TooManyFunctions") // One detail screen state machine.
class FieldDetailViewModel(
    private val fieldRepository: FieldRepository,
    private val fieldId: FieldId,
    private val sectorRepository: SectorRepository,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val noticeDismissal: SectorNoticeDismissal? = null,
    private val livestockRepository: LivestockRepository? = null,
    private val livestockNoticeDismissal: LivestockNoticeDismissal? = null,
) : ViewModel() {
    private val _selection = MutableStateFlow<SectorSelection>(SectorSelection.Field)
    val selection: StateFlow<SectorSelection> = _selection.asStateFlow()
    internal val mapViewport = SectorMapViewport()
    private val postponedNotice = MutableStateFlow(false)
    private val dismissedNotice = MutableStateFlow(if (noticeDismissal == null) false else null)
    private val noticeDismissFailed = MutableStateFlow(false)
    private val postponedLivestockNotice = MutableStateFlow(false)
    private val dismissedLivestockNotice = MutableStateFlow(if (livestockNoticeDismissal == null) false else null)
    private val _livestockNoticeDismissError = MutableStateFlow(false)
    val livestockNoticeDismissError: StateFlow<Boolean> = _livestockNoticeDismissError.asStateFlow()

    init {
        val dismissal = noticeDismissal
        if (dismissal != null) {
            viewModelScope.launch {
                dismissedNotice.value =
                    try {
                        dismissal.isDismissed(fieldId)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        false
                    }
            }
        }
        val livestockDismissal = livestockNoticeDismissal
        if (livestockDismissal != null) {
            viewModelScope.launch {
                dismissedLivestockNotice.value =
                    try {
                        livestockDismissal.isDismissed(fieldId)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        _livestockNoticeDismissError.value = true
                        null
                    }
            }
        }
    }

    val sectorNotice: StateFlow<FieldSectorNoticeState> =
        combine(
            fieldRepository.field(fieldId),
            sectorRepository.sectors(fieldId),
            postponedNotice,
            dismissedNotice,
            noticeDismissFailed,
        ) { field, sectors, postponed, dismissed, failed ->
            FieldSectorNoticeState(resolveFieldSectorNotice(field, sectors, postponed, dismissed), failed)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(FLOW_STOP_TIMEOUT_MS), FieldSectorNoticeState())

    private val livestockHistory: Flow<Boolean?> =
        livestockRepository?.hasAnyHistory(fieldId) ?: flowOf<Boolean?>(null)

    private val livestockNoticeConditions: Flow<LivestockNoticeConditions> =
        combine(
            postponedNotice,
            dismissedNotice,
            postponedLivestockNotice,
            dismissedLivestockNotice,
            sectorNotice.map { it.notice != null },
        ) { sectorPostponed, sectorDismissed, livestockPostponed, livestockDismissed, sectorVisible ->
            LivestockNoticeConditions(
                sectorPostponed = sectorPostponed,
                sectorDismissed = sectorDismissed,
                livestockPostponed = livestockPostponed,
                livestockDismissed = livestockDismissed,
                sectorNoticeVisible = sectorVisible,
            )
        }

    val livestockNotice: StateFlow<LivestockFieldNotice?> =
        combine(
            fieldRepository.field(fieldId),
            sectorRepository.sectors(fieldId),
            livestockHistory,
            livestockNoticeConditions,
        ) { field, sectors, hasHistory, conditions ->
            resolveLivestockFieldNotice(
                field = field,
                sectors = sectors,
                hasLivestockHistory = hasHistory,
                higherPriorityFieldNoticeVisible =
                    conditions.sectorNoticeVisible ||
                        resolveFieldSectorNotice(
                            field = field,
                            sectors = sectors,
                            postponed = conditions.sectorPostponed,
                            dismissed = conditions.sectorDismissed,
                        ) != null,
                postponed = conditions.livestockPostponed,
                dismissed = conditions.livestockDismissed,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(FLOW_STOP_TIMEOUT_MS), null)

    private val _sectorAdminStatus = MutableStateFlow(SectorAdminStatus())
    val sectorAdminStatus: StateFlow<SectorAdminStatus> = _sectorAdminStatus.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<LoadState<FieldListItem>> =
        combine(
            fieldRepository.field(fieldId),
            sectorRepository.sectors(fieldId),
        ) { field, sectors -> field?.let { it to sectors } }
            .mapLatest { pair ->
                if (pair == null) {
                    LoadState.Empty
                } else {
                    val (field, sectors) = pair
                    val distribution =
                        field.boundary?.let {
                            withContext(computeDispatcher) { field.sectorDistribution(sectors) }
                        }
                    LoadState.Content(field.toListItem(sectors, distribution))
                }
            }.catch { emit(LoadState.Error) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(FLOW_STOP_TIMEOUT_MS), LoadState.Loading)

    val archivedSectors: StateFlow<List<FieldSector>> =
        sectorRepository
            .archivedSectors(fieldId)
            .catch { emit(emptyList()) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(FLOW_STOP_TIMEOUT_MS), emptyList())

    val sectorHistoryFactory: ((SectorId) -> LivestockHistoryViewModel)? =
        livestockRepository?.let { repository ->
            { sectorId ->
                LivestockHistoryViewModel(
                    livestockRepository = repository,
                    fieldRepository = fieldRepository,
                    sectorRepository = sectorRepository,
                    scope = LivestockHistoryScope.SectorScope(sectorId),
                )
            }
        }

    fun sectorHistoryViewModel(sectorId: SectorId): LivestockHistoryViewModel? = sectorHistoryFactory?.invoke(sectorId)

    fun onMapTap(point: GeoPoint) {
        val value = (uiState.value as? LoadState.Content)?.value ?: return
        val boundary = value.boundary ?: return
        _selection.value = resolveSectorTap(boundary, value.sectors, point)
    }

    fun select(selection: SectorSelection) {
        _selection.value = selection
    }

    fun postponeSectorNotice() {
        postponedNotice.value = true
    }

    fun dismissSectorNotice() {
        val dismissal = noticeDismissal
        if (dismissedNotice.value == true) return
        noticeDismissFailed.value = false
        if (dismissal == null) {
            dismissedNotice.value = true
            return
        }
        viewModelScope.launch {
            val stored =
                try {
                    dismissal.dismiss(fieldId)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    false
                }
            if (stored) {
                dismissedNotice.value = true
            } else {
                noticeDismissFailed.value = true
            }
        }
    }

    fun postponeLivestockNotice() {
        postponedLivestockNotice.value = true
    }

    fun dismissLivestockNotice() {
        if (dismissedLivestockNotice.value == true) return
        _livestockNoticeDismissError.value = false
        val dismissal = livestockNoticeDismissal
        if (dismissal == null) {
            _livestockNoticeDismissError.value = true
            return
        }
        viewModelScope.launch {
            val stored =
                try {
                    dismissal.dismiss(fieldId)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    false
                }
            if (stored) {
                dismissedLivestockNotice.value = true
                _livestockNoticeDismissError.value = false
            } else {
                _livestockNoticeDismissError.value = true
            }
        }
    }

    fun clearSectorAdminStatus() {
        _sectorAdminStatus.value = SectorAdminStatus()
    }

    fun updateSector(
        sectorId: SectorId,
        classification: SectorClassification,
        rawName: String,
    ) {
        val current = _sectorAdminStatus.value
        val item = (uiState.value as? LoadState.Content)?.value
        val allowed =
            item != null &&
                !current.saving &&
                classification in allowedSectorClassifications(item.classification)
        if (!allowed || item == null) return
        val sector = item.sectors.firstOrNull { it.id == sectorId } ?: return
        val name = rawName.trim().takeIf(String::isNotEmpty)?.let(SectorName::parse)
        val edited = sector.copy(classification = classification, name = name)
        _sectorAdminStatus.value = SectorAdminStatus(saving = true)
        viewModelScope.launch {
            val result = runWrite { sectorRepository.edit(fieldId, edited) }
            _sectorAdminStatus.value =
                if (result is SectorSaveResult.Saved) {
                    SectorAdminStatus(completed = SectorAdminOperation.UPDATED)
                } else {
                    rejectionStatus(result)
                }
        }
    }

    fun deleteSector(sectorId: SectorId) {
        if (_sectorAdminStatus.value.saving) return
        _sectorAdminStatus.value = SectorAdminStatus(saving = true)
        viewModelScope.launch {
            val result = runWrite { sectorRepository.delete(fieldId, sectorId) }
            if (result is SectorSaveResult.Saved) {
                if (_selection.value == SectorSelection.Sector(sectorId)) {
                    _selection.value = SectorSelection.Field
                }
                _sectorAdminStatus.value = SectorAdminStatus(completed = SectorAdminOperation.DELETED)
            } else {
                _sectorAdminStatus.value = rejectionStatus(result)
            }
        }
    }

    fun archiveSector(sectorId: SectorId) {
        if (_sectorAdminStatus.value.saving) return
        _sectorAdminStatus.value = SectorAdminStatus(saving = true)
        viewModelScope.launch {
            val result = runWrite { sectorRepository.archive(fieldId, sectorId) }
            if (result is SectorSaveResult.Saved) {
                if (_selection.value == SectorSelection.Sector(sectorId)) {
                    _selection.value = SectorSelection.Field
                }
                _sectorAdminStatus.value = SectorAdminStatus(completed = SectorAdminOperation.ARCHIVED)
            } else {
                _sectorAdminStatus.value = rejectionStatus(result)
            }
        }
    }

    private suspend fun runWrite(block: suspend () -> SectorSaveResult): SectorSaveResult? =
        try {
            block()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
}

private fun rejectionStatus(result: SectorSaveResult?): SectorAdminStatus {
    val issues = (result as? SectorSaveResult.Rejected)?.issues.orEmpty()
    val problems = issues.mapNotNull { (it as? SectorPartitionIssue.Invalid)?.problem }.toSet()
    return SectorAdminStatus(
        failed = true,
        livestockHeadRemaining = SectorProblem.LIVESTOCK_HEAD_REMAINING in problems,
        livestockHistory = SectorProblem.LIVESTOCK_HISTORY in problems,
    )
}

@Suppress("LongParameterList") // // Explicit screen callbacks plus optional saved-field feedback.
@Composable
fun FieldsScreen(
    viewModel: FieldsViewModel,
    onBack: () -> Unit,
    onAddField: () -> Unit,
    onOpenField: (FieldId) -> Unit,
    modifier: Modifier = Modifier,
    savedFieldName: String? = null,
    onSavedFieldShown: () -> Unit = {},
    showHeader: Boolean = true,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    val showCta = state != LoadState.Loading && state != LoadState.Error
    val snackbarHost = remember { SnackbarHostState() }
    SavedFieldSnackbarEffect(snackbarHost, savedFieldName, onSavedFieldShown)
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = scheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { AgroSnackbarHost(snackbarHost) },
        bottomBar = { if (showCta) FieldsBottomBar(onAddField) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding).background(scheme.background),
            contentPadding = PaddingValues(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.md),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
        ) {
            fieldsContent(state, onBack, onOpenField, showHeader)
        }
    }
}

@Composable
private fun FieldsBottomBar(onAddField: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.sm),
        ) {
            AgroPrimaryButton(stringResource(R.string.action_add_field), onAddField, icon = AgroIcons.Add)
        }
    }
}

private fun LazyListScope.fieldsContent(
    state: LoadState<List<FieldListItem>>,
    onBack: () -> Unit,
    onOpenField: (FieldId) -> Unit,
    showHeader: Boolean,
) {
    if (showHeader) {
        item {
            AgroScreenHeader(
                title = stringResource(R.string.fields_title),
                onBack = onBack,
                backLabel = stringResource(R.string.action_back),
            )
        }
    }
    when (state) {
        LoadState.Loading -> {
            item { AgroDelayedLoading(stringResource(R.string.loading)) { AgroListSkeleton() } }
        }

        LoadState.Empty -> {
            item {
                AgroEmptyState(
                    title = stringResource(R.string.home_empty_title),
                    body = stringResource(R.string.home_empty_body),
                    icon = AgroIcons.Sprout,
                )
            }
        }

        is LoadState.Content -> {
            items(state.value, key = { it.id.value }) { item ->
                AgroFieldRow(
                    title = item.name,
                    subtitle =
                        stringResource(
                            R.string.field_area_and_classification,
                            item.area.displayText(),
                            classificationLabel(item.classification),
                        ),
                    onClick = { onOpenField(item.id) },
                )
            }
        }

        LoadState.Error -> {
            item {
                AgroErrorState(
                    stringResource(R.string.fields_load_error),
                    stringResource(R.string.load_error_body),
                )
            }
        }
    }
    item { Spacer(Modifier.height(AgroSpacing.xs)) }
}

@Composable
internal fun classificationLabel(classification: FieldClassification): String =
    stringResource(
        when (classification) {
            FieldClassification.AGRICULTURAL -> R.string.field_classification_agricultural
            FieldClassification.LIVESTOCK -> R.string.field_classification_livestock
            FieldClassification.MIXED -> R.string.field_classification_mixed
        },
    )
