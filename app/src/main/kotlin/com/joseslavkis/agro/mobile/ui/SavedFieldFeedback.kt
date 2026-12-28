@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import com.joseslavkis.agro.mobile.R

@Composable
internal fun SavedFieldSnackbarEffect(
    hostState: SnackbarHostState,
    fieldName: String?,
    onShown: () -> Unit,
) {
    val message = fieldName?.let { stringResource(R.string.field_saved_message, it) }
    LaunchedEffect(message) {
        if (message != null) {
            hostState.showSnackbar(message)
            onShown()
        }
    }
}
