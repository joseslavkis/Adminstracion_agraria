package com.joseslavkis.agro.mobile.livestock.summary

import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.compositionContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory.COW
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory.STEER
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockDensity
import com.joseslavkis.agro.mobile.core.domain.livestock.SectorLivestockStock
import com.joseslavkis.agro.mobile.fields.testField
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationMode
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationMode.ADDITION
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationMode.INITIAL_LOAD
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationMode.MORTALITY
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationMode.RECLASSIFICATION
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationMode.RECOUNT_CORRECTION
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationMode.TRANSFER
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LivestockSummaryScreenTest {
    private val harnesses = mutableListOf<SummaryHarness>()

    @AfterTest
    fun closeHarnesses() {
        harnesses.asReversed().forEach { it.close() }
    }

    @Suppress("LongParameterList")
    private fun summaryHarness(
        state: LivestockSummaryUiState,
        fontScale: Float = 1f,
        onRegisterMovement: (LivestockOperationMode?) -> Unit = {},
        onOpenHistory: () -> Unit = {},
        onOpenChart: (() -> Unit)? = null,
        onAddSector: ((FieldId) -> Unit)? = null,
        onOpenSector: ((SectorId) -> Unit)? = null,
        onOpenField: ((FieldId) -> Unit)? = null,
        onBack: (() -> Unit)? = null,
    ): SummaryHarness =
        SummaryHarness(
            state,
            fontScale,
            onRegisterMovement,
            onOpenHistory,
            onOpenChart,
            onAddSector,
            onOpenSector,
            onOpenField,
            onBack,
        ).also(harnesses::add)

    private val fieldA = testField("field-a", "La Esperanza", "90", agriculture = true, livestock = true)
    private val fieldB = testField("field-b", "El Monte", "40", agriculture = false, livestock = true)
    private val fieldCrops = testField("field-crops", "Cultivos", "120", agriculture = true, livestock = false)
    private val pastureA1 = summarySector("a1", fieldA.id, name = "Potrero 1", size = 0.002)
    private val pastureA2 = summarySector("a2", fieldA.id, name = "Potrero 2", size = 0.004)
    private val cropA = summarySector("crop-a", fieldA.id, SectorClassification.AGRICULTURAL, "Lote 1", 0.01)
    private val pastureB1 = summarySector("b1", fieldB.id, name = "Potrero B", size = 0.006)
    private val pastureInCropField = summarySector("ag", fieldCrops.id, name = "Sector agrícola", size = 0.005)
    private val partialNotice = "Las existencias son parciales: falta completar la carga inicial."
    private val howItWorks =
        "Se divide el total de cabezas por la superficie de los sectores ganaderos. " +
            "No se incluyen superficies agrícolas, no productivas ni sin clasificar"

    @Test
    fun sectorKnownStockShowsTotalsBreakdownDensityAndActions() {
        val state =
            stateFor(
                LivestockSummaryScope.Sector(pastureA1.id),
                mapOf(pastureA1.id to stock(pastureA1, COW to 100L, STEER to 20L)),
            )
        val modes = mutableListOf<LivestockOperationMode?>()
        var historyClicks = 0
        var chartClicks = 0
        val harness =
            summaryHarness(
                state = state,
                onRegisterMovement = { modes += it },
                onOpenHistory = { historyClicks++ },
                onOpenChart = { chartClicks++ },
            )

        assertTrue(harness.hasText("Potrero 1"))
        assertTrue(harness.hasText("Existencias totales"))
        assertTrue(harness.hasText("120"))
        assertTrue(harness.hasText("Vacas: 100"))
        assertTrue(harness.hasText("Novillos: 20"))
        assertTrue(harness.allTexts().any { it.startsWith("Superficie ganadera: ") })
        assertTrue(harness.hasText("Cabezas/ha"))
        val density = assertNotNull(formatDensityNumber(state.summary.density))
        assertTrue(harness.hasText(density))
        assertTrue(harness.hasText("Registrar movimiento"))
        assertTrue(harness.hasText("Ver historial"))
        assertTrue(harness.hasText("Ver gráfico"))
        assertFalse(harness.hasText("Potrero 2"))
        assertFalse(harness.hasText(partialNotice))
        assertTrue(modes.isEmpty())

        harness.click("Ver historial")
        harness.click("Ver gráfico")
        assertEquals(1, historyClicks)
        assertEquals(1, chartClicks)
    }

    @Test
    fun movementMenuEmitsEachOperationMode() {
        val state =
            stateFor(LivestockSummaryScope.Sector(pastureA1.id), mapOf(pastureA1.id to stock(pastureA1, COW to 100L)))
        val modes = mutableListOf<LivestockOperationMode?>()
        val harness = summaryHarness(state, onRegisterMovement = { modes += it })
        val options =
            listOf(
                "Incorporación" to ADDITION,
                "Traslado" to TRANSFER,
                "Cambio de categoría" to RECLASSIFICATION,
                "Mortandad" to MORTALITY,
                "Corregir por recuento" to RECOUNT_CORRECTION,
            )
        harness.click("Registrar movimiento")
        for ((label, mode) in options) {
            assertTrue(harness.hasText(label), label)
            harness.click(label)
            assertEquals(mode, modes.last(), label)
        }
        assertEquals<List<LivestockOperationMode?>>(options.map { it.second }, modes)
    }

    @Test
    fun sectorWithoutStockPrioritizesInitialLoadAndShowsNoFakeZero() {
        val state = stateFor(LivestockSummaryScope.Sector(pastureA1.id), emptyMap())
        val modes = mutableListOf<LivestockOperationMode?>()
        var historyClicks = 0
        val harness =
            summaryHarness(
                state = state,
                onRegisterMovement = { modes += it },
                onOpenHistory = { historyClicks++ },
            )

        assertTrue(harness.hasText("Cargar ganado inicial"))
        assertTrue(harness.hasText("Todavía no cargaste las existencias de este sector."))
        assertTrue(harness.hasTextStartingWith("Superficie ganadera: "))
        assertTrue(harness.hasText("Ver historial"))
        assertFalse(harness.hasText("Existencias totales"))
        assertFalse(harness.hasText("Cabezas/ha"))
        assertFalse(harness.hasText("Registrar movimiento"))
        assertFalse(harness.allTexts().any { it == "0" || it == "0,00" })

        harness.click("Cargar ganado inicial")
        harness.click("Ver historial")
        assertEquals<List<LivestockOperationMode?>>(listOf(INITIAL_LOAD), modes)
        assertEquals(1, historyClicks)
    }

    @Test
    fun sectorKnownZeroBaselineIsNotTreatedAsUnrecorded() {
        val state =
            stateFor(LivestockSummaryScope.Sector(pastureA1.id), mapOf(pastureA1.id to stock(pastureA1, COW to 0L)))
        val harness = summaryHarness(state)
        assertTrue(harness.hasText("Existencias totales"))
        assertTrue(harness.hasText("0"))
        assertTrue(harness.hasText("0,00"))
        assertTrue(harness.hasText("Vacas: 0"))
        assertTrue(harness.hasText("Registrar movimiento"))
        assertFalse(harness.hasText("Cargar ganado inicial"))
        assertFalse(harness.hasText(partialNotice))
    }

    @Test
    fun howItWorksStartsCollapsedRevealsExactFormulaAndIsAccessible() {
        val state =
            stateFor(LivestockSummaryScope.Sector(pastureA1.id), mapOf(pastureA1.id to stock(pastureA1, COW to 100L)))
        val harness = summaryHarness(state)
        assertFalse(harness.hasText(howItWorks))
        assertTrue(harness.hasText("Cómo se calcula"))
        val howButton = harness.clickableNode("Cómo se calcula")
        assertEquals(Role.Button, howButton.config.getOrNull(SemanticsProperties.Role))
        val density = harness.root.density.density
        assertTrue(
            howButton.boundsInRoot.height >= 48f * density - 0.5f,
            "bounds=${howButton.boundsInRoot} density=$density",
        )

        harness.click("Cómo se calcula")
        assertTrue(harness.hasText(howItWorks))
        harness.click("Cómo se calcula")
        assertFalse(harness.hasText(howItWorks))
    }

    @Test
    fun densityUnavailableRendersExactFallbackAndNeverInvalidNumbers() {
        val completeSectorStock = mapOf(pastureA1.id to stock(pastureA1, COW to 100L))
        val base = stateFor(LivestockSummaryScope.Field(fieldA.id), completeSectorStock)
        val unavailable = base.copy(summary = base.summary.copy(density = LivestockDensity.Unavailable))
        val harness = summaryHarness(unavailable)
        assertTrue(harness.hasText("No disponible"))
        assertFalse(harness.hasText("NaN"))
        assertFalse(harness.hasText("∞"))
        assertFalse(harness.hasText("Infinity"))
        assertFalse(harness.allTexts().any { it.contains("NaN") || it.contains("∞") || it.contains("Infinity") })

        val invalidDouble = base.copy(summary = base.summary.copy(density = LivestockDensity.Available(Double.NaN)))
        val invalidHarness = summaryHarness(invalidDouble)
        assertTrue(invalidHarness.hasText("No disponible"))
        assertFalse(
            invalidHarness.allTexts().any { it.contains("NaN") || it.contains("∞") || it.contains("Infinity") },
        )
    }

    @Test
    fun fieldScopeShowsConsolidatedSummarySectorBreakdownAndPartialNotice() {
        val state =
            stateFor(
                LivestockSummaryScope.Field(fieldA.id),
                mapOf(pastureA1.id to stock(pastureA1, COW to 10L)),
                sectors = listOf(pastureA1, pastureA2, cropA),
            )
        val modes = mutableListOf<LivestockOperationMode?>()
        val openedSectors = mutableListOf<SectorId>()
        val harness =
            summaryHarness(
                state = state,
                onRegisterMovement = { modes += it },
                onOpenSector = { openedSectors += it },
            )

        assertTrue(harness.hasText("La Esperanza"))
        assertTrue(harness.hasText("Existencias totales"))
        assertTrue(harness.hasText("10"))
        assertTrue(harness.hasText("Vacas: 10"))
        assertTrue(harness.hasText("Cabezas/ha"))
        val density = assertNotNull(formatDensityNumber(state.summary.density))
        assertTrue(harness.hasText(density))
        assertTrue(harness.hasText(partialNotice))
        assertTrue(harness.hasText("Sectores"))
        assertTrue(harness.hasText("Potrero 1"))
        assertTrue(harness.hasText("Potrero 2"))
        assertTrue(harness.hasText("Sin registros"))
        assertFalse(harness.hasText("Lote 1"))
        assertFalse(harness.hasText("Ver gráfico"))

        harness.click("Potrero 1")
        assertEquals(listOf(pastureA1.id), openedSectors)
        harness.click("Registrar movimiento")
        harness.click("Incorporación")
        assertEquals<List<LivestockOperationMode?>>(listOf(ADDITION), modes)
    }

    @Test
    fun globalScopeShowsFieldBreakdownWithoutSectorDump() {
        val state =
            stateFor(
                LivestockSummaryScope.Global,
                mapOf(
                    pastureA1.id to stock(pastureA1, COW to 10L),
                    pastureB1.id to stock(pastureB1, COW to 100L),
                ),
                fields = listOf(fieldA, fieldB),
                sectors = listOf(pastureA1, pastureA2, cropA, pastureB1),
            )
        val openedFields = mutableListOf<FieldId>()
        var historyClicks = 0
        var chartClicks = 0
        val harness =
            summaryHarness(
                state = state,
                onOpenHistory = { historyClicks++ },
                onOpenChart = { chartClicks++ },
                onOpenField = { openedFields += it },
            )

        assertTrue(harness.hasText("Ganadería"))
        assertTrue(harness.hasText("Consolidado de todos los campos"))
        assertTrue(harness.hasText("Existencias totales"))
        assertTrue(harness.hasText("110"))
        assertTrue(harness.hasText("Vacas: 110"))
        assertTrue(harness.hasText("Resumen por campo"))
        assertTrue(harness.hasText("La Esperanza"))
        assertTrue(harness.hasText("El Monte"))
        assertTrue(harness.hasText(partialNotice))
        assertTrue(harness.allTexts().any { it.startsWith("Cabezas/ha: ") })
        assertFalse(harness.hasText("Potrero 1"))
        assertFalse(harness.hasText("Potrero 2"))
        assertFalse(harness.hasText("Potrero B"))

        harness.click("La Esperanza")
        assertEquals(listOf(fieldA.id), openedFields)
        harness.click("Ver historial")
        harness.click("Ver gráfico")
        assertEquals(1, historyClicks)
        assertEquals(1, chartClicks)
    }

    @Test
    fun emptyStatesGuideToDelimitationWithoutDeadEnd() {
        val emptyFieldState =
            stateFor(
                LivestockSummaryScope.Field(fieldA.id),
                emptyMap(),
                sectors = listOf(cropA),
            )
        val addedFields = mutableListOf<FieldId>()
        val withCallback = summaryHarness(emptyFieldState, onAddSector = { addedFields += it })
        assertTrue(withCallback.hasText("No hay sectores ganaderos definidos todavía"))
        assertTrue(withCallback.hasText("Podés delimitar sectores ganaderos desde Mis campos."))
        assertTrue(withCallback.hasText("Dibujar sector"))
        withCallback.click("Dibujar sector")
        assertEquals(listOf(fieldA.id), addedFields)

        val withoutCallback = summaryHarness(emptyFieldState)
        assertTrue(withoutCallback.hasText("Podés delimitar sectores ganaderos desde Mis campos."))
        assertFalse(withoutCallback.hasText("Dibujar sector"))

        val globalEmpty =
            stateFor(
                LivestockSummaryScope.Global,
                emptyMap(),
                fields = listOf(fieldA),
                sectors = listOf(cropA),
            )
        val globalHarness = summaryHarness(globalEmpty, onAddSector = { addedFields += it })
        assertTrue(globalHarness.hasText("No hay sectores ganaderos definidos todavía"))
        assertTrue(globalHarness.hasText("Podés delimitar sectores ganaderos desde Mis campos."))
        assertFalse(globalHarness.hasText("Dibujar sector"))
        assertEquals(listOf(fieldA.id), addedFields)

        val nonLivestockField =
            stateFor(
                LivestockSummaryScope.Field(fieldCrops.id),
                emptyMap(),
                fields = listOf(fieldA, fieldB, fieldCrops),
                sectors = listOf(pastureA1, pastureB1, pastureInCropField),
            )
        val nonLivestockHarness = summaryHarness(nonLivestockField, onAddSector = { addedFields += it })
        assertTrue(nonLivestockHarness.hasText("No hay sectores ganaderos definidos todavía"))
        assertTrue(nonLivestockHarness.hasText("Este campo no tiene la actividad Ganadería."))
        assertFalse(nonLivestockHarness.hasText("Dibujar sector"))
    }

    @Test
    fun missingScopeTargetsAndLoadingAreSafe() {
        val missingSectorState =
            buildLivestockSummaryState(
                LivestockSummaryScope.Sector(summarySectorId("missing")),
                emptyMap(),
                listOf(fieldA),
                listOf(pastureA1),
            )
        val missingSector = summaryHarness(missingSectorState)
        assertTrue(missingSector.hasText("El sector ya no está disponible."))
        assertTrue(missingSector.hasText("Volvé al detalle y abrí el sector de nuevo si sigue disponible."))

        val missingFieldState =
            buildLivestockSummaryState(
                LivestockSummaryScope.Field(summaryFieldId("missing")),
                emptyMap(),
                listOf(fieldA),
                listOf(pastureA1),
            )
        val missingField = summaryHarness(missingFieldState)
        assertTrue(missingField.hasText("Este campo ya no está disponible."))
        assertTrue(
            missingField.hasText(
                "Puede que se haya quitado del listado. Vuelve a Mis campos para ver los campos actuales.",
            ),
        )

        val loading =
            summaryHarness(
                LivestockSummaryUiState.loading(LivestockSummaryScope.Sector(pastureA1.id)),
            )
        assertTrue(loading.hasText("Cargando…"))
        assertFalse(loading.hasText("Existencias totales"))
        assertFalse(loading.hasText("Cabezas/ha"))
    }

    @Test
    fun largeFontKeepsPrimaryActionReachableAndBackWorks() {
        val state =
            stateFor(
                LivestockSummaryScope.Field(fieldA.id),
                mapOf(pastureA1.id to stock(pastureA1, COW to 10L)),
                sectors = listOf(pastureA1, pastureA2, cropA),
            )
        val modes = mutableListOf<LivestockOperationMode?>()
        var backs = 0
        val harness =
            summaryHarness(
                state = state,
                fontScale = 2f,
                onRegisterMovement = { modes += it },
                onBack = { backs++ },
            )
        assertTrue(harness.hasText("Registrar movimiento"))
        harness.click("Registrar movimiento")
        assertTrue(harness.hasText("Traslado"))
        harness.click("Traslado")
        assertEquals<List<LivestockOperationMode?>>(listOf(TRANSFER), modes)
        harness.clickByDescription("Volver")
        assertEquals(1, backs)
    }

    @Test
    fun summaryStringsMatchProductCopy() {
        val app = RuntimeEnvironment.getApplication()
        assertEquals(howItWorks, app.getString(R.string.livestock_summary_how_body))
        assertEquals("No disponible", app.getString(R.string.livestock_summary_density_unavailable))
        assertEquals("Cabezas/ha", app.getString(R.string.livestock_summary_density_label))
        assertEquals("Registrar movimiento", app.getString(R.string.livestock_summary_register_movement))
        assertEquals("Cargar ganado inicial", app.getString(R.string.livestock_summary_initial_load))
        assertEquals("Ganadería", app.getString(R.string.field_activity_livestock))
    }

    private fun stock(
        sector: FieldSector,
        vararg heads: Pair<CattleCategory, Long>,
    ): SectorLivestockStock = summaryStock(sector, *heads)

    private fun stateFor(
        scope: LivestockSummaryScope,
        stockBySector: Map<SectorId, SectorLivestockStock>,
        fields: List<Field> = listOf(fieldA, fieldB, fieldCrops),
        sectors: List<FieldSector> = listOf(pastureA1, pastureA2, cropA, pastureB1, pastureInCropField),
    ): LivestockSummaryUiState = buildLivestockSummaryState(scope, stockBySector, fields, sectors)
}

