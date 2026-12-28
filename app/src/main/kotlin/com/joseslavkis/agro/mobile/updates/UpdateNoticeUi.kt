@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.updates

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroNoticeCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroSecondaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import kotlinx.coroutines.flow.StateFlow

data class UpdateNoticeUi(
    val notice: StateFlow<UpdateNotice?>,
    val onDismiss: () -> Unit,
)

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
    ) {
        AgroSecondaryButton(stringResource(R.string.updates_action_view), onOpenUpdates)
        AgroTextButton(stringResource(R.string.update_notice_dismiss), onDismiss)
    }
}
