package com.joseslavkis.agro.mobile.livestock.welcome

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.livestock.LivestockWelcomePreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class LivestockWelcomeAction {
    ExploreLivestock,
    Continue,
}

data class LivestockWelcomeUiState(
    val acknowledging: Boolean = false,
    val acknowledgeError: Boolean = false,
    val completedAction: LivestockWelcomeAction? = null,
)

class LivestockWelcomeViewModel(
    private val store: LivestockWelcomePreferences,
) : ViewModel() {
    private val _uiState = MutableStateFlow(LivestockWelcomeUiState())
    val uiState: StateFlow<LivestockWelcomeUiState> = _uiState.asStateFlow()
    private var completed = false

    fun exploreLivestock() {
        confirm(LivestockWelcomeAction.ExploreLivestock)
    }

    fun continueToApp() {
        confirm(LivestockWelcomeAction.Continue)
    }

    fun consumeCompletedAction() {
        _uiState.update { state -> if (state.completedAction == null) state else state.copy(completedAction = null) }
    }

    private fun confirm(action: LivestockWelcomeAction) {
        val current = _uiState.value
        if (current.acknowledging || completed) return
        _uiState.value = current.copy(acknowledging = true, acknowledgeError = false)
        viewModelScope.launch {
            if (store.acknowledge()) {
                completed = true
                _uiState.update { it.copy(acknowledging = false, acknowledgeError = false, completedAction = action) }
            } else {
                _uiState.update { it.copy(acknowledging = false, acknowledgeError = true) }
            }
        }
    }
}
