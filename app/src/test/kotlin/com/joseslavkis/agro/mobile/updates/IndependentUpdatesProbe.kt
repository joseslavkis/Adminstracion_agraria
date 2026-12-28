package com.joseslavkis.agro.mobile.updates

import android.content.Intent
import android.content.pm.PackageInstaller
import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.updates.DownloadedUpdate
import com.joseslavkis.agro.mobile.core.domain.updates.InstalledApp
import com.joseslavkis.agro.mobile.core.domain.updates.PublishedRelease
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFailure
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFeed
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseSource
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateChannel
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloadFailure
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloadResult
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloader
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateMetadata
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateService
import com.joseslavkis.agro.mobile.fields.FakeFieldRepository
import com.joseslavkis.agro.mobile.fields.testField
import com.joseslavkis.agro.mobile.home.HomeSummary
import com.joseslavkis.agro.mobile.home.HomeViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class IndependentUpdatesProbe {
    @Test
    fun unconfiguredDistributionDoesNotOfferAnUpdate() =
        probe {
            val dependencies = createUpdateDependencies(null, installed, downloader, Installer())
            val vm = UpdatesViewModel(dependencies)
            assertEquals(installed, vm.uiState.value.installed)
            assertFalse(vm.uiState.value.configured)
            vm.check()
            vm.download()
            vm.install()
            advanceTimeBy(120_000)
            assertEquals(UpdatePhase.Idle, vm.uiState.value.phase)
        }

    @Test
    fun emptyOfflineAndAvailableRequireOneManualRequestEach() =
        probe {
            val channels = mutableListOf<UpdateChannel>()
            var feed: ReleaseFeed = ReleaseFeed.Published(emptyList())
            val firstRequest = CompletableDeferred<Unit>()
            val vm =
                viewModel(source = { channel ->
                    channels.add(channel)
                    if (channels.size == 1) firstRequest.await()
                    feed
                })
            advanceTimeBy(120_000)
            assertTrue(channels.isEmpty())
            vm.check()
            vm.check()
            runCurrent()
            assertEquals(UpdatePhase.Checking, vm.uiState.value.phase)
            assertEquals(listOf(UpdateChannel.STABLE), channels)
            firstRequest.complete(Unit)
            runCurrent()
            assertEquals(UpdatePhase.UpToDate, vm.uiState.value.phase)
            assertNull(vm.uiState.value.phase.metadata)
            feed = ReleaseFeed.Failed(ReleaseFailure.OFFLINE)
            vm.check()
            runCurrent()
            val offline = assertIs<UpdatePhase.CheckFailed>(vm.uiState.value.phase)
            assertEquals(R.string.updates_check_connection, checkFailureMessage(offline.reason))
            feed = release
            vm.check()
            runCurrent()
            val available = assertIs<UpdatePhase.Available>(vm.uiState.value.phase)
            assertEquals("Preserves parcel references.", available.metadata.releaseNotes)
            advanceTimeBy(120_000)
            assertEquals(List(3) { UpdateChannel.STABLE }, channels)
            assertIs<UpdatePhase.Available>(vm.uiState.value.phase)
        }

    @Test
    fun failedDownloadCanRetryAndProgressStartsAtZero() =
        probe {
            var calls = 0
            val vm =
                viewModel(download = { _, progress ->
                    if (++calls == 1) {
                        UpdateDownloadResult.Failed(UpdateDownloadFailure.OFFLINE)
                    } else {
                        progress(24)
                        awaitCancellation()
                    }
                })
            vm.check()
            runCurrent()
            assertEquals(0, calls)
            vm.download()
            runCurrent()
            val failure = assertIs<UpdatePhase.DownloadFailed>(vm.uiState.value.phase)
            assertEquals(R.string.updates_download_connection, downloadFailureMessage(failure.reason))
            vm.download()
            assertEquals(0L, assertIs<UpdatePhase.Downloading>(vm.uiState.value.phase).downloadedBytes)
            runCurrent()
            assertEquals(24L, assertIs<UpdatePhase.Downloading>(vm.uiState.value.phase).downloadedBytes)
            vm.cancelDownload()
            runCurrent()
            assertIs<UpdatePhase.DownloadCancelled>(vm.uiState.value.phase)
            assertEquals(2, calls)
        }

    @Test
    fun cancelledAttemptCannotReportProgressIntoRetryOfSameRelease() =
        probe {
            val callbacks = mutableListOf<(Long) -> Unit>()
            val vm =
                viewModel(download = { _, progress ->
                    callbacks += progress
                    progress(32)
                    awaitCancellation()
                })
            vm.check()
            runCurrent()
            vm.download()
            runCurrent()
            vm.cancelDownload()
            assertIs<UpdatePhase.DownloadCancelled>(vm.uiState.value.phase)
            vm.download()
            runCurrent()
            assertEquals(2, callbacks.size)
            callbacks[0](99)
            val retryBytes = assertIs<UpdatePhase.Downloading>(vm.uiState.value.phase).downloadedBytes
            vm.cancelDownload()
            runCurrent()
            assertEquals(32L, retryBytes, "A cancelled attempt overwrote the active attempt")
        }

    @Test
    fun permissionsAreExplicitAndRejectionAllowsManualRetry() =
        probe {
            val installer = Installer()
            val vm = downloadedViewModel(installer)
            assertEquals(0, installer.calls)
            vm.install()
            runCurrent()
            assertEquals(InstallState.PermissionRequired, vm.uiState.value.install)
            vm.refreshInstallPermission()
            runCurrent()
            assertEquals(InstallState.PermissionRequired, vm.uiState.value.install)
            installer.canRequestPackageInstalls = true
            vm.refreshInstallPermission()
            runCurrent()
            assertEquals(InstallState.Idle, vm.uiState.value.install)
            assertEquals(1, installer.calls)
            vm.install()
            runCurrent()
            vm.install()
            runCurrent()
            assertEquals(2, installer.calls)
            installer.state.value = installStateForStatus(PackageInstaller.STATUS_FAILURE_ABORTED, null)
            runCurrent()
            val rejected = assertIs<InstallState.Failed>(vm.uiState.value.install)
            assertEquals(InstallFailure.USER_REJECTED, rejected.reason)
            assertEquals(R.string.updates_install_rejected, installFailureMessage(rejected.reason))
            vm.install()
            runCurrent()
            assertEquals(3, installer.calls)
        }

    @Test
    fun installerSubmissionDoesNotExecuteOnUiThread() =
        probe {
            val installer = Installer().apply { canRequestPackageInstalls = true }
            val vm = downloadedViewModel(installer)
            val uiThread = Thread.currentThread()
            vm.install()
            assertNotSame(uiThread, installer.invocationThread.await(), "Installer ran on the UI thread")
        }

    @Test
    fun freshNavigationEntryCannotStartAnotherInstallWhileSharedInstallerIsBusy() =
        probe {
            val installer = Installer().apply { canRequestPackageInstalls = true }
            val first = downloadedViewModel(installer)
            first.install()
            runCurrent()
            assertEquals(InstallState.Installing, installer.state.value)
            val reopened = downloadedViewModel(installer)
            reopened.install()
            runCurrent()
            assertEquals(1, installer.calls, "Reopening Updates submitted a second install session")
        }

    @Test
    fun fieldsCanSaveAndSummarizeWhileUpdatesAreWaitingForNetwork() =
        probe {
            val response = CompletableDeferred<ReleaseFeed>()
            val vm = viewModel(source = ReleaseSource { response.await() })
            val first = testField("north", "North", "10,1250", agriculture = true, livestock = false)
            val second = testField("south", "South", "0.2501", agriculture = true, livestock = true)
            val repository = FakeFieldRepository(listOf(first))
            val home = HomeViewModel(repository)
            vm.check()
            runCurrent()
            assertEquals(UpdatePhase.Checking, vm.uiState.value.phase)
            assertIs<FieldSaveResult.Saved>(
                repository.create(second.id, FieldValues(second.name, second.area, second.activities)),
            )
            val summary = assertIs<LoadState.Content<HomeSummary>>(home.uiState.first { it is LoadState.Content })
            assertEquals(2, summary.value.fieldCount)
            assertEquals(103_751L, summary.value.totalArea.squareMeters)
            val saved = repository.fields().first()
            response.complete(ReleaseFeed.Failed(ReleaseFailure.OFFLINE))
            runCurrent()
            assertIs<UpdatePhase.CheckFailed>(vm.uiState.value.phase)
            assertEquals(saved, repository.fields().first())
        }

    private fun probe(body: suspend TestScope.() -> Unit) {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) { body() }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun TestScope.downloadedViewModel(installer: Installer): UpdatesViewModel =
        viewModel(installer = installer).also {
            it.check()
            runCurrent()
            it.download()
            runCurrent()
            assertIs<UpdatePhase.Downloaded>(it.uiState.value.phase)
        }

    private fun viewModel(
        source: ReleaseSource = ReleaseSource { release },
        download: UpdateDownloader = downloader,
        installer: Installer = Installer(),
    ) = UpdatesViewModel(UpdateDependencies(installed, UpdateService(source), download, installer))

    private class Installer : UpdateInstaller {
        override val state = MutableStateFlow<InstallState>(InstallState.Idle)
        override var canRequestPackageInstalls = false
        val invocationThread = CompletableDeferred<Thread>()
        var calls = 0
            private set

        override fun permissionSettingsIntent(): Intent = error("No Android activity in this probe")

        override fun install(
            update: DownloadedUpdate,
            installed: InstalledApp,
        ): Boolean {
            invocationThread.complete(Thread.currentThread())
            calls++
            state.value = if (canRequestPackageInstalls) InstallState.Installing else InstallState.PermissionRequired
            return canRequestPackageInstalls
        }
    }

    private companion object {
        val fingerprint = "a".repeat(64)
        val installed = InstalledVersion("1.0.0", InstalledApp("com.joseslavkis.agro.mobile", 20, 35, fingerprint))
        val metadata =
            UpdateMetadata(
                schemaVersion = 1,
                versionName = "1.0.1",
                versionCode = 21,
                applicationId = installed.app.applicationId,
                minSdk = 34,
                downloadUrl = "https://github.com/example/farm/releases/download/v1.0.1/agro-v1.0.1.apk",
                sizeBytes = 128,
                sha256 = "b".repeat(64),
                publishedAt = "2026-10-12T14:00:00Z",
                releaseNotes = "Preserves parcel references.",
                signingCertificateSha256 = fingerprint,
                sourceCommit = "c".repeat(40),
            )
        val release = ReleaseFeed.Published(listOf(PublishedRelease("v1.0.1", false, metadata)))
        val downloader =
            UpdateDownloader { item, _ ->
                UpdateDownloadResult.Downloaded(DownloadedUpdate(item, "/unused/agro-update.apk"))
            }
    }
}
