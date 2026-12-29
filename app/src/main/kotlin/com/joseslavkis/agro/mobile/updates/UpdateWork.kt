package com.joseslavkis.agro.mobile.updates

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import com.joseslavkis.agro.mobile.AgroApplication
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheckPolicy
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheckStore
import kotlinx.coroutines.CancellationException
import java.time.Clock
import java.time.Duration
import java.time.Instant

internal const val UPDATE_PERIODIC_WORK_NAME = "agro-update-check-periodic"
private const val UPDATE_OPEN_WORK_NAME = "agro-update-check-open"
private const val UPDATE_RETRY_PREFIX = "agro-update-check-retry-"
private const val MAX_RETRY_DELAY_HOURS = 6L
private val MAX_RETRY_SCHEDULE_DELAY: Duration = Duration.ofHours(MAX_RETRY_DELAY_HOURS)
internal const val UPDATE_WORK_TAG = "AgroUpdateWorker"
private const val WORKER_LOG_TAG = "AgroUpdateWorker"

internal fun interface UpdateNetworkAvailability {
    fun hasValidatedInternet(): Boolean
}

internal class AndroidUpdateNetworkAvailability(
    context: Context,
) : UpdateNetworkAvailability {
    private val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)

    override fun hasValidatedInternet(): Boolean {
        val capabilities =
            connectivity?.let { manager -> manager.activeNetwork?.let(manager::getNetworkCapabilities) }
        return capabilities != null &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}

internal interface UpdateWorkGateway {
    suspend fun enqueuePeriodic(
        name: String,
        policy: ExistingPeriodicWorkPolicy,
        interval: Duration,
        initialDelay: Duration,
    )

    suspend fun enqueueUnique(
        name: String,
        policy: ExistingWorkPolicy,
        initialDelay: Duration,
    )
}

internal class WorkManagerUpdateWorkGateway(
    context: Context,
) : UpdateWorkGateway {
    private val appContext = context.applicationContext
    private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    private val workManager: WorkManager
        get() = WorkManager.getInstance(appContext)

    override suspend fun enqueuePeriodic(
        name: String,
        policy: ExistingPeriodicWorkPolicy,
        interval: Duration,
        initialDelay: Duration,
    ) {
        val request =
            PeriodicWorkRequestBuilder<UpdateWorker>(interval)
                .setInitialDelay(initialDelay)
                .setConstraints(constraints)
                .addTag(UPDATE_WORK_TAG)
                .build()
        workManager.enqueueUniquePeriodicWork(name, policy, request).await()
    }

    override suspend fun enqueueUnique(
        name: String,
        policy: ExistingWorkPolicy,
        initialDelay: Duration,
    ) {
        val request =
            OneTimeWorkRequestBuilder<UpdateWorker>()
                .setInitialDelay(initialDelay.coerceAtLeast(Duration.ZERO))
                .setConstraints(constraints)
                .addTag(UPDATE_WORK_TAG)
                .build()
        workManager.enqueueUniqueWork(name, policy, request).await()
    }
}

internal class UpdateScheduler(
    private val gateway: UpdateWorkGateway,
    private val clock: Clock,
) {
    suspend fun ensurePeriodic() {
        gateway.enqueuePeriodic(
            name = UPDATE_PERIODIC_WORK_NAME,
            policy = ExistingPeriodicWorkPolicy.KEEP,
            interval = UpdateCheckPolicy.automaticInterval,
            initialDelay = UpdateCheckPolicy.automaticInterval,
        )
    }

    suspend fun checkOnOpen() {
        gateway.enqueueUnique(UPDATE_OPEN_WORK_NAME, ExistingWorkPolicy.KEEP, Duration.ZERO)
    }

    suspend fun scheduleRetry(at: Instant) {
        val delay = Duration.between(clock.instant(), at).coerceIn(Duration.ZERO, MAX_RETRY_SCHEDULE_DELAY)
        gateway.enqueueUnique(updateRetryWorkName(at), ExistingWorkPolicy.KEEP, delay)
    }
}

internal fun updateRetryWorkName(at: Instant): String = "$UPDATE_RETRY_PREFIX${at.toEpochMilli()}"

internal enum class AutomaticUpdateOutcome {
    Done,
    NeedsConnectivity,
    PersistenceFailed,
}

internal class AutomaticUpdateRunner(
    private val monitor: UpdateMonitor,
    private val store: UpdateCheckStore,
    private val network: UpdateNetworkAvailability,
    private val scheduler: UpdateScheduler,
    private val clock: Clock,
) {
    suspend fun run(): AutomaticUpdateOutcome =
        when {
            !monitor.restore() -> {
                AutomaticUpdateOutcome.PersistenceFailed
            }

            !network.hasValidatedInternet() -> {
                AutomaticUpdateOutcome.NeedsConnectivity
            }

            else -> {
                val attempt = monitor.attempt(automatic = true)
                if (attempt is UpdateCheckAttempt.Completed && !attempt.persisted) {
                    AutomaticUpdateOutcome.PersistenceFailed
                } else {
                    scheduleNextWait()
                    AutomaticUpdateOutcome.Done
                }
            }
        }

    private suspend fun scheduleNextWait() {
        val record = store.read()
        val now = clock.instant()
        val waitUntil =
            listOfNotNull(
                UpdateCheckPolicy.rateLimitedUntil(record, now),
                record.automaticRetryAt?.takeIf { it.isAfter(now) },
            ).maxOrNull()
        if (waitUntil != null) scheduler.scheduleRetry(waitUntil)
    }
}

class UpdateWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): ListenableWorker.Result {
        val runtime = (applicationContext as? AgroApplication)?.updateRuntime ?: return Result.failure()
        // Gateway failures must remain a WorkManager retry, not crash a local-first app.
        return try {
            when (runtime.runAutomaticCheck()) {
                AutomaticUpdateOutcome.Done -> Result.success()
                AutomaticUpdateOutcome.NeedsConnectivity, AutomaticUpdateOutcome.PersistenceFailed -> Result.retry()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (
            @Suppress("TooGenericExceptionCaught")
            error: Exception,
        ) {
            Log.w(WORKER_LOG_TAG, "Automatic update check failed", error)
            Result.retry()
        }
    }
}
