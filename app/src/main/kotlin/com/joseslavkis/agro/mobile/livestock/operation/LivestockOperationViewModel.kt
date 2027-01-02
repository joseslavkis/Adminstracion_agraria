package com.joseslavkis.agro.mobile.livestock.operation

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleOperationId
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockCommand
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockError
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockOperation
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockRepository
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockWriteResult
import com.joseslavkis.agro.mobile.core.domain.livestock.SectorLivestockStock
import com.joseslavkis.agro.mobile.core.domain.livestock.TransferDestinationOptions
import com.joseslavkis.agro.mobile.core.domain.livestock.WholeFieldLivestockLocation
import com.joseslavkis.agro.mobile.core.domain.livestock.WholeFieldLivestockRepository
import com.joseslavkis.agro.mobile.core.domain.livestock.canUseWholeFieldForLivestock
import com.joseslavkis.agro.mobile.core.domain.livestock.parseCattleCount
import com.joseslavkis.agro.mobile.core.domain.livestock.transferDestinationOptions
import com.joseslavkis.agro.mobile.fields.boundaryFromEncoded
import com.joseslavkis.agro.mobile.fields.encodePoints
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeParseException

private typealias Mode = LivestockOperationMode
private typealias Err = LivestockOperationError
private typealias Ready = Submission.Ready
private typealias Blocked = Submission.Blocked

enum class LivestockOperationMode {
    INITIAL_LOAD,
    ADDITION,
    TRANSFER,
    RECLASSIFICATION,
    MORTALITY,
    RECOUNT_CORRECTION,
    OPERATION_CORRECTION,
}

enum class TransferScope { SAME_FIELD, OTHER_FIELD }

enum class LivestockOperationError {
    FUTURE_DATE,
    INVALID_QUANTITIES,
    MISSING_CATEGORIES,
    SECTOR_NOT_FOUND,
    INELIGIBLE_SECTOR,
    SAME_TRANSFER_SECTORS,
    SAME_CATEGORY,
    INITIAL_LOAD_NOT_ALLOWED,
    NO_CHANGES,
    NEGATIVE_STOCK,
    CORRECTION_TARGET_NOT_FOUND,
    MISSING_DESTINATION,
    CONFLICT,
    STORAGE,
}

internal fun LivestockError.toOperationError(): Err = Err.valueOf(name)

data class LivestockOperationUiState(
    val loading: Boolean = true,
    val fields: List<Field> = emptyList(),
    val sectors: List<FieldSector> = emptyList(),
    val stock: Map<SectorId, SectorLivestockStock> = emptyMap(),
    val fieldId: FieldId? = null,
    val sectorId: SectorId? = null,
    val requestedMode: LivestockOperationMode? = null,
    val effectiveOn: LocalDate = LocalDate.now(),
    val observation: String = "",
    val quantities: Map<CattleCategory, String> = emptyMap(),
    val fromCategory: CattleCategory? = null,
    val toCategory: CattleCategory? = null,
    val head: String = "",
    val transferScope: TransferScope? = null,
    val destinationFieldId: FieldId? = null,
    val destinationSectorId: SectorId? = null,
    val saving: Boolean = false,
    val error: LivestockOperationError? = null,
    val saved: LivestockOperation? = null,
    val target: LivestockOperation? = null,
    val targetOperationId: CattleOperationId? = null,
    val fieldLocked: Boolean = false,
    val sectorLocked: Boolean = false,
    val wholeFieldOrigin: WholeFieldLivestockLocation? = null,
    val wholeFieldDestination: WholeFieldLivestockLocation? = null,
) {
    val originSector: FieldSector? get() = sectors.firstOrNull { it.id == sectorId }
    val originField: Field? get() = fields.firstOrNull { it.id == (originSector?.fieldId ?: fieldId) }
    val originStock: SectorLivestockStock? get() = sectorId?.let(stock::get)
    val availableModes: List<LivestockOperationMode>
        get() =
            when {
                targetOperationId != null -> listOf(Mode.OPERATION_CORRECTION)
                wholeFieldOrigin != null -> listOf(Mode.INITIAL_LOAD)
                originSector == null -> emptyList()
                originStock?.hasHistory == true -> MOVEMENT_MODES
                else -> listOf(Mode.INITIAL_LOAD)
            }
    val activeMode: LivestockOperationMode?
        get() =
            when {
                targetOperationId != null -> Mode.OPERATION_CORRECTION
                requestedMode != null && requestedMode in availableModes -> requestedMode
                else -> availableModes.firstOrNull()
            }
    val transferOptions: TransferDestinationOptions?
        get() = originSector?.let { transferDestinationOptions(it, fields, sectors) }
    val availableScopes: List<TransferScope>
        get() =
            listOfNotNull(
                TransferScope.SAME_FIELD.takeIf { transferOptions?.canTransferWithinField == true },
                TransferScope.OTHER_FIELD.takeIf { transferOptions?.canTransferToOtherField == true },
            )
    val currentTotal: Long get() = originStock?.totalHead ?: 0L
    val enteredTotal: Long get() = quantities.values.sumOf { parseCattleCount(it) ?: 0L }
    val resultingTotal: Long
        get() =
            when (activeMode) {
                Mode.INITIAL_LOAD -> enteredTotal
                Mode.ADDITION -> currentTotal + enteredTotal
                Mode.MORTALITY -> currentTotal - enteredTotal
                else -> currentTotal
            }

    fun countedDifference(category: CattleCategory): Long? =
        parseCattleCount(quantities[category].orEmpty())?.let { it - (originStock?.totals?.get(category) ?: 0L) }

    val canUseWholeField: Boolean get() = originField?.canUseWholeFieldForLivestock(sectors) == true

    fun clearDest(): LivestockOperationUiState =
        copy(
            destinationFieldId = null,
            destinationSectorId = null,
            wholeFieldDestination = null,
        )
}

