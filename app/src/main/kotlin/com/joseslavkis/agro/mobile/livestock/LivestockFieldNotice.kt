package com.joseslavkis.agro.mobile.livestock

import android.annotation.SuppressLint
import android.content.Context
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.livestock.canUseWholeFieldForLivestock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LivestockFieldNotice(
    val hasEligibleLivestockSectors: Boolean,
    val canUseWholeField: Boolean = false,
)

@Suppress("LongParameterList") // The notice preconditions are passed explicitly by the caller.
internal fun resolveLivestockFieldNotice(
    field: Field?,
    sectors: List<FieldSector>,
    hasLivestockHistory: Boolean?,
    higherPriorityFieldNoticeVisible: Boolean,
    postponed: Boolean,
    dismissed: Boolean?,
): LivestockFieldNotice? =
    when {
        field == null -> {
            null
        }

        !field.activities.livestock -> {
            null
        }

        higherPriorityFieldNoticeVisible -> {
            null
        }

        hasLivestockHistory != false -> {
            null
        }

        dismissed != false || postponed -> {
            null
        }

        else -> {
            LivestockFieldNotice(
                hasEligibleLivestockSectors =
                    sectors.any { it.classification == SectorClassification.LIVESTOCK && it.fieldId == field.id },
                canUseWholeField = field.canUseWholeFieldForLivestock(sectors),
            )
        }
    }

/** Per-field durable dismissal of the contextual livestock notice. */
interface LivestockNoticeDismissal {
    suspend fun isDismissed(fieldId: FieldId): Boolean

    suspend fun dismiss(fieldId: FieldId): Boolean
}

internal class SharedPreferencesLivestockNoticeStore(
    context: Context,
) : LivestockNoticeDismissal {
    private val preferences =
        context.applicationContext.getSharedPreferences(DISCOVERY_PREFERENCES, Context.MODE_PRIVATE)

    override suspend fun isDismissed(fieldId: FieldId): Boolean =
        withContext(Dispatchers.IO) {
            preferences.getStringSet(DISMISSED_FIELDS_KEY, emptySet())?.contains(fieldId.value) == true
        }

    @SuppressLint("ApplySharedPref") // The permanent dismissal must be durable before hiding the notice.
    override suspend fun dismiss(fieldId: FieldId): Boolean =
        withContext(Dispatchers.IO) {
            val current = preferences.getStringSet(DISMISSED_FIELDS_KEY, emptySet()).orEmpty().toMutableSet()
            current.add(fieldId.value)
            preferences.edit().putStringSet(DISMISSED_FIELDS_KEY, current.toSet()).commit()
        }

    private companion object {
        const val DISCOVERY_PREFERENCES = "feature_discovery"
        const val DISMISSED_FIELDS_KEY = "livestock_notice_dismissed_fields"
    }
}
