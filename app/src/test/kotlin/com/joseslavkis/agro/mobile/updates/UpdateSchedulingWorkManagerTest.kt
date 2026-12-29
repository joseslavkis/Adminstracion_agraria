package com.joseslavkis.agro.mobile.updates

import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateSchedulingWorkManagerTest {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var manager: WorkManager
    private val now = Instant.parse("2026-12-28T12:00:00Z")
    private val scheduler =
        UpdateScheduler(
            WorkManagerUpdateWorkGateway(context),
            Clock.fixed(now, ZoneOffset.UTC),
        )

    @BeforeTest
    fun initializeWorkManager() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        manager = WorkManager.getInstance(context)
    }

    @Test
    fun repeatedOpenAndPeriodicEnqueuesKeepOnePersistentConnectedWork() =
        runBlocking {
            scheduler.ensurePeriodic()
            scheduler.ensurePeriodic()
            scheduler.checkOnOpen()
            scheduler.checkOnOpen()

            val periodic =
                manager.getWorkInfosForUniqueWork(UPDATE_PERIODIC_WORK_NAME).get().single()
            val open =
                manager.getWorkInfosByTag(UPDATE_WORK_TAG).get().single {
                    it.id != periodic.id && it.periodicityInfo == null
                }

            assertEquals(WorkInfo.State.ENQUEUED, periodic.state)
            assertEquals(NetworkType.CONNECTED, periodic.constraints.requiredNetworkType)
            assertEquals(Duration.ofHours(2).toMillis(), periodic.periodicityInfo?.repeatIntervalMillis)
            assertEquals(1, manager.getWorkInfosForUniqueWork(UPDATE_PERIODIC_WORK_NAME).get().size)
            assertEquals(WorkInfo.State.ENQUEUED, open.state)
            assertEquals(NetworkType.CONNECTED, open.constraints.requiredNetworkType)
            assertEquals(2, manager.getWorkInfosByTag(UPDATE_WORK_TAG).get().size)
        }

    @Test
    fun retryTargetsAreUniqueAndKeepTheConnectedConstraint() =
        runBlocking {
            val target = now.plusSeconds(300)
            scheduler.scheduleRetry(target)
            scheduler.scheduleRetry(target)
            scheduler.scheduleRetry(now.plusSeconds(900))

            val retries =
                manager
                    .getWorkInfosByTag(UPDATE_WORK_TAG)
                    .get()
                    .filter { it.periodicityInfo == null }
            val targetWork = manager.getWorkInfosForUniqueWork(updateRetryWorkName(target)).get().single()
            val otherWork =
                manager.getWorkInfosForUniqueWork(updateRetryWorkName(now.plusSeconds(900))).get().single()

            assertEquals(2, retries.size)
            assertEquals(300_000L, targetWork.initialDelayMillis)
            assertEquals(900_000L, otherWork.initialDelayMillis)
            retries.forEach {
                assertEquals(WorkInfo.State.ENQUEUED, it.state)
                assertEquals(NetworkType.CONNECTED, it.constraints.requiredNetworkType)
            }
        }
}
