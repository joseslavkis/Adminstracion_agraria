@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.updates

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroNoticeCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTonalButton
import kotlinx.coroutines.flow.StateFlow

data class UpdateNoticeUi(
    val notice: StateFlow<UpdateNotice?>,
    val onDismiss: () -> Unit,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UpdateNoticeBanner(
    notice: UpdateNotice,
    onOpenUpdates: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AgroNoticeCard(
        title = stringResource(R.string.update_notice_title, notice.available.versionName),
        body =
            stringResource(
                R.string.update_notice_body,
                notice.installedVersionName,
                notice.installedVersionCode,
            ),
        modifier = modifier,
        icon = AgroIcons.Download,
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        ) {
            AgroTonalButton(
                text = stringResource(R.string.updates_action_view),
                onClick = onOpenUpdates,
                icon = AgroIcons.ArrowRight,
            )
            AgroTextButton(stringResource(R.string.update_notice_dismiss), onDismiss)
        }
    }
}
