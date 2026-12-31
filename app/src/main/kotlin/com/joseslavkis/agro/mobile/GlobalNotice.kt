@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase.

package com.joseslavkis.agro.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import com.joseslavkis.agro.mobile.home.BOUNDARY_FEATURE_ID
import com.joseslavkis.agro.mobile.home.BoundaryDiscoveryNotice
import com.joseslavkis.agro.mobile.home.BoundaryDiscoveryState
import com.joseslavkis.agro.mobile.home.SECTOR_DISCOVERY_FEATURE_ID
import com.joseslavkis.agro.mobile.home.SectorDiscoveryNotice
import com.joseslavkis.agro.mobile.home.SectorDiscoveryState
import com.joseslavkis.agro.mobile.updates.UpdateNotice
import com.joseslavkis.agro.mobile.updates.UpdateNoticeBanner

internal sealed interface GlobalNotice {
    val id: String

    data class Update(
        val notice: UpdateNotice,
    ) : GlobalNotice {
        override val id = "update:${notice.available.versionCode}"
    }

    data object Boundary : GlobalNotice {
        override val id = BOUNDARY_FEATURE_ID
    }

    data object SectorDiscovery : GlobalNotice {
        override val id = SECTOR_DISCOVERY_FEATURE_ID
    }
}

@Suppress("LongParameterList") // Route, update and discovery eligibility flags stay explicit for priority tests.
internal fun globalNotice(
    update: UpdateNotice?,
    boundaryDiscovery: Boolean,
    route: String?,
    imeVisible: Boolean,
    sectorDiscovery: Boolean = false,
): GlobalNotice? =
    when {
        route == null || imeVisible -> null
        route == AgroDestination.Updates.route -> null
        route == AgroDestination.NewFieldBoundary.route -> null
        route == AgroDestination.EditFieldBoundary.route -> null
        route == AgroDestination.FieldBoundary.route -> null
        update != null -> GlobalNotice.Update(update)
        sectorDiscovery && route == AgroDestination.Inicio.route -> GlobalNotice.SectorDiscovery
        boundaryDiscovery && route == AgroDestination.Inicio.route -> GlobalNotice.Boundary
        else -> null
    }

/**
 * Shell notice source addressed by destination route, so the notice belongs to the
 * destination composition that renders it instead of the current back stack entry.
 */
internal class GlobalNoticeHost(
    private val visibleNotice: (String?) -> GlobalNotice?,
    private val discovery: State<BoundaryDiscoveryState>,
    private val sectorDiscovery: State<SectorDiscoveryState>,
    private val onOpenUpdates: () -> Unit,
    private val onOpenFields: () -> Unit,
    private val onDismiss: State<() -> Unit>,
) {
    fun visibleFor(route: String?): GlobalNotice? = visibleNotice(route)

    @Composable
    fun Region(route: String?) {
        val notice = visibleNotice(route) ?: return
        key(notice.id) {
            when (notice) {
                is GlobalNotice.Update -> {
                    UpdateNoticeBanner(
                        notice = notice.notice,
                        onOpenUpdates = onOpenUpdates,
                        onDismiss = onDismiss.value,
                    )
                }

                GlobalNotice.Boundary -> {
                    BoundaryDiscoveryNotice(discovery.value, onOpenFields)
                }

                GlobalNotice.SectorDiscovery -> {
                    SectorDiscoveryNotice(sectorDiscovery.value, onOpenFields)
                }
            }
        }
    }
}

internal val LocalGlobalNoticeHost = staticCompositionLocalOf<GlobalNoticeHost?> { null }

/** Route-scoped notice slot for the destination composition that consumes it. */
internal val LocalGlobalNotice = staticCompositionLocalOf<@Composable () -> Unit> { {} }
