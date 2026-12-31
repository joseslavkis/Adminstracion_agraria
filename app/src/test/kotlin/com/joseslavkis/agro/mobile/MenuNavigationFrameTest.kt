package com.joseslavkis.agro.mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.compositionContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.fields.FakeFieldRepository
import com.joseslavkis.agro.mobile.fields.FakeSectorRepository
import com.joseslavkis.agro.mobile.fields.testField
import com.joseslavkis.agro.mobile.livestock.operation.FakeLivestockRepository
import com.joseslavkis.agro.mobile.livestock.operation.testFieldId
import com.joseslavkis.agro.mobile.livestock.operation.testSector
import com.joseslavkis.agro.mobile.rainfall.EmptyRainfallRepository
import com.joseslavkis.agro.mobile.updates.UpdateNotice
import com.joseslavkis.agro.mobile.updates.UpdateNoticeUi
import com.joseslavkis.agro.mobile.updates.testMetadata
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Frame-by-frame regression guard for navigation through the drawer, Inicio buttons and back.
 *
 * Composes the real AgroApp (AgroDrawer + NavHost + shell chrome + destinations), advances
 * Compose frames one at a time and inspects the drawn pixels. Content covered by the modal
 * drawer is hidden from accessibility, so pixel evidence is mandatory rather than semantics
 * alone.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-420dpi")
class MenuNavigationFrameTest {
    @Test
    fun everyDrawerPrimaryTransitionShowsOnlyTheIncomingDestinationAfterTheTap() {
        val harness = AppHarness()
        val refs = harness.captureReferences()
        forEachTransition { from, to ->
            harness.goTo(from)
            harness.openDrawer()
            val probe = harness.probe(refs.getValue(from), refs.getValue(to), ContentStrip, dimmed = true)
            val before = harness.snapshot()
            harness.clickText(destinationLabel(to))
            var settled = Evidence(0.0, 0.0, 0.0)
            harness.evaluateFrames(probe, before) { index, evidence ->
                if (index >= 1) {
                    assertTrue(
                        evidence.oldInk <= OLD_EVIDENCE_LIMIT,
                        "$from→$to frame $index still shows $from content: $evidence",
                    )
                    if (to == "inicio") {
                        assertTrue(
                            evidence.newAll >= MATCH_THRESHOLD,
                            "$from→$to frame $index does not show the incoming inicio page: $evidence",
                        )
                    }
                }
                settled = evidence
            }
            assertTrue(
                settled.newAll >= MATCH_THRESHOLD && settled.oldInk <= OLD_EVIDENCE_LIMIT,
                "$from→$to did not settle on $to: $settled",
            )
            assertTrue(
                harness.hasNodeText(destinationMarker(to)),
                "$from→$to settled without the $to content marker",
            )
        }
    }

    @Test
    fun primaryTransitionsWithUpdateNoticeStayConsistent() {
        val harness =
            AppHarness(
                notice = UpdateNotice("0.7.1", 9, testMetadata(versionName = "0.8.0", versionCode = 10)),
            )
        val refs = harness.captureReferences()
        val transitions =
            listOf("campos" to "inicio", "lluvias" to "inicio", "config" to "inicio", "inicio" to "config")
        for ((from, to) in transitions) {
            harness.goTo(from)
            harness.openDrawer()
            val probe = harness.probe(refs.getValue(from), refs.getValue(to), ContentStrip, dimmed = true)
            val before = harness.snapshot()
            harness.clickText(destinationLabel(to))
            var settled = Evidence(0.0, 0.0, 0.0)
            harness.evaluateFrames(probe, before) { index, evidence ->
                if (index >= 1) {
                    assertTrue(
                        evidence.oldInk <= OLD_EVIDENCE_LIMIT,
                        "notice $from→$to frame $index still shows $from content: $evidence",
                    )
                    if (to == "inicio") {
                        assertTrue(
                            evidence.newAll >= MATCH_THRESHOLD,
                            "notice $from→$to frame $index is not the incoming inicio page: $evidence",
                        )
                    }
                }
                settled = evidence
            }
            assertTrue(
                settled.newAll >= MATCH_THRESHOLD && settled.oldInk <= OLD_EVIDENCE_LIMIT,
                "notice $from→$to did not settle on $to: $settled",
            )
        }
    }

