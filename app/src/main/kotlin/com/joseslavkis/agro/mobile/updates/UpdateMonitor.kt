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

sealed interface UpdateCheckAttempt {
    data object Skipped : UpdateCheckAttempt

    data class Completed(
        val check: UpdateCheck,
        val persisted: Boolean = true,
    ) : UpdateCheckAttempt
}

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
        when (val attempt = attempt(automatic)) {
            UpdateCheckAttempt.Skipped -> null
            is UpdateCheckAttempt.Completed -> attempt.check
        }

    suspend fun attempt(automatic: Boolean): UpdateCheckAttempt =
        withContext(checkDispatcher) {
            val current = dependencies
            val service = current.service
            val installed = current.installed
            if (service == null || installed == null) {
                UpdateCheckAttempt.Skipped
            } else {
                val plan = preflight.withLock { if (active) CheckPlan.Skip else prepare(automatic, installed) }
                when (plan) {
                    CheckPlan.Skip -> UpdateCheckAttempt.Skipped
                    is CheckPlan.Completed -> UpdateCheckAttempt.Completed(plan.result, plan.persisted)
                    is CheckPlan.Execute -> execute(service, installed, plan)
                }
            }
        }

    suspend fun restore(): Boolean =
        withContext(checkDispatcher) {
            preflight.withLock {
                if (active) return@withLock true
                val installed = dependencies.installed ?: return@withLock true
                refreshCache(installed) != null || pendingWrite == null
            }
        }

    private fun prepare(
        automatic: Boolean,
        installed: InstalledVersion,
    ): CheckPlan {
        val refreshed = refreshCache(installed)
        val record =
            refreshed ?: pendingWrite?.let {
                return CheckPlan.Completed(reportWriteFailure(), persisted = false)
            } ?: store.read()
        val now = clock.instant()
        val retryAt = if (!automatic) UpdateCheckPolicy.rateLimitedUntil(record, now) else null
        return when {
            automatic && !UpdateCheckPolicy.automaticCheckAllowed(record, now) -> {
                if (refreshed == null) restoreCachedOffer(record, installed)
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

    private fun refreshCache(installed: InstalledVersion): UpdateCheckRecord? {
        val pending = pendingWrite
        if (pending == null && cacheRestored) return null
        cacheRestored = true
        val source = pending ?: store.read()
        val persisted = pending == null || persist(pending)
        return if (persisted) restoreCachedOffer(source, installed).takeIf { pendingWrite == null } else null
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
        publishOffer(updateNotice(valid, installed))
        return restored
    }

    private suspend fun execute(
        service: UpdateService,
        installed: InstalledVersion,
        plan: CheckPlan.Execute,
    ): UpdateCheckAttempt.Completed {
        val previous = _status.value
        _status.value = UpdateStatus.Checking
        val response =
            try {
                service.check(installed.app, UpdateChannel.STABLE)
            } catch (cancelled: CancellationException) {
                _status.value = previous
                active = false
                throw cancelled
            } catch (_: Exception) {
                UpdateCheck.Unavailable(ReleaseFailure.UNAVAILABLE)
            }
        val result = retainNewerOffer(response, plan.record.availableUpdate, installed.app)
        return try {
            val record = UpdateCheckPolicy.recordResult(plan.record, result, clock.instant(), plan.automatic)
            if (!persist(record)) {
                // A failed save cannot expose a new offer or leave a disproven offer visible.
                if (record.availableUpdate == null) publishOffer(null)
                return UpdateCheckAttempt.Completed(reportWriteFailure(), persisted = false)
            }
            val notice = updateNotice(record.availableUpdate?.validFor(installed.app), installed)
            _status.value = UpdateStatus.Checked(result)
            publishOffer(notice)
            UpdateCheckAttempt.Completed(result)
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
}

private fun retainNewerOffer(
    response: UpdateCheck,
    previousOffer: UpdateMetadata?,
    installed: InstalledApp,
): UpdateCheck {
    if (response !is UpdateCheck.Available) return response
    val newer = previousOffer?.validFor(installed)?.takeIf { it.versionCode > response.metadata.versionCode }
    return newer?.let { UpdateCheck.Available(it) } ?: response
}

private fun updateNotice(
    metadata: UpdateMetadata?,
    installed: InstalledVersion,
): UpdateNotice? = metadata?.let { UpdateNotice(installed.versionName, installed.app.versionCode, it) }

private sealed interface CheckPlan {
    data object Skip : CheckPlan

    data class Completed(
        val result: UpdateCheck,
        val persisted: Boolean = true,
    ) : CheckPlan

    data class Execute(
        val record: UpdateCheckRecord,
        val automatic: Boolean,
    ) : CheckPlan
}
