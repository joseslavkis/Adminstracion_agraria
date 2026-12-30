package com.joseslavkis.agro.mobile

import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AgroDrawerTest {
    @Test
    fun hamburgerToCrossMapperIsReversibleAcrossTheDrawerTravel() {
        fun progress(
            offset: Float,
            open: Boolean,
            reduce: Boolean,
        ): Float {
            val result = inlineDrawerMenuProgress(offset, 300, open, reduce)
            return result
        }

        assertEquals(0f, progress(-300f, false, false))
        assertEquals(0.5f, progress(-150f, true, false))
        assertEquals(1f, progress(0f, true, false))
        assertEquals(0.25f, progress(-225f, false, false))
        assertEquals(0f, progress(Float.NaN, false, false))
        assertEquals(1f, progress(0f, true, true))
        assertEquals(0f, progress(-150f, false, true))
    }

    @Test
    fun effectiveDrawerProgressTracksManualGesturesAndReversal() {
        assertEquals(0.5f, inlineDrawerMenuProgress(-150f, 300, targetOpen = false, reduceMotion = false))
        assertEquals(0.75f, inlineDrawerMenuProgress(-75f, 300, targetOpen = false, reduceMotion = false))
        assertEquals(0f, inlineDrawerMenuProgress(-300f, 300, targetOpen = true, reduceMotion = false))
        assertEquals(1f, inlineDrawerMenuProgress(0f, 300, targetOpen = false, reduceMotion = false))
        assertEquals(1f, inlineDrawerMenuProgress(30f, 300, targetOpen = false, reduceMotion = false))
        assertEquals(0f, inlineDrawerMenuProgress(-330f, 300, targetOpen = true, reduceMotion = false))
        assertEquals(1f, inlineDrawerMenuProgress(-150f, 0, targetOpen = true, reduceMotion = false))
        assertEquals(0f, inlineDrawerMenuProgress(-150f, 0, targetOpen = false, reduceMotion = false))
        assertEquals(
            1f,
            inlineDrawerMenuProgress(Float.POSITIVE_INFINITY, 300, targetOpen = true, reduceMotion = false),
        )
        assertEquals(
            0f,
            inlineDrawerMenuProgress(Float.POSITIVE_INFINITY, 300, targetOpen = false, reduceMotion = false),
        )
    }

    @Test
    fun menuGeometryStaysCenteredForEveryDrawerProgress() {
        val width = 24f
        val height = 24f
        val center = Offset(width / 2f, height / 2f)
        for (progress in listOf(-1f, 0f, 0.25f, 0.5f, 0.75f, 1f, 2f)) {
            val points = drawerMenuLines(progress, width, height).flatMap { listOf(it.start, it.end) }
            assertEquals(center.x, (points.minOf { it.x } + points.maxOf { it.x }) / 2f, 0.0001f, "x at $progress")
            assertEquals(center.y, (points.minOf { it.y } + points.maxOf { it.y }) / 2f, 0.0001f, "y at $progress")
            assertTrue(points.all { it.x in 0f..width && it.y in 0f..height }, "bounds at $progress")
        }
        val closed = drawerMenuLines(0f, width, height)
        assertEquals(3, closed.size)
        assertEquals(1f, closed.last().alpha)
        assertEquals(0.5f, drawerMenuLines(0.5f, width, height).last().alpha)
        val open = drawerMenuLines(1f, width, height)
        assertEquals(2, open.size)
        assertTrue(open.all { it.alpha == 1f })
        assertTrue(open.all { (it.start + it.end) / 2f == center })
        assertEquals(open, drawerMenuLines(2f, width, height))
        assertEquals(closed, drawerMenuLines(-1f, width, height))
    }

    @Test
    fun outerMenuLinesRotateAroundSymmetricMidpointsWithStableLength() {
        val width = 24f
        val height = 24f
        val center = Offset(width / 2f, height / 2f)
        val closed = drawerMenuLines(0f, width, height)
        val topStartY = closed[0].midpoint().y
        val bottomStartY = closed[1].midpoint().y
        val initialLength = closed[0].lineLength()
        assertEquals(center.y - topStartY, bottomStartY - center.y, 0.0001f)
        assertEquals(initialLength, closed[1].lineLength(), 0.0001f)
        for (progress in listOf(0.25f, 0.5f, 0.75f, 1f)) {
            val lines = drawerMenuLines(progress, width, height)
            val top = lines[0]
            val bottom = lines[1]
            val topMid = top.midpoint()
            val bottomMid = bottom.midpoint()
            assertEquals(center.x, topMid.x, 0.0001f, "top midpoint x at $progress")
            assertEquals(center.x, bottomMid.x, 0.0001f, "bottom midpoint x at $progress")
            assertEquals(
                center.y + (topStartY - center.y) * (1f - progress),
                topMid.y,
                0.0001f,
                "top midpoint y at $progress",
            )
            assertEquals(
                center.y + (bottomStartY - center.y) * (1f - progress),
                bottomMid.y,
                0.0001f,
                "bottom midpoint y at $progress",
            )
            assertEquals(center.y - topMid.y, bottomMid.y - center.y, 0.0001f, "symmetric midpoints at $progress")
            assertEquals(initialLength, top.lineLength(), 0.0001f, "top length at $progress")
            assertEquals(initialLength, bottom.lineLength(), 0.0001f, "bottom length at $progress")
            assertEquals(topMid.x, (top.start.x + top.end.x) / 2f, 0.0001f)
            assertEquals(topMid.y, (top.start.y + top.end.y) / 2f, 0.0001f)
            assertEquals(bottomMid.x, (bottom.start.x + bottom.end.x) / 2f, 0.0001f)
            assertEquals(bottomMid.y, (bottom.start.y + bottom.end.y) / 2f, 0.0001f)
            assertEquals(
                (PI / 4.0).toFloat() * progress,
                atan2(top.end.y - top.start.y, top.end.x - top.start.x),
                0.0001f,
                "top rotation at $progress",
            )
            assertEquals(
                -(PI / 4.0).toFloat() * progress,
                atan2(bottom.end.y - bottom.start.y, bottom.end.x - bottom.start.x),
                0.0001f,
                "bottom rotation at $progress",
            )
        }
        val open = drawerMenuLines(1f, width, height)
        assertEquals(center.x, open[0].midpoint().x, 0.0001f)
        assertEquals(center.y, open[0].midpoint().y, 0.0001f)
        assertEquals(center.x, open[1].midpoint().x, 0.0001f)
        assertEquals(center.y, open[1].midpoint().y, 0.0001f)
    }

    @Test
    fun primaryMenuContainsOnlyRealBusinessAndSettingsDestinations() {
        assertEquals(
            listOf(AgroDestination.Inicio, AgroDestination.Fields, AgroDestination.Rainfall, AgroDestination.Settings),
            primaryDestinations.map { it.destination },
        )
        assertTrue(primaryDestinations.all { it.label != 0 && it.icon != 0 })
    }

    @Test
    fun singleMenuControlKeepsItsCenterAndLabelThroughOpenSelectionAndClose() {
        var selected: AgroDestination? = null
        val harness = renderDrawer(onSelect = { selected = it })

        val closed = harness.menuNodes()
        assertEquals(1, closed.size, "closed")
        val closedNode = closed.single()
        assertEquals(listOf(MENU_OPEN), closedNode.description())
        assertEquals(Role.Button, closedNode.config.getOrNull(SemanticsProperties.Role))
        val closedBounds = closedNode.boundsInRoot
        assertMenuBounds(harness, closedBounds)

        harness.click(closedNode)
        val open = harness.menuNodes()
        assertEquals(1, open.size, "open")
        val openNode = open.single()
        assertEquals(listOf(MENU_CLOSE), openNode.description())
        assertEquals(Role.Button, openNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(closedBounds.center.x, openNode.boundsInRoot.center.x, 0.01f)
        assertEquals(closedBounds.center.y, openNode.boundsInRoot.center.y, 0.01f)
        assertMenuBounds(harness, openNode.boundsInRoot)

        val fieldsItem = harness.nodeWithText("Mis campos")
        assertNotNull(fieldsItem)
        harness.click(fieldsItem)
        assertEquals(AgroDestination.Fields, selected)
        val closedAgain = harness.menuNodes()
        assertEquals(1, closedAgain.size, "after selection")
        assertEquals(listOf(MENU_OPEN), closedAgain.single().description())
        val closedAgainBounds = closedAgain.single().boundsInRoot
        assertEquals(closedBounds.center.x, closedAgainBounds.center.x, 0.01f)
        assertEquals(closedBounds.center.y, closedAgainBounds.center.y, 0.01f)

        harness.click(closedAgain.single())
        assertEquals(listOf(MENU_CLOSE), harness.menuNodes().single().description())
        harness.click(harness.menuNodes().single())
        assertEquals(listOf(MENU_OPEN), harness.menuNodes().single().description())
    }

    @Test
    fun rapidMenuTogglesSettleOnTheLastRequestedState() {
        val harness = renderDrawer()
        val menu = harness.menuNodes().single()

        harness.click(menu)
        assertEquals(listOf(MENU_CLOSE), harness.menuNodes().single().description())
        val open = harness.menuNodes().single()
        harness.invokeClick(open)
        harness.invokeClick(open)
        harness.pump()
        val reopened = harness.menuNodes()
        assertEquals(1, reopened.size)
        assertEquals(listOf(MENU_CLOSE), reopened.single().description())
        assertMenuBounds(harness, reopened.single().boundsInRoot)
        harness.click(reopened.single())
        val settled = harness.menuNodes()
        assertEquals(1, settled.size)
        assertEquals(listOf(MENU_OPEN), settled.single().description())
        assertMenuBounds(harness, settled.single().boundsInRoot)
    }

    @Test
    fun menuControlIsAbsentOutsidePrimaryDestinations() {
        val harness = renderDrawer(route = AgroDestination.NewField.route)

        assertTrue(harness.menuNodes().isEmpty())
        assertNotNull(harness.nodeWithText("Contenido"))
    }

    @Test
    fun leavingPrimaryDestinationsClosesTheOpenDrawer() {
        val route = mutableStateOf<String?>(AgroDestination.Inicio.route)
        val harness = renderDrawer(routeState = route)
        harness.click(harness.menuNodes().single())
        assertEquals(listOf(MENU_CLOSE), harness.menuNodes().single().description())

        route.value = AgroDestination.NewField.route
        harness.pump()
        assertTrue(harness.menuNodes().isEmpty())

        route.value = AgroDestination.Inicio.route
        harness.pump()
        assertEquals(listOf(MENU_OPEN), harness.menuNodes().single().description())
    }

    @Test
    fun fixedControlReceivesTouchesAboveDrawerAndContentStaysModal() {
        var contentClicks = 0
        val harness = renderDrawer(onContentClick = { contentClicks++ })
        harness.tap(VIEWPORT_WIDTH - 40f, VIEWPORT_HEIGHT / 2f)
        assertEquals(1, contentClicks)
        val bounds = harness.menuNodes().single().boundsInRoot
        val center = bounds.center

        harness.tap(center.x, center.y)
        assertEquals(listOf(MENU_CLOSE), harness.menuNodes().single().description())
        harness.tap(center.x, center.y)
        assertEquals(listOf(MENU_OPEN), harness.menuNodes().single().description())
        harness.tap(center.x, center.y)
        assertEquals(listOf(MENU_CLOSE), harness.menuNodes().single().description())

        val before = contentClicks
        harness.tap(VIEWPORT_WIDTH - 40f, VIEWPORT_HEIGHT / 2f)
        assertEquals(before, contentClicks)
        assertEquals(1, harness.menuNodes().size)
    }

    @Test
    fun openDrawerHidesCoveredContentFromAccessibilityWithoutHidingFixedControl() {
        val harness = renderDrawer()
        val closedContentId = assertNotNull(harness.semanticsIdWithText("Contenido"))
        val closedContent = assertNotNull(harness.accessibilityNode(closedContentId))
        assertTrue(closedContent.isVisibleToUser)
        assertTrue(closedContent.isImportantForAccessibility)
        assertTrue(closedContent.isClickable)

        harness.click(harness.menuNodes().single())
        val openContentIds = listOfNotNull(closedContentId, harness.semanticsIdWithText("Contenido")).distinct()
        val openContentNodes = openContentIds.mapNotNull { harness.accessibilityNode(it) }
        assertTrue(
            openContentNodes.all { !it.isVisibleToUser || !it.isImportantForAccessibility },
            "covered content remains accessible: ${openContentNodes.map { it.text to it.contentDescription }}",
        )

        val menuId = harness.menuNodes().single().id
        val openMenu = assertNotNull(harness.accessibilityNode(menuId))
        assertTrue(openMenu.isVisibleToUser)
        assertTrue(openMenu.isImportantForAccessibility)
        assertTrue(openMenu.isClickable)
        assertEquals(listOf(MENU_CLOSE), openMenu.contentDescription?.let(::listOf))
        val fieldsId = assertNotNull(harness.semanticsIdWithText("Mis campos"))
        val fields = assertNotNull(harness.accessibilityNode(fieldsId))
        assertTrue(fields.isVisibleToUser)
        assertTrue(fields.isImportantForAccessibility)
        assertTrue(fields.isClickable)

        harness.click(harness.menuNodes().single())
        val reopenedContentId = assertNotNull(harness.semanticsIdWithText("Contenido"))
        val reopenedContent = assertNotNull(harness.accessibilityNode(reopenedContentId))
        assertTrue(reopenedContent.isVisibleToUser)
        assertTrue(reopenedContent.isImportantForAccessibility)
        assertTrue(reopenedContent.isClickable)
    }

    private fun assertMenuBounds(
        harness: DrawerHarness,
        bounds: androidx.compose.ui.geometry.Rect,
    ) {
        val density = harness.root.density.density
        assertEquals(36f * density, bounds.center.x, 0.5f, "bounds=$bounds density=$density")
        assertEquals(32f * density, bounds.center.y, 0.5f, "bounds=$bounds density=$density")
        assertTrue(bounds.width >= 48f * density - 0.5f, "bounds=$bounds density=$density")
        assertTrue(bounds.height >= 48f * density - 0.5f, "bounds=$bounds density=$density")
    }

    private fun renderDrawer(
        route: String? = AgroDestination.Inicio.route,
        onSelect: (AgroDestination) -> Unit = {},
        onContentClick: () -> Unit = {},
        routeState: MutableState<String?>? = null,
    ): DrawerHarness {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        Settings.Global.putFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        activity.setContent {
            AgroTheme {
                AgroDrawer(routeState?.value ?: route, onSelect) {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().clickable(onClick = onContentClick)) {
                            Text("Contenido")
                        }
                        AgroDrawerPageMenuControl()
                    }
                }
            }
        }
        shadowOf(activity.mainLooper).idle()
        val view = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        layout(view)
        shadowOf(activity.mainLooper).idle()
        val root = requireNotNull(findComposeRoot(view))
        root.measureAndLayoutForTest()
        return DrawerHarness(activity, view, root)
    }

    private fun layout(view: View) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, VIEWPORT_WIDTH, VIEWPORT_HEIGHT)
    }

    private fun findComposeRoot(view: View): RootForTest? =
        when {
            view is RootForTest -> view
            view is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findComposeRoot(view.getChildAt(it)) }
            else -> null
        }
}