    @Test
    fun boundaryDiscoveryNoticeDoesNotLeakOverOtherDestinations() {
        val harness = AppHarness(acknowledgeDiscovery = false)
        harness.awaitNodeText("Ahora podés delimitar tus campos")
        val refs = harness.captureReferences()
        val transitions =
            listOf(
                "campos" to "inicio",
                "lluvias" to "inicio",
                "config" to "inicio",
                "inicio" to "campos",
                "inicio" to "lluvias",
                "inicio" to "config",
            )
        for ((from, to) in transitions) {
            harness.goTo(from)
            harness.openDrawer()
            val probe = harness.probe(refs.getValue(from), refs.getValue(to), ContentStrip, dimmed = true)
            val before = harness.snapshot()
            harness.clickText(destinationLabel(to))
            var settled = Evidence(0.0, 0.0, 0.0)
            harness.evaluateFrames(probe, before) { index, evidence ->
                if (index >= 1) {
                    assertTrue(
                        evidence.oldInk <= OLD_EVIDENCE_LIMIT,
                        "discovery $from→$to frame $index still shows $from content: $evidence",
                    )
                    if (to == "inicio") {
                        assertTrue(
                            evidence.newAll >= MATCH_THRESHOLD,
                            "discovery $from→$to frame $index is not the incoming inicio page: $evidence",
                        )
                    }
                }
                settled = evidence
            }
            assertTrue(
                settled.newAll >= MATCH_THRESHOLD && settled.oldInk <= OLD_EVIDENCE_LIMIT,
                "discovery $from→$to did not settle on $to: $settled",
            )
        }
    }

    @Test
    fun nuevoCampoPushAndBackNeverMixTwoDestinationsInOneFrame() {
        val harness = AppHarness()
        val refs = harness.captureReferences()
        val inicioRef = refs.getValue("inicio")
        harness.goTo("inicio")

        harness.clickText("Agregar campo")
        harness.awaitNodeText("Nuevo campo")
        harness.settle()
        val newFieldRef = harness.snapshot()
        harness.pressBack()
        harness.settle()
        harness.awaitNodeText("Establecimientos")
        val pushProbe = harness.probe(inicioRef, newFieldRef, FullScreen, dimmed = false)
        val beforePush = harness.snapshot()
        harness.clickText("Agregar campo")
        harness.evaluateFrames(pushProbe, beforePush) { index, evidence ->
            if (index >= 1) {
                assertTrue(evidence.oldInk <= OLD_EVIDENCE_LIMIT, "push frame $index still shows Inicio")
            }
        }
        harness.awaitNodeText("Nuevo campo")
        harness.settle()
        val backProbe = harness.probe(newFieldRef, inicioRef, FullScreen, dimmed = false)
        val beforeBack = harness.snapshot()
        harness.pressBack()
        var settled = Evidence(0.0, 0.0, 0.0)
        harness.evaluateFrames(backProbe, beforeBack) { index, evidence ->
            assertCoherent(index, "Nuevo campo→Inicio", evidence)
            settled = evidence
        }
        assertTrue(
            settled.oldAll <= OLD_EVIDENCE_LIMIT && settled.newAll >= MATCH_THRESHOLD,
            "back did not settle on Inicio: $settled",
        )
    }

    @Test
    fun inicioButtonAndDetailBackNeverMixTwoDestinationsInOneFrame() {
        val harness = AppHarness()
        val refs = harness.captureReferences()
        val inicioRef = refs.getValue("inicio")
        val camposRef = refs.getValue("campos")
        harness.goTo("inicio")

        val fieldsProbe = harness.probe(inicioRef, camposRef, FullScreen, dimmed = false)
        val beforeFields = harness.snapshot()
        harness.clickText("Ver mis campos")
        harness.evaluateFrames(fieldsProbe, beforeFields) { index, evidence ->
            if (index >= 1) {
                assertTrue(evidence.oldInk <= OLD_EVIDENCE_LIMIT, "button frame $index still shows Inicio")
            }
        }
        harness.awaitNodeText("La Esperanza")
        harness.settle()
        assertTrue(
            fieldsProbe.evidence(harness.snapshot()).newAll >= MATCH_THRESHOLD,
            "Mis campos from the Inicio button differs from the drawer navigation reference",
        )
        harness.settle()
        harness.clickText("La Esperanza")
        harness.awaitNodeText("Detalle del campo")
        harness.settle()
        val detailRef = harness.snapshot()
        harness.pressBack()
        harness.settle()
        harness.awaitNodeText("La Esperanza")
        val detailPushProbe = harness.probe(camposRef, detailRef, FullScreen, dimmed = false)
        val beforeDetail = harness.snapshot()
        harness.clickText("La Esperanza")
        harness.evaluateFrames(detailPushProbe, beforeDetail) { index, evidence ->
            if (index >= 1) {
                assertTrue(evidence.oldInk <= OLD_EVIDENCE_LIMIT, "detail push frame $index still shows Mis campos")
            }
        }
        harness.awaitNodeText("Detalle del campo")
        harness.settle()
        val detailBackProbe = harness.probe(detailRef, camposRef, FullScreen, dimmed = false)
        val beforeDetailBack = harness.snapshot()
        harness.pressBack()
        var settled = Evidence(0.0, 0.0, 0.0)
        harness.evaluateFrames(detailBackProbe, beforeDetailBack) { index, evidence ->
            assertCoherent(index, "Detalle→Mis campos", evidence)
            settled = evidence
        }
        assertTrue(
            settled.oldAll <= OLD_EVIDENCE_LIMIT && settled.newAll >= MATCH_THRESHOLD,
            "back did not settle on Mis campos: $settled",
        )
    }

