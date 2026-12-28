@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.fields.FieldFormViewModel
import com.joseslavkis.agro.mobile.fields.FieldsScreen
import com.joseslavkis.agro.mobile.fields.FieldsViewModel
import com.joseslavkis.agro.mobile.fields.NewFieldScreen
import com.joseslavkis.agro.mobile.home.HomeScreen
import com.joseslavkis.agro.mobile.home.HomeViewModel

enum class AgroDestination(
    val route: String,
) {
    Inicio("inicio"),
    Fields("campos"),
    NewField("nuevo-campo"),
}

@Composable
fun AgroApp(repository: FieldRepository) {
    val navController = rememberNavController()
    val openNewField = { navController.navigate(AgroDestination.NewField.route) { launchSingleTop = true } }
    val openFields = { navController.navigate(AgroDestination.Fields.route) { launchSingleTop = true } }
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
                HomeScreen(viewModel { HomeViewModel(repository) }, openNewField, openFields)
            }
            composable(AgroDestination.Fields.route) {
                FieldsScreen(viewModel { FieldsViewModel(repository) }, goBack, openNewField)
            }
            composable(AgroDestination.NewField.route) {
                NewFieldScreen(viewModel { FieldFormViewModel(repository) }, goBack)
            }
        }
    }
}
