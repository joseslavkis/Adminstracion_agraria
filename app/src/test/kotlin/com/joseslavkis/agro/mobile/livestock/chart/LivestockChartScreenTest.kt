@file:Suppress("ktlint:standard:function-naming") // Test composables use PascalCase.

package com.joseslavkis.agro.mobile.livestock.chart

import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.compositionContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.joseslavkis.agro.mobile.FLOW_STOP_TIMEOUT_MS
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.DailyLivestockDelta
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockDateRange
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockGranularity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val CHART_VIEWPORT_WIDTH = 1080
private const val CHART_VIEWPORT_HEIGHT = 2400
private const val CHART_DENSITY = 2.625f
private const val MAX_FRAME_PASSES = 50
private const val FRAME_NANOS = 16_000_000L
private val TODAY: LocalDate = LocalDate.of(2026, 12, 29)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LivestockChartScreenTest {
    private val harnesses = mutableListOf<ChartHarness>()

    @AfterTest
    fun tearDown() {
        harnesses.toList().asReversed().forEach(ChartHarness::close)
        harnesses.clear()
    }

    private fun chartHarness(content: @Composable () -> Unit): ChartHarness = ChartHarness(content).also(harnesses::add)

    @Test
    fun compactScreenShowsControlsAndUnknownMessageWhenNoStock() {
        val repository = FakeLivestockChartRepository()
        val viewModel = LivestockChartViewModel(repository, LivestockChartScope.Global, today = { TODAY })
        val host = chartHarness { LivestockChartScreen(viewModel, scopeLabel = "Campo Norte") }
        host.settle()
        assertNotNull(host.nodeWithText("Existencias ganaderas · Campo Norte"))
        assertNotNull(host.nodeWithText("Todavía no hay existencias registradas en este rango."))
        listOf("Todos", "Vacas", "6 semanas", "1 año", "5 años", "Semanal", "Mensual", "Anual")
            .forEach { label -> assertNotNull(host.nodeWithText(label), "missing $label") }
        assertNotNull(host.clickableNodeWithLabel(host.string(R.string.chart_expand)))
        assertEquals(null, host.nodeWithLabel(host.string(R.string.chart_collapse)))
        assertEquals(null, host.labelContaining("Existencias por período"))

        host.invokeTextClick("Vacas")
        host.settle()
        assertEquals(CattleCategory.COW, viewModel.uiState.value.category)
        assertEquals(2, repository.calls.size)
        assertNotNull(host.nodeWithText("Todavía no hay existencias registradas en este rango."))
    }

    @Test
    fun expandedSelectionSurvivesCollapseAndBackWithoutLeavingTheScreen() {
        val repository =
            FakeLivestockChartRepository(
                listOf(
                    DailyLivestockDelta(LocalDate.of(2026, 1, 10), 40L),
                    DailyLivestockDelta(LocalDate.of(2026, 6, 5), 15L),
                ),
            )
        val viewModel = LivestockChartViewModel(repository, LivestockChartScope.Global, today = { TODAY })
        val host = chartHarness { LivestockChartScreen(viewModel, scopeLabel = "Todos los campos") }
        host.settle()
        val initial = viewModel.uiState.value
        assertFalse(initial.isLoading)
        assertTrue(initial.hasKnownStock)
        assertNotNull(host.labelContaining("Mensual"))
        assertEquals(1, repository.calls.size)

        host.invokeLabelClick(host.string(R.string.chart_expand))
        host.settle()
        assertNotNull(host.nodeWithLabel(host.string(R.string.chart_collapse)))

        host.invokeTextClick("Vaquillonas")
        host.settle()
        host.invokeTextClick("6 semanas")
        host.settle()
        host.invokeTextClick("Anual")
        host.settle()

        val selected = viewModel.uiState.value
        assertEquals(CattleCategory.HEIFER, selected.category)
        assertEquals(LivestockDateRange(TODAY.minusDays(41), TODAY), selected.range)
        assertEquals(LivestockGranularity.YEAR, selected.granularity)
        assertTrue(selected.isManualGranularity)
        assertFalse(selected.isLoading)
        assertTrue(selected.hasKnownStock)
        assertEquals(2, repository.calls.size)
        val summaryNode = assertNotNull(host.labelContaining("Anual"))
        assertTrue(host.labels(summaryNode).any { it.contains("55 cabezas") })

        host.invokeLabelClick(host.string(R.string.chart_collapse))
        host.settle()
        assertFalse(host.activity.isFinishing)
        assertNotNull(host.clickableNodeWithLabel(host.string(R.string.chart_expand)))
        assertEquals(null, host.nodeWithLabel(host.string(R.string.chart_collapse)))
        assertSameSelection(viewModel.uiState.value)
        assertNotNull(host.labelContaining("Anual"))

        host.invokeLabelClick(host.string(R.string.chart_expand))
        host.settle()
        host.pressBack()
        host.settle()
        assertFalse(host.activity.isFinishing)
        assertNotNull(host.clickableNodeWithLabel(host.string(R.string.chart_expand)))
        assertSameSelection(viewModel.uiState.value)
        assertEquals(2, repository.calls.size)
        assertEquals(1, repository.activeCollectors)
        assertEquals(1, repository.maxActiveCollectors)

        host.close()
        assertEquals(0, repository.activeCollectors)
    }

    @Test
    fun knownZeroRendersChartInsteadOfUnknownMessage() {
        val repository =
            FakeLivestockChartRepository(
                listOf(
                    DailyLivestockDelta(LocalDate.of(2026, 1, 10), 5L),
                    DailyLivestockDelta(LocalDate.of(2026, 1, 10), -5L),
                ),
            )
        val viewModel = LivestockChartViewModel(repository, LivestockChartScope.Global, today = { TODAY })
        val host = chartHarness { LivestockChartScreen(viewModel) }
        host.settle()

        assertTrue(viewModel.uiState.value.hasKnownStock)
        assertEquals(null, host.nodeWithText("Todavía no hay existencias registradas en este rango."))
        val chartNode = assertNotNull(host.labelContaining("Existencias por período"))
        assertTrue(host.labels(chartNode).any { it.contains("0 cabezas") })
    }

    private fun assertSameSelection(state: LivestockChartUiState) {
        assertEquals(CattleCategory.HEIFER, state.category)
        assertEquals(LivestockDateRange(TODAY.minusDays(41), TODAY), state.range)
        assertEquals(LivestockGranularity.YEAR, state.granularity)
        assertTrue(state.isManualGranularity)
        assertTrue(state.hasKnownStock)
    }
}