@Suppress("LongParameterList", "TooManyFunctions")
class LivestockOperationViewModel(
    private val livestockRepository: LivestockRepository,
    private val fieldRepository: FieldRepository,
    private val sectorRepository: SectorRepository,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val today: () -> LocalDate = LocalDate::now,
    initialFieldId: FieldId? = null,
    initialSectorId: SectorId? = null,
    initialMode: LivestockOperationMode? = null,
    private val targetOperationId: CattleOperationId? = null,
) : ViewModel() {
    private var operationId: CattleOperationId =
        savedStateHandle.get<String>(KEY_OPERATION_ID)?.let(CattleOperationId::parse)
            ?: CattleOperationId.generate()
    private val _uiState = MutableStateFlow(initialState(initialFieldId, initialSectorId, initialMode))
    val uiState: StateFlow<LivestockOperationUiState> = _uiState.asStateFlow()

    init {
        persist(_uiState.value)
        observeRepositories()
        if (targetOperationId != null) observeTarget()
    }

    fun selectField(fieldId: FieldId) {
        val current = editable() ?: return
        val sector = current.originSector?.takeIf { it.fieldId == fieldId }
        update(current.clearDest().withOrigin(fieldId, sector?.id))
    }

    fun selectSector(sectorId: SectorId) {
        val current = editable() ?: return
        val fieldId = current.sectors.firstOrNull { it.id == sectorId }?.fieldId ?: current.fieldId
        update(current.clearDest().withOrigin(fieldId, sectorId))
    }

    fun useWholeField(
        name: SectorName,
        forTransfer: Boolean = false,
    ) {
        val current = editable() ?: return
        val candidate =
            if (forTransfer) {
                current.fields.firstOrNull { it.id == current.destinationFieldId && it.id != current.originField?.id }
            } else {
                current.originField
            }
        val location = candidate?.confirmedWholeField(current.sectors, name) ?: return
        val confirmed = if (forTransfer) current.wholeFieldDestination else current.wholeFieldOrigin
        if (confirmed != location) {
            val sectorId = SectorId.generate()
            update(
                if (forTransfer) {
                    current.copy(wholeFieldDestination = location, destinationSectorId = sectorId, error = null)
                } else {
                    current.copy(wholeFieldOrigin = location, sectorId = sectorId, error = null).clearDest()
                },
            )
        }
    }

    fun selectMode(mode: Mode) {
        edit { if (mode in it.availableModes) it.copy(requestedMode = mode, error = null) else it }
    }

    fun updateDate(day: LocalDate) = edit { it.copy(effectiveOn = day, error = null) }

    fun updateObservation(value: String) = edit { it.copy(observation = value, error = null) }

    fun updateQuantity(
        category: CattleCategory,
        value: String,
    ) {
        edit { state ->
            val quantities =
                if (value.isEmpty()) state.quantities - category else state.quantities + (category to value)
            state.copy(quantities = quantities, error = null)
        }
    }

    fun selectFromCategory(category: CattleCategory) {
        edit { state ->
            state.copy(fromCategory = category, toCategory = state.toCategory?.takeIf { it != category }, error = null)
        }
    }

    fun selectToCategory(category: CattleCategory) = edit { it.copy(toCategory = category, error = null) }

    fun updateHead(value: String) = edit { it.copy(head = value, error = null) }

    fun selectTransferScope(scope: TransferScope) {
        edit { it.clearDest().copy(transferScope = scope, error = null) }
    }

    fun selectDestinationField(fieldId: FieldId) {
        edit { it.clearDest().copy(destinationFieldId = fieldId, error = null) }
    }

    fun selectDestinationSector(sectorId: SectorId) =
        edit { it.copy(destinationSectorId = sectorId, wholeFieldDestination = null, error = null) }

    fun confirm() {
        val current = _uiState.value.takeIf { !it.saving } ?: return
        when (val submission = submissionFor(current)) {
            is Blocked -> _uiState.value = current.copy(error = submission.error)
            is Ready -> submit(current, submission.command)
        }
    }

    private fun submit(
        current: LivestockOperationUiState,
        command: LivestockCommand,
    ) {
        _uiState.value = current.copy(saving = true, error = null)
        val location =
            when (command) {
                is LivestockCommand.InitialLoad -> current.wholeFieldOrigin
                is LivestockCommand.Transfer -> current.wholeFieldDestination
                else -> null
            }
        viewModelScope.launch { record(command, location) }
    }

    fun consumeSaved() {
        _uiState.value = _uiState.value.copy(saved = null)
    }

    private fun editable(): LivestockOperationUiState? = _uiState.value.takeIf { !it.saving }

    private fun edit(transform: (LivestockOperationUiState) -> LivestockOperationUiState) {
        val current = editable() ?: return
        update(transform(current))
    }

    // Every invalid draft is rejected before the repository is called.
    @Suppress("ReturnCount", "CyclomaticComplexMethod", "LongMethod")
    private fun submissionFor(state: LivestockOperationUiState): Submission {
        val mode = state.activeMode ?: return Blocked(Err.SECTOR_NOT_FOUND)
        val date = state.effectiveOn
        val obs = state.observation.trim().takeIf { it.isNotEmpty() }
        if (date.isAfter(today())) return Blocked(Err.FUTURE_DATE)
        if (mode == Mode.OPERATION_CORRECTION) {
            val target = state.targetOperationId ?: return Blocked(Err.CORRECTION_TARGET_NOT_FOUND)
            return Ready(LivestockCommand.OperationCorrection(operationId, date, target, obs))
        }
        val sectorId = state.sectorId ?: return Blocked(Err.SECTOR_NOT_FOUND)
        val sector = state.originSector
        val eligible =
            sector?.classification == SectorClassification.LIVESTOCK &&
                state.originField?.activities?.livestock == true
        if (state.wholeFieldOrigin == null) {
            if (sector == null) return Blocked(Err.SECTOR_NOT_FOUND)
            if (!eligible) return Blocked(Err.INELIGIBLE_SECTOR)
        }
        if (mode == Mode.INITIAL_LOAD) {
            if (state.wholeFieldOrigin == null && state.originStock?.hasHistory == true) {
                return Blocked(Err.INITIAL_LOAD_NOT_ALLOWED)
            }
            val quantities = mutableMapOf<CattleCategory, Long>()
            for (category in CattleCategory.entries) {
                val raw = state.quantities[category].orEmpty().trim()
                val head = parseCattleCount(raw)
                if (raw.isNotEmpty() && head == null) return Blocked(Err.INVALID_QUANTITIES)
                quantities[category] = head ?: 0L
            }
            return Ready(LivestockCommand.InitialLoad(operationId, date, sectorId, quantities, obs))
        }
        if (mode == Mode.RECLASSIFICATION) {
            val from = state.fromCategory
            val to = state.toCategory
            if (from == null || to == null || from == to) {
                return Blocked(Err.SAME_CATEGORY)
            }
            val head =
                parseCattleCount(state.head)?.takeIf { it > 0L }
                    ?: return Blocked(Err.INVALID_QUANTITIES)
            if (head > (state.originStock?.totals?.get(from) ?: 0L)) return Blocked(Err.NEGATIVE_STOCK)
            return Ready(LivestockCommand.Reclassification(operationId, date, sectorId, from, to, head, obs))
        }
        if (mode == Mode.RECOUNT_CORRECTION) {
            val counted = mutableMapOf<CattleCategory, Long>()
            for (category in CattleCategory.entries) {
                val raw = state.quantities[category].orEmpty().trim()
                if (raw.isEmpty()) continue
                counted[category] = parseCattleCount(raw) ?: return Blocked(Err.INVALID_QUANTITIES)
            }
            if (counted.isEmpty()) return Blocked(Err.INVALID_QUANTITIES)
            if (counted.all { (c, h) -> h == (state.originStock?.totals?.get(c) ?: 0L) }) {
                return Blocked(Err.NO_CHANGES)
            }
            return Ready(LivestockCommand.RecountCorrection(operationId, date, sectorId, counted, observation = obs))
        }
        val heads = positiveQuantities(state.quantities) ?: return Blocked(Err.INVALID_QUANTITIES)
        val exceeds = heads.any { (category, head) -> head > (state.originStock?.totals?.get(category) ?: 0L) }
        if (mode == Mode.TRANSFER) {
            val destinationId = state.destinationSectorId ?: return Blocked(Err.MISSING_DESTINATION)
            if (destinationId == sectorId) return Blocked(Err.SAME_TRANSFER_SECTORS)
            if (state.wholeFieldDestination != null) {
                return Ready(LivestockCommand.Transfer(operationId, date, sectorId, destinationId, heads, obs))
            }
            val destination =
                state.sectors.firstOrNull { it.id == destinationId }
                    ?: return Blocked(Err.SECTOR_NOT_FOUND)
            val destinationField = state.fields.firstOrNull { it.id == destination.fieldId }
            val eligibleDestination =
                destination.classification == SectorClassification.LIVESTOCK &&
                    destinationField?.activities?.livestock == true
            if (!eligibleDestination) return Blocked(Err.INELIGIBLE_SECTOR)
            if (exceeds) return Blocked(Err.NEGATIVE_STOCK)
            return Ready(LivestockCommand.Transfer(operationId, date, sectorId, destinationId, heads, obs))
        }
        if (mode == Mode.ADDITION) {
            return Ready(LivestockCommand.Addition(operationId, date, sectorId, heads, obs))
        }
        if (exceeds) return Blocked(Err.NEGATIVE_STOCK)
        return Ready(LivestockCommand.Mortality(operationId, date, sectorId, heads, obs))
    }

    private suspend fun record(
        command: LivestockCommand,
        location: WholeFieldLivestockLocation?,
    ) {
        val result =
            try {
                if (location == null) {
                    livestockRepository.record(command)
                } else {
                    (livestockRepository as? WholeFieldLivestockRepository)?.recordWithWholeField(command, location)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
        val current = _uiState.value
        if (result is LivestockWriteResult.Saved) {
            operationId = CattleOperationId.generate()
            update(clearedDraft(current).copy(saved = result.operation))
            return
        }
        val error =
            when (result) {
                is LivestockWriteResult.Rejected -> result.reason.error.toOperationError()
                LivestockWriteResult.OperationConflict -> Err.CONFLICT
                else -> Err.STORAGE
            }
        _uiState.value = current.copy(saving = false, error = error)
    }

    private fun clearedDraft(state: LivestockOperationUiState): LivestockOperationUiState =
        state.copy(
            effectiveOn = today(),
            observation = "",
            quantities = emptyMap(),
            fromCategory = null,
            toCategory = null,
            head = "",
            transferScope = null,
            destinationFieldId = null,
            destinationSectorId = null,
            wholeFieldOrigin = null,
            wholeFieldDestination = null,
            saving = false,
            error = null,
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeRepositories() {
        val fieldsFlow = fieldRepository.fields()
        val sectorsFlow =
            fieldsFlow.flatMapLatest { fields ->
                if (fields.isEmpty()) {
                    flowOf(emptyList())
                } else {
                    combine(fields.map { sectorRepository.sectors(it.id) }) { it.toList().flatten() }
                }
            }
        viewModelScope.launch {
            combine(fieldsFlow, sectorsFlow, livestockRepository.sectorStock()) { f, s, stock -> Triple(f, s, stock) }
                .catch { _uiState.value = _uiState.value.copy(loading = false, error = Err.STORAGE) }
                .collect { (f, s, stock) ->
                    _uiState.value = _uiState.value.copy(loading = false, fields = f, sectors = s, stock = stock)
                }
        }
    }

    private fun observeTarget() {
        val targetId = targetOperationId ?: return
        viewModelScope.launch {
            livestockRepository.history().catch { emit(emptyList()) }.collect { operations ->
                _uiState.value = _uiState.value.copy(target = operations.firstOrNull { it.id == targetId })
            }
        }
    }

    private fun initialState(
        initialFieldId: FieldId?,
        initialSectorId: SectorId?,
        initialMode: LivestockOperationMode?,
    ): LivestockOperationUiState {
        val handle = savedStateHandle
        return LivestockOperationUiState(
            effectiveOn = handle.get<String>(KEY_DATE)?.let(::parseDay) ?: today(),
            fieldId = handle.get<String>(KEY_FIELD)?.let(FieldId::parse) ?: initialFieldId,
            sectorId = handle.get<String>(KEY_SECTOR)?.let(SectorId::parse) ?: initialSectorId,
            requestedMode = handle.get<String>(KEY_MODE)?.let(::parseMode) ?: initialMode,
            observation = handle.get<String>(KEY_OBSERVATION).orEmpty(),
            quantities =
                CattleCategory.entries
                    .mapNotNull { category -> handle.get<String>(quantityKey(category))?.let { category to it } }
                    .toMap(),
            fromCategory = handle.get<String>(KEY_FROM)?.let(CattleCategory::fromId),
            toCategory = handle.get<String>(KEY_TO)?.let(CattleCategory::fromId),
            head = handle.get<String>(KEY_HEAD).orEmpty(),
            transferScope = handle.get<String>(KEY_SCOPE)?.let(::parseScope),
            destinationFieldId = handle.get<String>(KEY_DEST_FIELD)?.let(FieldId::parse),
            destinationSectorId = handle.get<String>(KEY_DEST_SECTOR)?.let(SectorId::parse),
            wholeFieldOrigin = handle.restoreWholeField(KEY_FIELD, KEY_WHOLE_ORIGIN),
            wholeFieldDestination = handle.restoreWholeField(KEY_DEST_FIELD, KEY_WHOLE_DESTINATION),
            targetOperationId = targetOperationId,
            fieldLocked = initialFieldId != null || initialSectorId != null,
            sectorLocked = initialSectorId != null,
        )
    }

    private fun update(state: LivestockOperationUiState) {
        _uiState.value = state
        persist(state)
    }

    private fun persist(state: LivestockOperationUiState) {
        savedStateHandle[KEY_OPERATION_ID] = operationId.value
        savedStateHandle[KEY_DATE] = state.effectiveOn.toString()
        savedStateHandle[KEY_OBSERVATION] = state.observation
        savedStateHandle[KEY_HEAD] = state.head
        setOrRemove(KEY_FIELD, state.fieldId?.value)
        setOrRemove(KEY_SECTOR, state.sectorId?.value)
        setOrRemove(KEY_MODE, state.requestedMode?.name)
        setOrRemove(KEY_FROM, state.fromCategory?.id)
        setOrRemove(KEY_TO, state.toCategory?.id)
        setOrRemove(KEY_SCOPE, state.transferScope?.name)
        setOrRemove(KEY_DEST_FIELD, state.destinationFieldId?.value)
        setOrRemove(KEY_DEST_SECTOR, state.destinationSectorId?.value)
        savedStateHandle.saveWholeField(KEY_WHOLE_ORIGIN, state.wholeFieldOrigin)
        savedStateHandle.saveWholeField(KEY_WHOLE_DESTINATION, state.wholeFieldDestination)
        for (category in CattleCategory.entries) {
            setOrRemove(quantityKey(category), state.quantities[category]?.takeIf { it.isNotEmpty() })
        }
    }

    private fun setOrRemove(
        key: String,
        value: String?,
    ) {
        if (value == null) savedStateHandle.remove<Any>(key) else savedStateHandle[key] = value
    }
}

private fun LivestockOperationUiState.withOrigin(
    field: FieldId?,
    sector: SectorId?,
): LivestockOperationUiState =
    copy(
        fieldId = field,
        sectorId = sector,
        wholeFieldOrigin = null,
        error = null,
        transferScope = null,
    )

private fun Field.confirmedWholeField(
    sectors: List<FieldSector>,
    name: SectorName,
): WholeFieldLivestockLocation? =
    boundary?.takeIf { canUseWholeFieldForLivestock(sectors) }?.let { WholeFieldLivestockLocation(id, it, name) }

private fun SavedStateHandle.restoreWholeField(
    fieldKey: String,
    prefix: String,
): WholeFieldLivestockLocation? {
    val field = get<String>(fieldKey)?.let(FieldId::parse)
    val boundary = boundaryFromEncoded(get<DoubleArray>("$prefix.perimeter"))
    val name = get<String>("$prefix.name")?.let(SectorName::parse)
    return if (field != null && boundary != null && name != null) {
        WholeFieldLivestockLocation(field, boundary, name)
    } else {
        null
    }
}

private fun SavedStateHandle.saveWholeField(
    prefix: String,
    location: WholeFieldLivestockLocation?,
) {
    this["$prefix.perimeter"] = location?.perimeter?.vertices?.let(::encodePoints)
    this["$prefix.name"] = location?.name?.value
}

// Every movement mode except initial load (first) and linked operation correction (last).
private val MOVEMENT_MODES = Mode.entries.drop(1).dropLast(1)

private sealed interface Submission {
    data class Ready(
        val command: LivestockCommand,
    ) : Submission

    data class Blocked(
        val error: LivestockOperationError,
    ) : Submission
}

private fun positiveQuantities(raw: Map<CattleCategory, String>): Map<CattleCategory, Long>? {
    val result = mutableMapOf<CattleCategory, Long>()
    for (category in CattleCategory.entries) {
        val text = raw[category].orEmpty().trim()
        if (text.isEmpty()) continue
        val head = parseCattleCount(text) ?: return null
        if (head > 0L) result[category] = head
    }
    return result.takeIf { it.isNotEmpty() }
}

private fun parseDay(raw: String): LocalDate? =
    try {
        LocalDate.parse(raw)
    } catch (_: DateTimeParseException) {
        null
    }

private fun parseMode(raw: String): LivestockOperationMode? = Mode.entries.firstOrNull { it.name == raw }

private fun parseScope(raw: String): TransferScope? = TransferScope.entries.firstOrNull { it.name == raw }

private fun quantityKey(category: CattleCategory): String = "livestockOp.quantity.${category.id}"

private const val KEY_OPERATION_ID = "livestockOp.operationId"
private const val KEY_MODE = "livestockOp.mode"
private const val KEY_DATE = "livestockOp.date"
private const val KEY_FIELD = "livestockOp.fieldId"
private const val KEY_SECTOR = "livestockOp.sectorId"
private const val KEY_OBSERVATION = "livestockOp.observation"
private const val KEY_FROM = "livestockOp.fromCategory"
private const val KEY_TO = "livestockOp.toCategory"
private const val KEY_HEAD = "livestockOp.head"
private const val KEY_SCOPE = "livestockOp.transferScope"
private const val KEY_DEST_FIELD = "livestockOp.destinationFieldId"
private const val KEY_DEST_SECTOR = "livestockOp.destinationSectorId"
private const val KEY_WHOLE_ORIGIN = "livestockOp.wholeOrigin"
private const val KEY_WHOLE_DESTINATION = "livestockOp.wholeDestination"
