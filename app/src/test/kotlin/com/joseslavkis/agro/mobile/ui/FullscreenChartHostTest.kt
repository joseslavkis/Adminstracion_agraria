@file:Suppress("ktlint:standard:function-naming") // Test composables use PascalCase.

package com.joseslavkis.agro.mobile.ui

import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val TEST_TITLE = "Precipitación por período"
private const val COMPACT_TEXT = "Contenido compacto"
private const val EXPANDED_TEXT = "Contenido ampliado"
private const val TEST_VIEWPORT_WIDTH = 1080
private const val TEST_VIEWPORT_HEIGHT = 2400
private const val TEST_DENSITY = 2.625f
private const val MIN_TOUCH_PX = 48f * TEST_DENSITY

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FullscreenChartHostTest {
    @Test
    fun compactHostOffersExpandActionAndHidesExpandedContent() {
        val state = FullscreenChartState()
        val host = HostHarness { TestChartHost(state) }

        assertNotNull(host.nodeWithText(COMPACT_TEXT))
        assertNull(host.nodeWithText(EXPANDED_TEXT))
        assertNotNull(host.nodeWithText(TEST_TITLE))
        val expand = assertNotNull(host.clickableNodeWithLabel(host.string(R.string.chart_expand)))
        assertMinTouchTarget(expand)
        assertNull(host.nodeWithLabel(host.string(R.string.chart_collapse)))
        assertFalse(state.expanded)
    }

    @Test
    fun expandedHostShowsTitleCollapseActionAndExpandedContent() {
        val state = FullscreenChartState(initialExpanded = true)
        val host = HostHarness { TestChartHost(state) }

        assertNotNull(host.nodeWithText(EXPANDED_TEXT))
        assertNull(host.nodeWithText(COMPACT_TEXT))
        assertNotNull(host.nodeWithText(TEST_TITLE))
        val collapse = assertNotNull(host.clickableNodeWithLabel(host.string(R.string.chart_collapse)))
        assertMinTouchTarget(collapse)
        assertNull(host.nodeWithLabel(host.string(R.string.chart_expand)))
        assertTrue(state.expanded)
    }

    @Test
    fun expandAndCollapseActionsUpdateState() {
        val compactState = FullscreenChartState()
        val compact = HostHarness { TestChartHost(compactState) }
        compact.invokeClick(assertNotNull(compact.clickableNodeWithLabel(compact.string(R.string.chart_expand))))
        assertTrue(compactState.expanded)

        val expandedState = FullscreenChartState(initialExpanded = true)
        val expanded = HostHarness { TestChartHost(expandedState) }
        expanded.invokeClick(assertNotNull(expanded.clickableNodeWithLabel(expanded.string(R.string.chart_collapse))))
        assertFalse(expandedState.expanded)
    }

    @Test
    fun backCollapsesExpandedChartWithoutLeavingTheScreen() {
        val state = FullscreenChartState(initialExpanded = true)
        val host = HostHarness { TestChartHost(state) }
        assertTrue(state.expanded)

        host.pressBack()

        assertFalse(state.expanded)
        assertFalse(host.activity.isFinishing)
    }

    private fun assertMinTouchTarget(node: SemanticsNode) {
        assertTrue(node.boundsInRoot.width >= MIN_TOUCH_PX, "width ${node.boundsInRoot.width}")
        assertTrue(node.boundsInRoot.height >= MIN_TOUCH_PX, "height ${node.boundsInRoot.height}")
    }
}

@Composable
private fun TestChartHost(state: FullscreenChartState) {
    FullscreenChartHost(
        state = state,
        title = TEST_TITLE,
        expandedContent = { Text(EXPANDED_TEXT) },
    ) { expandAction ->
        Column {
            Text(TEST_TITLE)
            Text(COMPACT_TEXT)
            expandAction()
        }
    }
}

private class HostHarness(
    content: @Composable () -> Unit,
) {
    val activity: ComponentActivity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    private val view: View
    private val root: RootForTest

    init {
        Settings.Global.putFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        activity.setContent {
            AgroTheme {
                CompositionLocalProvider(LocalDensity provides Density(TEST_DENSITY, 1f)) {
                    Box(Modifier.fillMaxSize()) {
                        content()
                    }
                }
            }
        }
        shadowOf(activity.mainLooper).idle()
        view = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        root = requireNotNull(findComposeRoot(view))
        pump()
    }

    fun string(
        @StringRes id: Int,
        vararg args: Any,
    ): String = activity.getString(id, *args)

    fun pressBack() {
        activity.onBackPressedDispatcher.onBackPressed()
        flush()
    }

    fun invokeClick(node: SemanticsNode) {
        val action = assertNotNull(node.config.getOrNull(SemanticsActions.OnClick), "OnClick")
        assertEquals(true, action.action?.invoke())
        flush()
    }

    private fun flush() {
        Snapshot.sendApplyNotifications()
        shadowOf(activity.mainLooper).idle()
    }

    fun nodes(): List<SemanticsNode> {
        val result = mutableListOf<SemanticsNode>()

        fun visit(node: SemanticsNode) {
            result.add(node)
            node.children.forEach(::visit)
        }
        visit(root.semanticsOwner.rootSemanticsNode)
        return result
    }

    fun nodeWithText(text: String): SemanticsNode? = nodes().firstOrNull { node -> textOf(node).any { it == text } }

    fun nodeWithLabel(label: String): SemanticsNode? = nodes().firstOrNull { node -> label in labelsOf(node) }

    fun clickableNodeWithLabel(label: String): SemanticsNode? {
        val all = nodes()
        val direct =
            all.firstOrNull { node ->
                label in labelsOf(node) && node.config.getOrNull(SemanticsActions.OnClick) != null
            }
        val labelled = all.firstOrNull { node -> label in labelsOf(node) }
        val clickableAncestor =
            generateSequence(labelled) { it.parent }
                .firstOrNull { it.config.getOrNull(SemanticsActions.OnClick) != null }
        return direct ?: clickableAncestor
    }

    private fun pump() {
        repeat(3) {
            Snapshot.sendApplyNotifications()
            shadowOf(activity.mainLooper).idle()
            shadowOf(activity.mainLooper).idleFor(Duration.ofMillis(100L))
            view.measure(
                View.MeasureSpec.makeMeasureSpec(TEST_VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(TEST_VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, TEST_VIEWPORT_WIDTH, TEST_VIEWPORT_HEIGHT)
            root.measureAndLayoutForTest()
            Snapshot.sendApplyNotifications()
            shadowOf(activity.mainLooper).idle()
        }
    }

    private fun findComposeRoot(view: View): RootForTest? =
        when {
            view is RootForTest -> view
            view is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findComposeRoot(view.getChildAt(it)) }
            else -> null
        }
}

private fun textOf(node: SemanticsNode): List<String> =
    node.config
        .getOrNull(SemanticsProperties.Text)
        .orEmpty()
        .map { it.text }

private fun labelsOf(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
