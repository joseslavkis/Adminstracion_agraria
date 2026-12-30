package com.joseslavkis.agro.mobile.updates

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.core.data.updates.GitHubReleaseSource
import com.joseslavkis.agro.mobile.core.domain.updates.DownloadedUpdate
import com.joseslavkis.agro.mobile.core.domain.updates.InstalledApp
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFailure
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateChannel
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheck
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloadFailure
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloadResult
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloader
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateMetadata
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

data class InstalledVersion(
    val versionName: String,
    val app: InstalledApp,
)

data class UpdateDependencies(
    val installed: InstalledVersion?,
    val service: UpdateService?,
    val downloader: UpdateDownloader,
    val installer: UpdateInstaller,
    val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
)

sealed interface UpdatePhase {
    data object Idle : UpdatePhase

    data object Checking : UpdatePhase

    data object UpToDate : UpdatePhase

    data class Available(
        val metadata: UpdateMetadata,
    ) : UpdatePhase

    data class Incompatible(
        val minSdk: Int,
    ) : UpdatePhase

    data object InvalidRelease : UpdatePhase

    data class CheckFailed(
        val reason: ReleaseFailure,
    ) : UpdatePhase

    data class Downloading(
        val metadata: UpdateMetadata,
        val downloadedBytes: Long,
    ) : UpdatePhase

    data class Verifying(
        val metadata: UpdateMetadata,
    ) : UpdatePhase

    data class DownloadFailed(
        val metadata: UpdateMetadata,
        val reason: UpdateDownloadFailure?,
    ) : UpdatePhase

    data class DownloadCancelled(
        val metadata: UpdateMetadata,
    ) : UpdatePhase

    data class Downloaded(
        val update: DownloadedUpdate,
    ) : UpdatePhase
}

data class UpdatesUiState(
    val installed: InstalledVersion?,
    val configured: Boolean,
    val phase: UpdatePhase = UpdatePhase.Idle,
    val install: InstallState = InstallState.Idle,
    val confirmation: Intent? = null,
)

