package com.joseslavkis.agro.mobile.core.data.updates

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateAlertState
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateAlertStore
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheckRecord
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheckStore
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateMetadata
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant

internal const val UPDATE_CHECK_PREFERENCES = "update_checks"

class SharedPreferencesUpdateCheckStore(
    context: Context,
) : UpdateCheckStore,
    UpdateAlertStore {
    private val preferences =
        context.applicationContext.getSharedPreferences(UPDATE_CHECK_PREFERENCES, Context.MODE_PRIVATE)

    override fun read(): UpdateCheckRecord =
        UpdateCheckRecord(
            lastAutomaticCheckAt = preferences.instant(KEY_LAST_AUTOMATIC_CHECK),
            rateLimitedUntil = preferences.instant(KEY_RATE_LIMITED_UNTIL),
            availableUpdate = preferences.availableUpdate(),
            automaticRetryAt = preferences.instant(KEY_AUTOMATIC_RETRY_AT),
            automaticFailureCount = preferences.getInt(KEY_AUTOMATIC_FAILURE_COUNT, 0).coerceAtLeast(0),
        )

    @SuppressLint("ApplySharedPref") // The cooldown must be durable before a request starts.
    override fun write(record: UpdateCheckRecord) {
        val editor =
            preferences
                .edit()
                .putInstant(KEY_LAST_AUTOMATIC_CHECK, record.lastAutomaticCheckAt)
                .putInstant(KEY_RATE_LIMITED_UNTIL, record.rateLimitedUntil)
                .putMetadata(KEY_AVAILABLE_UPDATE, record.availableUpdate)
                .putInstant(KEY_AUTOMATIC_RETRY_AT, record.automaticRetryAt)
                .putInt(KEY_AUTOMATIC_FAILURE_COUNT, record.automaticFailureCount.coerceAtLeast(0))
        // commit() false means the disk write failed; Android keeps the in-memory value, so the
        // current process still honors the latest policy without blocking, retrying in a loop or
        // touching SQLite user data.
        editor.commit()
    }

    override fun readAlertState(): UpdateAlertState =
        UpdateAlertState(
            notifiedVersionCode = preferences.positiveLong(KEY_NOTIFIED_VERSION_CODE),
            dismissedNoticeVersionCode = preferences.positiveLong(KEY_DISMISSED_NOTICE_VERSION_CODE),
        )

    @SuppressLint("ApplySharedPref") // Notification deduplication must survive process death.
    override fun writeAlertState(state: UpdateAlertState) {
        val editor =
            preferences
                .edit()
                .putPositiveLong(KEY_NOTIFIED_VERSION_CODE, state.notifiedVersionCode)
                .putPositiveLong(KEY_DISMISSED_NOTICE_VERSION_CODE, state.dismissedNoticeVersionCode)
        // Best effort like write(): if disk persistence fails, in-memory deduplication still holds
        // for this process and a later check or dismissal rewrites the full alert state.
        editor.commit()
    }
}

private fun SharedPreferences.instant(key: String): Instant? {
    if (!contains(key)) return null
    return Instant.ofEpochMilli(getLong(key, 0L))
}

private fun SharedPreferences.positiveLong(key: String): Long? {
    if (!contains(key)) return null
    return getLong(key, 0L).takeIf { it > 0L }
}

private fun SharedPreferences.Editor.putPositiveLong(
    key: String,
    value: Long?,
): SharedPreferences.Editor = if (value == null) remove(key) else putLong(key, value)

private fun SharedPreferences.availableUpdate(): UpdateMetadata? =
    getString(KEY_AVAILABLE_UPDATE, null)?.let { encoded ->
        try {
            JSONObject(encoded).toMetadata()
        } catch (_: JSONException) {
            null
        }
    }

private fun SharedPreferences.Editor.putInstant(
    key: String,
    value: Instant?,
): SharedPreferences.Editor = if (value == null) remove(key) else putLong(key, value.toEpochMilli())

private fun SharedPreferences.Editor.putMetadata(
    key: String,
    value: UpdateMetadata?,
): SharedPreferences.Editor = if (value == null) remove(key) else putString(key, value.encode())

private fun UpdateMetadata.encode(): String =
    JSONObject()
        .put("schemaVersion", schemaVersion)
        .put("versionName", versionName)
        .put("versionCode", versionCode)
        .put("applicationId", applicationId)
        .put("minSdk", minSdk)
        .put("downloadUrl", downloadUrl)
        .put("sizeBytes", sizeBytes)
        .put("sha256", sha256)
        .put("publishedAt", publishedAt)
        .put("releaseNotes", releaseNotes)
        .put("signingCertificateSha256", signingCertificateSha256)
        .put("sourceCommit", sourceCommit)
        .toString()

private const val KEY_LAST_AUTOMATIC_CHECK = "lastAutomaticCheckAt"
private const val KEY_RATE_LIMITED_UNTIL = "rateLimitedUntil"
private const val KEY_AVAILABLE_UPDATE = "availableUpdate"
private const val KEY_AUTOMATIC_RETRY_AT = "automaticRetryAt"
private const val KEY_AUTOMATIC_FAILURE_COUNT = "automaticFailureCount"
private const val KEY_NOTIFIED_VERSION_CODE = "notifiedVersionCode"
private const val KEY_DISMISSED_NOTICE_VERSION_CODE = "dismissedNoticeVersionCode"
