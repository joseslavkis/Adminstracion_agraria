@file:Suppress("MaxLineLength")

package com.joseslavkis.agro.mobile.livestock.history

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleOperationId
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import com.joseslavkis.agro.mobile.fields.FakeFieldRepository
import com.joseslavkis.agro.mobile.fields.FakeSectorRepository
import com.joseslavkis.agro.mobile.fields.testField
import kotlinx.coroutines.Dispatchers
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class LivestockHistoryScreenTest {
    private val fields =
        listOf(
            testField("f1", "Campo Norte", "100", agriculture = false, livestock = true),
            testField("f2", "Campo Sur", "50", agriculture = false, livestock = true),
        )
    private val sectors =
        listOf(
            testSector("a1", "f1", "Lote 1"),
            testSector("b1", "f2", "Lote 3"),
        )

    private fun viewModel(
        operations: List<com.joseslavkis.agro.mobile.core.domain.livestock.LivestockOperation> = emptyList(),
        scope: LivestockHistoryScope = LivestockHistoryScope.Global,
    ): LivestockHistoryViewModel =
        LivestockHistoryViewModel(
            livestockRepository = FakeLivestockRepository(operations),
            fieldRepository = FakeFieldRepository(fields),
            sectorRepository = FakeSectorRepository(sectors),
            scope = scope,
            today = { TEST_TODAY },
            computeDispatcher = Dispatchers.Unconfined,
        )

    @Test
    fun `screen shows header with back when pushed and no header when embedded`() {
        val pushed =
            TestHost {
                LivestockHistoryScreen(viewModel = viewModel(), onBack = {})
            }
        val title = "Historial ganadero"
        assertNotNull(pushed.nodeWithText(title))
        val back = "Volver"
        assertTrue(pushed.nodes().any { back in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() })

        val embedded =
            TestHost {
                LivestockHistoryScreen(viewModel = viewModel(), onBack = null)
            }
        assertNull(embedded.nodeWithText(title))
    }

    @Test
    fun `card shows operation details and invokes correction callback only when offered`() {
        val operation =
            operation(
                "op-mortality",
                LivestockMovementType.MORTALITY,
                listOf(entry("f1", "a1", CattleCategory.COW, -2)),
            )
        val clicked = mutableListOf<CattleOperationId>()
        val host =
            TestHost {
                LivestockHistoryScreen(
                    viewModel = viewModel(listOf(operation)),
                    onCorrectOperation = { clicked += it },
                )
            }
        assertNotNull(host.nodeWithText("Mortandad"))
        assertNotNull(host.nodeWithText("Campo Norte · Lote 1"))
        assertNotNull(host.nodeWithText("Total: 2 cabezas"))
        assertNotNull(host.nodeWithText("2 vacas"))
        val correctLabel = "Corregir operación"
        val action = assertNotNull(host.clickableNodeWithText(correctLabel))
        host.click(action)
        assertEquals(listOf(opIdOf("op-mortality")), clicked)

        val noCallback =
            TestHost {
                LivestockHistoryScreen(viewModel = viewModel(listOf(operation)), onCorrectOperation = null)
            }
        assertNull(noCallback.nodeWithText(correctLabel))
    }

    @Test
    fun `empty states distinguish no records from filtered out results and clear filters`() {
        val emptyHost =
            TestHost {
                LivestockHistoryScreen(viewModel = viewModel(), onBack = {})
            }
        val emptyTitle = "Todavía no hay movimientos"
        assertNotNull(emptyHost.nodeWithText(emptyTitle))
        assertNull(emptyHost.nodeWithText("Todas"))

        val viewModel =
            viewModel(
                listOf(
                    operation(
                        "op-heifer",
                        LivestockMovementType.ADDITION,
                        listOf(entry("f1", "a1", CattleCategory.HEIFER, 1)),
                    ),
                ),
            )
        viewModel.selectCategory(CattleCategory.COW)
        val filteredHost =
            TestHost {
                LivestockHistoryScreen(viewModel = viewModel, onBack = {})
            }
        val filteredTitle = "No hay movimientos con estos filtros"
        assertNotNull(filteredHost.nodeWithText(filteredTitle))
        val clearLabel = "Limpiar filtros"
        filteredHost.click(assertNotNull(filteredHost.clickableNodeWithText(clearLabel)))
        assertNull(viewModel.uiState.value.filters.category)
        assertNotNull(filteredHost.nodeWithText("Incorporación"))
    }

    @Test
    fun `period chips update the active period filter`() {
        val viewModel =
            viewModel(
                listOf(
                    operation(
                        "op-heifer",
                        LivestockMovementType.ADDITION,
                        listOf(entry("f1", "a1", CattleCategory.HEIFER, 1)),
                    ),
                ),
            )
        val host =
            TestHost {
                LivestockHistoryScreen(viewModel = viewModel, onBack = {})
            }
        host.click(assertNotNull(host.clickableNodeWithText("Últimos 30 días")))
        assertEquals(HistoryPeriod.LAST_30_DAYS, viewModel.uiState.value.filters.period)
        assertEquals(1, viewModel.uiState.value.filters.activeCount)
        assertNotNull(host.nodeWithText("Limpiar filtros (1)"))
    }

    @Test
    fun `linked adjustment shows correction label and link text`() {
        val linked =
            operation(
                "op-fix",
                LivestockMovementType.ADJUSTMENT,
                listOf(entry("f1", "a1", CattleCategory.COW, -2)),
                correctsOperationId = opIdOf("original"),
            )
        val host =
            TestHost {
                LivestockHistoryScreen(viewModel = viewModel(listOf(linked)))
            }
        assertNotNull(host.nodeWithText("Corrección"))
        assertNotNull(host.nodeWithText("Corrige una operación anterior"))
        assertNotNull(host.nodeWithText("-2 vacas"))
    }

    @Test
    fun `location chips follow the active scope`() {
        val op = operation("op1", LivestockMovementType.ADDITION, listOf(entry("f1", "a1", CattleCategory.COW, 1)))
        val global = TestHost { LivestockHistoryScreen(viewModel = viewModel(listOf(op))) }
        assertNotNull(global.nodeWithText("Todos los campos"))
        assertNotNull(global.nodeWithText("Campo Norte"))
        assertNull(global.nodeWithText("Todos los sectores"))

        val field =
            TestHost {
                LivestockHistoryScreen(
                    viewModel = viewModel(listOf(op), scope = LivestockHistoryScope.FieldScope(fieldIdOf("f1"))),
                )
            }
        assertNotNull(field.nodeWithText("Todos los sectores"))
        assertNotNull(field.nodeWithText("Lote 1"))
        assertNull(field.nodeWithText("Todos los campos"))

        val sector =
            TestHost {
                LivestockHistoryScreen(
                    viewModel = viewModel(listOf(op), scope = LivestockHistoryScope.SectorScope(sectorIdOf("a1"))),
                )
            }
        assertNull(sector.nodeWithText("Todos los campos"))
        assertNull(sector.nodeWithText("Todos los sectores"))
    }

    @Test
    fun `load more appears only when more pages exist and requests the next page`() {
        val operations =
            (1..120).map { index ->
                operation(
                    "op-$index",
                    LivestockMovementType.ADDITION,
                    listOf(entry("f1", "a1", CattleCategory.COW, 1)),
                    sequence = index.toLong(),
                )
            }
        val viewModel = viewModel(operations)
        val host =
            TestHost {
                LivestockHistoryScreen(viewModel = viewModel)
            }
        val loadMore = "Cargar más"
        val action = assertNotNull(host.clickableNodeWithText(loadMore))
        host.click(action)
        assertEquals(100, viewModel.limit.value)

        val few =
            viewModel(
                (1..10).map { operation("small-$it", LivestockMovementType.ADDITION, listOf(entry("f1", "a1", CattleCategory.COW, 1))) },
            )
        val fewHost =
            TestHost {
                LivestockHistoryScreen(viewModel = few)
            }
        assertNull(fewHost.nodeWithText(loadMore))
    }

    @Test
    fun `renders at double font scale without losing key content`() {
        val operation =
            operation(
                "op-transfer",
                LivestockMovementType.TRANSFER,
                listOf(
                    entry("f1", "a1", CattleCategory.COW, -2),
                    entry("f2", "b1", CattleCategory.COW, 2),
                ),
            )
        val host =
            TestHost(fontScale = 2f) {
                LivestockHistoryScreen(viewModel = viewModel(listOf(operation)), onBack = {})
            }
        assertNotNull(host.nodeWithText("Traslado"))
        assertNotNull(host.nodeWithText("Campo Norte · Lote 1 → Campo Sur · Lote 3"))
        assertNotNull(host.nodeWithText("2 vacas"))
    }

    @Test
    fun `screen keeps an opaque background`() {
        val bitmap =
            render {
                LivestockHistoryScreen(viewModel = viewModel(), onBack = {})
            }
        val background = 0xFFF4F1E8.toInt()
        for ((x, y) in listOf(0 to 0, VIEWPORT_WIDTH / 2 to VIEWPORT_HEIGHT / 2, VIEWPORT_WIDTH - 1 to VIEWPORT_HEIGHT - 1)) {
            assertEquals(background, bitmap.getPixel(x, y), "background at ($x, $y)")
        }
    }

    private fun render(content: @Composable () -> Unit): Bitmap {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent { AgroTheme { content() } }
        shadowOf(activity.mainLooper).idle()
        val view = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, VIEWPORT_WIDTH, VIEWPORT_HEIGHT)
        shadowOf(activity.mainLooper).idle()
        val bitmap = Bitmap.createBitmap(VIEWPORT_WIDTH, VIEWPORT_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.MAGENTA)
        view.draw(canvas)
        return bitmap
    }

    private companion object {
        const val VIEWPORT_WIDTH = 1080
        const val VIEWPORT_HEIGHT = 2400
        const val TEST_DENSITY = 1f
        const val FRAME_MILLIS = 16L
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
                CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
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
            shadowOf(activity.mainLooper).idleFor(Duration.ofMillis(16L))
            view.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(20000, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, 1080, 20000)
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

    fun nodeWithText(text: String): SemanticsNode? = nodes().firstOrNull { node -> textOf(node).any { it == text } }

    fun clickableNodeWithText(text: String): SemanticsNode? {
        val all = nodes()
        val direct = all.firstOrNull { node -> textOf(node).any { it == text } && node.config.getOrNull(SemanticsActions.OnClick) != null }
        val labelled = all.firstOrNull { node -> textOf(node).any { it == text } }
        val clickableAncestor =
            generateSequence(labelled) { it.parent }.firstOrNull { it.config.getOrNull(SemanticsActions.OnClick) != null }
        return direct ?: clickableAncestor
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
