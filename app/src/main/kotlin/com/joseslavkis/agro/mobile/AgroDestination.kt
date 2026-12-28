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
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.joseslavkis.agro.mobile.home.HomeScreen

sealed interface AgroDestination {
    val route: String

    data object Inicio : AgroDestination {
        override val route: String = "inicio"
    }
}

@Composable
fun AgroApp() {
    val navController = rememberNavController()
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = AgroDestination.Inicio.route,
            modifier = Modifier.fillMaxSize().padding(innerPadding),
        ) {
            composable(AgroDestination.Inicio.route) {
                HomeScreen()
            }
        }
    }
}