private class DrawerHarness(
    private val activity: ComponentActivity,
    private val view: View,
    val root: RootForTest,
) {
    fun menuNodes(): List<SemanticsNode> =
        nodes().filter { node ->
            node.description().any { it == MENU_OPEN || it == MENU_CLOSE }
        }

    fun nodeWithText(text: String): SemanticsNode? =
        nodes().firstOrNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }

    fun click(node: SemanticsNode) {
        invokeClick(node)
        pump()
    }

    fun invokeClick(node: SemanticsNode) {
        val action = assertNotNull(node.config.getOrNull(SemanticsActions.OnClick), "OnClick")
        assertEquals(true, action.action?.invoke())
    }

    fun tap(
        x: Float,
        y: Float,
    ) {
        val downTime = 0L
        val down = MotionEvent.obtain(downTime, 0L, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(downTime, 10L, MotionEvent.ACTION_UP, x, y, 0)
        view.dispatchTouchEvent(down)
        view.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
        pump()
    }

    fun pump() {
        Snapshot.sendApplyNotifications()
        shadowOf(activity.mainLooper).idle()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, VIEWPORT_WIDTH, VIEWPORT_HEIGHT)
        root.measureAndLayoutForTest()
        Snapshot.sendApplyNotifications()
        shadowOf(activity.mainLooper).idle()
    }

    private fun nodes(): List<SemanticsNode> {
        val result = mutableListOf<SemanticsNode>()

        fun visit(node: SemanticsNode) {
            result.add(node)
            node.children.forEach(::visit)
        }
        visit(root.semanticsOwner.rootSemanticsNode)
        return result
    }

    private val accessibilityProvider = (root as View).accessibilityNodeProvider

    fun semanticsIdWithText(text: String): Int? =
        nodes().firstOrNull { node -> node.config.getOrNull(textKey)?.any { it.text == text } == true }?.id

    fun accessibilityNode(id: Int): AccessibilityNodeInfo? = accessibilityProvider?.createAccessibilityNodeInfo(id)
}

private fun DrawerMenuLine.midpoint(): Offset = Offset((start.x + end.x) / 2f, (start.y + end.y) / 2f)

private fun DrawerMenuLine.lineLength(): Float {
    val dx = end.x - start.x
    val dy = end.y - start.y
    return sqrt(dx * dx + dy * dy)
}

private val contentDescriptionKey = SemanticsProperties.ContentDescription
private val textKey = SemanticsProperties.Text

private fun SemanticsNode.description(): List<String> = config.getOrNull(contentDescriptionKey).orEmpty()

private const val MENU_OPEN = "Abrir menú"
private const val MENU_CLOSE = "Cerrar menú"
private const val VIEWPORT_WIDTH = 1080
private const val VIEWPORT_HEIGHT = 2400
