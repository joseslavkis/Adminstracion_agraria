@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.updates

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroBanner
import com.joseslavkis.agro.mobile.core.designsystem.AgroCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroEmptyState
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroInlineLoading
import com.joseslavkis.agro.mobile.core.designsystem.AgroLinearProgress
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreen
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreenHeader
import com.joseslavkis.agro.mobile.core.designsystem.AgroSecondaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTone
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFailure
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloadFailure
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateMetadata
import kotlinx.coroutines.launch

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
    val canCheck =
        state.installed != null &&
            state.phase !is UpdatePhase.Downloading &&
            state.phase !is UpdatePhase.Verifying &&
            state.phase !is UpdatePhase.Downloaded &&
            !state.install.isOngoing()
    AgroScreen(modifier) {
        AgroScreenHeader(stringResource(R.string.updates_title), onBack, stringResource(R.string.action_back))
        InstalledVersionCard(state.installed)
        if (!state.configured) {
            AgroEmptyState(
                title = stringResource(R.string.updates_not_configured_title),
                body = stringResource(R.string.updates_not_configured_body),
                icon = AgroIcons.PackageIcon,
            )
        } else {
            if (state.phase is UpdatePhase.Checking) {
                AgroInlineLoading(stringResource(R.string.updates_checking))
            } else {
                AgroSecondaryButton(
                    stringResource(R.string.updates_check),
                    viewModel::check,
                    enabled = canCheck,
                    icon = AgroIcons.Refresh,
                )
            }
            NotificationOptInActionButton(notificationOptIn)
            PhaseSection(state.phase, viewModel)
            if (state.phase is UpdatePhase.Downloaded) {
                InstallSection(
                    install = state.install,
                    onInstall = { scope.launch { viewModel.install() } },
                    onOpenPermissionSettings = { context.startActivity(viewModel.permissionSettingsIntent()) },
                )
            }
        }
    }
}