    private fun assertCoherent(
        index: Int,
        label: String,
        evidence: Evidence,
    ) {
        val oldOnly = evidence.oldAll >= MATCH_THRESHOLD && evidence.newAll <= OLD_EVIDENCE_LIMIT
        val newOnly = evidence.newAll >= MATCH_THRESHOLD && evidence.oldAll <= OLD_EVIDENCE_LIMIT
        assertTrue(
            oldOnly || newOnly,
            "$label frame $index is a mixed or partial composition: $evidence",
        )
    }

    private fun forEachTransition(block: (String, String) -> Unit) {
        for (from in DESTINATIONS) {
            for (to in DESTINATIONS) {
                if (from != to) block(from, to)
            }
        }
    }
}

private val DESTINATIONS = listOf("inicio", "campos", "lluvias", "config")
private const val MENU_OPEN = "Abrir menú"
private const val MENU_CLOSE = "Cerrar menú"
private const val MATCH_THRESHOLD = 0.9
private const val OLD_EVIDENCE_LIMIT = 0.02

private fun destinationLabel(destination: String): String =
    when (destination) {
        "inicio" -> "Inicio"
        "campos" -> "Mis campos"
        "lluvias" -> "Registro de lluvias"
        else -> "Configuración"
    }

private fun destinationMarker(destination: String): String =
    when (destination) {
        "inicio" -> "Establecimientos"
        "campos" -> "La Esperanza"
        "lluvias" -> "Registrar lluvia"
        else -> "Actualizaciones"
    }

private const val VIEW_WIDTH = 1080
private const val VIEW_HEIGHT = 2400

private class PixelRegion(
    val xRange: IntRange,
    val yRange: IntRange,
)

private val ContentStrip = PixelRegion(860..1070, 150..2280)
private val FullScreen = PixelRegion(0 until VIEW_WIDTH, 0 until VIEW_HEIGHT)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-420dpi")
class LivestockNavigationTest {
    @Test
    fun livestockDrawerOpensTheSharedFormWithAnUnselectedFieldAndBackReturnsToTheSummary() {
        val sector = testSector("sector-1", testFieldId("field-2"), SectorClassification.LIVESTOCK, "La Loma")
        AppHarness(sectors = FakeSectorRepository(listOf(sector)), isolatedComposition = true).use { harness ->
            harness.openDrawer()
            harness.clickText("Ganadería")
            harness.awaitNodeText("Registrar movimiento")
            harness.clickText("Registrar movimiento")
            harness.awaitNodeText("Incorporación")
            harness.clickText("Incorporación")
            harness.awaitNodeText("Elegí un campo")
            harness.pressBack()
            harness.awaitNodeText("Registrar movimiento")
        }
    }
}

