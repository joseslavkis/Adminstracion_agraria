@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.updates

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroEmptyState
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreen
import com.joseslavkis.agro.mobile.core.designsystem.AgroSecondaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import com.joseslavkis.agro.mobile.ui.ScreenHeader
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun UpdatesScreen(
    viewModel: UpdatesViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    notificationOptIn: NotificationOptInState = NotificationOptInState(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val confirmation = state.confirmation
    LaunchedEffect(confirmation) {
        confirmation?.let { intent ->
            context.startActivity(intent)
            viewModel.confirmationLaunched(intent)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshInstallPermission() }
    AgroScreen(modifier) {
        ScreenHeader(stringResource(R.string.updates_title), onBack)
        val installed = state.installed
        val versionText =
            if (installed == null) {
                stringResource(R.string.updates_installed_unavailable)
            } else {
                stringResource(R.string.updates_installed_version, installed.versionName, installed.app.versionCode)
            }
        val versionColor =
            if (installed == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onBackground
        Message(versionText, versionColor, MaterialTheme.typography.titleMedium)
        if (state.configured) {
            CheckAction(state, viewModel)
            NotificationOptInActionButton(notificationOptIn)
            PhaseSection(state.phase, viewModel)
            if (state.phase is UpdatePhase.Downloaded) {
                InstallSection(
                    install = state.install,
                    onInstall = { scope.launch { viewModel.install() } },
                    onOpenPermissionSettings = { context.startActivity(viewModel.permissionSettingsIntent()) },
                )
            }
        } else {
            AgroEmptyState(
                stringResource(R.string.updates_not_configured_title),
                stringResource(R.string.updates_not_configured_body),
            )
        }
    }
}

@Composable
private fun CheckAction(
    state: UpdatesUiState,
    viewModel: UpdatesViewModel,
) {
    val checking = state.phase is UpdatePhase.Checking
    val enabled =
        state.installed != null &&
            !checking &&
            state.phase !is UpdatePhase.Downloading &&
            state.phase !is UpdatePhase.Downloaded &&
            !state.install.isOngoing()
    AgroSecondaryButton(
        stringResource(if (checking) R.string.updates_checking else R.string.updates_check),
        viewModel::check,
        enabled = enabled,
    )
}

@Composable
private fun PhaseSection(
    phase: UpdatePhase,
    viewModel: UpdatesViewModel,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val muted = colors.onSurfaceVariant
    val error = colors.error
    phase.metadata?.let { metadata ->
        Text(
            stringResource(R.string.updates_available, metadata.versionName),
            Modifier.semantics { heading() },
            color = colors.onBackground,
            style = type.titleLarge,
        )
        Text(
            stringResource(R.string.updates_release_notes),
            Modifier.semantics { heading() },
            color = colors.onBackground,
            style = type.titleMedium,
        )
        Text(metadata.releaseNotes, color = colors.onSurface, style = type.bodyLarge)
    }
    when (phase) {
        UpdatePhase.Idle, UpdatePhase.Checking -> Unit
        UpdatePhase.UpToDate -> Message(stringResource(R.string.updates_up_to_date), muted)
        is UpdatePhase.Incompatible -> Message(stringResource(R.string.updates_incompatible, phase.minSdk), error)
        UpdatePhase.InvalidRelease -> Message(stringResource(R.string.updates_invalid_release), error)
        is UpdatePhase.CheckFailed -> Message(stringResource(checkFailureMessage(phase.reason)), error)
        is UpdatePhase.Available -> AgroPrimaryButton(stringResource(R.string.updates_download), viewModel::download)
        is UpdatePhase.Downloading -> DownloadProgress(phase, viewModel)
        is UpdatePhase.DownloadFailed -> RetrySection(downloadFailureMessage(phase.reason), true, viewModel)
        is UpdatePhase.DownloadCancelled -> RetrySection(R.string.updates_download_cancelled, false, viewModel)
        is UpdatePhase.Downloaded -> Message(stringResource(R.string.updates_download_ready), muted)
    }
}

@Composable
private fun RetrySection(
    messageRes: Int,
    isError: Boolean,
    viewModel: UpdatesViewModel,
) {
    val color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Message(stringResource(messageRes), color)
    AgroPrimaryButton(stringResource(R.string.updates_download), viewModel::download)
}

@Composable
private fun DownloadProgress(
    phase: UpdatePhase.Downloading,
    viewModel: UpdatesViewModel,
) {
    val total = phase.metadata.sizeBytes
    val fraction = if (total > 0) (phase.downloadedBytes.toFloat() / total).coerceIn(0f, 1f) else 0f
    val percent = (fraction * PERCENT).roundToInt()
    Message(stringResource(R.string.updates_downloading, percent), MaterialTheme.colorScheme.onSurfaceVariant)
    LinearProgressIndicator(progress = { fraction }, Modifier.fillMaxWidth())
    AgroSecondaryButton(stringResource(R.string.updates_cancel_download), viewModel::cancelDownload)
}

@Composable
private fun InstallSection(
    install: InstallState,
    onInstall: () -> Unit,
    onOpenPermissionSettings: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    when (install) {
        InstallState.Idle -> AgroPrimaryButton(stringResource(R.string.updates_install), onInstall)
        InstallState.PermissionRequired -> PermissionSection(onOpenPermissionSettings)
        InstallState.Installing -> Message(stringResource(R.string.updates_installing), muted)
        is InstallState.ConfirmationRequired -> Message(stringResource(R.string.updates_confirmation), muted)
        InstallState.Installed -> Message(stringResource(R.string.updates_installed), AgroTheme.colors.success)
        is InstallState.Failed -> InstallFailedSection(install.reason, onInstall)
    }
}

@Composable
private fun PermissionSection(onOpenPermissionSettings: () -> Unit) {
    Message(stringResource(R.string.updates_permission_required), MaterialTheme.colorScheme.error)
    AgroPrimaryButton(stringResource(R.string.updates_open_settings), onOpenPermissionSettings)
}

@Composable
private fun InstallFailedSection(
    reason: InstallFailure,
    onInstall: () -> Unit,
) {
    Message(stringResource(installFailureMessage(reason)), MaterialTheme.colorScheme.error)
    AgroPrimaryButton(stringResource(R.string.updates_install), onInstall)
}

@Composable
private fun Message(
    text: String,
    color: Color,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    Text(
        text,
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = color,
        style = style,
    )
}

private const val PERCENT = 100