class UpdatesViewModel(
    private val dependencies: UpdateDependencies,
    private val monitor: UpdateMonitor? = null,
) : ViewModel() {
    private val initialInstall = dependencies.installer.state.value
    private val _uiState =
        MutableStateFlow(
            UpdatesUiState(
                installed = dependencies.installed,
                configured = dependencies.service != null,
                phase = monitor?.let { phaseFor(it.status.value, it.notice.value) } ?: UpdatePhase.Idle,
                install = if (initialInstall.isOngoing()) initialInstall else InstallState.Idle,
            ),
        )
    val uiState: StateFlow<UpdatesUiState> = _uiState.asStateFlow()
    private var job: Job? = null
    private var observeInstall = initialInstall.isOngoing()

    @Volatile
    private var downloadAttempt = 0L

    private val installInProgress = AtomicBoolean(false)

    init {
        viewModelScope.launch {
            dependencies.installer.state.collect { state ->
                if (observeInstall || state.isOngoing()) {
                    observeInstall = true
                    _uiState.applyInstallState(state)
                }
            }
        }
        monitor?.let { shared ->
            viewModelScope.launch {
                shared.status.collect { status ->
                    val phase = phaseFor(status, shared.notice.value)
                    _uiState.update { state ->
                        if (state.phase.isCheckPhase()) state.copy(phase = phase) else state
                    }
                }
            }
        }
    }

    fun check() {
        val service = dependencies.service
        val installed = dependencies.installed?.app
        if (service == null || installed == null) return
        if (_uiState.value.isBusyForCheck() || job?.isActive == true) return
        _uiState.update { it.copy(phase = UpdatePhase.Checking) }
        job =
            viewModelScope.launch {
                val result =
                    if (monitor != null) {
                        monitor.check(automatic = false)
                    } else {
                        checkDirect(service, installed)
                    }
                ensureActive()
                if (result != null) {
                    val phase = phaseFor(UpdateStatus.Checked(result), monitor?.notice?.value)
                    _uiState.update { state ->
                        if (state.phase == UpdatePhase.Checking) state.copy(phase = phase) else state
                    }
                }
            }
    }

    fun download() {
        val metadata =
            when (val phase = _uiState.value.phase) {
                is UpdatePhase.Available -> phase.metadata
                is UpdatePhase.DownloadFailed -> phase.metadata
                is UpdatePhase.DownloadCancelled -> phase.metadata
                else -> return
            }
        if (job?.isActive == true) return
        val attempt = ++downloadAttempt
        _uiState.update { it.copy(phase = UpdatePhase.Downloading(metadata, 0)) }
        job =
            viewModelScope.launch {
                val result =
                    try {
                        dependencies.downloader.download(metadata) { bytes ->
                            updateProgress(attempt, metadata, bytes)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                ensureActive()
                applyDownload(attempt, metadata, result)
            }
    }

    fun cancelDownload() {
        val metadata =
            when (val phase = _uiState.value.phase) {
                is UpdatePhase.Downloading -> phase.metadata
                is UpdatePhase.Verifying -> phase.metadata
                else -> return
            }
        downloadAttempt++
        job?.cancel()
        job = null
        _uiState.update { state ->
            val sameTransfer =
                when (val phase = state.phase) {
                    is UpdatePhase.Downloading -> phase.metadata == metadata
                    is UpdatePhase.Verifying -> phase.metadata == metadata
                    else -> false
                }
            if (sameTransfer) {
                state.copy(phase = UpdatePhase.DownloadCancelled(metadata))
            } else {
                state
            }
        }
    }

    suspend fun install() {
        val update = (_uiState.value.phase as? UpdatePhase.Downloaded)?.update
        val installed = dependencies.installed?.app
        if (update == null || installed == null) return
        val shared = dependencies.installer.state.value
        val busy = shared.isOngoing() || _uiState.value.install.isOngoing()
        if (busy || !installInProgress.compareAndSet(false, true)) return
        observeInstall = true
        try {
            withContext(dependencies.ioDispatcher) {
                dependencies.installer.install(update, installed)
            }
            _uiState.applyInstallState(dependencies.installer.state.value)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            _uiState.applyInstallState(InstallState.Failed(InstallFailure.UNKNOWN))
        } finally {
            installInProgress.set(false)
        }
    }

    fun confirmationLaunched(intent: Intent) {
        _uiState.update { state ->
            if (state.confirmation === intent) state.copy(confirmation = null) else state
        }
    }

    fun refreshInstallPermission() {
        val installer = dependencies.installer
        if (_uiState.value.install == InstallState.PermissionRequired && installer.canRequestPackageInstalls) {
            _uiState.update { it.copy(install = InstallState.Idle) }
        }
    }

    fun permissionSettingsIntent(): Intent = dependencies.installer.permissionSettingsIntent()

    override fun onCleared() {
        downloadAttempt++
        job?.cancel()
        val downloaded = (_uiState.value.phase as? UpdatePhase.Downloaded)?.update
        val shared = dependencies.installer.state.value
        val installing = installInProgress.get() || shared.isOngoing()
        val busy = installing || _uiState.value.install.isOngoing()
        if (downloaded == null || busy) return
        dependencies.downloader.discard(downloaded)
    }

    private fun updateProgress(
        attempt: Long,
        metadata: UpdateMetadata,
        bytes: Long,
    ) {
        _uiState.update { state ->
            val phase = state.phase
            if (attempt == downloadAttempt && phase is UpdatePhase.Downloading && phase.metadata == metadata) {
                val total = metadata.sizeBytes
                val bounded = if (total > 0) bytes.coerceIn(0, total) else bytes.coerceAtLeast(0)
                val downloaded = maxOf(phase.downloadedBytes, bounded)
                if (total > 0 && downloaded >= total) {
                    state.copy(phase = UpdatePhase.Verifying(metadata))
                } else {
                    state.copy(phase = phase.copy(downloadedBytes = downloaded))
                }
            } else {
                state
            }
        }
    }

    private fun applyDownload(
        attempt: Long,
        metadata: UpdateMetadata,
        result: UpdateDownloadResult?,
    ) {
        if (attempt != downloadAttempt) return
        val current = _uiState.value.phase
        val currentMetadata =
            when (current) {
                is UpdatePhase.Downloading -> current.metadata
                is UpdatePhase.Verifying -> current.metadata
                else -> null
            }
        if (currentMetadata != metadata) return
        when (result) {
            is UpdateDownloadResult.Downloaded -> {
                val shared = dependencies.installer.state.value
                observeInstall = shared.isOngoing()
                _uiState.update { state ->
                    if (observeInstall) {
                        state.copy(phase = UpdatePhase.Downloaded(result.update), install = shared)
                    } else {
                        state.copy(
                            phase = UpdatePhase.Downloaded(result.update),
                            install = InstallState.Idle,
                            confirmation = null,
                        )
                    }
                }
            }

            is UpdateDownloadResult.Failed -> {
                _uiState.update { it.copy(phase = UpdatePhase.DownloadFailed(metadata, result.reason)) }
            }

            null -> {
                _uiState.update { it.copy(phase = UpdatePhase.DownloadFailed(metadata, null)) }
            }
        }
    }
}

private fun MutableStateFlow<UpdatesUiState>.applyInstallState(state: InstallState) {
    update { current ->
        if (current.install == state) {
            current
        } else {
            current.copy(
                install = state,
                confirmation = if (state is InstallState.ConfirmationRequired) state.intent else null,
            )
        }
    }
}

internal fun InstallState.isOngoing() =
    this is InstallState.Verifying ||
        this is InstallState.Preparing ||
        this is InstallState.Installing ||
        this is InstallState.ConfirmationRequired

private fun UpdatesUiState.isBusyForCheck(): Boolean =
    phase is UpdatePhase.Checking ||
        phase is UpdatePhase.Downloading ||
        phase is UpdatePhase.Verifying ||
        phase is UpdatePhase.Downloaded

private suspend fun checkDirect(
    service: UpdateService,
    installed: InstalledApp,
): UpdateCheck =
    try {
        service.check(installed, UpdateChannel.STABLE)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        UpdateCheck.Unavailable(ReleaseFailure.UNAVAILABLE)
    }

private fun UpdatePhase.isCheckPhase(): Boolean =
    this is UpdatePhase.Idle ||
        this is UpdatePhase.Checking ||
        this is UpdatePhase.UpToDate ||
        this is UpdatePhase.Available ||
        this is UpdatePhase.Incompatible ||
        this is UpdatePhase.InvalidRelease ||
        this is UpdatePhase.CheckFailed

private fun phaseFor(
    status: UpdateStatus,
    notice: UpdateNotice?,
): UpdatePhase =
    when {
        status is UpdateStatus.Checked && status.check is UpdateCheck.Unavailable && notice != null -> {
            UpdatePhase.Available(notice.available)
        }

        else -> {
            status.toPhase()
        }
    }

internal fun UpdateStatus.toPhase(): UpdatePhase =
    when (this) {
        UpdateStatus.Idle -> UpdatePhase.Idle
        UpdateStatus.Checking -> UpdatePhase.Checking
        is UpdateStatus.Checked -> check.toPhase()
    }

internal fun UpdateCheck.toPhase(): UpdatePhase =
    when (this) {
        UpdateCheck.UpToDate -> UpdatePhase.UpToDate
        UpdateCheck.InvalidRelease -> UpdatePhase.InvalidRelease
        is UpdateCheck.Available -> UpdatePhase.Available(metadata)
        is UpdateCheck.Incompatible -> UpdatePhase.Incompatible(minSdk)
        is UpdateCheck.Unavailable -> UpdatePhase.CheckFailed(reason)
    }

fun createUpdateDependencies(
    repository: String?,
    installed: InstalledVersion?,
    downloader: UpdateDownloader,
    installer: UpdateInstaller,
): UpdateDependencies =
    UpdateDependencies(
        installed = installed,
        service = repository?.let { UpdateService(GitHubReleaseSource(it)) },
        downloader = downloader,
        installer = installer,
    )
