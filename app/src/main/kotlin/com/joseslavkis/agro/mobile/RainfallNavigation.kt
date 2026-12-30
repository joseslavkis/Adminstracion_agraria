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

@Suppress("LongMethod") // Destination registration stays together with its route arguments and guards.
internal fun NavGraphBuilder.rainfallDestinations(
    fields: FieldRepository,
    rainfall: RainfallRepository,
    navigator: AgroNavigator,
) {
    composable(AgroDestination.Rainfall.route) { entry ->
        AgroDestinationPage(AgroDestination.Rainfall) {
            RainfallQueryDestination(entry, AgroDestination.Rainfall, fields, rainfall, navigator)
        }
    }
    composable(
        AgroDestination.FieldRainfall.route,
        arguments = listOf(navArgument(FIELD_ID_ARG) { type = NavType.StringType }),
    ) { entry ->
        if (entry.fieldId() == null) {
            LaunchedEffect(Unit) { navigator.back(AgroDestination.FieldRainfall) }
        } else {
            AgroDestinationPage(AgroDestination.FieldRainfall) {
                RainfallQueryDestination(entry, AgroDestination.FieldRainfall, fields, rainfall, navigator)
            }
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
        AgroDestinationPage(AgroDestination.RainfallForm) {
            RainfallEntryDestination(
                fields,
                rainfall,
                navigator,
                AgroDestination.RainfallForm,
                parseRainfallSelection(entry.arguments?.getString(FIELD_ID_ARG)),
                editId = null,
            )
        }
    }
    composable(
        AgroDestination.RainfallFormScope.route,
        arguments = listOf(navArgument(SELECTION_ARG) { type = NavType.StringType }),
    ) { entry ->
        AgroDestinationPage(AgroDestination.RainfallFormScope) {
            RainfallEntryDestination(
                fields,
                rainfall,
                navigator,
                AgroDestination.RainfallFormScope,
                parseRainfallScope(entry.arguments?.getString(SELECTION_ARG)),
                editId = null,
            )
        }
    }
    composable(
        AgroDestination.RainfallEdit.route,
        arguments = listOf(navArgument(RAINFALL_ID_ARG) { type = NavType.StringType }),
    ) { entry ->
        val id = entry.arguments?.getString(RAINFALL_ID_ARG)?.let(RainfallId::parse)
        if (id == null) {
            LaunchedEffect(Unit) { navigator.back(AgroDestination.RainfallEdit) }
        } else {
            AgroDestinationPage(AgroDestination.RainfallEdit) {
                RainfallEntryDestination(
                    fields,
                    rainfall,
                    navigator,
                    AgroDestination.RainfallEdit,
                    RainfallFieldFilter.AllFields,
                    editId = id,
                )
            }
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

@Suppress("LongParameterList") // Explicit destination, initial selection and edit target for one form entry.
@Composable
private fun RainfallEntryDestination(
    fields: FieldRepository,
    rainfall: RainfallRepository,
    navigator: AgroNavigator,
    destination: AgroDestination,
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

// `fieldId` keeps its legacy literal meaning on the original form route.
internal fun parseRainfallSelection(fieldId: String?): RainfallFieldFilter =
    fieldId?.let(FieldId::parse)?.let { RainfallFieldFilter.SelectedFields(setOf(it)) }
        ?: RainfallFieldFilter.AllFields

// Scope ids are URI-encoded inside a comma-separated path segment encoded again for the route.
internal fun parseRainfallScope(payload: String?): RainfallFieldFilter.SelectedFields {
    if (payload.isNullOrEmpty() || payload == EMPTY_SELECTION) {
        return RainfallFieldFilter.SelectedFields(emptySet())
    }
    val tokens = payload.split(',')
    val decoded =
        tokens.map { token ->
            try {
                val value = Uri.decode(token)
                if (Uri.encode(value) == token) FieldId.parse(value) else null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    val ids = if (decoded.any { it == null }) emptySet() else decoded.filterNotNull().toCollection(LinkedHashSet())
    val canonical = ids.size >= 2 && ids.size == tokens.size
    return RainfallFieldFilter.SelectedFields(if (canonical) ids else emptySet())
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
                AgroDestination.RainfallFormScope.route.replace("{$SELECTION_ARG}", Uri.encode(payload))
            }
        }
    }

internal fun newRainfallRoute(fieldId: FieldId?): String =
    fieldId?.let { AgroDestination.RainfallForm.withFieldId(it) }
        ?: AgroDestination.RainfallForm.route.substringBefore('?')

internal fun editRainfallRoute(id: RainfallId): String =
    AgroDestination.RainfallEdit.route.replace("{$RAINFALL_ID_ARG}", Uri.encode(id.value))

// Not a canonical encoded id token; it marks an explicitly empty selection argument.
private const val EMPTY_SELECTION = "%"
