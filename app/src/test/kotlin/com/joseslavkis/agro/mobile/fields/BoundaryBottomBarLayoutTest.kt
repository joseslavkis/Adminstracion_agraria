package com.joseslavkis.agro.mobile.fields

import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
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
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.displayText
import kotlinx.coroutines.Dispatchers
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BoundaryBottomBarLayoutTest {
    @Test
    fun fieldMapExpandsBeforeActivationAndKeepsItsControlsSeparateWhenActive() {
        var opened = 0
        var centered = 0
        var finished = 0
        val inactive =
            TestHost {
                FieldSectorMapControls(false, { centered++ }, { finished++ }, { opened++ })
            }
        inactive.click(inactive.requireIconButton(R.string.field_sector_map_expand))
        assertEquals(1, opened)
        assertNull(inactive.nodeWithText(inactive.string(R.string.field_sector_map_done)))

        val active =
            TestHost {
                FieldSectorMapControls(true, { centered++ }, { finished++ }, { opened++ })
            }
        val expand = active.requireIconButton(R.string.field_sector_map_expand)
        val center = active.requireIconButton(R.string.field_sector_map_center)
        val done = assertNotNull(active.clickableNodeWithText(active.string(R.string.field_sector_map_done)))
        assertTrue(expand.boundsInRoot.width >= 48 * TEST_DENSITY)
        assertTrue(expand.boundsInRoot.height >= 48 * TEST_DENSITY)
        assertTrue(center.boundsInRoot.right <= done.boundsInRoot.left)
        assertTrue(done.boundsInRoot.right <= expand.boundsInRoot.left)
        active.click(center)
        active.click(done)
        active.click(expand)
        assertEquals(1, centered)
        assertEquals(1, finished)
        assertEquals(2, opened)
    }

    @Test
    fun fullscreenClosedSectorCanOpenRequiredFieldsWithoutLeavingFullscreen() {
        val editor = SectorEditorViewModel(FakeFieldRepository(), FakeSectorRepository(), FieldId.generate())
        val state =
            SectorEditorUiState(
                loadStatus = SectorEditorLoadStatus.READY,
                drawing = false,
                closedValid = true,
                allowedClassifications = listOf(SectorClassification.AGRICULTURAL),
            )
        val host = TestHost { EditorActions(state, editor, map = null) }
        assertNotNull(host.nodeWithText(host.string(R.string.sector_editor_classification_title)))
        assertNotNull(host.nodeWithText(host.string(R.string.sector_editor_name_label)))
    }

    @Test
    fun closedDraftShowsTheMeasuredAreaInItsActionsWithoutNetworkState() {
        val editor = SectorEditorViewModel(FakeFieldRepository(), FakeSectorRepository(), FieldId.generate())
        val area = requireNotNull(Hectares.parse("12"))
        val state =
            SectorEditorUiState(
                loadStatus = SectorEditorLoadStatus.READY,
                drawing = false,
                closedValid = true,
                automaticDraft = true,
                estimatedArea = area,
            )
        val host = TestHost { EditorActions(state, editor, map = null) }
        assertNotNull(host.nodeWithText(host.string(R.string.sector_editor_area, area.displayText())))
    }

    @Test
    fun fullscreenStaleSectorKeepsVisibleCollapseAction() {
        val state = SectorEditorUiState(loadStatus = SectorEditorLoadStatus.STALE, editRingCount = 1)
        val host = TestHost { SectorEditorHeader(state, fullscreen = true, onBack = {}) }
        assertNotNull(host.nodeWithText(host.string(R.string.sector_edit_title)))
        val label = host.string(R.string.map_exit_fullscreen)
        assertTrue(host.nodes().any { label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() })
    }

    @Test
    fun bottomBarHeightIsStableAcrossEditorStatesAtDefaultTextScale() {
        assertBottomBarHeightsAreStable(fontScale = 1f)
    }

    @Test
    fun bottomBarHeightIsStableAcrossEditorStatesAtDoubleTextScale() {
        assertBottomBarHeightsAreStable(fontScale = 2f)
    }

    private fun assertBottomBarHeightsAreStable(fontScale: Float) {
        val closed = closedEditor()
        val scenarios = closedScenarios(closed) + drawingScenarios()
        val heights =
            scenarios.associate { (label, snapshot) ->
                label to BarHarness(snapshot, fontScale).height
            }
        val base = heights.getValue("closed idle")
        for ((label, height) in heights) {
            assertEquals(base, height, "bottom bar height changed for $label at fontScale=$fontScale")
        }
    }

    @Test
    fun visibleHintIsSemanticAndGhostContentStaysOutOfTheBar() {
        val closed = closedEditor()
        val closedHost = BarHarness(BarSnapshot(closed.uiState.value, closed))
        val closedHint = closedHost.string(R.string.boundary_hint_closed)
        assertEquals(listOf(closedHint), closedHost.hintTexts(closedHint))
        assertHintIsVisible(closedHost, closedHint)

        closed.selectVertex(1)
        val selectedHint = closedHost.string(R.string.boundary_hint_vertex_selected, 2)
        val selectedHost = BarHarness(BarSnapshot(closed.uiState.value, closed))
        assertEquals(listOf(selectedHint), selectedHost.hintTexts(selectedHint))
        val hintNode = assertHintIsVisible(selectedHost, selectedHint)
        assertEquals(LiveRegionMode.Polite, hintNode.config.getOrNull(SemanticsProperties.LiveRegion))
        val selectedTexts = selectedHost.texts()
        for (action in contextualActionLabels(selectedHost)) {
            assertTrue(action !in selectedTexts, "contextual action $action must leave the bar")
        }
        for (ghost in ghostActionLabels(selectedHost, closed = true)) {
            assertTrue(ghost !in selectedTexts, "ghost action $ghost must stay out of semantics")
        }

        val draft = newDraftEditor()
        val draftHost = BarHarness(BarSnapshot(draft.uiState.value, draft))
        val firstPointHint = draftHost.string(R.string.boundary_hint_first_point)
        assertEquals(listOf(firstPointHint), draftHost.hintTexts(firstPointHint))
        assertHintIsVisible(draftHost, firstPointHint)
        val draftTexts = draftHost.texts()
        for (ghost in ghostActionLabels(draftHost, closed = false)) {
            assertTrue(ghost !in draftTexts, "ghost action $ghost must stay out of semantics")
        }
        assertTrue(draftHost.string(R.string.boundary_add_point) in draftTexts)
        assertTrue(draftHost.string(R.string.boundary_primary_close) in draftTexts)
    }

    @Test
    fun mapOverlayShowsNoticesSaveErrorAndImportLoadingAboveAttribution() {
        val baseState = closedEditor().uiState.value
        val plain = overlayHost(baseState = baseState, importLoading = false)
        val attribution = plain.string(R.string.boundary_attribution_offline)
        val notice = plain.string(R.string.boundary_points_max, FieldBoundary.MAX_VERTICES)
        val saveError = plain.string(R.string.boundary_save_error)
        val loading = plain.string(R.string.boundary_import_loading)
        assertNotNull(plain.nodeWithText(attribution))
        assertNull(plain.nodeWithText(notice))
        assertNull(plain.nodeWithText(saveError))
        assertNull(plain.nodeWithText(loading))

        val withNotice =
            overlayHost(
                baseState = baseState.copy(notice = BoundaryNotice.MAX_VERTICES),
                importLoading = false,
            )
        val noticeNode = assertNotNull(withNotice.nodeWithText(notice))
        assertEquals(LiveRegionMode.Polite, noticeNode.config.getOrNull(SemanticsProperties.LiveRegion))
        val attributionNode = assertNotNull(withNotice.nodeWithText(attribution))
        assertTrue(noticeNode.boundsInRoot.bottom <= attributionNode.boundsInRoot.top + 0.5f)

        val withErrors =
            overlayHost(
                baseState = baseState.copy(saveFailed = true),
                importLoading = true,
            )
        val saveNode = assertNotNull(withErrors.nodeWithText(saveError))
        assertEquals(LiveRegionMode.Polite, saveNode.config.getOrNull(SemanticsProperties.LiveRegion))
        val loadingNode = assertNotNull(withErrors.nodeWithText(loading))
        assertEquals(LiveRegionMode.Polite, loadingNode.config.getOrNull(SemanticsProperties.LiveRegion))
    }

    @Test
    fun selectedVertexActionsAppearInMenuAndInvokeCallbacks() {
        var edited: Int? = null
        var moved = 0
        var deleted = 0
        val viewModel = closedEditor()
        viewModel.selectVertex(1)
        val state = viewModel.uiState.value
        val host =
            TestHost {
                BoundaryVertexActions(
                    state = state,
                    canMoveToCrosshair = true,
                    onEditVertex = { edited = it },
                    onMoveToCrosshair = { moved++ },
                    onDeleteVertex = { deleted++ },
                )
            }
        val editLabel = host.string(R.string.boundary_edit_vertex_coordinates)
        val moveLabel = host.string(R.string.boundary_move_to_crosshair)
        val deleteLabel = host.string(R.string.boundary_delete_vertex)

        assertNotNull(host.nodeWithText(editLabel))
        assertNull(host.nodeWithText(moveLabel))
        assertNotNull(host.nodeWithText(deleteLabel))
        host.click(assertNotNull(host.clickableNodeWithText(editLabel)))
        assertEquals(1, edited)
        host.click(assertNotNull(host.clickableNodeWithText(deleteLabel)))
        assertEquals(1, deleted)
        assertEquals(0, moved)

        val crosshairHost =
            TestHost {
                BoundaryVertexActions(
                    state = state.copy(crosshair = true),
                    canMoveToCrosshair = true,
                    onEditVertex = {},
                    onMoveToCrosshair = { moved++ },
                    onDeleteVertex = {},
                )
            }
        crosshairHost.click(assertNotNull(crosshairHost.clickableNodeWithText(moveLabel)))
        assertEquals(1, moved)

        val emptyHost =
            TestHost {
                BoundaryVertexActions(
                    state = state.copy(selectedVertex = null),
                    canMoveToCrosshair = true,
                    onEditVertex = {},
                    onMoveToCrosshair = {},
                    onDeleteVertex = {},
                )
            }
        assertTrue(editLabel !in emptyHost.texts())
        assertTrue(deleteLabel !in emptyHost.texts())
    }

    private fun overlayHost(
        baseState: BoundaryEditorUiState,
        importLoading: Boolean,
    ): TestHost =
        TestHost {
            BoundaryMapOverlay(
                state = baseState,
                online = true,
                imageryFailed = false,
                layer = BoundaryBaseLayer.NONE,
                importLoading = importLoading,
                modifier = Modifier.fillMaxWidth(),
            )
        }

    private fun assertHintIsVisible(
        harness: BarHarness,
        hint: String,
    ): SemanticsNode {
        val node = assertNotNull(harness.nodeWithText(hint), "missing visible hint $hint")
        assertTrue(node.boundsInRoot.height > 0f, "hint $hint has no height")
        assertTrue(node.boundsInRoot.bottom <= harness.height + 0.5f, "hint $hint is clipped by the bar")
        return node
    }

    private fun closedScenarios(viewModel: FieldBoundaryEditorViewModel): List<Pair<String, BarSnapshot>> {
        val scenarios = mutableListOf<Pair<String, BarSnapshot>>()

        fun capture(
            label: String,
            isExisting: Boolean = false,
        ) {
            scenarios += label to BarSnapshot(viewModel.uiState.value, viewModel, isExisting = isExisting)
        }

        capture("closed idle")
        viewModel.selectEdges(listOf(1))
        capture("segment selected")
        viewModel.clearSelection()
        viewModel.selectVertex(1)
        capture("vertex selected")
        viewModel.selectVertex(null)
        viewModel.startDrag(BoundaryHit.Vertex(1))
        viewModel.updateDrag(DRAGGED_POINT)
        capture("active drag preview")
        viewModel.finishDrag(DRAGGED_POINT)
        capture("after drag finish")
        capture("existing field primary action", isExisting = true)
        viewModel.clearSelection()
        viewModel.reportNotice(BoundaryNotice.MAX_VERTICES)
        capture("notice visible")
        viewModel.reportNotice(null)
        val idle = viewModel.uiState.value
        scenarios += "saveFailed" to BarSnapshot(idle.copy(saveFailed = true), viewModel)
        scenarios += "saving" to BarSnapshot(idle.copy(saving = true), viewModel)
        scenarios +=
            "invalid hint" to BarSnapshot(idle.copy(validationFailed = true, validating = false), viewModel)
        return scenarios
    }

    private fun drawingScenarios(): List<Pair<String, BarSnapshot>> {
        val draft = newDraftEditor()
        val scenarios = mutableListOf<Pair<String, BarSnapshot>>()
        scenarios += "drawing first point" to BarSnapshot(draft.uiState.value, draft)
        draft.addVertex(GeoPoint(-37.82, -58.28))
        scenarios += "drawing" to BarSnapshot(draft.uiState.value, draft)
        val withPoints = draft.uiState.value.copy(vertices = SQUARE_POINTS.take(3), validating = false)
        scenarios +=
            "closure blocked" to
            BarSnapshot(
                withPoints.copy(boundary = null, openPathValid = true, validationFailed = false),
                draft,
            )
        scenarios +=
            "invalid open path" to
            BarSnapshot(
                withPoints.copy(boundary = null, openPathValid = false, validationFailed = false),
                draft,
            )
        return scenarios
    }

    private fun contextualActionLabels(harness: BarHarness): List<String> =
        listOf(
            harness.string(R.string.boundary_edit_vertex_coordinates),
            harness.string(R.string.boundary_move_to_crosshair),
            harness.string(R.string.boundary_delete_vertex),
        )

    private fun ghostActionLabels(
        harness: BarHarness,
        closed: Boolean,
    ): List<String> =
        if (closed) {
            listOf(
                harness.string(R.string.boundary_add_point),
                harness.string(R.string.boundary_primary_close),
            )
        } else {
            listOf(
                harness.string(R.string.boundary_confirm_new),
                harness.string(R.string.boundary_confirm_existing),
            )
        }

    private fun closedEditor(): FieldBoundaryEditorViewModel =
        FieldBoundaryEditorViewModel(
            repository = FakeFieldRepository(),
            fieldId = null,
            initialBoundary = requireNotNull(FieldBoundary.create(SQUARE_POINTS)),
            calculationDispatcher = Dispatchers.Unconfined,
        )

    private fun newDraftEditor(): FieldBoundaryEditorViewModel =
        FieldBoundaryEditorViewModel(
            repository = FakeFieldRepository(),
            fieldId = null,
            initialBoundary = null,
            calculationDispatcher = Dispatchers.Unconfined,
        )

    private companion object {
        val SQUARE_POINTS =
            listOf(
                GeoPoint(-37.82, -58.28),
                GeoPoint(-37.82, -58.27),
                GeoPoint(-37.81, -58.27),
                GeoPoint(-37.81, -58.28),
            )
        val DRAGGED_POINT = GeoPoint(-37.825, -58.275)
    }
}

