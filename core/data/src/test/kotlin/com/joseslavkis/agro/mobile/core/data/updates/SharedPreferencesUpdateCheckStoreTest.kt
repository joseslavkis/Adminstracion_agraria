package com.joseslavkis.agro.mobile.core.data.updates

import android.content.Context
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateAlertState
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheckRecord
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateMetadata
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SharedPreferencesUpdateCheckStoreTest {
    private val context = RuntimeEnvironment.getApplication()

    @BeforeTest
    fun clearPreferences() {
        context
            .getSharedPreferences(UPDATE_CHECK_PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun freshStoreHasNoRecordedChecksOrRateLimit() {
        val store = SharedPreferencesUpdateCheckStore(context)
        val record = store.read()
        assertNull(record.lastAutomaticCheckAt)
        assertNull(record.rateLimitedUntil)
        assertNull(record.automaticRetryAt)
        assertEquals(0, record.automaticFailureCount)
        assertEquals(UpdateAlertState(), store.readAlertState())
    }

    @Test
    fun persistsAndClearsAlertDeduplicationStateAcrossStoreInstances() {
        val state = UpdateAlertState(notifiedVersionCode = 4, dismissedNoticeVersionCode = 3)
        SharedPreferencesUpdateCheckStore(context).writeAlertState(state)
        assertEquals(state, SharedPreferencesUpdateCheckStore(context).readAlertState())

        SharedPreferencesUpdateCheckStore(context).writeAlertState(UpdateAlertState())
        assertEquals(UpdateAlertState(), SharedPreferencesUpdateCheckStore(context).readAlertState())
    }

    @Test
    fun ignoresNonPositiveAlertVersionCodesFromCorruptPreferences() {
        context
            .getSharedPreferences(UPDATE_CHECK_PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .putLong("notifiedVersionCode", -1L)
            .putLong("dismissedNoticeVersionCode", 0L)
            .commit()

        assertEquals(UpdateAlertState(), SharedPreferencesUpdateCheckStore(context).readAlertState())
    }

    @Test
    fun persistsAndClearsTransientAutomaticRetryStateAcrossStoreInstances() {
        val automatic = Instant.parse("2026-12-28T12:00:00Z")
        val retry = Instant.parse("2026-12-28T12:05:00Z")
        val record =
            UpdateCheckRecord(
                lastAutomaticCheckAt = automatic,
                automaticRetryAt = retry,
                automaticFailureCount = 3,
            )

        SharedPreferencesUpdateCheckStore(context).write(record)
        assertEquals(record, SharedPreferencesUpdateCheckStore(context).read())

        SharedPreferencesUpdateCheckStore(context).write(
            UpdateCheckRecord(lastAutomaticCheckAt = automatic),
        )
        val cleared = SharedPreferencesUpdateCheckStore(context).read()
        assertEquals(automatic, cleared.lastAutomaticCheckAt)
        assertNull(cleared.automaticRetryAt)
        assertEquals(0, cleared.automaticFailureCount)
    }

    @Test
    fun persistsAutomaticCheckAndRateLimitAcrossStoreInstances() {
        val automatic = Instant.parse("2026-12-28T12:00:00Z")
        val retry = Instant.parse("2026-12-28T12:02:00Z")
        val record = UpdateCheckRecord(lastAutomaticCheckAt = automatic, rateLimitedUntil = retry)

        SharedPreferencesUpdateCheckStore(context).write(record)

        assertEquals(record, SharedPreferencesUpdateCheckStore(context).read())
    }

    @Test
    fun clearsEachFieldWhenTheRecordNoLongerHasIt() {
        val store = SharedPreferencesUpdateCheckStore(context)
        store.write(
            UpdateCheckRecord(
                lastAutomaticCheckAt = Instant.parse("2026-12-28T12:00:00Z"),
                rateLimitedUntil = Instant.parse("2026-12-28T12:05:00Z"),
            ),
        )
        store.write(
            UpdateCheckRecord(
                lastAutomaticCheckAt = Instant.parse("2026-12-29T12:00:00Z"),
                rateLimitedUntil = null,
            ),
        )

        val record = store.read()
        assertEquals(Instant.parse("2026-12-29T12:00:00Z"), record.lastAutomaticCheckAt)
        assertNull(record.rateLimitedUntil)
    }

    @Test
    fun persistsAndClearsTheAvailableUpdateOfferAcrossStoreInstances() {
        val metadata = metadata()
        val record =
            UpdateCheckRecord(
                lastAutomaticCheckAt = Instant.parse("2026-12-28T12:00:00Z"),
                availableUpdate = metadata,
            )
        SharedPreferencesUpdateCheckStore(context).write(record)
        assertEquals(record, SharedPreferencesUpdateCheckStore(context).read())

        SharedPreferencesUpdateCheckStore(context).write(record.copy(availableUpdate = null))
        assertNull(SharedPreferencesUpdateCheckStore(context).read().availableUpdate)
    }

    @Test
    fun corruptStoredOfferIsReadAsMissingWithoutFailingTheRecord() {
        val automatic = Instant.parse("2026-12-28T12:00:00Z")
        SharedPreferencesUpdateCheckStore(context).write(UpdateCheckRecord(lastAutomaticCheckAt = automatic))
        context
            .getSharedPreferences(UPDATE_CHECK_PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .putString("availableUpdate", "not json")
            .commit()

        val record = SharedPreferencesUpdateCheckStore(context).read()
        assertEquals(automatic, record.lastAutomaticCheckAt)
        assertNull(record.availableUpdate)
    }

    private fun metadata(): UpdateMetadata =
        UpdateMetadata(
            schemaVersion = 1,
            versionName = "1.1.0",
            versionCode = 3,
            applicationId = "com.joseslavkis.agro.mobile",
            minSdk = 34,
            downloadUrl = "https://github.com/example/agro/releases/download/v1.1.0/agro-v1.1.0.apk",
            sizeBytes = 1024,
            sha256 = "b".repeat(64),
            publishedAt = "2026-12-28T12:00:00Z",
            releaseNotes = "Mejoras de estabilidad",
            signingCertificateSha256 = "a".repeat(64),
            sourceCommit = "c".repeat(40),
        )
}
