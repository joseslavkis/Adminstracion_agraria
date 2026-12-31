package com.joseslavkis.agro.mobile.livestock.welcome

import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.compositionContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.joseslavkis.agro.mobile.FLOW_STOP_TIMEOUT_MS
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import kotlinx.coroutines.CompletableDeferred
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
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LivestockWelcomeOverlayTest {
    private val hosts = mutableListOf<OverlayHost>()

    @AfterTest
    fun tearDown() {
        hosts.toList().asReversed().forEach(OverlayHost::close)
        hosts.clear()
    }

    private fun overlayHost(
        store: FakeWelcomeStore,
        fontScale: Float = 1f,
        viewportHeight: Int = 2400,
    ): OverlayHost = OverlayHost(store, fontScale, viewportHeight).also(hosts::add)

    @Test
    fun showsTitleBodyCapabilitiesAndActionsWithAccessibleSemantics() {
        val host = overlayHost(FakeWelcomeStore())
        val title = host.string(R.string.livestock_welcome_title)
        val body = host.string(R.string.livestock_welcome_body)
        assertEquals("Ahora podés registrar y seguir el ganado de tus campos.", body)
        val titleNode = assertNotNull(host.nodeWithText(title))
        assertNotNull(titleNode.config.getOrNull(SemanticsProperties.Heading))
        assertNotNull(host.nodeWithText(body))
        val capabilityStrings =
            listOf(
                R.string.livestock_welcome_capability_stock,
                R.string.livestock_welcome_capability_transfers,
                R.string.livestock_welcome_capability_categories,
                R.string.livestock_welcome_capability_history,
            )
        for (capability in capabilityStrings) {
            assertNotNull(host.nodeWithText(host.string(capability)))
        }
        val primary = assertNotNull(host.clickableNodeWithText(host.string(R.string.livestock_welcome_primary)))
        val secondary = assertNotNull(host.clickableNodeWithText(host.string(R.string.livestock_welcome_secondary)))
        assertTrue(primary.boundsInRoot.height / DENSITY >= MIN_PRIMARY_HEIGHT_DP - TOLERANCE_DP)
        assertTrue(secondary.boundsInRoot.height / DENSITY >= MIN_TOUCH_TARGET_DP - TOLERANCE_DP)
        val described =
            host.nodes().any { node ->
                node.config
                    .getOrNull(SemanticsProperties.ContentDescription)
                    .orEmpty()
                    .isNotEmpty()
            }
        assertFalse(described, "decorative icons must not be announced")
        assertNull(host.nodeWithText(host.string(R.string.livestock_welcome_error)))
    }

    @Test
    fun exploringAcknowledgesPersistsAndInvokesCallbackOnce() {
        val store = FakeWelcomeStore()
        val host = overlayHost(store)
        val primaryLabel = host.string(R.string.livestock_welcome_primary)
        host.click(assertNotNull(host.clickableNodeWithText(primaryLabel)))
        assertEquals(1, host.exploreCalls)
        assertEquals(0, host.continueCalls)
        assertTrue(store.isAcknowledged())
        assertEquals(1, store.calls)
        host.click(assertNotNull(host.clickableNodeWithText(primaryLabel)))
        assertEquals(1, host.exploreCalls)
        assertEquals(1, store.calls)
    }

    @Test
    fun continuingAcknowledgesPersistsAndInvokesCallbackOnce() {
        val store = FakeWelcomeStore()
        val host = overlayHost(store)
        host.click(assertNotNull(host.clickableNodeWithText(host.string(R.string.livestock_welcome_secondary))))
        assertEquals(0, host.exploreCalls)
        assertEquals(1, host.continueCalls)
        assertTrue(store.isAcknowledged())
        assertEquals(1, store.calls)
    }

    @Test
    fun systemBackAcknowledgesAndContinues() {
        val store = FakeWelcomeStore()
        val host = overlayHost(store)
        host.back()
        host.pump()
        assertEquals(0, host.exploreCalls)
        assertEquals(1, host.continueCalls)
        assertTrue(store.isAcknowledged())
        assertEquals(1, store.calls)
    }

    @Test
    fun repeatedTapsAndBackWhileAcknowledgingAreIgnoredUntilCommitCompletes() {
        val gate = CompletableDeferred<Unit>()
        val store = FakeWelcomeStore(gate = gate)
        val host = overlayHost(store)
        val primary = assertNotNull(host.clickableNodeWithText(host.string(R.string.livestock_welcome_primary)))
        host.performClick(primary)
        host.performClick(primary)
        host.back()
        host.pump()
        assertEquals(1, store.calls)
        assertEquals(0, host.exploreCalls)
        assertEquals(0, host.continueCalls)
        gate.complete(Unit)
        host.pump()
        assertEquals(1, store.calls)
        assertTrue(store.isAcknowledged())
        assertEquals(1, host.exploreCalls)
        assertEquals(0, host.continueCalls)
    }

    @Test
    fun failedAcknowledgementShowsInlineErrorWithoutLeavingAndRetrySucceeds() {
        val store = FakeWelcomeStore(result = false)
        val host = overlayHost(store)
        val primaryLabel = host.string(R.string.livestock_welcome_primary)
        val errorText = host.string(R.string.livestock_welcome_error)
        assertNull(host.nodeWithText(errorText))
        host.click(assertNotNull(host.clickableNodeWithText(primaryLabel)))
        assertEquals(0, host.exploreCalls)
        assertEquals(0, host.continueCalls)
        assertFalse(store.isAcknowledged())
        val errorNode = assertNotNull(host.nodeWithText(errorText))
        assertEquals(LiveRegionMode.Polite, errorNode.config.getOrNull(SemanticsProperties.LiveRegion))
        store.result = true
        host.click(assertNotNull(host.clickableNodeWithText(primaryLabel)))
        host.pump()
        assertEquals(1, host.exploreCalls)
        assertEquals(0, host.continueCalls)
        assertTrue(store.isAcknowledged())
        assertNull(host.nodeWithText(errorText))
    }

    @Test
    fun rendersAtDoubleFontScaleWithActionsReachableThroughVerticalScroll() {
        val store = FakeWelcomeStore()
        val host = overlayHost(store, fontScale = DOUBLE_FONT_SCALE, viewportHeight = SMALL_VIEWPORT_HEIGHT)
        assertNotNull(host.nodeWithText(host.string(R.string.livestock_welcome_title)))
        assertNotNull(host.nodeWithText(host.string(R.string.livestock_welcome_body)))
        val scrollNode =
            assertNotNull(host.nodes().firstOrNull { it.config.getOrNull(SemanticsActions.ScrollBy) != null })
        val scrollRange = assertNotNull(scrollNode.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange))
        assertTrue(scrollRange.maxValue() > 0f, "content should overflow the small viewport at 200% text scale")
        val scrollBy = assertNotNull(scrollNode.config.getOrNull(SemanticsActions.ScrollBy)?.action)
        assertTrue(scrollBy(0f, SCROLL_TO_END))
        host.pump()
        val primary = assertNotNull(host.clickableNodeWithText(host.string(R.string.livestock_welcome_primary)))
        val secondary = assertNotNull(host.clickableNodeWithText(host.string(R.string.livestock_welcome_secondary)))
        val primaryBounds = primary.boundsInRoot
        val secondaryBounds = secondary.boundsInRoot
        assertTrue(primaryBounds.height > 0f)
        assertTrue(secondaryBounds.height > 0f)
        assertTrue(primaryBounds.top >= -TOLERANCE_PX && primaryBounds.bottom <= host.viewportHeight + TOLERANCE_PX)
        assertTrue(secondaryBounds.top >= -TOLERANCE_PX)
        assertTrue(secondaryBounds.bottom <= host.viewportHeight + TOLERANCE_PX)
        assertTrue(primaryBounds.bottom <= secondaryBounds.top + TOLERANCE_PX)
        assertTrue(primaryBounds.height / DENSITY >= MIN_PRIMARY_HEIGHT_DP - TOLERANCE_DP)
        assertTrue(secondaryBounds.height / DENSITY >= MIN_TOUCH_TARGET_DP - TOLERANCE_DP)
        host.click(primary)
        assertEquals(1, host.exploreCalls)
        assertTrue(store.isAcknowledged())
    }
}

