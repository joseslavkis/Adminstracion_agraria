package com.joseslavkis.agro.mobile.home

import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SectorDiscoveryTest {
    @Test
    fun acknowledgmentIsReadByANewInstance() =
        runTest {
            val app = RuntimeEnvironment.getApplication()
            val discovery = SectorDiscovery(app)
            assertFalse(discovery.isAcknowledged())
            assertTrue(discovery.acknowledge())
            assertTrue(SectorDiscovery(app).isAcknowledged())
        }

    @Test
    fun eligibilityRequiresMatchingReleaseAndPendingFields() {
        fun eligible(
            installed: Long?,
            feature: Long,
            pending: Boolean,
        ): Boolean = sectorDiscoveryEligible(installed, feature, pending)

        assertTrue(eligible(14, 14, true))
        assertFalse(eligible(14, 14, false))
        assertFalse(eligible(15, 14, true))
        assertFalse(eligible(13, 14, true))
        assertFalse(eligible(null, 14, true))
        assertFalse(eligible(14, 0, true))
        val release = SECTOR_FEATURE_RELEASE_VERSION_CODE
        assertTrue(sectorDiscoveryEligible(installedVersionCode = release, hasPendingFields = true))
        assertFalse(sectorDiscoveryEligible(installedVersionCode = release + 1, hasPendingFields = true))
    }

    @Test
    fun sectorDiscoveryStaysPinnedToItsReleaseAndExpiresOnLaterReleases() {
        assertEquals(14L, SECTOR_FEATURE_RELEASE_VERSION_CODE)
        assertFalse(sectorDiscoveryEligible(installedVersionCode = 17L, hasPendingFields = true))
        assertFalse(sectorDiscoveryEligible(installedVersionCode = 16L, hasPendingFields = true))
    }
}
