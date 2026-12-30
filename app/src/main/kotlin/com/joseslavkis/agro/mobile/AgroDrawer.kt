@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase.

package com.joseslavkis.agro.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroWordmark
import com.joseslavkis.agro.mobile.core.designsystem.rememberAgroReduceMotion
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val ICON_HORIZONTAL_INSET = 0.14f
private const val ICON_VERTICAL_INSET = 0.23f

internal val primaryDestinations =
    listOf(
        PrimaryDestination(AgroDestination.Inicio, R.string.home_title, AgroIcons.Sprout),
        PrimaryDestination(AgroDestination.Fields, R.string.fields_title, AgroIcons.LandPlot),
        PrimaryDestination(AgroDestination.Rainfall, R.string.rain_title, AgroIcons.Rain),
        PrimaryDestination(AgroDestination.Settings, R.string.settings_title, AgroIcons.Settings),
    )

@Composable
internal fun AgroDrawer(
    route: String?,
    onSelect: (AgroDestination) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val primary = primaryDestinations.firstOrNull { it.destination.route == route }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val reduceMotion = rememberAgroReduceMotion()
    var sheetWidth by remember { mutableIntStateOf(0) }

    fun close() {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { moveDrawer(drawer, DrawerValue.Closed, reduceMotion) }
    }

    LaunchedEffect(primary) {
        if (primary == null && drawer.targetValue == DrawerValue.Open) drawer.snapTo(DrawerValue.Closed)
    }
    BackHandler(enabled = drawer.targetValue == DrawerValue.Open && !drawer.isOpen) { close() }
    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = primary != null,
        drawerContent = {
            ModalDrawerSheet(
                drawerState = drawer,
                modifier = Modifier.widthIn(max = 304.dp).onSizeChanged { sheetWidth = it.width },
                drawerContainerColor = MaterialTheme.colorScheme.background,
            ) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(AgroSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MenuControl(drawer, sheetWidth, ::close, closing = true)
                        AgroWordmark(stringResource(R.string.app_name))
                    }
                    primaryDestinations.forEach { item ->
                        NavigationDrawerItem(
                            label = { Text(stringResource(item.label)) },
                            selected = item == primary,
                            onClick = {
                                onSelect(item.destination)
                                close()
                            },
                            icon = { Icon(painterResource(item.icon), contentDescription = null) },
                            modifier = Modifier.heightIn(min = AgroSpacing.minTouchTarget),
                        )
                    }
                }
            }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            if (primary != null) {
                PrimaryHeader(primary, drawer, sheetWidth) {
                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        val opening = drawer.targetValue == DrawerValue.Closed
                        val target = if (opening) DrawerValue.Open else DrawerValue.Closed
                        moveDrawer(drawer, target, reduceMotion)
                    }
                }
            }
            content()
        }
    }
}

private suspend fun moveDrawer(
    drawer: DrawerState,
    target: DrawerValue,
    reduceMotion: Boolean,
) {
    when {
        reduceMotion -> drawer.snapTo(target)
        target == DrawerValue.Open -> drawer.open()
        else -> drawer.close()
    }
}

@Composable
private fun PrimaryHeader(
    primary: PrimaryDestination,
    drawer: DrawerState,
    sheetWidth: Int,
    onToggle: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = AgroSpacing.sm, vertical = AgroSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MenuControl(drawer, sheetWidth, onToggle, closing = false)
        Text(
            stringResource(primary.label),
            Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
        )
    }
}

internal fun inlineDrawerMenuProgress(
    offset: Float,
    sheetWidth: Int,
    targetOpen: Boolean,
    reduceMotion: Boolean,
): Float {
    if (reduceMotion || sheetWidth <= 0 || !offset.isFinite()) return if (targetOpen) 1f else 0f
    return (1f - abs(offset) / sheetWidth).coerceIn(0f, 1f)
}

@Composable
private fun MenuControl(
    drawer: DrawerState,
    sheetWidth: Int,
    onClick: () -> Unit,
    closing: Boolean,
) {
    val label = stringResource(if (closing) R.string.drawer_close else R.string.drawer_open)
    val color = MaterialTheme.colorScheme.onSurface
    val reduceMotion = rememberAgroReduceMotion()
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = label }) {
        Canvas(Modifier.size(24.dp)) {
            val fraction =
                inlineDrawerMenuProgress(
                    offset = drawer.currentOffset,
                    sheetWidth = sheetWidth,
                    targetOpen = drawer.targetValue == DrawerValue.Open,
                    reduceMotion = reduceMotion,
                )
            val startX = size.width * ICON_HORIZONTAL_INSET
            val endX = size.width - startX
            val top = size.height * ICON_VERTICAL_INSET
            val bottom = size.height - top
            val middle = center.y
            val stroke = 2.dp.toPx()
            drawLine(color, Offset(startX, top), Offset(endX, lerp(top, bottom, fraction)), stroke, StrokeCap.Round)
            drawLine(color, Offset(startX, bottom), Offset(endX, lerp(bottom, top, fraction)), stroke, StrokeCap.Round)
            if (fraction < 1f) {
                drawLine(
                    color.copy(alpha = 1f - fraction),
                    Offset(lerp(startX, center.x, fraction), middle),
                    Offset(lerp(endX, center.x, fraction), middle),
                    stroke,
                    StrokeCap.Round,
                )
            }
        }
    }
}
