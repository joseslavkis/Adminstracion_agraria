package com.joseslavkis.agro.mobile.updates

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import kotlinx.coroutines.test.runTest
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

class AutomaticUpdateRunnerTest {
    private val now = Instant.parse("2026-12-28T12:00:00Z")

    @Test
    fun schedulerKeepsOnePeriodicRequestAndUsesTwoHourPolicyInterval() =
        runTest {
            val gateway = RecordingGateway()
            val scheduler = UpdateScheduler(gateway, Clock.fixed(now, ZoneOffset.UTC))

            scheduler.ensurePeriodic()
            scheduler.ensurePeriodic()
            scheduler.checkOnOpen()
            scheduler.checkOnOpen()

            assertEquals(2, gateway.periodic.size)
            gateway.periodic.forEach {
                assertEquals(UPDATE_PERIODIC_WORK_NAME, it.name)
                assertEquals(ExistingPeriodicWorkPolicy.KEEP, it.policy)
                assertEquals(Duration.ofHours(2), it.interval)
                assertEquals(Duration.ofHours(2), it.initialDelay)
            }
            assertEquals(2, gateway.unique.size)
            gateway.unique.forEach {
                assertEquals(ExistingWorkPolicy.KEEP, it.policy)
                assertEquals(Duration.ZERO, it.initialDelay)
            }
        }

    @Test
    fun schedulerUsesPolicyRetryInstantAndDeduplicatesItsUniqueName() =
        runTest {
            val gateway = RecordingGateway()
            val scheduler = UpdateScheduler(gateway, MutableClock(now))

            val first = now.plusSeconds(300)
            scheduler.scheduleRetry(first)
            scheduler.scheduleRetry(first)

            assertEquals(2, gateway.unique.size)
            assertEquals(updateRetryWorkName(first), gateway.unique.first().name)
            assertEquals(ExistingWorkPolicy.KEEP, gateway.unique.first().policy)
            assertEquals(Duration.ofSeconds(300), gateway.unique.first().initialDelay)

            scheduler.scheduleRetry(now.plus(Duration.ofDays(2)))
            assertEquals(Duration.ofHours(6), gateway.unique.last().initialDelay)

            scheduler.scheduleRetry(now.minusSeconds(10))
            assertEquals(Duration.ZERO, gateway.unique.last().initialDelay)
            assertEquals(updateRetryWorkName(now.minusSeconds(10)), gateway.unique.last().name)
        }

    private data class PeriodicCall(
        val name: String,
        val policy: ExistingPeriodicWorkPolicy,
        val interval: Duration,
        val initialDelay: Duration,
    )

    private data class UniqueCall(
        val name: String,
        val policy: ExistingWorkPolicy,
        val initialDelay: Duration,
    )

    private class RecordingGateway : UpdateWorkGateway {
        val periodic = mutableListOf<PeriodicCall>()
        val unique = mutableListOf<UniqueCall>()

        override suspend fun enqueuePeriodic(
            name: String,
            policy: ExistingPeriodicWorkPolicy,
            interval: Duration,
            initialDelay: Duration,
        ) {
            periodic += PeriodicCall(name, policy, interval, initialDelay)
        }

        override suspend fun enqueueUnique(
            name: String,
            policy: ExistingWorkPolicy,
            initialDelay: Duration,
        ) {
            unique += UniqueCall(name, policy, initialDelay)
        }
    }
}
