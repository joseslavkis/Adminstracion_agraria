@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase.

package com.joseslavkis.agro.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroWordmark
import com.joseslavkis.agro.mobile.core.designsystem.rememberAgroReduceMotion
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

private const val ICON_HALF_LENGTH = 0.5f - 0.14f
private const val ICON_HALF_HEIGHT = 0.5f - 0.23f
private const val ICON_MAX_ROTATION_RADIANS = 0.7853982f

internal val primaryDestinations =
    listOf(
        PrimaryDestination(AgroDestination.Inicio, R.string.home_title, AgroIcons.Sprout),
        PrimaryDestination(AgroDestination.Fields, R.string.fields_title, AgroIcons.LandPlot),
        PrimaryDestination(AgroDestination.Livestock, R.string.field_activity_livestock, AgroIcons.Sprout),
        PrimaryDestination(AgroDestination.Rainfall, R.string.rain_title, AgroIcons.Rain),
        PrimaryDestination(AgroDestination.Settings, R.string.settings_title, AgroIcons.Settings),
    )

private const val DRAWER_CLOSED_EPSILON = 0.5f

internal class AgroDrawerControlState(
    val drawer: DrawerState,
    val sheetWidth: () -> Int,
    val reduceMotion: Boolean,
    val primary: Boolean,
    val overlayActive: State<Boolean>,
    val onToggle: () -> Unit,
) {
    val open: Boolean
        get() = drawer.targetValue == DrawerValue.Open
}

internal val LocalAgroDrawerControl = staticCompositionLocalOf<AgroDrawerControlState?> { null }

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
    val open = drawer.targetValue == DrawerValue.Open
    val overlayActive =
        remember {
            derivedStateOf {
                val offset = drawer.currentOffset
                drawer.targetValue == DrawerValue.Open ||
                    (sheetWidth > 0 && offset.isFinite() && offset > -sheetWidth + DRAWER_CLOSED_EPSILON)
            }
        }

    fun close() {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { moveDrawer(drawer, DrawerValue.Closed, reduceMotion) }
    }

    fun toggle() {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val target = if (drawer.targetValue == DrawerValue.Closed) DrawerValue.Open else DrawerValue.Closed
            moveDrawer(drawer, target, reduceMotion)
        }
    }

    LaunchedEffect(primary) {
        if (primary == null && open) drawer.snapTo(DrawerValue.Closed)
    }
    BackHandler(enabled = open && !drawer.isOpen) { close() }
    val control =
        AgroDrawerControlState(
            drawer = drawer,
            sheetWidth = { sheetWidth },
            reduceMotion = reduceMotion,
            primary = primary != null,
            overlayActive = overlayActive,
            onToggle = ::toggle,
        )
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalAgroDrawerControl provides control) {
            ModalNavigationDrawer(
                drawerState = drawer,
                gesturesEnabled = primary != null,
                drawerContent = {
                    DrawerSheet(drawer, primary, { sheetWidth = it }, onSelect, ::close)
                },
            ) {
                DrawerContent(open || drawer.isOpen, content)
            }
        }
        if (primary != null && overlayActive.value) {
            FixedMenuControl(drawer, sheetWidth, reduceMotion, open, ::toggle)
        }
    }
}

@Composable
internal fun BoxScope.AgroDrawerPageMenuControl() {
    val control = LocalAgroDrawerControl.current ?: return
    if (!control.primary || control.overlayActive.value) return
    FixedMenuControl(control.drawer, control.sheetWidth(), control.reduceMotion, control.open, control.onToggle)
}

@Composable
private fun DrawerSheet(
    drawer: DrawerState,
    primary: PrimaryDestination?,
    onWidthChange: (Int) -> Unit,
    onSelect: (AgroDestination) -> Unit,
    onClose: () -> Unit,
) {
    ModalDrawerSheet(
        drawerState = drawer,
        modifier = Modifier.widthIn(max = 304.dp).onSizeChanged { onWidthChange(it.width) },
        drawerContainerColor = MaterialTheme.colorScheme.background,
        windowInsets = WindowInsets(0, 0, 0, 0),
    ) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(
                    start = AgroSpacing.md,
                    top = AgroSpacing.xs,
                    end = AgroSpacing.md,
                    bottom = AgroSpacing.md,
                ),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.size(AgroSpacing.minTouchTarget))
                AgroWordmark(stringResource(R.string.app_name))
            }
            primaryDestinations.forEach { item ->
                NavigationDrawerItem(
                    label = { Text(stringResource(item.label)) },
                    selected = item == primary,
                    onClick = {
                        onSelect(item.destination)
                        onClose()
                    },
                    icon = { Icon(painterResource(item.icon), contentDescription = null) },
                    modifier = Modifier.heightIn(min = AgroSpacing.minTouchTarget),
                )
            }
        }
    }
}

