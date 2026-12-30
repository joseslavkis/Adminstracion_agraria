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
import com.joseslavkis.agro.mobile.rainfall.RainfallFieldFilter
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
                navArgument(SELECTION_ARG) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
            ),
    ) { entry ->
        RainfallEntryDestination(
            fields,
            rainfall,
            navigator,
            parseRainfallSelection(
                entry.arguments?.getString(FIELD_ID_ARG),
                entry.arguments?.getString(SELECTION_ARG),
            ),
            editId = null,
        )
    }
    composable(
        AgroDestination.RainfallEdit.route,
        arguments = listOf(navArgument(RAINFALL_ID_ARG) { type = NavType.StringType }),
    ) { entry ->
        val id = entry.arguments?.getString(RAINFALL_ID_ARG)?.let(RainfallId::parse)
        if (id == null) {
            LaunchedEffect(Unit) { navigator.back(AgroDestination.RainfallEdit) }
        } else {
            RainfallEntryDestination(
                fields,
                rainfall,
                navigator,
                RainfallFieldFilter.AllFields,
                editId = id,
            )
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
    initialSelection: RainfallFieldFilter,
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
    val model =
        viewModel {
            RainfallFormViewModel(
                rainfall,
                createSavedStateHandle(),
                editId,
                initialSelection = initialSelection,
            )
        }
    val destination = if (editId == null) AgroDestination.RainfallForm else AgroDestination.RainfallEdit
    RainfallFormScreen(
        model,
        options,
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

// `fieldId` keeps its legacy literal meaning; `selection` is a dedicated form-only set argument.
internal fun parseRainfallSelection(
    fieldId: String?,
    selection: String?,
): RainfallFieldFilter =
    if (selection != null) {
        decodeSelection(selection)
    } else {
        fieldId?.let(FieldId::parse)?.let { RainfallFieldFilter.SelectedFields(setOf(it)) }
            ?: RainfallFieldFilter.AllFields
    }

// Ids are URI-encoded inside a comma-separated list, then the query value is encoded again.
private fun decodeSelection(payload: String): RainfallFieldFilter.SelectedFields {
    if (payload.isEmpty() || payload == EMPTY_SELECTION) {
        return RainfallFieldFilter.SelectedFields(emptySet())
    }
    val ids =
        payload
            .split(',')
            .map { token ->
                try {
                    val decoded = Uri.decode(token)
                    if (Uri.encode(decoded) == token) FieldId.parse(decoded) else null
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
    val selected =
        if (ids.any { it == null }) {
            emptySet()
        } else {
            ids.filterNotNull().toCollection(LinkedHashSet())
        }
    return RainfallFieldFilter.SelectedFields(selected)
}

internal fun newRainfallRoute(selection: RainfallFieldFilter): String =
    when (selection) {
        RainfallFieldFilter.AllFields -> {
            AgroDestination.RainfallForm.route.substringBefore('?')
        }

        is RainfallFieldFilter.SelectedFields -> {
            if (selection.fieldIds.size == 1) {
                AgroDestination.RainfallForm.withFieldId(selection.fieldIds.single())
            } else {
                val payload =
                    if (selection.fieldIds.isEmpty()) {
                        EMPTY_SELECTION
                    } else {
                        selection.fieldIds
                            .map { it.value }
                            .sorted()
                            .joinToString(",") { Uri.encode(it) }
                    }
                "${AgroDestination.RainfallForm.route.substringBefore('?')}?$SELECTION_ARG=${Uri.encode(payload)}"
            }
        }
    }

internal fun newRainfallRoute(fieldId: FieldId?): String =
    if (fieldId == null) {
        AgroDestination.RainfallForm.route.substringBefore('?')
    } else {
        AgroDestination.RainfallForm.withFieldId(fieldId)
    }

internal fun editRainfallRoute(id: RainfallId): String =
    AgroDestination.RainfallEdit.route.replace("{$RAINFALL_ID_ARG}", Uri.encode(id.value))

// Not a canonical encoded id token; it marks an explicitly empty selection argument.
private const val EMPTY_SELECTION = "%"