@Composable
private fun InstalledVersionCard(installed: InstalledVersion?) {
    val scheme = MaterialTheme.colorScheme
    AgroCard(contentPadding = PaddingValues(horizontal = AgroSpacing.md, vertical = 12.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(40.dp)
                        .background(scheme.surfaceContainerHigh, MaterialTheme.shapes.small),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(AgroIcons.Phone),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = scheme.primary,
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(R.string.updates_installed_label),
                    color = scheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (installed == null) {
                    Text(
                        stringResource(R.string.updates_installed_unavailable),
                        color = scheme.error,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                } else {
                    Text(
                        stringResource(
                            R.string.updates_installed_value,
                            installed.versionName,
                            installed.app.versionCode,
                        ),
                        color = scheme.onBackground,
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun PhaseSection(
    phase: UpdatePhase,
    viewModel: UpdatesViewModel,
) {
    phase.metadata?.let { metadata -> ReleaseCard(metadata) }
    when (phase) {
        UpdatePhase.Idle, UpdatePhase.Checking -> {
            Unit
        }

        UpdatePhase.UpToDate -> {
            AgroBanner(stringResource(R.string.updates_up_to_date), AgroTone.Success, AgroIcons.Success)
        }

        is UpdatePhase.Incompatible -> {
            AgroBanner(stringResource(R.string.updates_incompatible, phase.minSdk), AgroTone.Error, AgroIcons.Error)
        }

        UpdatePhase.InvalidRelease -> {
            AgroBanner(stringResource(R.string.updates_invalid_release), AgroTone.Error, AgroIcons.Error)
        }

        is UpdatePhase.CheckFailed -> {
            AgroBanner(
                stringResource(checkFailureMessage(phase.reason)),
                AgroTone.Error,
                checkFailureIcon(phase.reason),
            )
        }

        else -> {
            DownloadSection(phase, viewModel)
        }
    }
}

@Composable
private fun DownloadSection(
    phase: UpdatePhase,
    viewModel: UpdatesViewModel,
) {
    when (phase) {
        is UpdatePhase.Available -> {
            AgroPrimaryButton(stringResource(R.string.updates_download), viewModel::download, icon = AgroIcons.Download)
        }

        is UpdatePhase.Downloading -> {
            TransferProgress(
                label = stringResource(R.string.updates_downloading_label),
                progress = downloadProgress(phase.downloadedBytes, phase.metadata.sizeBytes),
                onCancel = viewModel::cancelDownload,
            )
        }

        is UpdatePhase.Verifying -> {
            TransferProgress(
                label = stringResource(R.string.updates_verifying_download),
                progress = DownloadProgress(fraction = null, percent = null),
                onCancel = viewModel::cancelDownload,
            )
        }

        is UpdatePhase.DownloadFailed -> {
            RetrySection(
                downloadFailureMessage(phase.reason),
                AgroTone.Error,
                downloadFailureIcon(phase.reason),
                viewModel,
            )
        }

        is UpdatePhase.DownloadCancelled -> {
            RetrySection(R.string.updates_download_cancelled, AgroTone.Neutral, AgroIcons.Info, viewModel)
        }

        is UpdatePhase.Downloaded -> {
            AgroBanner(stringResource(R.string.updates_download_ready), AgroTone.Success, AgroIcons.Success)
        }

        else -> {
            Unit
        }
    }
}

@Composable
private fun ReleaseCard(metadata: UpdateMetadata) {
    AgroCard {
        Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
            Text(
                stringResource(R.string.updates_available, metadata.versionName),
                Modifier.semantics { heading() },
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                stringResource(R.string.updates_release_notes),
                Modifier.semantics { heading() },
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                metadata.releaseNotes,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
private fun RetrySection(
    messageRes: Int,
    tone: AgroTone,
    icon: Int,
    viewModel: UpdatesViewModel,
) {
    AgroBanner(stringResource(messageRes), tone, icon)
    AgroPrimaryButton(stringResource(R.string.updates_download), viewModel::download, icon = AgroIcons.Download)
}

@Composable
private fun TransferProgress(
    label: String,
    progress: DownloadProgress,
    onCancel: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
            )
            progress.percent?.let { percent ->
                Text(
                    text = stringResource(R.string.updates_downloading_percent, percent),
                    color = MaterialTheme.colorScheme.onBackground,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
        AgroLinearProgress(progress = progress.fraction)
        AgroTextButton(stringResource(R.string.updates_cancel_download), onCancel)
    }
}

@Composable
private fun InstallSection(
    install: InstallState,
    onInstall: () -> Unit,
    onOpenPermissionSettings: () -> Unit,
) {
    when (install) {
        InstallState.Idle -> {
            AgroPrimaryButton(stringResource(R.string.updates_install), onInstall, icon = AgroIcons.Install)
        }

        InstallState.PermissionRequired -> {
            AgroBanner(stringResource(R.string.updates_permission_required), AgroTone.Warning, AgroIcons.Warning)
            AgroPrimaryButton(
                stringResource(R.string.updates_open_settings),
                onOpenPermissionSettings,
                icon = AgroIcons.Settings,
            )
        }

        InstallState.Verifying -> {
            AgroInlineLoading(stringResource(R.string.updates_verifying_install))
        }

        InstallState.Preparing -> {
            AgroInlineLoading(stringResource(R.string.updates_preparing_install))
        }

        InstallState.Installing -> {
            AgroInlineLoading(stringResource(R.string.updates_installing))
        }

        is InstallState.ConfirmationRequired -> {
            AgroBanner(stringResource(R.string.updates_confirmation), AgroTone.Info, AgroIcons.Info)
        }

        InstallState.Installed -> {
            AgroBanner(stringResource(R.string.updates_installed), AgroTone.Success, AgroIcons.Success)
        }

        is InstallState.Failed -> {
            AgroBanner(stringResource(installFailureMessage(install.reason)), AgroTone.Error, AgroIcons.Error)
            AgroPrimaryButton(stringResource(R.string.updates_install), onInstall, icon = AgroIcons.Install)
        }
    }
}

private fun checkFailureIcon(reason: ReleaseFailure): Int =
    when (reason) {
        ReleaseFailure.OFFLINE, ReleaseFailure.TIMEOUT -> AgroIcons.WifiOff
        else -> AgroIcons.Error
    }

private fun downloadFailureIcon(reason: UpdateDownloadFailure?): Int =
    when (reason) {
        UpdateDownloadFailure.OFFLINE, UpdateDownloadFailure.TIMEOUT, UpdateDownloadFailure.NETWORK -> {
            AgroIcons.WifiOff
        }

        else -> {
            AgroIcons.Error
        }
    }
