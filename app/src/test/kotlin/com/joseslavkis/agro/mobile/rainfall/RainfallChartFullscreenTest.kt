@file:Suppress("ktlint:standard:function-naming") // Test composables use PascalCase.

package com.joseslavkis.agro.mobile.rainfall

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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallGranularity
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRange
import com.joseslavkis.agro.mobile.ui.FullscreenChartHost
import com.joseslavkis.agro.mobile.ui.FullscreenChartState
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.math.BigInteger
import java.time.Duration
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

private const val CHART_VIEWPORT_WIDTH = 1080
private const val CHART_VIEWPORT_HEIGHT = 2400
private const val CHART_DENSITY = 2.625f

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RainfallChartFullscreenTest {
    private val field = requireNotNull(FieldId.parse("field-a"))
    private val range = RainfallRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 5))
    private val model =
        RainfallChartModel(
            range = range,
            granularity = RainfallGranularity.DAY,
            periodCount = 5,
            series =
                listOf(
                    RainfallChartSeries(
                        fieldId = field,
                        entries =
                            mapOf(
                                0L to RainfallChartEntry(BigInteger.valueOf(10), 1f),
                                4L to RainfallChartEntry(BigInteger.valueOf(5), 0.5f),
                            ),
                    ),
                ),
            maxTenths = BigInteger.valueOf(10),
        )
    private val names = mapOf(field to "La Esperanza")

    @Test
    fun hoistedSelectionAndModeRenderInExpandedChart() {
        val selection = RainfallChartSelection()
        val compactState = FullscreenChartState()
        val compact = ChartHarness { RainfallContent(compactState, selection, accumulated = false) }
        assertEquals("5/1/2026", compact.selectedPeriodLabel())
        compact.invokeTextClick("Período anterior")
        assertEquals(LocalDate.of(2026, 1, 1).toEpochDay(), selection.selectedDay)
        assertEquals(0L, selection.activePeriod(model, listOf(0L, 4L)))

        val expandedState = FullscreenChartState(initialExpanded = true)
        val expanded = ChartHarness { RainfallContent(expandedState, selection, accumulated = true) }
        assertEquals("1/1/2026", expanded.selectedPeriodLabel())
        assertNotNull(expanded.nodeWithText("Precipitación acumulada"))
        expanded.invokeTextClick("Período siguiente")
        assertEquals(LocalDate.of(2026, 1, 5).toEpochDay(), selection.selectedDay)
    }

    @Test
    fun collapseAndBackLeaveExpandedModeWithoutChangingSelection() {
        val selectedDay = LocalDate.of(2026, 1, 1).toEpochDay()
        val selection = RainfallChartSelection(selectedDay)
        val collapseState = FullscreenChartState(initialExpanded = true)
        val collapseHost = ChartHarness { RainfallContent(collapseState, selection, accumulated = false) }
        assertEquals("1/1/2026", collapseHost.selectedPeriodLabel())

        collapseHost.invokeLabelClick(collapseHost.string(R.string.chart_collapse))
        assertFalse(collapseState.expanded)
        assertFalse(collapseHost.activity.isFinishing)
        assertEquals(selectedDay, selection.selectedDay)

        val backState = FullscreenChartState(initialExpanded = true)
        val backHost = ChartHarness { RainfallContent(backState, selection, accumulated = false) }
        backHost.pressBack()
        assertFalse(backState.expanded)
        assertFalse(backHost.activity.isFinishing)
        assertEquals(selectedDay, selection.selectedDay)
    }

    @Composable
    private fun RainfallContent(
        state: FullscreenChartState,
        selection: RainfallChartSelection,
        accumulated: Boolean,
    ) {
        val title = if (accumulated) "Precipitación acumulada" else "Precipitación por período"
        FullscreenChartHost(
            state = state,
            title = title,
            expandedContent = { RainfallChart(model, names, accumulated, selection, title) },
        ) { expandAction ->
            Column {
                Text("compacto")
                Text(title)
                expandAction()
                RainfallChart(model, names, accumulated, selection, title)
            }
        }
    }

    private fun ChartHarness.selectedPeriodLabel(): String? =
        nodes()
            .firstOrNull { node -> node.config.getOrNull(SemanticsProperties.LiveRegion) == LiveRegionMode.Polite }
            ?.let(::textOf)
            ?.firstOrNull()

    private fun ChartHarness.invokeTextClick(text: String) {
        invokeClick(assertNotNull(clickableNodeWithText(text), "clickable $text"))
    }

    private fun ChartHarness.invokeLabelClick(label: String) {
        invokeClick(assertNotNull(clickableNodeWithLabel(label), "clickable $label"))
    }
}

private class ChartHarness(
    content: @Composable () -> Unit,
) {
    val activity: ComponentActivity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    private val view: View
    private val root: RootForTest

    init {
        Settings.Global.putFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        activity.setContent {
            AgroTheme {
                CompositionLocalProvider(LocalDensity provides Density(CHART_DENSITY, 1f)) {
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

    fun clickableNodeWithText(text: String): SemanticsNode? {
        val all = nodes()
        val direct =
            all.firstOrNull { node ->
                textOf(node).any { it == text } && node.config.getOrNull(SemanticsActions.OnClick) != null
            }
        val labelled = all.firstOrNull { node -> textOf(node).any { it == text } }
        val clickableAncestor =
            generateSequence(labelled) { it.parent }
                .firstOrNull { it.config.getOrNull(SemanticsActions.OnClick) != null }
        return direct ?: clickableAncestor
    }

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
                View.MeasureSpec.makeMeasureSpec(CHART_VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(CHART_VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, CHART_VIEWPORT_WIDTH, CHART_VIEWPORT_HEIGHT)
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
