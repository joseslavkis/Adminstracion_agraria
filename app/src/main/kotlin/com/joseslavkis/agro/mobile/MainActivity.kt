package com.joseslavkis.agro.mobile

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import com.joseslavkis.agro.mobile.updates.OpenUpdatesIntentGate
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private val openUpdatesRequests = MutableStateFlow(0)
    private val openUpdatesGate = OpenUpdatesIntentGate()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openUpdatesGate.restore(savedInstanceState?.getString(KEY_HANDLED_OPEN_UPDATES_TOKEN))
        if (openUpdatesGate.consume(intent)) {
            openUpdatesRequests.value += 1
        }
        val transparentBars = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = transparentBars, navigationBarStyle = transparentBars)
        val container = (application as AgroApplication).container
        setContent {
            AgroTheme {
                AgroApp(
                    container.fieldRepository,
                    container::createUpdatesViewModel,
                    container.updateMonitor,
                    openUpdatesRequests,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        (application as AgroApplication).container.checkUpdatesOnOpen()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (openUpdatesGate.consume(intent)) {
            openUpdatesRequests.value += 1
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        openUpdatesGate.savedToken()?.let { outState.putString(KEY_HANDLED_OPEN_UPDATES_TOKEN, it) }
    }

    private companion object {
        const val KEY_HANDLED_OPEN_UPDATES_TOKEN = "main.handledOpenUpdatesToken"
    }
}
