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
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class InstalledVersion(
    val versionName: String,
    val app: InstalledApp,
)

data class UpdateDependencies(
    val installed: InstalledVersion?,
    val service: UpdateService?,
    val downloader: UpdateDownloader,
    val installer: UpdateInstaller,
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
)

class UpdatesViewModel(
    private val dependencies: UpdateDependencies,
) : ViewModel() {
    private val _uiState =
        MutableStateFlow(
            UpdatesUiState(
                installed = dependencies.installed,
                configured = dependencies.service != null,
            ),
        )
    val uiState: StateFlow<UpdatesUiState> = _uiState.asStateFlow()
    private var job: Job? = null
    private var observeInstall = false

    init {
        viewModelScope.launch {
            dependencies.installer.state.collect { state ->
                if (observeInstall) _uiState.update { it.copy(install = state) }
            }
        }
    }

    fun check() {
        val service = dependencies.service
        val installed = dependencies.installed?.app
        if (service == null || installed == null) return
        if (isBusyForCheck(_uiState.value) || job?.isActive == true) return
        _uiState.update { it.copy(phase = UpdatePhase.Checking) }
        job =
            viewModelScope.launch {
                val result =
                    try {
                        service.check(installed, UpdateChannel.STABLE)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        UpdateCheck.Unavailable(ReleaseFailure.UNAVAILABLE)
                    }
                ensureActive()
                _uiState.update { state ->
                    if (state.phase == UpdatePhase.Checking) state.copy(phase = result.toPhase()) else state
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
        if (job?.isActive == true || _uiState.value.install.isOngoing()) return
        _uiState.update { it.copy(phase = UpdatePhase.Downloading(metadata, 0)) }
        job =
            viewModelScope.launch {
                val result =
                    try {
                        dependencies.downloader.download(metadata) { bytes -> updateProgress(metadata, bytes) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                ensureActive()
                applyDownload(metadata, result)
            }
    }

    fun cancelDownload() {
        val metadata = (_uiState.value.phase as? UpdatePhase.Downloading)?.metadata ?: return
        job?.cancel()
        job = null
        _uiState.update { state ->
            val phase = state.phase
            if (phase is UpdatePhase.Downloading && phase.metadata == metadata) {
                state.copy(phase = UpdatePhase.DownloadCancelled(metadata))
            } else {
                state
            }
        }
    }

    fun install() {
        val update = (_uiState.value.phase as? UpdatePhase.Downloaded)?.update
        val installed = dependencies.installed?.app
        if (update == null || installed == null) return
        if (_uiState.value.install.isOngoing()) return
        observeInstall = true
        val next =
            try {
                dependencies.installer.install(update, installed)
                dependencies.installer.state.value
            } catch (_: Exception) {
                InstallState.Failed(InstallFailure.UNKNOWN)
            }
        _uiState.update { it.copy(install = next) }
    }

    fun refreshInstallPermission() {
        val installer = dependencies.installer
        if (_uiState.value.install == InstallState.PermissionRequired && installer.canRequestPackageInstalls) {
            _uiState.update { it.copy(install = InstallState.Idle) }
        }
    }

    fun permissionSettingsIntent(): Intent = dependencies.installer.permissionSettingsIntent()

    override fun onCleared() {
        job?.cancel()
        val downloaded = (_uiState.value.phase as? UpdatePhase.Downloaded)?.update
        if (downloaded != null && !_uiState.value.install.isOngoing()) {
            dependencies.downloader.discard(downloaded)
        }
    }

    private fun isBusyForCheck(state: UpdatesUiState): Boolean =
        state.phase is UpdatePhase.Checking ||
            state.phase is UpdatePhase.Downloading ||
            state.phase is UpdatePhase.Downloaded ||
            state.install.isOngoing()

    private fun updateProgress(
        metadata: UpdateMetadata,
        bytes: Long,
    ) {
        _uiState.update { state ->
            val phase = state.phase
            if (phase is UpdatePhase.Downloading && phase.metadata == metadata) {
                state.copy(phase = phase.copy(downloadedBytes = bytes.coerceAtLeast(0)))
            } else {
                state
            }
        }
    }

    private fun applyDownload(
        metadata: UpdateMetadata,
        result: UpdateDownloadResult?,
    ) {
        val current = _uiState.value.phase
        if (current !is UpdatePhase.Downloading || current.metadata != metadata) return
        when (result) {
            is UpdateDownloadResult.Downloaded -> {
                observeInstall = false
                _uiState.update { it.copy(phase = UpdatePhase.Downloaded(result.update), install = InstallState.Idle) }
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

internal fun InstallState.isOngoing() = this is InstallState.Installing || this is InstallState.ConfirmationRequired

private fun UpdateCheck.toPhase(): UpdatePhase =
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
