package com.joseslavkis.agro.mobile

const val FLOW_STOP_TIMEOUT_MS = 5_000L

sealed interface LoadState<out T> {
    data object Loading : LoadState<Nothing>

    data object Empty : LoadState<Nothing>

    data class Content<T>(
        val value: T,
    ) : LoadState<T>

    data object Error : LoadState<Nothing>
}
