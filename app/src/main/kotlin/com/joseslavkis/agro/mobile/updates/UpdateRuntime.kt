package com.joseslavkis.agro.mobile.updates

import android.content.Context
import android.util.Log
import com.joseslavkis.agro.mobile.core.data.updates.SharedPreferencesUpdateCheckStore
import com.joseslavkis.agro.mobile.defaultUpdateDependencies
import com.joseslavkis.agro.mobile.notifications.AndroidNotificationPublisher
import com.joseslavkis.agro.mobile.notifications.ForegroundTracker
import com.joseslavkis.agro.mobile.notifications.NotificationPermissionManager
import com.joseslavkis.agro.mobile.notifications.NotificationPublisher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Clock

internal class UpdateRuntime(
    context: Context,
    private val foregroundTracker: ForegroundTracker,
    private val clock: Clock = Clock.systemUTC(),
    private val network: UpdateNetworkAvailability = AndroidUpdateNetworkAvailability(context),
    gateway: UpdateWorkGateway = WorkManagerUpdateWorkGateway(context),
    private val dependenciesProvider: (() -> UpdateDependencies)? = null,
) {
    private val appContext = context.applicationContext
    private val updateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val updateStore: SharedPreferencesUpdateCheckStore by lazy {
        SharedPreferencesUpdateCheckStore(appContext)
    }
    private val notificationPublisher: NotificationPublisher = AndroidNotificationPublisher(appContext)
    private val updateNotificationFactory = UpdateNotificationFactory(appContext)
    private val scheduler = UpdateScheduler(gateway, clock)
    val notificationPermissions: NotificationPermissionManager by lazy {
        NotificationPermissionManager(appContext)
    }

    val updateDependencies: UpdateDependencies by lazy {
        dependenciesProvider?.invoke() ?: defaultUpdateDependencies(appContext)
    }

    internal val updateAlerts: UpdateAlerts =
        UpdateAlerts(
            storeProvider = { updateStore },
            notifications = notificationPublisher,
            foreground = foregroundTracker.isForeground,
            notificationFactory = updateNotificationFactory,
            scope = updateScope,
        )

    val updateMonitor: UpdateMonitor by lazy {
        UpdateMonitor(
            dependenciesProvider = { updateDependencies },
            storeProvider = { updateStore },
            checkDispatcher = Dispatchers.IO,
            clock = clock,
            onOfferChanged = updateAlerts::onOfferChanged,
        )
    }

    private val automaticRunner =
        AutomaticUpdateRunner(
            monitor = updateMonitor,
            store = updateStore,
            network = network,
            scheduler = scheduler,
            clock = clock,
        )

    fun checkUpdatesOnOpen() {
        updateScope.launch {
            // Scheduling failures cannot block local field work.
            try {
                scheduler.ensurePeriodic()
                scheduler.checkOnOpen()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (
                @Suppress("TooGenericExceptionCaught")
                error: Exception,
            ) {
                Log.w(UPDATE_RUNTIME_LOG_TAG, "Could not schedule automatic update checks", error)
            }
            updateMonitor.restore()
        }
    }

    fun reconcileUpdateNotifications() {
        updateScope.launch {
            updateMonitor.restore()
            updateAlerts.reconcile()
        }
    }

    suspend fun runAutomaticCheck(): AutomaticUpdateOutcome = automaticRunner.run()

    fun areUpdateNotificationsAvailable(): Boolean = notificationPublisher.canPost(UPDATE_NOTIFICATION_CHANNEL_ID)

    fun createUpdatesViewModel(): UpdatesViewModel = UpdatesViewModel(updateDependencies, updateMonitor)
}

private const val UPDATE_RUNTIME_LOG_TAG = "AgroUpdates"
