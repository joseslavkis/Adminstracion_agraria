@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile

import android.net.Uri
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.fields.FieldDetailScreen
import com.joseslavkis.agro.mobile.fields.FieldDetailViewModel
import com.joseslavkis.agro.mobile.fields.FieldFormScreen
import com.joseslavkis.agro.mobile.fields.FieldFormViewModel
import com.joseslavkis.agro.mobile.fields.FieldsScreen
import com.joseslavkis.agro.mobile.fields.FieldsViewModel
import com.joseslavkis.agro.mobile.home.HomeScreen
import com.joseslavkis.agro.mobile.home.HomeViewModel
import com.joseslavkis.agro.mobile.updates.UpdatesScreen
import com.joseslavkis.agro.mobile.updates.UpdatesViewModel

private const val FIELD_ID_ARG = "fieldId"

enum class AgroDestination(
    val route: String,
) {
    Inicio("inicio"),
    Fields("campos"),
    NewField("nuevo-campo"),
    FieldDetail("campos/{$FIELD_ID_ARG}"),
    EditField("campos/{$FIELD_ID_ARG}/editar"),
    Updates("actualizaciones"),
    ;

    fun withFieldId(id: FieldId): String = route.replace("{$FIELD_ID_ARG}", Uri.encode(id.value))
}

@Composable
fun AgroApp(
    repository: FieldRepository,
    createUpdates: () -> UpdatesViewModel,
) {
    val navController = rememberNavController()
    val openNewField = { navController.navigate(AgroDestination.NewField.route) { launchSingleTop = true } }
    val openFields = { navController.navigate(AgroDestination.Fields.route) { launchSingleTop = true } }
    val openFieldDetail = { id: FieldId ->
        navController.navigate(AgroDestination.FieldDetail.withFieldId(id)) { launchSingleTop = true }
    }
    val openEditField = { id: FieldId ->
        navController.navigate(AgroDestination.EditField.withFieldId(id)) { launchSingleTop = true }
    }
    val goBack: () -> Unit = { navController.popBackStack() }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        NavHost(
            navController,
            AgroDestination.Inicio.route,
            Modifier.fillMaxSize().padding(innerPadding),
        ) {
            composable(AgroDestination.Inicio.route) {
                HomeScreen(
                    viewModel { HomeViewModel(repository) },
                    openNewField,
                    openFields,
                    onOpenUpdates = {
                        navController.navigate(AgroDestination.Updates.route) { launchSingleTop = true }
                    },
                )
            }
            composable(AgroDestination.Updates.route) {
                UpdatesScreen(viewModel { createUpdates() }, goBack)
            }
            composable(AgroDestination.Fields.route) {
                FieldsScreen(viewModel { FieldsViewModel(repository) }, goBack, openNewField, openFieldDetail)
            }
            composable(AgroDestination.NewField.route) {
                FieldFormScreen(
                    stringResource(R.string.new_field_title),
                    viewModel { FieldFormViewModel(repository, createSavedStateHandle()) },
                    goBack,
                )
            }
            fieldDestinations(repository, goBack, openEditField)
        }
    }
}

private fun NavGraphBuilder.fieldDestinations(
    repository: FieldRepository,
    goBack: () -> Unit,
    onEdit: (FieldId) -> Unit,
) {
    composable(
        AgroDestination.FieldDetail.route,
        arguments = listOf(navArgument(FIELD_ID_ARG) { type = NavType.StringType }),
    ) { entry ->
        val fieldId = entry.arguments?.getString(FIELD_ID_ARG)?.let(FieldId::parse)
        if (fieldId == null) {
            LaunchedEffect(Unit) { goBack() }
        } else {
            FieldDetailScreen(
                viewModel { FieldDetailViewModel(repository, fieldId) },
                goBack,
                onEdit = { onEdit(fieldId) },
            )
        }
    }
    composable(
        AgroDestination.EditField.route,
        arguments = listOf(navArgument(FIELD_ID_ARG) { type = NavType.StringType }),
    ) { entry ->
        val fieldId = entry.arguments?.getString(FIELD_ID_ARG)?.let(FieldId::parse)
        if (fieldId == null) {
            LaunchedEffect(Unit) { goBack() }
        } else {
            FieldFormScreen(
                stringResource(R.string.edit_field_title),
                viewModel { FieldFormViewModel(repository, createSavedStateHandle(), fieldId) },
                goBack,
            )
        }
    }
}