@Suppress("LongParameterList")
private class SummaryHarness(
    state: LivestockSummaryUiState,
    fontScale: Float = 1f,
    onRegisterMovement: (LivestockOperationMode?) -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onOpenChart: (() -> Unit)? = null,
    onAddSector: ((FieldId) -> Unit)? = null,
    onOpenSector: ((SectorId) -> Unit)? = null,
    onOpenField: ((FieldId) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val activity = controller.get()
    private val frameClock = BroadcastFrameClock()
    private val recomposer = Recomposer(Dispatchers.Main.immediate + frameClock)
    private val scope = CoroutineScope(Dispatchers.Main.immediate + frameClock + SupervisorJob())
    private val animatorScale =
        Settings.Global.getFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    private val view = ComposeView(activity)
    private var frameTime = 0L
    val root: RootForTest

    init {
        Settings.Global.putFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        view.compositionContext = recomposer
        view.setContent {
            AgroTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    LivestockSummaryContent(
                        state = state,
                        onRegister = onRegisterMovement,
                        onHistory = onOpenHistory,
                        onChart = onOpenChart,
                        addSector = onAddSector,
                        openSector = onOpenSector,
                        openField = onOpenField,
                        back = onBack,
                    )
                }
            }
        }
        activity.setContentView(view)
        shadowOf(activity.mainLooper).idle()
        layout()
        root = assertNotNull(findSummaryRoot(view))
        pump()
    }

    fun hasText(text: String): Boolean =
        nodes().any { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true
        }

    fun hasTextStartingWith(prefix: String): Boolean =
        nodes().any { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith(prefix) } == true
        }

    fun allTexts(): List<String> =
        nodes().flatMap { node ->
            node.config
                .getOrNull(SemanticsProperties.Text)
                .orEmpty()
                .map { it.text }
        }

    fun clickableNode(text: String): SemanticsNode {
        val direct =
            nodes().firstOrNull { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true &&
                    node.config.getOrNull(SemanticsActions.OnClick) != null
            }
        if (direct != null) return direct
        var current: SemanticsNode? = textNode(text)
        while (current != null) {
            if (current.config.getOrNull(SemanticsActions.OnClick) != null) return current
            current = current.parent
        }
        error("No clickable node with text '$text'")
    }

    fun click(text: String) {
        invokeClick(clickableNode(text))
        pump()
    }

    fun clickStartingWith(prefix: String) {
        val direct =
            nodes().firstOrNull { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith(prefix) } == true &&
                    node.config.getOrNull(SemanticsActions.OnClick) != null
            }
        if (direct != null) {
            invokeClick(direct)
            pump()
            return
        }
        var current: SemanticsNode? =
            nodes().firstOrNull { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith(prefix) } == true
            }
        while (current != null) {
            if (current.config.getOrNull(SemanticsActions.OnClick) != null) {
                invokeClick(current)
                pump()
                return
            }
            current = current.parent
        }
        error("No clickable node starting with '$prefix'")
    }

    fun clickByDescription(description: String) {
        val node =
            nodes().firstOrNull { node ->
                node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it == description } == true &&
                    node.config.getOrNull(SemanticsActions.OnClick) != null
            }
        invokeClick(assertNotNull(node, "No clickable node with description '$description'"))
        pump()
    }

    private fun textNode(text: String): SemanticsNode? =
        nodes().firstOrNull { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true
        }

    private fun invokeClick(node: SemanticsNode) {
        val action = assertNotNull(node.config.getOrNull(SemanticsActions.OnClick), "OnClick")
        assertEquals(true, action.action?.invoke())
    }

    private fun layout() {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, VIEWPORT_WIDTH, VIEWPORT_HEIGHT)
    }

    private fun pump() {
        drainFrames()
        layout()
        root.measureAndLayoutForTest()
        drainFrames()
    }

    private fun drainFrames() {
        Snapshot.sendApplyNotifications()
        shadowOf(activity.mainLooper).idle()
        var passes = 0
        while (frameClock.hasAwaiters || recomposer.currentState.value == Recomposer.State.PendingWork) {
            check(passes++ < MAX_FRAME_PASSES) { "Summary composition did not settle" }
            if (frameClock.hasAwaiters) {
                frameTime += FRAME_NANOS
                frameClock.sendFrame(frameTime)
            }
            Snapshot.sendApplyNotifications()
            shadowOf(activity.mainLooper).idle()
        }
    }

    fun close() {
        view.disposeComposition()
        recomposer.cancel()
        scope.cancel()
        controller.pause().stop().destroy()
        shadowOf(activity.mainLooper).idle()
        Settings.Global.putFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, animatorScale)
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

    companion object {
        private const val VIEWPORT_WIDTH = 1080
        private const val VIEWPORT_HEIGHT = 2400
        private const val FRAME_NANOS = 16_000_000L
        private const val MAX_FRAME_PASSES = 50
    }
}

private fun findSummaryRoot(view: View): RootForTest? =
    when {
        view is RootForTest -> view
        view is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findSummaryRoot(view.getChildAt(it)) }
        else -> null
    }
