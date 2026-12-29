package com.joseslavkis.agro.mobile.home

import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BoundaryDiscoveryTest {
    @Test
    fun acknowledgmentIsReadByANewInstance() =
        runTest {
            val app = RuntimeEnvironment.getApplication()
            val discovery = BoundaryDiscovery(app)
            assertFalse(discovery.isAcknowledged())
            assertTrue(discovery.acknowledge())
            assertTrue(BoundaryDiscovery(app).isAcknowledged())
        }
}