private const val DENSITY = 2.625f
private const val FRAME_NANOS = 16_000_000L
private const val MAX_FRAME_PASSES = 50
private const val DOUBLE_FONT_SCALE = 2f
private const val SMALL_VIEWPORT_HEIGHT = 1400
private const val MIN_PRIMARY_HEIGHT_DP = 56f
private const val MIN_TOUCH_TARGET_DP = 48f
private const val TOLERANCE_DP = 0.5f
private const val TOLERANCE_PX = 1f
private const val SCROLL_TO_END = 100_000f
private const val VIEWPORT_WIDTH = 1080
private const val DEFAULT_VIEWPORT_HEIGHT = 2400

private class OverlayHost(
    store: FakeWelcomeStore,
    fontScale: Float = 1f,
    val viewportHeight: Int = DEFAULT_VIEWPORT_HEIGHT,
) {
    val exploreCalls: Int get() = explore
    val continueCalls: Int get() = continued
    private val viewModel = LivestockWelcomeViewModel(store)
    private var explore = 0
    private var continued = 0
    private val controller: ActivityController<ComponentActivity> =
        Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val activity: ComponentActivity = controller.get()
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
                        CompositionLocalProvider(LocalDensity provides Density(DENSITY, fontScale)) {
                            Box(Modifier.fillMaxSize().background(Color.Magenta)) {
                                LivestockWelcomeOverlay(
                                    viewModel = viewModel,
                                    onExploreLivestock = { explore++ },
                                    onContinue = { continued++ },
                                )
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
    ): String = activity.getString(id)

    fun pump() {
        drainFrames()
        layout()
        root.measureAndLayoutForTest()
        drainFrames()
        shadowOf(activity.mainLooper).idle()
    }

    fun back() {
        activity.onBackPressedDispatcher.onBackPressed()
    }

    fun nodes(): List<SemanticsNode> {
        val result = mutableListOf<SemanticsNode>()

        fun visit(node: SemanticsNode) {
            result += node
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

    fun performClick(node: SemanticsNode) {
        val action = assertNotNull(node.config.getOrNull(SemanticsActions.OnClick), "OnClick")
        assertTrue(action.action?.invoke() == true)
    }

    fun click(node: SemanticsNode) {
        performClick(node)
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

    private fun layout() {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(viewportHeight, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, VIEWPORT_WIDTH, viewportHeight)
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
            view is RootForTest -> {
                view
            }

            view is ViewGroup -> {
                (0 until view.childCount).firstNotNullOfOrNull { findComposeRoot(view.getChildAt(it)) }
            }

            else -> {
                null
            }
        }
}

private fun textOf(node: SemanticsNode): List<String> =
    node.config
        .getOrNull(SemanticsProperties.Text)
        .orEmpty()
        .map { it.text }