private class ChartHarness(
    content: @Composable () -> Unit,
) {
    private val controller: ActivityController<ComponentActivity> =
        Robolectric.buildActivity(ComponentActivity::class.java).setup()
    val activity: ComponentActivity = controller.get()
    private val frameClock = BroadcastFrameClock()
    private val recomposer = Recomposer(Dispatchers.Main.immediate + frameClock)
    private val recomposerScope = CoroutineScope(Dispatchers.Main.immediate + frameClock + SupervisorJob())
    private var frameTimeNanos = 0L
    private var closed = false
    private val previousAnimatorScale: Float
    private val composeView: ComposeView
    private val view: View
    private val root: RootForTest

    init {
        previousAnimatorScale =
            Settings.Global.getFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        Settings.Global.putFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        recomposerScope.launch { recomposer.runRecomposeAndApplyChanges() }
        composeView =
            ComposeView(activity).apply {
                compositionContext = recomposer
                setContent {
                    AgroTheme {
                        CompositionLocalProvider(LocalDensity provides Density(CHART_DENSITY, 1f)) {
                            Box(Modifier.fillMaxSize()) {
                                content()
                            }
                        }
                    }
                }
            }
        activity.setContentView(composeView)
        shadowOf(activity.mainLooper).idle()
        view = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        root = requireNotNull(findComposeRoot(view))
        pump()
    }

    fun string(
        @StringRes id: Int,
        vararg args: Any,
    ): String = activity.getString(id, *args)

    fun settle() {
        pump()
    }

    fun close() {
        if (closed) return
        closed = true
        composeView.disposeComposition()
        recomposer.cancel()
        recomposerScope.cancel()
        shadowOf(activity.mainLooper).idle()
        shadowOf(activity.mainLooper).idleFor(Duration.ofMillis(FLOW_STOP_TIMEOUT_MS))
        controller.pause().stop().destroy()
        shadowOf(activity.mainLooper).idle()
        Settings.Global.putFloat(
            activity.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            previousAnimatorScale,
        )
    }

    fun pressBack() {
        activity.onBackPressedDispatcher.onBackPressed()
        pump()
    }

    fun invokeClick(node: SemanticsNode) {
        val action = assertNotNull(node.config.getOrNull(SemanticsActions.OnClick), "OnClick")
        assertEquals(true, action.action?.invoke())
        pump()
    }

    fun invokeTextClick(text: String) {
        invokeClick(assertNotNull(clickableNodeWithText(text), "clickable $text"))
    }

    fun invokeLabelClick(label: String) {
        invokeClick(assertNotNull(clickableNodeWithLabel(label), "clickable $label"))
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

    fun nodeWithLabel(label: String): SemanticsNode? = nodes().firstOrNull { node -> label in labels(node) }

    fun labelContaining(part: String): SemanticsNode? = nodes().firstOrNull { node -> labels(node).any { part in it } }

    fun labels(n: SemanticsNode): List<String> = n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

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
                label in labels(node) && node.config.getOrNull(SemanticsActions.OnClick) != null
            }
        val labelled = all.firstOrNull { node -> label in labels(node) }
        val clickableAncestor =
            generateSequence(labelled) { it.parent }
                .firstOrNull { it.config.getOrNull(SemanticsActions.OnClick) != null }
        return direct ?: clickableAncestor
    }

    private fun pump() {
        drainFrames()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(CHART_VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(CHART_VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, CHART_VIEWPORT_WIDTH, CHART_VIEWPORT_HEIGHT)
        root.measureAndLayoutForTest()
        drainFrames()
        shadowOf(activity.mainLooper).idle()
    }

    private fun drainFrames() {
        var passes = 0
        Snapshot.sendApplyNotifications()
        while (frameClock.hasAwaiters || recomposer.currentState.value == Recomposer.State.PendingWork) {
            check(passes++ < MAX_FRAME_PASSES) {
                "Recomposer did not become idle after $MAX_FRAME_PASSES frame passes"
            }
            if (frameClock.hasAwaiters) {
                frameTimeNanos += FRAME_NANOS
                frameClock.sendFrame(frameTimeNanos)
            }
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
