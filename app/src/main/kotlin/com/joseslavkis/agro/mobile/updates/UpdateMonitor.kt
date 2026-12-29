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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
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
    private val onOfferChanged: (UpdateNotice?) -> Unit = {},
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
    private val preflight = Mutex()
    private var pendingWrite: UpdateCheckRecord? = null
    private var cacheRestored = false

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
                val plan = preflight.withLock { if (active) CheckPlan.Skip else prepare(automatic, installed) }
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
        val pending = pendingWrite
        if (pending != null && !persist(pending)) {
            return CheckPlan.Completed(reportWriteFailure())
        }
        val now = clock.instant()
        // Reconcile a recovered write (including invalidation) before any cancellable request.
        val saved = pending ?: store.read()
        val restore = !cacheRestored || pending != null
        val record = if (restore) restoreCachedOffer(saved, installed) else saved
        cacheRestored = true
        val retryAt = if (!automatic) UpdateCheckPolicy.rateLimitedUntil(record, now) else null
        return when {
            pendingWrite != null -> {
                CheckPlan.Completed(reportWriteFailure())
            }

            automatic && !UpdateCheckPolicy.automaticCheckAllowed(record, now) -> {
                if (!restore) restoreCachedOffer(record, installed)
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
    ): UpdateCheckRecord {
        val saved = record.availableUpdate
        val valid = saved?.validFor(installed.app)
        val restored =
            if (saved != null && valid == null) {
                record.copy(availableUpdate = null).also { persist(it) }
            } else {
                record
            }
        if (saved != null) {
            _status.value = UpdateStatus.Checked(valid?.let { UpdateCheck.Available(it) } ?: UpdateCheck.UpToDate)
        }
        publishOffer(noticeFor(valid, installed))
        return restored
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
            if (!persist(record)) {
                // A failed save cannot expose a new offer or leave a disproven offer visible.
                if (record.availableUpdate == null) publishOffer(null)
                return reportWriteFailure()
            }
            val notice = noticeFor(record.availableUpdate?.validFor(installed.app), installed)
            _status.value = UpdateStatus.Checked(result)
            publishOffer(notice)
            result
        } finally {
            active = false
        }
    }

    private fun persist(record: UpdateCheckRecord): Boolean =
        try {
            store.write(record)
            pendingWrite = null
            true
        } catch (_: IOException) {
            // Retain the record, not another request; the next check retries the write first.
            pendingWrite = record
            false
        }

    private fun reportWriteFailure(): UpdateCheck {
        val failure = UpdateCheck.Unavailable(ReleaseFailure.UNAVAILABLE)
        _status.value = UpdateStatus.Checked(failure)
        return failure
    }

    private fun publishOffer(offer: UpdateNotice?) {
        _notice.value = offer
        onOfferChanged(offer)
    }

    private fun noticeFor(
        metadata: UpdateMetadata?,
        installed: InstalledVersion,
    ): UpdateNotice? {
        if (metadata == null) return null
        return UpdateNotice(installed.versionName, installed.app.versionCode, metadata)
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
