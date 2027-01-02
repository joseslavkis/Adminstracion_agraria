@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.fields

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroNoticeCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTonalButton
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.livestock.canUseWholeFieldForLivestock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface FieldSectorNotice {
    data object NeedsPerimeter : FieldSectorNotice

    data class OfferSectors(
        val classification: FieldClassification,
    ) : FieldSectorNotice
}

data class FieldSectorNoticeState(
    val notice: FieldSectorNotice? = null,
    val dismissFailed: Boolean = false,
)

/** Per-field durable dismissal of the contextual sector notice. */
interface SectorNoticeDismissal {
    suspend fun isDismissed(fieldId: FieldId): Boolean

    suspend fun dismiss(fieldId: FieldId): Boolean
}

internal class FieldNoticePreferences(
    context: Context,
) : SectorNoticeDismissal {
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
            preferences.edit().putStringSet(DISMISSED_FIELDS_KEY, current).commit()
        }

    private companion object {
        const val DISCOVERY_PREFERENCES = "feature_discovery"
        const val DISMISSED_FIELDS_KEY = "sector_notice_dismissed_fields"
    }
}

internal fun resolveFieldSectorNotice(
    field: Field?,
    sectors: List<FieldSector>,
    postponed: Boolean,
    dismissed: Boolean?,
): FieldSectorNotice? =
    when {
        field == null -> null
        field.boundary == null -> FieldSectorNotice.NeedsPerimeter
        field.canUseWholeFieldForLivestock(sectors) -> null
        sectors.isNotEmpty() -> null
        dismissed != false || postponed -> null
        else -> FieldSectorNotice.OfferSectors(field.activities.classification)
    }

internal data class FieldSectorNoticeActions(
    val onDelimitSectors: () -> Unit,
    val onPostpone: () -> Unit,
    val onDismiss: () -> Unit,
    val onEditBoundary: () -> Unit,
)

@Composable
internal fun FieldSectorNoticeCard(
    notice: FieldSectorNotice,
    dismissFailed: Boolean,
    actions: FieldSectorNoticeActions,
) {
    when (notice) {
        FieldSectorNotice.NeedsPerimeter -> {
            AgroNoticeCard(
                title = stringResource(R.string.sector_notice_needs_perimeter_title),
                body = stringResource(R.string.sector_notice_needs_perimeter_body),
                icon = AgroIcons.Map,
            ) {
                AgroTonalButton(
                    text = stringResource(R.string.sector_notice_delimitar_campo),
                    onClick = actions.onEditBoundary,
                    icon = AgroIcons.Map,
                )
            }
        }

        is FieldSectorNotice.OfferSectors -> {
            val bodyRes =
                when (notice.classification) {
                    FieldClassification.AGRICULTURAL -> R.string.sector_notice_offer_agricultural
                    FieldClassification.LIVESTOCK -> R.string.sector_notice_offer_livestock
                    FieldClassification.MIXED -> R.string.sector_notice_offer_mixed
                }
            AgroNoticeCard(
                title = stringResource(R.string.sector_notice_offer_title),
                body = stringResource(bodyRes),
                icon = AgroIcons.Split,
            ) {
                if (dismissFailed) {
                    Text(
                        stringResource(R.string.sector_notice_dismiss_error),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm)) {
                    AgroTonalButton(
                        stringResource(R.string.sector_notice_delimit),
                        actions.onDelimitSectors,
                    )
                    AgroTextButton(
                        stringResource(R.string.sector_notice_later),
                        actions.onPostpone,
                    )
                    AgroTextButton(
                        stringResource(R.string.sector_notice_never),
                        actions.onDismiss,
                    )
                }
            }
        }
    }
}
