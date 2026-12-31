package com.joseslavkis.agro.mobile.livestock.archive

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPartitionIssue
import com.joseslavkis.agro.mobile.core.domain.fields.SectorProblem
import com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class ArchivedSectorDeletionViewModel(
    private val deleteArchived: suspend (SectorId) -> SectorSaveResult,
) : ViewModel() {
    enum class Status { IDLE, SAVING, PROTECTED, FAILED }

    private val _status = MutableStateFlow(Status.IDLE)
    val status = _status.asStateFlow()

    fun delete(sectorId: SectorId) {
        if (_status.value == Status.SAVING) return
        _status.value = Status.SAVING
        viewModelScope.launch {
            _status.value =
                try {
                    when (val result = deleteArchived(sectorId)) {
                        is SectorSaveResult.Saved -> {
                            Status.IDLE
                        }

                        is SectorSaveResult.Rejected -> {
                            val protected =
                                result.issues.any {
                                    it is SectorPartitionIssue.Invalid && it.problem == SectorProblem.LIVESTOCK_HISTORY
                                }
                            if (protected) Status.PROTECTED else Status.FAILED
                        }

                        else -> {
                            Status.FAILED
                        }
                    }
                } catch (cancelled: CancellationException) {
                    _status.value = Status.IDLE
                    throw cancelled
                } catch (_: Exception) {
                    Status.FAILED
                }
        }
    }

    fun clearStatus() {
        if (_status.value != Status.SAVING) _status.value = Status.IDLE
    }
}
