@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase.

package com.joseslavkis.agro.mobile

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRepository
import com.joseslavkis.agro.mobile.rainfall.RainfallFieldOption
import com.joseslavkis.agro.mobile.rainfall.RainfallFormScreen
import com.joseslavkis.agro.mobile.rainfall.RainfallFormViewModel
import com.joseslavkis.agro.mobile.rainfall.RainfallScreen
import com.joseslavkis.agro.mobile.rainfall.RainfallViewModel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

internal const val RAINFALL_SAVED_KEY = "rainfallSaved"

internal fun NavGraphBuilder.rainfallDestinations(
    fields: FieldRepository,
    rainfall: RainfallRepository,
    navigator: AgroNavigator,
) {
    composable(AgroDestination.Rainfall.route) { entry ->
        RainfallQueryDestination(entry, AgroDestination.Rainfall, fields, rainfall, navigator)
    }
    composable(
        AgroDestination.FieldRainfall.route,
        arguments = listOf(navArgument(FIELD_ID_ARG) { type = NavType.StringType }),
    ) { entry ->
        if (entry.fieldId() == null) {
            LaunchedEffect(Unit) { navigator.back(AgroDestination.FieldRainfall) }
        } else {
            RainfallQueryDestination(entry, AgroDestination.FieldRainfall, fields, rainfall, navigator)
        }
    }
    composable(
        AgroDestination.RainfallForm.route,
        arguments =
            listOf(
                navArgument(FIELD_ID_ARG) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
            ),
    ) { entry ->
        RainfallEntryDestination(fields, rainfall, navigator, entry.fieldId(), editId = null)
    }
    composable(
        AgroDestination.RainfallEdit.route,
        arguments = listOf(navArgument(RAINFALL_ID_ARG) { type = NavType.StringType }),
    ) { entry ->
        val id = entry.arguments?.getString(RAINFALL_ID_ARG)?.let(RainfallId::parse)
        if (id == null) {
            LaunchedEffect(Unit) { navigator.back(AgroDestination.RainfallEdit) }
        } else {
            RainfallEntryDestination(fields, rainfall, navigator, initialField = null, editId = id)
        }
    }
}

@Composable
private fun RainfallQueryDestination(
    entry: NavBackStackEntry,
    destination: AgroDestination,
    fields: FieldRepository,
    rainfall: RainfallRepository,
    navigator: AgroNavigator,
) {
    val saved by entry.savedStateHandle.getStateFlow(RAINFALL_SAVED_KEY, false).collectAsStateWithLifecycle()
    val model = viewModel { RainfallViewModel(fields, rainfall, createSavedStateHandle(), entry.fieldId()) }
    val back: (() -> Unit)? =
        if (destination == AgroDestination.FieldRainfall) {
            { navigator.back(destination) }
        } else {
            null
        }
    RainfallScreen(
        model,
        onBack = back,
        onAddField = { navigator.navigate(destination, AgroDestination.NewField) },
        onAddReading = { navigator.navigate(destination, newRainfallRoute(it)) },
        onEdit = { navigator.navigate(destination, editRainfallRoute(it)) },
        onDelete = rainfall::delete,
        savedNotice = saved,
        onSavedNoticeShown = { entry.savedStateHandle[RAINFALL_SAVED_KEY] = false },
    )
}

@Composable
private fun RainfallEntryDestination(
    fields: FieldRepository,
    rainfall: RainfallRepository,
    navigator: AgroNavigator,
    initialField: FieldId?,
    editId: RainfallId?,
) {
    val fieldOptions =
        remember(fields) {
            fields
                .fields()
                .map { list -> list.map { RainfallFieldOption(it.id, it.name.value) } }
                .catch { emit(emptyList()) }
        }
    val options by fieldOptions.collectAsStateWithLifecycle(initialValue = emptyList())
    val model = viewModel { RainfallFormViewModel(rainfall, createSavedStateHandle(), editId) }
    val destination = if (editId == null) AgroDestination.RainfallForm else AgroDestination.RainfallEdit
    RainfallFormScreen(
        model,
        options,
        initialField,
        onBack = { navigator.back(destination) },
        onSaved = { navigator.backWithRainfallSaved(destination) },
        onCorrect = {
            if (editId == null) {
                navigator.replace(destination, editRainfallRoute(it))
            } else {
                navigator.navigate(destination, editRainfallRoute(it))
            }
        },
    )
}

internal fun openFieldRainfall(
    navigator: AgroNavigator,
    fieldId: FieldId,
) {
    navigator.navigate(AgroDestination.FieldDetail, AgroDestination.FieldRainfall.withFieldId(fieldId))
}

private fun NavBackStackEntry.fieldId(): FieldId? = arguments?.getString(FIELD_ID_ARG)?.let(FieldId::parse)

internal fun newRainfallRoute(fieldId: FieldId?): String =
    fieldId?.let { AgroDestination.RainfallForm.withFieldId(it) }
        ?: AgroDestination.RainfallForm.route.substringBefore('?')

internal fun editRainfallRoute(id: RainfallId): String =
    AgroDestination.RainfallEdit.route.replace("{$RAINFALL_ID_ARG}", Uri.encode(id.value))