/** Draws the whole activity content into a bitmap with a magenta backdrop for transparency. */
private class AppHarness(
    notice: UpdateNotice? = null,
    acknowledgeDiscovery: Boolean = true,
    sectors: FakeSectorRepository = FakeSectorRepository(),
    isolatedComposition: Boolean = false,
) : AutoCloseable {
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val activity = controller.get()
    private val frameClock = BroadcastFrameClock().takeIf { isolatedComposition }
    private val recomposer = frameClock?.let { Recomposer(Dispatchers.Main.immediate + it) }
    private val scope = frameClock?.let { CoroutineScope(Dispatchers.Main.immediate + it + SupervisorJob()) }
    private var frameTimeNanos = 0L
    private val animatorScale =
        Settings.Global.getFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    private val fields =
        FakeFieldRepository(
            listOf(
                testField("field-1", "La Esperanza", "125", agriculture = true, livestock = false),
                testField("field-2", "Las Acacias", "64", agriculture = true, livestock = true),
                testField("field-3", "El Ombú", "82", agriculture = false, livestock = true),
            ),
        )
    private val rainfall = EmptyRainfallRepository()
    private val noticeFlow = MutableStateFlow(notice)
    private val view: View
    private val root: RootForTest
    var current = "inicio"
    private val allRefs = mutableMapOf<String, IntArray>()

    init {
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        ShadowChoreographer.setPaused(true)
        Settings.Global.putFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        activity
            .getSharedPreferences("feature_discovery", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("field_boundary_satellite", acknowledgeDiscovery)
            .putBoolean("livestock_bovine_v1", true)
            .commit()
        val noticeUi = if (notice != null) UpdateNoticeUi(noticeFlow) {} else null
        val content: @Composable () -> Unit = {
            AgroTheme {
                AgroApp(
                    repository = fields,
                    sectorRepository = sectors,
                    rainfallRepository = rainfall,
                    livestockRepository = FakeLivestockRepository(),
                    createUpdates = { error("Actualizaciones is not part of this frame test") },
                    noticeUi = noticeUi,
                )
            }
        }
        if (recomposer == null) {
            activity.setContent(content = content)
        } else {
            scope?.launch { recomposer.runRecomposeAndApplyChanges() }
            activity.setContentView(
                ComposeView(activity).apply {
                    compositionContext = recomposer
                    setContent(content)
                },
            )
        }
        shadowOf(activity.mainLooper).idle()
        view = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        layout()
        shadowOf(activity.mainLooper).idle()
        root = requireNotNull(findComposeRoot(view))
        root.measureAndLayoutForTest()
        settle()
        awaitNodeText("Establecimientos")
        settle()
    }

    fun settle() {
        advance(16)
        advance(400)
        advance(16)
        advance(32)
    }

    fun advance(millis: Long) {
        Snapshot.sendApplyNotifications()
        frameTimeNanos += millis * 1_000_000
        frameClock?.sendFrame(frameTimeNanos)
        shadowOf(activity.mainLooper).idleFor(Duration.ofMillis(millis))
        layout()
        root.measureAndLayoutForTest()
        Snapshot.sendApplyNotifications()
        shadowOf(activity.mainLooper).idle()
    }

    override fun close() {
        (view as? ComposeView)?.disposeComposition()
        recomposer?.cancel()
        scope?.cancel()
        controller.pause().stop().destroy()
        shadowOf(activity.mainLooper).idle()
        Settings.Global.putFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, animatorScale)
    }

    private val frameBitmap = Bitmap.createBitmap(VIEW_WIDTH, VIEW_HEIGHT, Bitmap.Config.ARGB_8888)
    private val scratch = IntArray(VIEW_WIDTH * VIEW_HEIGHT)

    fun snapshot(): IntArray {
        val pixels = IntArray(VIEW_WIDTH * VIEW_HEIGHT)
        drawInto(pixels)
        return pixels
    }

    private fun currentFrame(): IntArray {
        drawInto(scratch)
        return scratch
    }

    private fun drawInto(pixels: IntArray) {
        val canvas = Canvas(frameBitmap)
        canvas.drawColor(Color.MAGENTA)
        view.draw(canvas)
        frameBitmap.getPixels(pixels, 0, VIEW_WIDTH, 0, 0, VIEW_WIDTH, VIEW_HEIGHT)
    }

    fun captureReferences(): Map<String, IntArray> {
        val refs = linkedMapOf<String, IntArray>()
        for (destination in DESTINATIONS) {
            goTo(destination)
            awaitNodeText(destinationMarker(destination))
            settle()
            val snapshot = snapshot()
            refs[destination] = snapshot
            allRefs[destination] = snapshot
        }
        goTo("inicio")
        return refs
    }

    fun goTo(destination: String) {
        if (current == destination) return
        openDrawer()
        clickNodeWithText(destinationLabel(destination))
        awaitNodeText(destinationMarker(destination))
        settle()
        current = destination
    }

    fun openDrawer() {
        clickNodeWithDescription(MENU_OPEN)
        awaitNodeDescription(MENU_CLOSE)
        repeat(20) { advance(16) }
        advance(200)
    }

    fun clickText(text: String) {
        clickNodeWithText(text)
    }

    fun pressBack() {
        activity.onBackPressedDispatcher.onBackPressed()
    }

    /**
     * Advances frames one at a time (16 ms) and evaluates each frame after the first visible
     * change from [before] up to 40 frames.
     */
    fun evaluateFrames(
        probe: TransitionProbe,
        before: IntArray,
        evaluate: (index: Int, evidence: Evidence) -> Unit,
    ) {
        var started = false
        var index = 0
        repeat(40) {
            advance(16)
            if (!started) {
                if (sameFrame(currentFrame(), before)) return@repeat
                started = true
            }
            evaluate(index, probe.evidence(currentFrame()))
            index++
        }
        assertTrue(started, "Action never produced a visible frame")
    }

    private fun sameFrame(
        frame: IntArray,
        reference: IntArray,
    ): Boolean {
        var differences = 0
        var i = 0
        while (i < frame.size) {
            if (frame[i] != reference[i]) differences++
            i += 64
        }
        return differences == 0
    }

    fun awaitNodeText(
        text: String,
        timeoutSteps: Int = 250,
    ) {
        waitForNode(timeoutSteps, text) { hasNodeText(text) }
    }

    fun awaitNodeDescription(
        description: String,
        timeoutSteps: Int = 250,
    ) {
        waitForNode(timeoutSteps, description) { hasNodeDescription(description) }
    }

    private fun waitForNode(
        timeoutSteps: Int,
        label: String,
        present: () -> Boolean,
    ) {
        var stable = 0
        repeat(timeoutSteps) {
            if (present()) {
                stable++
                if (stable >= 2) return
            } else {
                stable = 0
                Thread.sleep(2)
            }
            advance(16)
        }
        fail("Semantics node '$label' never appeared")
    }

    fun hasNodeText(text: String): Boolean =
        nodes().any { node ->
            node.texts().any { it == text }
        }

    private fun hasNodeDescription(description: String): Boolean =
        nodes().any { node ->
            node.descriptions().any { it == description }
        }

    private fun clickNodeWithText(text: String) {
        val node =
            nodes().firstOrNull { node -> node.texts().any { it == text } }
                ?: fail("Missing node with text '$text'")
        click(node)
    }

    private fun clickNodeWithDescription(description: String) {
        val node =
            nodes().firstOrNull { node -> node.descriptions().any { it == description } }
                ?: fail("Missing node with description '$description'")
        click(node)
    }

    private fun click(node: SemanticsNode) {
        var current: SemanticsNode? = node
        while (current != null) {
            val action = current.config.getOrNull(SemanticsActions.OnClick)
            if (action != null) {
                assertTrue(action.action?.invoke() == true, "OnClick rejected")
                return
            }
            current = current.parent
        }
        fail("Node has no OnClick: ${node.config}")
    }

    private fun nodes(): List<SemanticsNode> {
        val result = mutableListOf<SemanticsNode>()

        fun visit(node: SemanticsNode) {
            result += node
            node.children.forEach(::visit)
        }
        visit(root.semanticsOwner.rootSemanticsNode)
        return result
    }

    fun probe(
        oldRef: IntArray,
        newRef: IntArray,
        region: PixelRegion,
        dimmed: Boolean,
    ): TransitionProbe = TransitionProbe(oldRef, newRef, allRefs.values.toList(), region, dimmed)

    private fun layout() {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(VIEW_WIDTH, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(VIEW_HEIGHT, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, VIEW_WIDTH, VIEW_HEIGHT)
    }

    private fun findComposeRoot(view: View): RootForTest? =
        when {
            view is RootForTest -> view
            view is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findComposeRoot(view.getChildAt(it)) }
            else -> null
        }
}