private const val VIEWPORT_WIDTH = 1080
private const val VIEWPORT_HEIGHT = 2400
private const val TEST_DENSITY = 2.625f
private const val FRAME_MILLIS = 16L

private data class BarSnapshot(
    val state: BoundaryEditorUiState,
    val viewModel: FieldBoundaryEditorViewModel,
    val isExisting: Boolean = false,
)

private class BarHarness(
    snapshot: BarSnapshot,
    fontScale: Float = 1f,
) {
    private var measuredHeight = 0
    private val host =
        TestHost(fontScale) {
            Box(Modifier.fillMaxWidth().onSizeChanged { measuredHeight = it.height }) {
                BoundaryBottomBar(
                    state = snapshot.state,
                    isExisting = snapshot.isExisting,
                    map = null,
                    viewModel = snapshot.viewModel,
                    onConfirmNew = {},
                )
            }
        }

    val height: Int
        get() = measuredHeight

    fun string(
        @StringRes id: Int,
        vararg args: Any,
    ): String = host.string(id, *args)

    fun texts(): List<String> = host.texts()

    fun nodeWithText(text: String): SemanticsNode? = host.nodeWithText(text)

    fun hintTexts(currentHint: String): List<String> {
        val samples =
            listOf(
                string(R.string.boundary_hint_dragging),
                string(R.string.boundary_hint_vertex_selected, FieldBoundary.MAX_VERTICES),
                string(R.string.boundary_hint_edge_selected),
                string(R.string.boundary_hint_invalid),
                string(R.string.boundary_hint_first_point),
                string(R.string.boundary_hint_closure_blocked),
                string(R.string.boundary_hint_drawing),
                string(R.string.boundary_hint_closed),
            )
        return texts().filter { it == currentHint || it in samples }
    }
}

