@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase.

package com.joseslavkis.agro.mobile.home

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroNoticeCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTonalButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DISCOVERY_PREFERENCES = "feature_discovery"
internal const val BOUNDARY_FEATURE_ID = "field_boundary_satellite"

internal class BoundaryDiscovery(
    context: Context,
) {
    private val app = context.applicationContext

    suspend fun isAcknowledged(): Boolean =
        withContext(Dispatchers.IO) {
            app.getSharedPreferences(DISCOVERY_PREFERENCES, Context.MODE_PRIVATE).getBoolean(BOUNDARY_FEATURE_ID, false)
        }

    @SuppressLint("ApplySharedPref") // Both actions require a durable acknowledgement before leaving the notice.
    suspend fun acknowledge(): Boolean =
        withContext(Dispatchers.IO) {
            app
                .getSharedPreferences(DISCOVERY_PREFERENCES, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(BOUNDARY_FEATURE_ID, true)
                .commit()
        }
}

internal class BoundaryDiscoveryState(
    val visible: Boolean,
    val saving: Boolean,
    val failed: Boolean,
    val acknowledge: (() -> Unit) -> Unit,
)

@Composable
internal fun rememberBoundaryDiscovery(): BoundaryDiscoveryState {
    val context = LocalContext.current
    val discovery = remember(context) { BoundaryDiscovery(context) }
    val scope = rememberCoroutineScope()
    var visible by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(discovery) { visible = !discovery.isAcknowledged() }

    fun acknowledge(onSaved: () -> Unit) {
        if (saving) return
        saving = true
        failed = false
        scope.launch {
            val stored = discovery.acknowledge()
            saving = false
            failed = !stored
            if (stored) {
                visible = false
                onSaved()
            }
        }
    }
    return BoundaryDiscoveryState(visible, saving, failed, ::acknowledge)
}

@Composable
internal fun BoundaryDiscoveryNotice(
    discovery: BoundaryDiscoveryState,
    onOpenFields: () -> Unit,
) {
    AgroNoticeCard(
        title = stringResource(R.string.boundary_discovery_title),
        body = stringResource(R.string.boundary_discovery_description),
        icon = AgroIcons.Map,
    ) {
        if (discovery.failed) {
            Text(
                stringResource(R.string.boundary_discovery_acknowledgment_error),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm)) {
            AgroTonalButton(
                stringResource(R.string.boundary_discovery_open_fields),
                { discovery.acknowledge(onOpenFields) },
                enabled = !discovery.saving,
            )
            AgroTextButton(
                stringResource(R.string.boundary_discovery_dismiss),
                { discovery.acknowledge {} },
                enabled = !discovery.saving,
            )
        }
    }
}
