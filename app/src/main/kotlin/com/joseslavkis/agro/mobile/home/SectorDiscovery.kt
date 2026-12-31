@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.home

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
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
import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroNoticeCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTonalButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * App version code that introduces sector delimitation. It stays unset (0) until the final
 * release versioning assigns the real code; the discovery notice expires on any later release.
 */
internal const val SECTOR_FEATURE_RELEASE_VERSION_CODE = 14L

private const val DISCOVERY_PREFERENCES = "feature_discovery"
internal const val SECTOR_DISCOVERY_FEATURE_ID = "field_sectors"

internal class SectorDiscovery(
    context: Context,
) {
    private val app = context.applicationContext

    suspend fun isAcknowledged(): Boolean =
        withContext(Dispatchers.IO) {
            app
                .getSharedPreferences(DISCOVERY_PREFERENCES, Context.MODE_PRIVATE)
                .getBoolean(SECTOR_DISCOVERY_FEATURE_ID, false)
        }

    @SuppressLint("ApplySharedPref") // The acknowledgement must be durable before leaving the notice.
    suspend fun acknowledge(): Boolean =
        withContext(Dispatchers.IO) {
            app
                .getSharedPreferences(DISCOVERY_PREFERENCES, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(SECTOR_DISCOVERY_FEATURE_ID, true)
                .commit()
        }
}

internal fun sectorDiscoveryEligible(
    installedVersionCode: Long?,
    featureReleaseVersionCode: Long = SECTOR_FEATURE_RELEASE_VERSION_CODE,
    hasPendingFields: Boolean,
): Boolean =
    featureReleaseVersionCode > 0L &&
        installedVersionCode == featureReleaseVersionCode &&
        hasPendingFields

internal fun installedVersionCode(context: Context): Long? =
    try {
        context.packageManager
            .getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            .longVersionCode
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

internal class SectorDiscoveryState(
    val visible: Boolean,
    val saving: Boolean,
    val failed: Boolean,
    val acknowledge: (() -> Unit) -> Unit,
)

@Composable
internal fun rememberSectorDiscovery(eligible: Boolean): SectorDiscoveryState {
    val context = LocalContext.current
    val discovery = remember(context) { SectorDiscovery(context) }
    val scope = rememberCoroutineScope()
    var acknowledged by remember { mutableStateOf<Boolean?>(null) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(discovery) { acknowledged = discovery.isAcknowledged() }

    fun acknowledge(onSaved: () -> Unit) {
        if (saving) return
        saving = true
        failed = false
        scope.launch {
            val stored = discovery.acknowledge()
            saving = false
            failed = !stored
            if (stored) {
                acknowledged = true
                onSaved()
            }
        }
    }
    val visible = eligible && acknowledged == false
    return SectorDiscoveryState(visible, saving, failed, ::acknowledge)
}

@Composable
internal fun rememberSectorDiscoveryEligible(homeState: LoadState<HomeSummary>): Boolean {
    val context = LocalContext.current
    val installed = remember(context) { installedVersionCode(context) }
    val pending = (homeState as? LoadState.Content)?.value?.containsFieldsReadyForSectors == true
    return sectorDiscoveryEligible(installed, SECTOR_FEATURE_RELEASE_VERSION_CODE, pending)
}

@Composable
internal fun SectorDiscoveryNotice(
    discovery: SectorDiscoveryState,
    onOpenFields: () -> Unit,
) {
    AgroNoticeCard(
        title = stringResource(R.string.sector_discovery_title),
        body = stringResource(R.string.sector_discovery_description),
        icon = AgroIcons.Split,
    ) {
        if (discovery.failed) {
            Text(
                stringResource(R.string.sector_discovery_acknowledgment_error),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm)) {
            AgroTonalButton(
                stringResource(R.string.sector_discovery_open_fields),
                { discovery.acknowledge(onOpenFields) },
                enabled = !discovery.saving,
            )
            AgroTextButton(
                stringResource(R.string.sector_discovery_dismiss),
                { discovery.acknowledge {} },
                enabled = !discovery.saving,
            )
        }
    }
}
