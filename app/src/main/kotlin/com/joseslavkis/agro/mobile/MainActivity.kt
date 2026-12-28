package com.joseslavkis.agro.mobile

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val transparentBars = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = transparentBars, navigationBarStyle = transparentBars)
        val container = (application as AgroApplication).container
        setContent {
            AgroTheme {
                AgroApp(container.fieldRepository, container::createUpdatesViewModel, container.updateMonitor)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        (application as AgroApplication).container.checkUpdatesOnOpen()
    }
}
