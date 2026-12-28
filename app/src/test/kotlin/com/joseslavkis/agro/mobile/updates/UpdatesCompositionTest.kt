package com.joseslavkis.agro.mobile.updates

import com.joseslavkis.agro.mobile.updateRepositoryFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class UpdatesCompositionTest {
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
    fun missingDistributionRepositoryLeavesUpdatesExplicitlyUnconfigured() {
        val downloader = ControlledDownloader()
        val installer = ControlledInstaller()
        val dependencies =
            createUpdateDependencies(
                repository = null,
                installed = testInstalledVersion(),
                downloader = downloader,
                installer = installer,
            )

        assertNull(dependencies.service)
        assertSame(downloader, dependencies.downloader)
        assertSame(installer, dependencies.installer)
        assertEquals(testInstalledVersion(), dependencies.installed)
        val viewModel = UpdatesViewModel(dependencies)
        assertFalse(viewModel.uiState.value.configured)
        assertEquals(UpdatePhase.Idle, viewModel.uiState.value.phase)
    }

    @Test
    fun authorizedRepositoryWiresRealUpdateServiceWithSuppliedInstalledAppAndDownloader() {
        val downloader = ControlledDownloader()
        val installer = ControlledInstaller()
        val dependencies =
            createUpdateDependencies(
                repository = "example/agro",
                installed = testInstalledVersion(),
                downloader = downloader,
                installer = installer,
            )

        assertNotNull(dependencies.service)
        assertSame(downloader, dependencies.downloader)
        assertSame(installer, dependencies.installer)
        assertTrue(UpdatesViewModel(dependencies).uiState.value.configured)
    }

    @Test
    fun appConsumesTheAuthorizedPublicProjectRepository() {
        val dependencies =
            createUpdateDependencies(
                repository = UPDATE_REPOSITORY,
                installed = testInstalledVersion(),
                downloader = ControlledDownloader(),
                installer = ControlledInstaller(),
            )

        assertNotNull(dependencies.service)
        assertTrue(UpdatesViewModel(dependencies).uiState.value.configured)
    }

    @Test
    fun debugBuildsDisableFeedWhileNonDebugBuildsUseConfiguredControlledChannel() {
        assertEquals(UPDATE_REPOSITORY, updateRepositoryFor(debuggable = false, configured = UPDATE_REPOSITORY))
        assertNull(updateRepositoryFor(debuggable = true, configured = UPDATE_REPOSITORY))
        assertNull(updateRepositoryFor(debuggable = false, configured = "  "))
        assertNull(updateRepositoryFor(debuggable = false, configured = null))
        assertEquals("owner/controlled", updateRepositoryFor(debuggable = false, configured = " owner/controlled "))
    }

    @Test
    fun notificationOptInRequestsPermissionVoluntarilyAndFallsBackToSettings() {
        assertEquals(
            NotificationOptInAction.RequestPermission,
            notificationOptInAction(
                notificationsAvailable = false,
                permissionRequested = false,
                canRequestPermission = true,
                canOpenSettings = true,
            ),
        )
        assertEquals(
            NotificationOptInAction.OpenSettings,
            notificationOptInAction(
                notificationsAvailable = false,
                permissionRequested = true,
                canRequestPermission = true,
                canOpenSettings = true,
            ),
        )
        assertEquals(
            NotificationOptInAction.OpenSettings,
            notificationOptInAction(
                notificationsAvailable = false,
                permissionRequested = false,
                canRequestPermission = false,
                canOpenSettings = true,
            ),
        )
        assertNull(
            notificationOptInAction(
                notificationsAvailable = true,
                permissionRequested = false,
                canRequestPermission = true,
                canOpenSettings = true,
            ),
        )
        assertNull(
            notificationOptInAction(
                notificationsAvailable = false,
                permissionRequested = true,
                canRequestPermission = false,
                canOpenSettings = false,
            ),
        )
    }
}
