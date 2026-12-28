package com.joseslavkis.agro.mobile.updates

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.joseslavkis.agro.mobile.core.domain.updates.DownloadedUpdate
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFailure
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFeed
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseSource
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateChannel
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloadFailure
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloadResult
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class UpdatesViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun installedVersionIsShownWithoutAutomaticCheckAndMissingConfigurationIsNotFaked() =
        updatesTest {
            val source = ControlledReleaseSource()
            val viewModel = UpdatesViewModel(testDependencies(service = UpdateService(source)))
            assertEquals(testInstalledVersion(), viewModel.uiState.value.installed)
            assertTrue(viewModel.uiState.value.configured)
            assertEquals(UpdatePhase.Idle, viewModel.uiState.value.phase)
            assertEquals(InstallState.Idle, viewModel.uiState.value.install)
            runCurrent()
            assertTrue(source.channels.isEmpty())

            val downloader = ControlledDownloader()
            val installer = ControlledInstaller()
            val unconfigured =
                UpdatesViewModel(
                    testDependencies(service = null, downloader = downloader, installer = installer),
                )
            assertFalse(unconfigured.uiState.value.configured)
            assertEquals(testInstalledVersion(), unconfigured.uiState.value.installed)
            unconfigured.check()
            unconfigured.download()
            unconfigured.install()
            runCurrent()
            assertEquals(UpdatePhase.Idle, unconfigured.uiState.value.phase)
            assertTrue(downloader.requested.isEmpty())
            assertTrue(installer.installs.isEmpty())
        }

    @Test
    fun noPublishedReleaseShowsUpToDateWithoutInventingAnAvailableVersion() =
        updatesTest {
            val source = ControlledReleaseSource(ReleaseFeed.Published(emptyList()))
            val viewModel = UpdatesViewModel(testDependencies(service = UpdateService(source)))
            viewModel.check()
            assertEquals(UpdatePhase.Checking, viewModel.uiState.value.phase)
            runCurrent()
            assertEquals(UpdatePhase.UpToDate, viewModel.uiState.value.phase)
            assertEquals(listOf(UpdateChannel.STABLE), source.channels)
            assertEquals(testInstalledVersion(), viewModel.uiState.value.installed)
        }

    @Test
    fun connectivityAndServerFailuresKeepExactReasonAndAllowManualRetry() =
        updatesTest {
            val source = ControlledReleaseSource()
            val viewModel = UpdatesViewModel(testDependencies(service = UpdateService(source)))
            val reasons =
                listOf(
                    ReleaseFailure.OFFLINE,
                    ReleaseFailure.TIMEOUT,
                    ReleaseFailure.RATE_LIMITED,
                    ReleaseFailure.UNAVAILABLE,
                    ReleaseFailure.INVALID_RESPONSE,
                )
            for (reason in reasons) {
                source.feed = ReleaseFeed.Failed(reason)
                viewModel.check()
                runCurrent()
                assertEquals(UpdatePhase.CheckFailed(reason), viewModel.uiState.value.phase)
            }
            assertEquals(reasons.size, source.channels.size)

            val throwingSource = ReleaseSource { throw IOException("unexpected") }
            val throwingViewModel = UpdatesViewModel(testDependencies(service = UpdateService(throwingSource)))
            throwingViewModel.check()
            runCurrent()
            assertEquals(
                UpdatePhase.CheckFailed(ReleaseFailure.UNAVAILABLE),
                throwingViewModel.uiState.value.phase,
            )

            val metadata = testMetadata()
            source.feed = ReleaseFeed.Published(listOf(testRelease(metadata)))
            viewModel.check()
            runCurrent()
            assertEquals(UpdatePhase.Available(metadata), viewModel.uiState.value.phase)
        }

    @Test
    fun availableReleaseReportsIncompatibleAndInvalidReleaseStates() =
        updatesTest {
            val incompatibleFeed = ReleaseFeed.Published(listOf(testRelease(testMetadata(minSdk = 35))))
            val incompatibleSource = ControlledReleaseSource(incompatibleFeed)
            val incompatible = UpdatesViewModel(testDependencies(service = UpdateService(incompatibleSource)))
            incompatible.check()
            runCurrent()
            assertEquals(UpdatePhase.Incompatible(35), incompatible.uiState.value.phase)

            val invalidFeed = ReleaseFeed.Published(listOf(testRelease().copy(metadata = null)))
            val invalidSource = ControlledReleaseSource(invalidFeed)
            val invalid = UpdatesViewModel(testDependencies(service = UpdateService(invalidSource)))
            invalid.check()
            runCurrent()
            assertEquals(UpdatePhase.InvalidRelease, invalid.uiState.value.phase)
        }

    @Test
    fun newAvailableReleaseIsDownloadedWithProgressAndRequestsVerifiedInstallation() =
        updatesTest {
            val metadata = testMetadata()
            val source = ControlledReleaseSource(ReleaseFeed.Published(listOf(testRelease(metadata))))
            val downloader = ControlledDownloader()
            val releaseDownload = CompletableDeferred<Unit>()
            downloader.onDownload = { requested, onProgress ->
                assertEquals(metadata, requested)
                onProgress(512)
                releaseDownload.await()
                onProgress(metadata.sizeBytes)
                UpdateDownloadResult.Downloaded(DownloadedUpdate(requested, "/cache/agro-update.apk"))
            }
            val installer = ControlledInstaller()
            val viewModel =
                UpdatesViewModel(
                    testDependencies(UpdateService(source), downloader = downloader, installer = installer),
                )
            viewModel.check()
            runCurrent()
            assertEquals(UpdatePhase.Available(metadata), viewModel.uiState.value.phase)

            viewModel.download()
            assertEquals(UpdatePhase.Downloading(metadata, 0), viewModel.uiState.value.phase)
            runCurrent()
            assertEquals(UpdatePhase.Downloading(metadata, 512), viewModel.uiState.value.phase)
            releaseDownload.complete(Unit)
            runCurrent()
            val downloaded = DownloadedUpdate(metadata, "/cache/agro-update.apk")
            assertEquals(UpdatePhase.Downloaded(downloaded), viewModel.uiState.value.phase)
            assertEquals(listOf(metadata), downloader.requested)

            viewModel.install()
            runCurrent()
            assertEquals(listOf(downloaded to testInstalledApp()), installer.installs)
            assertEquals(InstallState.Installing, viewModel.uiState.value.install)
            assertEquals(UpdatePhase.Downloaded(downloaded), viewModel.uiState.value.phase)

            installer.installState.value = InstallState.Installed
            runCurrent()
            assertEquals(InstallState.Installed, viewModel.uiState.value.install)
        }

    @Test
    fun cancellingDownloadKeepsMetadataForRetryAndNeverReportsCompletion() =
        updatesTest {
            val metadata = testMetadata()
            val source = ControlledReleaseSource(ReleaseFeed.Published(listOf(testRelease(metadata))))
            val downloader = ControlledDownloader()
            val started = CompletableDeferred<Unit>()
            var attempts = 0
            downloader.onDownload = { requested, onProgress ->
                attempts += 1
                if (attempts == 1) {
                    onProgress(256)
                    started.complete(Unit)
                    awaitCancellation()
                } else {
                    UpdateDownloadResult.Downloaded(DownloadedUpdate(requested, "/cache/second.apk"))
                }
            }
            val viewModel = UpdatesViewModel(testDependencies(UpdateService(source), downloader = downloader))
            viewModel.check()
            runCurrent()
            viewModel.download()
            runCurrent()
            assertEquals(UpdatePhase.Downloading(metadata, 256), viewModel.uiState.value.phase)

            viewModel.cancelDownload()
            assertEquals(UpdatePhase.DownloadCancelled(metadata), viewModel.uiState.value.phase)
            runCurrent()
            assertEquals(UpdatePhase.DownloadCancelled(metadata), viewModel.uiState.value.phase)
            assertEquals(1, attempts)

            viewModel.download()
            runCurrent()
            assertEquals(
                UpdatePhase.Downloaded(DownloadedUpdate(metadata, "/cache/second.apk")),
                viewModel.uiState.value.phase,
            )
            assertEquals(2, attempts)
        }

    @Test
    fun downloadFailuresPreserveMetadataForRetryAndMapUnexpectedErrorsHonestly() =
        updatesTest {
            val metadata = testMetadata()
            val source = ControlledReleaseSource(ReleaseFeed.Published(listOf(testRelease(metadata))))
            val downloader = ControlledDownloader()
            var attempt = 0
            downloader.onDownload = { requested, _ ->
                attempt += 1
                when (attempt) {
                    1 -> UpdateDownloadResult.Failed(UpdateDownloadFailure.OFFLINE)
                    2 -> throw IOException("unexpected transport failure")
                    else -> UpdateDownloadResult.Downloaded(DownloadedUpdate(requested, "/cache/retry.apk"))
                }
            }
            val viewModel = UpdatesViewModel(testDependencies(UpdateService(source), downloader = downloader))
            viewModel.check()
            runCurrent()
            viewModel.download()
            runCurrent()
            assertEquals(
                UpdatePhase.DownloadFailed(metadata, UpdateDownloadFailure.OFFLINE),
                viewModel.uiState.value.phase,
            )

            viewModel.download()
            runCurrent()
            assertEquals(UpdatePhase.DownloadFailed(metadata, null), viewModel.uiState.value.phase)

            viewModel.download()
            runCurrent()
            assertEquals(
                UpdatePhase.Downloaded(DownloadedUpdate(metadata, "/cache/retry.apk")),
                viewModel.uiState.value.phase,
            )
            assertEquals(3, downloader.requested.size)
        }

    @Test
    fun permissionRequiredAndRejectedInstallationAreReportedAndCanRetry() =
        updatesTest {
            val installer = ControlledInstaller()
            val source = ControlledReleaseSource(ReleaseFeed.Published(listOf(testRelease())))
            val viewModel =
                UpdatesViewModel(
                    testDependencies(UpdateService(source), downloader = ControlledDownloader(), installer = installer),
                )
            viewModel.check()
            runCurrent()
            viewModel.download()
            runCurrent()
            assertIs<UpdatePhase.Downloaded>(viewModel.uiState.value.phase)

            installer.onInstall = { _, _ -> InstallState.PermissionRequired }
            viewModel.install()
            runCurrent()
            assertEquals(InstallState.PermissionRequired, viewModel.uiState.value.install)
            assertIs<UpdatePhase.Downloaded>(viewModel.uiState.value.phase)
            viewModel.refreshInstallPermission()
            assertEquals(InstallState.PermissionRequired, viewModel.uiState.value.install)

            installer.canRequestPackageInstalls = true
            viewModel.refreshInstallPermission()
            assertEquals(InstallState.Idle, viewModel.uiState.value.install)

            installer.onInstall = { _, _ -> InstallState.Installing }
            viewModel.install()
            runCurrent()
            assertEquals(2, installer.installs.size)
            assertEquals(InstallState.Installing, viewModel.uiState.value.install)

            installer.installState.value = InstallState.Failed(InstallFailure.USER_REJECTED)
            runCurrent()
            assertEquals(InstallState.Failed(InstallFailure.USER_REJECTED), viewModel.uiState.value.install)
            assertEquals(2, installer.installs.size)

            installer.installState.value = InstallState.Failed(InstallFailure.INVALID_PACKAGE)
            runCurrent()
            assertEquals(InstallState.Failed(InstallFailure.INVALID_PACKAGE), viewModel.uiState.value.install)
        }

    @Test
    fun newScreenInstanceDoesNotAutoCheckOrReuseStaleTerminalInstallState() =
        updatesTest {
            val source = ControlledReleaseSource()
            val installer = ControlledInstaller()
            installer.installState.value = InstallState.Failed(InstallFailure.USER_REJECTED)
            val viewModel = UpdatesViewModel(testDependencies(UpdateService(source), installer = installer))
            runCurrent()
            assertEquals(UpdatePhase.Idle, viewModel.uiState.value.phase)
            assertEquals(InstallState.Idle, viewModel.uiState.value.install)
            assertTrue(source.channels.isEmpty())
        }

    @Test
    fun changingReleaseOfferReplacesPreviousAvailableMetadata() =
        updatesTest {
            val source = ControlledReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val viewModel = UpdatesViewModel(testDependencies(UpdateService(source)))
            viewModel.check()
            runCurrent()
            assertEquals(UpdatePhase.Available(testMetadata()), viewModel.uiState.value.phase)

            val newer = testMetadata(versionName = "1.2.0", versionCode = 4)
            source.feed = ReleaseFeed.Published(listOf(testRelease(newer)))
            viewModel.check()
            runCurrent()
            assertEquals(UpdatePhase.Available(newer), viewModel.uiState.value.phase)
        }

    @Test
    fun cancelledAttemptCannotCompleteOrAdvanceARetryOfTheSameRelease() =
        updatesTest {
            val metadata = testMetadata()
            val source = ControlledReleaseSource(ReleaseFeed.Published(listOf(testRelease(metadata))))
            val downloader = ControlledDownloader()
            val firstRelease = CompletableDeferred<Unit>()
            var attempts = 0
            downloader.onDownload = { requested, onProgress ->
                attempts += 1
                if (attempts == 1) {
                    withContext(NonCancellable) {
                        firstRelease.await()
                        onProgress(99)
                        UpdateDownloadResult.Downloaded(DownloadedUpdate(requested, "/cache/first.apk"))
                    }
                } else {
                    onProgress(10)
                    awaitCancellation()
                }
            }
            val viewModel = UpdatesViewModel(testDependencies(UpdateService(source), downloader = downloader))
            viewModel.check()
            runCurrent()
            viewModel.download()
            runCurrent()
            viewModel.cancelDownload()
            runCurrent()
            viewModel.download()
            runCurrent()
            assertEquals(UpdatePhase.Downloading(metadata, 10), viewModel.uiState.value.phase)

            firstRelease.complete(Unit)
            runCurrent()
            assertEquals(UpdatePhase.Downloading(metadata, 10), viewModel.uiState.value.phase)
        }

    @Test
    fun confirmationIntentIsConsumedOnceAndNotRepeatedOnRecreation() =
        updatesTest {
            val installer = ControlledInstaller()
            val source = ControlledReleaseSource(ReleaseFeed.Published(listOf(testRelease())))
            val viewModel =
                UpdatesViewModel(
                    testDependencies(UpdateService(source), downloader = ControlledDownloader(), installer = installer),
                )
            viewModel.check()
            runCurrent()
            viewModel.download()
            runCurrent()
            installer.installState.value = InstallState.Installing
            runCurrent()
            val intent = Intent("com.joseslavkis.agro.mobile.action.CONFIRM")
            installer.installState.value = InstallState.ConfirmationRequired(intent)
            runCurrent()
            val confirmation = assertIs<InstallState.ConfirmationRequired>(viewModel.uiState.value.install)
            assertSame(intent, confirmation.intent)
            assertSame(intent, viewModel.uiState.value.confirmation)

            viewModel.confirmationLaunched(intent)
            assertNull(viewModel.uiState.value.confirmation)
            runCurrent()
            assertNull(viewModel.uiState.value.confirmation)

            val reopened =
                UpdatesViewModel(
                    testDependencies(UpdateService(source), downloader = ControlledDownloader(), installer = installer),
                )
            runCurrent()
            val reopenedConfirmation = assertIs<InstallState.ConfirmationRequired>(reopened.uiState.value.install)
            assertSame(intent, reopenedConfirmation.intent)
            assertNull(reopened.uiState.value.confirmation)
        }

    @Test
    fun reopenedScreenObservesActiveSharedInstallerAndDoesNotSubmitAnother() =
        updatesTest {
            val installer =
                ControlledInstaller().apply {
                    canRequestPackageInstalls = true
                    installState.value = InstallState.Installing
                }
            val source = ControlledReleaseSource(ReleaseFeed.Published(listOf(testRelease())))
            val viewModel =
                UpdatesViewModel(
                    testDependencies(UpdateService(source), downloader = ControlledDownloader(), installer = installer),
                )
            assertEquals(InstallState.Installing, viewModel.uiState.value.install)
            viewModel.check()
            runCurrent()
            viewModel.download()
            runCurrent()
            assertIs<UpdatePhase.Downloaded>(viewModel.uiState.value.phase)
            viewModel.install()
            runCurrent()
            assertTrue(installer.installs.isEmpty())
        }

    @Test
    fun leavingScreenKeepsDownloadedFileWhileSharedInstallIsActive() =
        updatesTest {
            val installer =
                ControlledInstaller().apply {
                    canRequestPackageInstalls = true
                    installState.value = InstallState.Installing
                }
            val downloader = ControlledDownloader()
            val viewModel =
                UpdatesViewModel(
                    testDependencies(
                        UpdateService(ControlledReleaseSource(ReleaseFeed.Published(listOf(testRelease())))),
                        downloader = downloader,
                        installer = installer,
                    ),
                )
            viewModel.check()
            runCurrent()
            viewModel.download()
            runCurrent()
            assertIs<UpdatePhase.Downloaded>(viewModel.uiState.value.phase)
            clearViaStore(viewModel)
            assertTrue(downloader.discarded.isEmpty())

            val idleDownloader = ControlledDownloader()
            val idleViewModel =
                UpdatesViewModel(
                    testDependencies(
                        UpdateService(ControlledReleaseSource(ReleaseFeed.Published(listOf(testRelease())))),
                        downloader = idleDownloader,
                    ),
                )
            idleViewModel.check()
            runCurrent()
            idleViewModel.download()
            runCurrent()
            assertIs<UpdatePhase.Downloaded>(idleViewModel.uiState.value.phase)
            clearViaStore(idleViewModel)
            assertEquals(1, idleDownloader.discarded.size)
        }

    @Test
    fun leavingScreenWhileInstallerVerifiesKeepsDownloadedFile() =
        updatesTest {
            val installer = ControlledInstaller()
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            installer.onInstall = { _, _ ->
                started.countDown()
                release.await()
                InstallState.Installing
            }
            val downloader = ControlledDownloader()
            val viewModel =
                UpdatesViewModel(
                    testDependencies(
                        UpdateService(ControlledReleaseSource(ReleaseFeed.Published(listOf(testRelease())))),
                        downloader = downloader,
                        installer = installer,
                        ioDispatcher = Dispatchers.IO,
                    ),
                )
            viewModel.check()
            runCurrent()
            viewModel.download()
            runCurrent()
            assertIs<UpdatePhase.Downloaded>(viewModel.uiState.value.phase)
            val installJob = launch { viewModel.install() }
            runCurrent()
            withContext(Dispatchers.IO) { started.await(5, TimeUnit.SECONDS) }
            clearViaStore(viewModel)
            assertTrue(downloader.discarded.isEmpty())
            release.countDown()
            installJob.join()
        }

    private fun clearViaStore(viewModel: UpdatesViewModel) {
        val store = ViewModelStore()
        val provider =
            ViewModelProvider(
                store,
                object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T = viewModel as T
                },
            )
        assertSame(viewModel, provider[UpdatesViewModel::class.java])
        store.clear()
    }

    private fun updatesTest(block: suspend TestScope.() -> Unit) {
        runTest(dispatcher) { block() }
    }
}