private fun SemanticsNode.texts(): List<String> = config.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty()

private fun SemanticsNode.descriptions(): List<String> =
    config
        .getOrNull(SemanticsProperties.ContentDescription)
        .orEmpty()

private fun red(pixel: Int): Int = (pixel shr 16) and 0xFF

private fun green(pixel: Int): Int = (pixel shr 8) and 0xFF

private fun blue(pixel: Int): Int = pixel and 0xFF

private fun brightness(pixel: Int): Double = (red(pixel) + green(pixel) + blue(pixel)).toDouble()

private fun colorDistance(
    a: Int,
    b: Int,
): Int = abs(red(a) - red(b)) + abs(green(a) - green(b)) + abs(blue(a) - blue(b))

data class Evidence(
    val oldInk: Double,
    val oldAll: Double,
    val newAll: Double,
)

private class TransitionProbe(
    old: IntArray,
    new: IntArray,
    allRefs: List<IntArray>,
    region: PixelRegion,
    private val dimmed: Boolean,
) {
    private val allIndices: IntArray
    private val allOldValues: IntArray
    private val allNewValues: IntArray
    private val inkIndices: IntArray
    private val inkOldValues: IntArray
    private val normIndex: Int
    private val normValue: Int

    init {
        val indices = ArrayList<Int>(4096)
        val oldValues = ArrayList<Int>()
        val newValues = ArrayList<Int>()
        val ink = ArrayList<Int>()
        val inkValues = ArrayList<Int>()
        var y = region.yRange.first
        while (y <= region.yRange.last) {
            var x = region.xRange.first
            while (x <= region.xRange.last) {
                val index = y * VIEW_WIDTH + x
                if (colorDistance(old[index], new[index]) >= 150) {
                    indices += index
                    oldValues += old[index]
                    newValues += new[index]
                    if (brightness(old[index]) < 600.0) {
                        ink += index
                        inkValues += old[index]
                    }
                }
                x += 2
            }
            y += 2
        }
        check(indices.isNotEmpty()) { "No discriminating pixels between references" }
        check(ink.isNotEmpty()) { "No foreground pixels discriminating references" }
        allIndices = subsample(indices.toIntArray())
        allOldValues = subsample(oldValues.toIntArray())
        allNewValues = subsample(newValues.toIntArray())
        inkIndices = subsample(ink.toIntArray())
        inkOldValues = subsample(inkValues.toIntArray())

        var bestIndex = -1
        var bestBrightness = -1.0
        var ny = region.yRange.first
        while (ny <= region.yRange.last) {
            var nx = region.xRange.first
            while (nx <= region.xRange.last) {
                val index = ny * VIEW_WIDTH + nx
                val value = allRefs.first()[index]
                if (allRefs.all { it[index] == value }) {
                    val b = brightness(value)
                    if (b > bestBrightness) {
                        bestBrightness = b
                        bestIndex = index
                    }
                }
                nx += 13
            }
            ny += 13
        }
        check(bestIndex >= 0) { "No shared background pixel for scrim normalization" }
        normIndex = bestIndex
        normValue = allRefs.first()[bestIndex]
    }

    private fun subsample(values: IntArray): IntArray {
        if (values.size <= 4096) return values
        val step = values.size / 4096 + 1
        return IntArray((values.size + step - 1) / step) { values[it * step] }
    }

    fun evidence(frame: IntArray): Evidence {
        val scale =
            if (dimmed) {
                (brightness(frame[normIndex]) / brightness(normValue)).coerceIn(0.05, 1.2)
            } else {
                1.0
            }
        var oldHits = 0
        var newHits = 0
        var inkHits = 0
        for (i in allIndices.indices) {
            val (r, g, b) = normalize(frame[allIndices[i]], scale)
            if (close(r, g, b, allOldValues[i])) oldHits++
            if (close(r, g, b, allNewValues[i])) newHits++
        }
        for (i in inkIndices.indices) {
            val (r, g, b) = normalize(frame[inkIndices[i]], scale)
            if (close(r, g, b, inkOldValues[i])) inkHits++
        }
        return Evidence(
            oldInk = inkHits.toDouble() / inkIndices.size,
            oldAll = oldHits.toDouble() / allIndices.size,
            newAll = newHits.toDouble() / allIndices.size,
        )
    }

    private fun normalize(
        pixel: Int,
        scale: Double,
    ): Triple<Int, Int, Int> =
        Triple(
            (red(pixel) / scale).coerceIn(0.0, 255.0).roundToInt(),
            (green(pixel) / scale).coerceIn(0.0, 255.0).roundToInt(),
            (blue(pixel) / scale).coerceIn(0.0, 255.0).roundToInt(),
        )

    private fun close(
        r: Int,
        g: Int,
        b: Int,
        reference: Int,
    ): Boolean = abs(r - red(reference)) <= 34 && abs(g - green(reference)) <= 34 && abs(b - blue(reference)) <= 34
}
