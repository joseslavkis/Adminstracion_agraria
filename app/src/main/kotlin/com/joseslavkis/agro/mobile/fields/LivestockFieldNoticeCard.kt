@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.fields

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroNoticeCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.livestock.LivestockFieldNotice

@Suppress("LongParameterList") // The card receives the notice state and its three explicit actions.
@Composable
internal fun LivestockFieldNoticeCard(
    notice: LivestockFieldNotice,
    dismissError: Boolean,
    onPrimary: () -> Unit,
    onLater: () -> Unit,
    onDismissForever: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bodyRes =
        when {
            notice.hasEligibleLivestockSectors -> R.string.livestock_notice_body
            notice.canUseWholeField -> R.string.livestock_notice_body_whole_field
            else -> R.string.livestock_notice_body_no_sectors
        }
    AgroNoticeCard(
        title = stringResource(R.string.livestock_notice_title),
        body = stringResource(bodyRes),
        modifier = modifier,
        icon = AgroIcons.LandPlot,
    ) {
        if (dismissError) {
            Text(
                text = stringResource(R.string.livestock_notice_dismiss_error),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        AgroPrimaryButton(
            text = stringResource(R.string.livestock_notice_primary),
            onClick = onPrimary,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        ) {
            AgroTextButton(
                text = stringResource(R.string.livestock_notice_secondary),
                onClick = onLater,
            )
            AgroTextButton(
                text = stringResource(R.string.livestock_notice_dismiss),
                onClick = onDismissForever,
            )
        }
    }
}

/**
 * Single inline notice slot: the sector/perimeter notice always wins and the livestock notice
 * only renders when no higher-priority field notice is visible.
 */
@Suppress("LongParameterList") // The slot wires the two contextual notice models and their actions.
@Composable
internal fun FieldInlineNoticeSlot(
    sectorNotice: FieldSectorNoticeState,
    sectorActions: FieldSectorNoticeActions,
    livestockNotice: LivestockFieldNotice?,
    livestockDismissError: Boolean,
    onLivestockPrimary: (LivestockFieldNotice) -> Unit,
    onLivestockLater: () -> Unit,
    onLivestockDismissForever: () -> Unit,
) {
    val sector = sectorNotice.notice
    if (sector != null) {
        FieldSectorNoticeCard(
            notice = sector,
            dismissFailed = sectorNotice.dismissFailed,
            actions = sectorActions,
        )
    } else if (livestockNotice != null) {
        LivestockFieldNoticeCard(
            notice = livestockNotice,
            dismissError = livestockDismissError,
            onPrimary = { onLivestockPrimary(livestockNotice) },
            onLater = onLivestockLater,
            onDismissForever = onLivestockDismissForever,
        )
    }
}

internal fun startLivestockRegistration(
    notice: LivestockFieldNotice,
    onRegisterLivestock: (() -> Unit)?,
    onAddSector: () -> Unit,
) {
    when {
        notice.hasEligibleLivestockSectors && onRegisterLivestock != null -> onRegisterLivestock()
        notice.hasEligibleLivestockSectors -> onAddSector()
        notice.canUseWholeField -> onRegisterLivestock?.invoke()
        else -> onAddSector()
    }
}
