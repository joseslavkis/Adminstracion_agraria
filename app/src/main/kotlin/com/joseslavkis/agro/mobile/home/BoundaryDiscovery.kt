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
private const val BOUNDARY_FEATURE_ID = "field_boundary_satellite"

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

@Composable
internal fun BoundaryDiscoveryNotice(onOpenFields: () -> Unit) {
    val context = LocalContext.current
    val discovery = remember(context) { BoundaryDiscovery(context) }
    val scope = rememberCoroutineScope()
    var visible by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(discovery) { visible = !discovery.isAcknowledged() }
    if (!visible) return

    fun acknowledge(openFields: Boolean) {
        if (saving) return
        saving = true
        failed = false
        scope.launch {
            val stored = discovery.acknowledge()
            saving = false
            failed = !stored
            if (stored) {
                visible = false
                if (openFields) onOpenFields()
            }
        }
    }

    AgroNoticeCard(
        title = stringResource(R.string.boundary_discovery_title),
        body = stringResource(R.string.boundary_discovery_description),
        icon = AgroIcons.Map,
    ) {
        if (failed) {
            Text(
                stringResource(R.string.boundary_discovery_acknowledgment_error),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm)) {
            AgroTonalButton(
                stringResource(R.string.boundary_discovery_open_fields),
                { acknowledge(true) },
                enabled = !saving,
            )
            AgroTextButton(
                stringResource(R.string.boundary_discovery_dismiss),
                { acknowledge(false) },
                enabled = !saving,
            )
        }
    }
}
