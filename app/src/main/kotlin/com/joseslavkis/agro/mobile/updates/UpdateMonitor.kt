package com.joseslavkis.agro.mobile.updates

import com.joseslavkis.agro.mobile.core.domain.updates.InstalledApp
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFailure
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateChannel
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheck
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheckPolicy
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheckRecord
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheckStore
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateMetadata
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateService
import com.joseslavkis.agro.mobile.core.domain.updates.validFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Clock

sealed interface UpdateStatus {
    data object Idle : UpdateStatus

    data object Checking : UpdateStatus

    data class Checked(
        val check: UpdateCheck,
    ) : UpdateStatus
}

data class UpdateNotice(
    val installedVersionName: String,
    val installedVersionCode: Long,
    val available: UpdateMetadata,
)

class UpdateMonitor internal constructor(
    private val dependenciesProvider: () -> UpdateDependencies,
    private val storeProvider: () -> UpdateCheckStore,
    private val checkDispatcher: CoroutineDispatcher,
    private val clock: Clock = Clock.systemUTC(),
) {
    constructor(
        dependencies: UpdateDependencies,
        store: UpdateCheckStore,
        clock: Clock = Clock.systemUTC(),
    ) : this({ dependencies }, { store }, dependencies.ioDispatcher, clock)

    private val dependencies: UpdateDependencies by lazy(dependenciesProvider)
    private val store: UpdateCheckStore by lazy(storeProvider)
    private val _status = MutableStateFlow<UpdateStatus>(UpdateStatus.Idle)
    val status: StateFlow<UpdateStatus> = _status.asStateFlow()
    private val preflight = Mutex()

    @Volatile
    private var active = false

    suspend fun check(automatic: Boolean): UpdateCheck? =
        withContext(checkDispatcher) {
            val current = dependencies
            val service = current.service
            val installed = current.installed?.app
            if (service == null || installed == null) {
                null
            } else {
                val plan = preflight.withLock { prepare(automatic, installed) }
                when (plan) {
                    CheckPlan.Skip -> null
                    is CheckPlan.Completed -> plan.result
                    is CheckPlan.Execute -> execute(service, installed, plan)
                }
            }
        }

    fun notice(status: UpdateStatus): UpdateNotice? =
        ((status as? UpdateStatus.Checked)?.check as? UpdateCheck.Available)?.metadata?.let { metadata ->
            dependencies.installed?.let { installed ->
                UpdateNotice(installed.versionName, installed.app.versionCode, metadata)
            }
        }

    private fun prepare(
        automatic: Boolean,
        installed: InstalledApp,
    ): CheckPlan {
        if (active) return CheckPlan.Skip
        val now = clock.instant()
        val record = store.read()
        val manualBlocked = !automatic && !UpdateCheckPolicy.manualCheckAllowed(record, now)
        val retryAt = if (manualBlocked) UpdateCheckPolicy.rateLimitedUntil(record, now) else null
        return when {
            automatic && !UpdateCheckPolicy.automaticCheckAllowed(record, now) -> {
                restoreCachedOffer(record, installed)
                CheckPlan.Skip
            }

            retryAt != null -> {
                val blocked = UpdateCheck.Unavailable(ReleaseFailure.RATE_LIMITED, retryAt)
                _status.value = UpdateStatus.Checked(blocked)
                CheckPlan.Completed(blocked)
            }

            else -> {
                val started =
                    if (automatic) {
                        UpdateCheckPolicy.recordAutomaticAttempt(record, now).also(store::write)
                    } else {
                        record
                    }
                active = true
                CheckPlan.Execute(started)
            }
        }
    }

    private fun restoreCachedOffer(
        record: UpdateCheckRecord,
        installed: InstalledApp,
    ) {
        val saved = record.availableUpdate ?: return
        val valid = saved.validFor(installed)
        if (valid == null) {
            store.write(record.copy(availableUpdate = null))
            _status.value = UpdateStatus.Checked(UpdateCheck.UpToDate)
        } else {
            _status.value = UpdateStatus.Checked(UpdateCheck.Available(valid))
        }
    }

    private suspend fun execute(
        service: UpdateService,
        installed: InstalledApp,
        plan: CheckPlan.Execute,
    ): UpdateCheck {
        val previous = _status.value
        _status.value = UpdateStatus.Checking
        val result =
            try {
                service.check(installed, UpdateChannel.STABLE)
            } catch (cancelled: CancellationException) {
                _status.value = previous
                active = false
                throw cancelled
            } catch (_: Exception) {
                UpdateCheck.Unavailable(ReleaseFailure.UNAVAILABLE)
            }
        store.write(UpdateCheckPolicy.recordResult(plan.record, result, clock.instant()))
        _status.value = UpdateStatus.Checked(result)
        active = false
        return result
    }
}

private sealed interface CheckPlan {
    data object Skip : CheckPlan

    data class Completed(
        val result: UpdateCheck,
    ) : CheckPlan

    data class Execute(
        val record: UpdateCheckRecord,
    ) : CheckPlan
}