@Composable
private fun DrawerContent(
    modal: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val focusManager = LocalFocusManager.current
    var contentFocused by remember { mutableStateOf(false) }
    LaunchedEffect(modal, contentFocused) {
        if (modal && contentFocused) focusManager.clearFocus(force = true)
    }
    val interactionModifier =
        Modifier
            .fillMaxSize()
            .onFocusChanged { contentFocused = it.hasFocus }
            .onPreviewKeyEvent { event ->
                modal && event.key != Key.Back && event.key != Key.Tab
            }
    val modifier =
        if (modal) {
            interactionModifier.clearAndSetSemantics { hideFromAccessibility() }
        } else {
            interactionModifier
        }
    Column(modifier) {
        content()
    }
}

@Composable
private fun BoxScope.FixedMenuControl(
    drawer: DrawerState,
    sheetWidth: Int,
    reduceMotion: Boolean,
    open: Boolean,
    onToggle: () -> Unit,
) {
    Box(
        Modifier
            .align(Alignment.TopStart)
            .padding(start = AgroSpacing.sm, top = AgroSpacing.xs),
    ) {
        MenuControl(drawer, sheetWidth, reduceMotion, open, onToggle)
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

/**
 * Opaque full-size container and route-scoped notice for every destination. Primary pages also
 * carry their header and menu control so no transition mixes chrome from different destinations.
 */
@Composable
internal fun AgroDestinationPage(
    destination: AgroDestination,
    content: @Composable () -> Unit,
) {
    val host = LocalGlobalNoticeHost.current
    val primary = primaryDestinations.firstOrNull { it.destination == destination }
    CompositionLocalProvider(LocalGlobalNotice provides { host?.Region(destination.route) }) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            if (primary == null) {
                content()
            } else {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = AgroSpacing.sm, vertical = AgroSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Spacer(Modifier.size(AgroSpacing.minTouchTarget))
                        Text(
                            stringResource(primary.label),
                            Modifier.weight(1f).semantics { heading() },
                            style = MaterialTheme.typography.headlineSmall,
                        )
                    }
                    if (host?.visibleFor(destination.route) != null) {
                        Box(Modifier.padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.xs)) {
                            LocalGlobalNotice.current()
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                }
                AgroDrawerPageMenuControl()
            }
        }
    }
}

internal fun inlineDrawerMenuProgress(
    offset: Float,
    sheetWidth: Int,
    targetOpen: Boolean,
    reduceMotion: Boolean,
): Float {
    if (reduceMotion || sheetWidth <= 0 || !offset.isFinite()) return if (targetOpen) 1f else 0f
    return (1f + offset / sheetWidth).coerceIn(0f, 1f)
}

internal data class DrawerMenuLine(
    val start: Offset,
    val end: Offset,
    val alpha: Float = 1f,
)

internal fun drawerMenuLines(
    progress: Float,
    width: Float,
    height: Float,
): List<DrawerMenuLine> {
    val fraction = progress.coerceIn(0f, 1f)
    val centerX = width / 2f
    val centerY = height / 2f
    val halfLength = width * ICON_HALF_LENGTH
    val halfHeight = height * ICON_HALF_HEIGHT
    val angle = fraction * ICON_MAX_ROTATION_RADIANS
    val dx = halfLength * cos(angle)
    val dy = halfLength * sin(angle)
    val topMidY = lerp(centerY - halfHeight, centerY, fraction)
    val bottomMidY = lerp(centerY + halfHeight, centerY, fraction)
    val lines =
        mutableListOf(
            DrawerMenuLine(
                start = Offset(centerX - dx, topMidY - dy),
                end = Offset(centerX + dx, topMidY + dy),
            ),
            DrawerMenuLine(
                start = Offset(centerX - dx, bottomMidY + dy),
                end = Offset(centerX + dx, bottomMidY - dy),
            ),
        )
    if (fraction < 1f) {
        val middleHalf = halfLength * (1f - fraction)
        lines +=
            DrawerMenuLine(
                start = Offset(centerX - middleHalf, centerY),
                end = Offset(centerX + middleHalf, centerY),
                alpha = 1f - fraction,
            )
    }
    return lines
}

@Composable
private fun MenuControl(
    drawer: DrawerState,
    sheetWidth: Int,
    reduceMotion: Boolean,
    open: Boolean,
    onClick: () -> Unit,
) {
    val label = stringResource(if (open) R.string.drawer_close else R.string.drawer_open)
    val color = MaterialTheme.colorScheme.onSurface
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(AgroSpacing.minTouchTarget).semantics { contentDescription = label },
    ) {
        Canvas(Modifier.size(24.dp)) {
            val progress =
                inlineDrawerMenuProgress(
                    offset = drawer.currentOffset,
                    sheetWidth = sheetWidth,
                    targetOpen = open,
                    reduceMotion = reduceMotion,
                )
            val stroke = 2.dp.toPx()
            drawerMenuLines(progress, size.width, size.height).forEach { line ->
                drawLine(color, line.start, line.end, stroke, StrokeCap.Round, alpha = line.alpha)
            }
        }
    }
}
