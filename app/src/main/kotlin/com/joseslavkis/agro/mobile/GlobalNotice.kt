@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase.

package com.joseslavkis.agro.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.joseslavkis.agro.mobile.home.BOUNDARY_FEATURE_ID
import com.joseslavkis.agro.mobile.updates.UpdateNotice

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
}

internal fun globalNotice(
    update: UpdateNotice?,
    boundaryDiscovery: Boolean,
    route: String?,
    imeVisible: Boolean,
): GlobalNotice? =
    when {
        route == null || imeVisible -> null
        route == AgroDestination.Updates.route -> null
        route == AgroDestination.NewFieldBoundary.route -> null
        route == AgroDestination.EditFieldBoundary.route -> null
        route == AgroDestination.FieldBoundary.route -> null
        update != null -> GlobalNotice.Update(update)
        boundaryDiscovery && route == AgroDestination.Inicio.route -> GlobalNotice.Boundary
        else -> null
    }

internal val LocalGlobalNotice = staticCompositionLocalOf<@Composable () -> Unit> { {} }
