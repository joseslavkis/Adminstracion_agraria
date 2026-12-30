package com.joseslavkis.agro.mobile.updates

import com.joseslavkis.agro.mobile.core.domain.updates.DownloadedUpdate
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFeed
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloadFailure
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloadResult
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateDownloadStateTest {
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
    fun progressIsMonotonicAndMovesToVerificationBeforeReportingDownloaded() =
        runTest(dispatcher) {
            val metadata = testMetadata()
            val source = ControlledReleaseSource(ReleaseFeed.Published(listOf(testRelease(metadata))))
            val downloader = ControlledDownloader()
            val progressGate = CompletableDeferred<Unit>()
            val verifyingGate = CompletableDeferred<Unit>()
            downloader.onDownload = { requested, onProgress ->
                onProgress(1024)
                onProgress(512)
                progressGate.await()
                onProgress(metadata.sizeBytes)
                onProgress(metadata.sizeBytes)
                verifyingGate.await()
                UpdateDownloadResult.Downloaded(DownloadedUpdate(requested, "/cache/agro-update.apk"))
            }
            val viewModel = UpdatesViewModel(testDependencies(UpdateService(source), downloader = downloader))
            viewModel.check()
            runCurrent()
            viewModel.download()
            runCurrent()
            assertEquals(UpdatePhase.Downloading(metadata, 1024), viewModel.uiState.value.phase)

            progressGate.complete(Unit)
            runCurrent()
            assertEquals(UpdatePhase.Verifying(metadata), viewModel.uiState.value.phase)

            verifyingGate.complete(Unit)
            runCurrent()
            assertEquals(
                UpdatePhase.Downloaded(DownloadedUpdate(metadata, "/cache/agro-update.apk")),
                viewModel.uiState.value.phase,
            )
        }

    @Test
    fun verificationFailurePreservesMetadataForRetry() =
        runTest(dispatcher) {
            val metadata = testMetadata()
            val source = ControlledReleaseSource(ReleaseFeed.Published(listOf(testRelease(metadata))))
            val downloader = ControlledDownloader()
            downloader.onDownload = { requested, onProgress ->
                onProgress(requested.sizeBytes)
                UpdateDownloadResult.Failed(UpdateDownloadFailure.CHECKSUM_MISMATCH)
            }
            val viewModel = UpdatesViewModel(testDependencies(UpdateService(source), downloader = downloader))
            viewModel.check()
            runCurrent()
            viewModel.download()
            runCurrent()
            assertEquals(
                UpdatePhase.DownloadFailed(metadata, UpdateDownloadFailure.CHECKSUM_MISMATCH),
                viewModel.uiState.value.phase,
            )
        }

    @Test
    fun cancellingDuringVerificationStopsTheTransferAndIgnoresLateCallbacks() =
        runTest(dispatcher) {
            val metadata = testMetadata()
            val source = ControlledReleaseSource(ReleaseFeed.Published(listOf(testRelease(metadata))))
            val downloader = ControlledDownloader()
            var lateProgress: ((Long) -> Unit)? = null
            downloader.onDownload = { requested, onProgress ->
                lateProgress = onProgress
                onProgress(requested.sizeBytes)
                awaitCancellation()
            }
            val viewModel = UpdatesViewModel(testDependencies(UpdateService(source), downloader = downloader))
            viewModel.check()
            runCurrent()
            viewModel.download()
            runCurrent()
            assertEquals(UpdatePhase.Verifying(metadata), viewModel.uiState.value.phase)

            viewModel.cancelDownload()
            assertEquals(UpdatePhase.DownloadCancelled(metadata), viewModel.uiState.value.phase)
            runCurrent()
            lateProgress?.invoke(1)
            assertEquals(UpdatePhase.DownloadCancelled(metadata), viewModel.uiState.value.phase)
        }

    @Test
    fun installerVerifyingAndPreparingStatesKeepTheDownloadedUpdateBusy() =
        runTest(dispatcher) {
            val metadata = testMetadata()
            val source = ControlledReleaseSource(ReleaseFeed.Published(listOf(testRelease(metadata))))
            val installer = ControlledInstaller()
            installer.onInstall = { _, _ -> InstallState.Verifying }
            val viewModel =
                UpdatesViewModel(testDependencies(UpdateService(source), installer = installer))
            viewModel.check()
            runCurrent()
            viewModel.download()
            runCurrent()
            assertIs<UpdatePhase.Downloaded>(viewModel.uiState.value.phase)

            viewModel.install()
            runCurrent()
            val verifying = viewModel.uiState.value.install
            assertEquals(InstallState.Verifying, verifying)
            assertTrue(verifying.isOngoing())

            installer.installState.value = InstallState.Preparing
            runCurrent()
            val preparing = viewModel.uiState.value.install
            assertEquals(InstallState.Preparing, preparing)
            assertTrue(preparing.isOngoing())
        }
}