private class TestHost(
    fontScale: Float = 1f,
    content: @Composable () -> Unit,
) {
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    private val view: View
    private val root: RootForTest

    init {
        Settings.Global.putFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        activity.setContent {
            AgroTheme {
                CompositionLocalProvider(LocalDensity provides Density(TEST_DENSITY, fontScale)) {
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

    fun pump() {
        repeat(2) {
            Snapshot.sendApplyNotifications()
            shadowOf(activity.mainLooper).idleFor(Duration.ofMillis(FRAME_MILLIS))
            view.measure(
                View.MeasureSpec.makeMeasureSpec(VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, VIEWPORT_WIDTH, VIEWPORT_HEIGHT)
            root.measureAndLayoutForTest()
        }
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

    fun texts(): List<String> = nodes().flatMap(::textOf)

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

    fun requireIconButton(
        @StringRes id: Int,
    ): SemanticsNode {
        val label = string(id)
        val labelled =
            nodes().firstOrNull { label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
        return assertNotNull(
            generateSequence(labelled) { it.parent }
                .firstOrNull { it.config.getOrNull(SemanticsActions.OnClick) != null },
        )
    }

    fun click(node: SemanticsNode) {
        val action = assertNotNull(node.config.getOrNull(SemanticsActions.OnClick), "OnClick")
        assertEquals(true, action.action?.invoke())
        pump()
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
