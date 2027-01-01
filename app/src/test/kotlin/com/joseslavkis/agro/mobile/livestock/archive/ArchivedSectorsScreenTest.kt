@file:Suppress("MaxLineLength")

package com.joseslavkis.agro.mobile.livestock.archive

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
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import com.joseslavkis.agro.mobile.fields.ArchivedSectorsLink
import com.joseslavkis.agro.mobile.fields.FakeFieldRepository
import com.joseslavkis.agro.mobile.fields.FakeSectorRepository
import com.joseslavkis.agro.mobile.fields.formatSectorArea
import com.joseslavkis.agro.mobile.fields.testField
import com.joseslavkis.agro.mobile.livestock.history.FakeLivestockRepository
import com.joseslavkis.agro.mobile.livestock.history.LivestockHistoryScope
import com.joseslavkis.agro.mobile.livestock.history.LivestockHistoryViewModel
import com.joseslavkis.agro.mobile.livestock.history.TEST_TODAY
import com.joseslavkis.agro.mobile.livestock.history.entry
import com.joseslavkis.agro.mobile.livestock.history.operation
import com.joseslavkis.agro.mobile.livestock.history.testSector
import kotlinx.coroutines.Dispatchers
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ArchivedSectorsScreenTest {
    @Test
    fun `archived row exposes a labelled secondary delete action`() {
        val sector = archivedSector("s1", "Potrero")
        val operations = mutableListOf<SectorId>()
        val host =
            ArchiveHost {
                ArchivedSectorsScreen(
                    archivedSectors = listOf(sector),
                    onBack = {},
                    onDeleteArchived = {
                        operations.add(it)
                        SectorSaveResult.Saved(emptyList())
                    },
                )
            }
        val label = host.string(R.string.sector_archived_delete_label, "Potrero")
        host.click(assertNotNull(host.clickableNodeWithLabel(label)))
        assertTrue(operations.isEmpty())
        assertNotNull(host.clickableNodeWithText(host.string(R.string.sector_archived_view_movements)))
    }

    private val fields =
        listOf(testField("f1", "Campo Norte", "100", agriculture = false, livestock = true))

    private fun archivedSector(
        id: String,
        name: String?,
    ): FieldSector = testSector(id, "f1", name).copy(archived = true)

    private fun historyFactory(
        operations: List<com.joseslavkis.agro.mobile.core.domain.livestock.LivestockOperation>,
        sectors: List<FieldSector>,
    ): (SectorId) -> LivestockHistoryViewModel =
        { sectorId ->
            LivestockHistoryViewModel(
                livestockRepository = FakeLivestockRepository(operations),
                fieldRepository = FakeFieldRepository(fields),
                sectorRepository = FakeSectorRepository(sectors),
                scope = LivestockHistoryScope.SectorScope(sectorId),
                today = { TEST_TODAY },
                computeDispatcher = Dispatchers.Unconfined,
            )
        }

    @Test
    fun `list renders only archived sectors with conserved data and heading`() {
        val archived = archivedSector("old-1", "Potrero Viejo")
        val host =
            ArchiveHost {
                ArchivedSectorsScreen(archivedSectors = listOf(archived), onBack = {})
            }
        assertNotNull(host.nodeWithText("Sectores archivados"))
        assertNotNull(host.nodeWithText("Potrero Viejo"))
        assertNotNull(host.nodeWithText("Ganadero"))
        assertNotNull(
            host.nodeWithText(
                host.string(R.string.sector_archived_area, formatSectorArea(archived.areaSquareMeters)),
            ),
        )
        assertNotNull(host.nodeWithText(host.string(R.string.sector_archived_note)))
        assertNull(host.nodeWithText("Lote Activo"))
        val action = assertNotNull(host.clickableNodeWithText("Ver movimientos"))
        assertTrue(action.boundsInRoot.height >= 48f, "movements action height ${action.boundsInRoot.height}")
    }

    @Test
    fun `view movements shows archived history only and back returns to list then exits`() {
        val archived = archivedSector("old-1", "Potrero Viejo")
        val active = archivedSector("active-1", "Lote Activo").copy(archived = false)
        val operations =
            listOf(
                operation(
                    "op-archived",
                    LivestockMovementType.ADDITION,
                    listOf(entry("f1", "old-1", CattleCategory.COW, 3)),
                ),
                operation(
                    "op-active",
                    LivestockMovementType.MORTALITY,
                    listOf(entry("f1", "active-1", CattleCategory.COW, 7)),
                ),
            )
        var backCalls = 0
        val host =
            ArchiveHost {
                ArchivedSectorsScreen(
                    archivedSectors = listOf(archived),
                    onBack = { backCalls += 1 },
                    historyViewModelFactory = historyFactory(operations, listOf(archived, active)),
                )
            }
        host.click(assertNotNull(host.clickableNodeWithText("Ver movimientos")))
        assertNotNull(host.nodeWithText("Potrero Viejo"))
        assertNotNull(host.nodeWithText("Incorporación"))
        assertNotNull(host.nodeWithText("3 vacas"))
        assertNull(host.nodeWithText("Mortandad"))
        assertNull(host.nodeWithText("7 vacas"))

        host.pressBack()
        assertNotNull(host.nodeWithText("Ver movimientos"))
        assertNull(host.nodeWithText("Incorporación"))
        assertEquals(0, backCalls)

        host.pressBack()
        assertEquals(1, backCalls)
    }

    @Test
    fun `detail without history factory shows conserved data and fallback note`() {
        val archived = archivedSector("old-1", "Potrero Viejo")
        val host =
            ArchiveHost {
                ArchivedSectorsScreen(
                    archivedSectors = listOf(archived),
                    onBack = {},
                    historyViewModelFactory = null,
                )
            }
        host.click(assertNotNull(host.clickableNodeWithText("Ver movimientos")))
        assertNotNull(host.nodeWithText("Potrero Viejo"))
        assertNotNull(
            host.nodeWithText(
                host.string(R.string.sector_archived_area, formatSectorArea(archived.areaSquareMeters)),
            ),
        )
        assertNotNull(host.nodeWithText(host.string(R.string.sector_archived_history_unavailable)))
        assertNull(host.nodeWithText("Incorporación"))
    }

    @Test
    fun `renders at double font scale without losing key content`() {
        val archived = archivedSector("old-1", "Potrero Viejo")
        val host =
            ArchiveHost(fontScale = 2f) {
                ArchivedSectorsScreen(archivedSectors = listOf(archived), onBack = {})
            }
        assertNotNull(host.nodeWithText("Sectores archivados"))
        assertNotNull(host.nodeWithText("Potrero Viejo"))
        assertNotNull(host.nodeWithText("Ver movimientos"))
    }

    @Test
    fun `screen keeps an opaque background`() {
        val archived = archivedSector("old-1", "Potrero Viejo")
        val bitmap =
            render {
                ArchivedSectorsScreen(archivedSectors = listOf(archived), onBack = {})
            }
        val background = 0xFFF4F1E8.toInt()
        for ((x, y) in listOf(0 to 0, VIEWPORT_WIDTH / 2 to VIEWPORT_HEIGHT - 1, VIEWPORT_WIDTH - 1 to VIEWPORT_HEIGHT - 1)) {
            assertEquals(background, bitmap.getPixel(x, y), "background at ($x, $y)")
        }
    }

    @Test
    fun `archived sectors link stays hidden when empty and appears with exact label when present`() {
        var clicks = 0
        val empty =
            ArchiveHost {
                ArchivedSectorsLink(archivedSectors = emptyList(), onClick = { clicks += 1 })
            }
        assertNull(empty.nodeWithText("Sectores archivados"))

        val present =
            ArchiveHost {
                ArchivedSectorsLink(
                    archivedSectors = listOf(archivedSector("old-1", "Potrero Viejo")),
                    onClick = { clicks += 1 },
                )
            }
        val clickable = assertNotNull(present.clickableNodeWithText("Sectores archivados"))
        assertTrue(clickable.boundsInRoot.height >= 48f, "link height ${clickable.boundsInRoot.height}")
        present.click(clickable)
        assertEquals(1, clicks)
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
    }
}

private class ArchiveHost(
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

    fun pressBack() {
        activity.onBackPressedDispatcher.onBackPressed()
        pump()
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

    fun clickableNodeWithLabel(label: String): SemanticsNode? {
        val labelled = nodes().firstOrNull { label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
        return generateSequence(labelled) { it.parent }.firstOrNull { it.config.getOrNull(SemanticsActions.OnClick) != null }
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
