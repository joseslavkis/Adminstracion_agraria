package com.joseslavkis.agro.mobile.updates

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
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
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

data class UpdateOutcome(
    val result: UpdateCheck,
    val notice: UpdateNotice?,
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
    private val _notice = MutableStateFlow<UpdateNotice?>(null)
    val notice: StateFlow<UpdateNotice?> = _notice.asStateFlow()
    private val _outcomes = MutableSharedFlow<UpdateOutcome>(replay = 1, extraBufferCapacity = OUTCOME_BUFFER)
    val outcomes: SharedFlow<UpdateOutcome> = _outcomes.asSharedFlow()
    private val preflight = Mutex()

    @Volatile
    private var active = false

    suspend fun check(automatic: Boolean): UpdateCheck? =
        withContext(checkDispatcher) {
            val current = dependencies
            val service = current.service
            val installed = current.installed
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

    private fun prepare(
        automatic: Boolean,
        installed: InstalledVersion,
    ): CheckPlan {
        if (active) return CheckPlan.Skip
        val now = clock.instant()
        val record = store.read()
        val retryAt = if (!automatic) UpdateCheckPolicy.rateLimitedUntil(record, now) else null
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
                active = true
                CheckPlan.Execute(record, automatic)
            }
        }
    }

    private fun restoreCachedOffer(
        record: UpdateCheckRecord,
        installed: InstalledVersion,
    ) {
        val saved = record.availableUpdate ?: return
        val valid = saved.validFor(installed.app)
        if (valid == null) {
            store.write(record.copy(availableUpdate = null))
            _status.value = UpdateStatus.Checked(UpdateCheck.UpToDate)
            _notice.value = null
        } else {
            _status.value = UpdateStatus.Checked(UpdateCheck.Available(valid))
            _notice.value = UpdateNotice(installed.versionName, installed.app.versionCode, valid)
        }
    }

    private suspend fun execute(
        service: UpdateService,
        installed: InstalledVersion,
        plan: CheckPlan.Execute,
    ): UpdateCheck {
        val previous = _status.value
        _status.value = UpdateStatus.Checking
        val result =
            try {
                service.check(installed.app, UpdateChannel.STABLE)
            } catch (cancelled: CancellationException) {
                _status.value = previous
                active = false
                throw cancelled
            } catch (_: Exception) {
                UpdateCheck.Unavailable(ReleaseFailure.UNAVAILABLE)
            }
        return try {
            val record = UpdateCheckPolicy.recordResult(plan.record, result, clock.instant(), plan.automatic)
            store.write(record)
            val notice = noticeFor(record.availableUpdate?.validFor(installed.app), installed)
            _notice.value = notice
            _status.value = UpdateStatus.Checked(result)
            _outcomes.tryEmit(UpdateOutcome(result, notice))
            result
        } finally {
            active = false
        }
    }

    private fun noticeFor(
        metadata: UpdateMetadata?,
        installed: InstalledVersion,
    ): UpdateNotice? {
        if (metadata == null) return null
        return UpdateNotice(installed.versionName, installed.app.versionCode, metadata)
    }

    private companion object {
        const val OUTCOME_BUFFER = 8
    }
}

private sealed interface CheckPlan {
    data object Skip : CheckPlan

    data class Completed(
        val result: UpdateCheck,
    ) : CheckPlan

    data class Execute(
        val record: UpdateCheckRecord,
        val automatic: Boolean,
    ) : CheckPlan
}
