package com.joseslavkis.agro.mobile

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import com.joseslavkis.agro.mobile.updates.NotificationOptInState
import com.joseslavkis.agro.mobile.updates.OpenUpdatesIntentGate
import com.joseslavkis.agro.mobile.updates.UpdateNoticeUi
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private val openUpdatesRequests = MutableStateFlow(0)
    private val openUpdatesGate = OpenUpdatesIntentGate()
    private val notificationPermissionGranted = MutableStateFlow(false)
    private val notificationsAvailable = MutableStateFlow(false)
    private lateinit var container: AgroContainer
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            refreshNotificationState()
            if (::container.isInitialized) container.reconcileUpdateNotifications()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openUpdatesGate.restore(savedInstanceState?.getString(KEY_HANDLED_OPEN_UPDATES_TOKEN))
        if (openUpdatesGate.consume(intent)) {
            openUpdatesRequests.value += 1
        }
        val transparentBars = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = transparentBars, navigationBarStyle = transparentBars)
        container = (application as AgroApplication).container
        refreshNotificationState()
        setContent {
            val permissionRequested by container.notificationPermissions.requested.collectAsStateWithLifecycle()
            val permissionGranted by notificationPermissionGranted.collectAsStateWithLifecycle()
            val canPostNotifications by notificationsAvailable.collectAsStateWithLifecycle()
            val canRequestPermission = !permissionGranted && !permissionRequested
            val requestPermission =
                if (canRequestPermission) {
                    {
                        container.notificationPermissions.markRequested()
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                } else {
                    null
                }
            val noticeUi =
                UpdateNoticeUi(
                    notice = container.updateAlerts.notice,
                    onDismiss = container.updateAlerts::dismiss,
                )
            val notificationOptIn =
                NotificationOptInState(
                    notificationsAvailable = canPostNotifications,
                    permissionRequested = permissionRequested,
                    onRequestPermission = requestPermission,
                    onOpenSettings = ::openNotificationSettingsScreen,
                )
            AgroTheme {
                AgroApp(
                    repository = container.fieldRepository,
                    sectorRepository = container.sectorRepository,
                    rainfallRepository = container.rainfallRepository,
                    livestockRepository = container.livestockRepository,
                    createUpdates = container::createUpdatesViewModel,
                    noticeUi = noticeUi,
                    notificationOptIn = notificationOptIn,
                    openUpdatesRequests = openUpdatesRequests,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        (application as AgroApplication).container.checkUpdatesOnOpen()
    }

    override fun onResume() {
        super.onResume()
        refreshNotificationState()
        container.reconcileUpdateNotifications()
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

    private fun refreshNotificationState() {
        if (!::container.isInitialized) return
        notificationPermissionGranted.value = container.notificationPermissions.isGranted()
        notificationsAvailable.value = container.areUpdateNotificationsAvailable()
    }

    private fun openNotificationSettingsScreen() {
        startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
        )
    }

    private companion object {
        const val KEY_HANDLED_OPEN_UPDATES_TOKEN = "main.handledOpenUpdatesToken"
    }
}
