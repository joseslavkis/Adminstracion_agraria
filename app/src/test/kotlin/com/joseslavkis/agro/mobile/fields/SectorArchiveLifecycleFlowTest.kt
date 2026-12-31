@file:Suppress("MaxLineLength")

package com.joseslavkis.agro.mobile.fields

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
import androidx.compose.runtime.mutableStateOf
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
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPartitionIssue
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.SectorProblem
import com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.sectorDistribution
import com.joseslavkis.agro.mobile.livestock.archive.ArchivedSectorsScreen
import com.joseslavkis.agro.mobile.livestock.history.testSector
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SectorArchiveLifecycleFlowTest {
    @Test
    fun archivedDeletionRequiresExplicitConfirmationAndReportsProtectedHistory() {
        val plain = testSector("s-plain", "f1", "Plano").copy(archived = true)
        val historical = testSector("s-hist", "f1", "Histórico").copy(archived = true)
        val sectors = mutableStateOf(listOf(plain, historical))
        val calls = mutableListOf<SectorId>()
        val host =
            ProbeHost {
                ArchivedSectorsScreen(
                    archivedSectors = sectors.value,
                    onBack = {},
                    onDeleteArchived = { id ->
                        calls += id
                        if (id == plain.id) {
                            sectors.value = sectors.value.filterNot { it.id == id }
                            SectorSaveResult.Saved(emptyList())
                        } else {
                            SectorSaveResult.Rejected(
                                listOf(SectorPartitionIssue.Invalid(id, SectorProblem.LIVESTOCK_HISTORY)),
                            )
                        }
                    },
                )
            }
        val plainLabel = host.string(R.string.sector_archived_delete_label, "Plano")
        val plainAction = assertNotNull(host.clickableNodeWithLabel(plainLabel))

        host.click(plainAction)
        assertTrue(calls.isEmpty(), "delete must require confirmation")
        assertNotNull(host.nodeWithText(host.string(R.string.sector_archived_delete_title)))
        assertNotNull(
            host.nodeWithText(host.string(R.string.sector_archived_delete_body, "Plano")),
        )
        assertNotNull(host.clickableNodeWithText(host.string(R.string.sector_archived_delete)))

        host.click(assertNotNull(host.clickableNodeWithText(host.string(R.string.boundary_cancel))))
        assertTrue(calls.isEmpty())
        assertNull(host.nodeWithText(host.string(R.string.sector_archived_delete_title)))
        assertNotNull(host.nodeWithText("Plano"))

        host.click(assertNotNull(host.clickableNodeWithLabel(plainLabel)))
        host.click(assertNotNull(host.clickableNodeWithText(host.string(R.string.sector_archived_delete))))
        assertEquals(listOf(plain.id), calls)
        assertNull(host.nodeWithText("Plano"))
        assertNotNull(host.nodeWithText("Histórico"))

        val historicalLabel = host.string(R.string.sector_archived_delete_label, "Histórico")
        host.click(assertNotNull(host.clickableNodeWithLabel(historicalLabel)))
        host.click(assertNotNull(host.clickableNodeWithText(host.string(R.string.sector_archived_delete))))
        host.pump()
        assertEquals(listOf(plain.id, historical.id), calls)
        assertNotNull(host.nodeWithText(host.string(R.string.sector_archived_delete_protected)))
        assertNotNull(host.nodeWithText("Histórico"))
    }

    @Test
    fun archivedDeletionFailureShowsFailedMessageAndKeepsRow() {
        val sector = testSector("s-fail", "f1", "Fallido").copy(archived = true)
        val host =
            ProbeHost {
                ArchivedSectorsScreen(
                    archivedSectors = listOf(sector),
                    onBack = {},
                    onDeleteArchived = { SectorSaveResult.SectorNotFound },
                )
            }
        val label = host.string(R.string.sector_archived_delete_label, "Fallido")
        host.click(assertNotNull(host.clickableNodeWithLabel(label)))
        host.click(assertNotNull(host.clickableNodeWithText(host.string(R.string.sector_archived_delete))))
        host.pump()
        assertNotNull(host.nodeWithText(host.string(R.string.sector_archived_delete_failed)))
        assertNotNull(host.nodeWithText("Fallido"))
    }

    @Test
    fun fieldDetailArchiveWithLiveAnimalsShowsActionableMessage() {
        val field = testField("f1", "Campo", "90", agriculture = true, livestock = true)
        val sector = testSector("s-live", "f1", "Potrero")
        val sectors = FakeSectorRepository(listOf(sector), headBySector = mapOf(sector.id to 2L))
        val viewModel = FieldDetailViewModel(FakeFieldRepository(listOf(field)), field.id, sectors)
        val host =
            ProbeHost {
                FieldDetailScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onEdit = {},
                )
            }
        viewModel.archiveSector(sector.id)
        host.pump()
        host.pump()
        assertNotNull(host.nodeWithText(host.string(R.string.sector_problem_livestock_head_remaining)))
        assertNull(host.nodeWithText(host.string(R.string.sector_archive_saved)))
        assertEquals(emptyList(), runBlockingFirst(sectors.archivedSectors(field.id)))
    }

    @Test
    fun archivedDeleteActionMeetsMinimumTouchTarget() {
        val sector = testSector("s-touch", "f1", "Táctil").copy(archived = true)
        val host =
            ProbeHost {
                ArchivedSectorsScreen(
                    archivedSectors = listOf(sector),
                    onBack = {},
                    onDeleteArchived = { SectorSaveResult.Saved(emptyList()) },
                )
            }
        val label = host.string(R.string.sector_archived_delete_label, "Táctil")
        val action = assertNotNull(host.clickableNodeWithLabel(label))
        assertTrue(action.boundsInRoot.width >= 48f, "delete width ${action.boundsInRoot.width}")
        assertTrue(action.boundsInRoot.height >= 48f, "delete height ${action.boundsInRoot.height}")
    }

    @Test
    fun activeSectorOffersConfirmedArchiveForEveryClassificationAndNeverDirectDelete() {
        val field = mixedField("f1")
        val ring = westRing
        for (classification in SectorClassification.entries) {
            val sector =
                sectorFor(
                    field,
                    id = "s-${classification.name}",
                    classification = classification,
                    geometry = ring,
                )
            val distribution = field.sectorDistribution(listOf(sector))
            val item = field.toListItem(listOf(sector), distribution)
            val archived = mutableListOf<FieldSector>()
            val host =
                ProbeHost {
                    SectorDistributionSection(
                        item = item,
                        selection = SectorSelection.Sector(sector.id),
                        onSelect = {},
                        onArchiveSector = { archived += it },
                    )
                }
            assertNotNull(host.nodeWithText(host.string(R.string.sector_archive_button)), classification.name)
            assertNull(host.nodeWithText("Eliminar sector"), classification.name)
            val action = assertNotNull(host.clickableNodeWithText(host.string(R.string.sector_archive_button)))
            assertTrue(action.boundsInRoot.height >= 48f, "${classification.name} archive height ${action.boundsInRoot.height}")
            host.click(action)
            assertEquals(listOf(sector), archived, classification.name)
        }
        val sector = sectorFor(field, "s-none-selected", SectorClassification.AGRICULTURAL, ring)
        val item = field.toListItem(listOf(sector), field.sectorDistribution(listOf(sector)))
        val unselected =
            ProbeHost {
                SectorDistributionSection(
                    item = item,
                    selection = SectorSelection.Field,
                    onSelect = {},
                    onArchiveSector = {},
                )
            }
        assertNull(unselected.nodeWithText(unselected.string(R.string.sector_archive_button)))
    }

    @Test
    fun fieldDetailArchivesShowsExactSnackbarAndOpensArchivedEntryPointForDeletion() {
        val field = testField("f1", "Campo", "90", agriculture = true, livestock = true)
        val sector = testSector("s-1", "f1", "Potrero")
        val sectors = FakeSectorRepository(listOf(sector))
        val viewModel = FieldDetailViewModel(FakeFieldRepository(listOf(field)), field.id, sectors)
        val host =
            ProbeHost {
                FieldDetailScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onEdit = {},
                )
            }
        assertNotNull(host.nodeWithText("Campo"))
        viewModel.archiveSector(sector.id)
        host.pump()
        host.pump()
        assertEquals(SectorAdminOperation.ARCHIVED, viewModel.sectorAdminStatus.value.completed)
        assertNotNull(host.nodeWithText(host.string(R.string.sector_archive_saved)))
        val link = assertNotNull(host.clickableNodeWithText(host.string(R.string.sector_archived_title)))
        host.click(link)
        assertNotNull(host.nodeWithText("Potrero"))
        val label = host.string(R.string.sector_archived_delete_label, "Potrero")
        host.click(assertNotNull(host.clickableNodeWithLabel(label)))
        host.click(assertNotNull(host.clickableNodeWithText(host.string(R.string.sector_archived_delete))))
        assertEquals(emptyList(), sectors.archivedSectors(field.id).let { flow -> runBlockingFirst(flow) })
    }

    @Test
    fun mapControlsExpandWithoutActivationAndKeepActiveControlsSeparate() {
        var opened = 0
        var centered = 0
        var finished = 0
        val inactive =
            ProbeHost {
                FieldSectorMapControls(
                    active = false,
                    onCenter = { centered++ },
                    onDone = { finished++ },
                    onExpand = { opened++ },
                )
            }
        val expand = assertNotNull(inactive.clickableNodeWithLabel(inactive.string(R.string.field_sector_map_expand)))
        assertTrue(expand.boundsInRoot.width >= 48f)
        assertTrue(expand.boundsInRoot.height >= 48f)
        assertNull(inactive.nodeWithText(inactive.string(R.string.field_sector_map_done)))
        assertNull(inactive.clickableNodeWithLabel(inactive.string(R.string.field_sector_map_center)))
        inactive.click(expand)
        assertEquals(1, opened)
        assertEquals(0, centered)
        assertEquals(0, finished)

        val active =
            ProbeHost {
                FieldSectorMapControls(
                    active = true,
                    onCenter = { centered++ },
                    onDone = { finished++ },
                    onExpand = { opened++ },
                )
            }
        val activeExpand =
            assertNotNull(active.clickableNodeWithLabel(active.string(R.string.field_sector_map_expand)))
        val center = assertNotNull(active.clickableNodeWithLabel(active.string(R.string.field_sector_map_center)))
        val done = assertNotNull(active.clickableNodeWithText(active.string(R.string.field_sector_map_done)))
        assertTrue(activeExpand.boundsInRoot.width >= 48f)
        assertTrue(activeExpand.boundsInRoot.height >= 48f)
        assertTrue(center.boundsInRoot.right <= done.boundsInRoot.left)
        assertTrue(done.boundsInRoot.right <= activeExpand.boundsInRoot.left)
        active.click(center)
        active.click(done)
        active.click(activeExpand)
        assertEquals(1, centered)
        assertEquals(1, finished)
        assertEquals(2, opened)
    }

    private fun runBlockingFirst(flow: kotlinx.coroutines.flow.Flow<List<FieldSector>>): List<FieldSector> = runBlocking { flow.first() }

    private fun mixedField(id: String): Field =
        Field.create(
            id = assertNotNull(FieldId.parse(id)),
            values =
                FieldValues(
                    name = assertNotNull(FieldName.parse("Campo Mixto")),
                    area = assertNotNull(Hectares.parse("90")),
                    activities = assertNotNull(FieldActivities.of(true, true)),
                ),
            at = Instant.parse("2026-12-30T12:00:00Z"),
            boundary = boundary,
        )

    private fun sectorFor(
        field: Field,
        id: String,
        classification: SectorClassification,
        geometry: SectorGeometry,
    ): FieldSector =
        FieldSector(
            id = assertNotNull(SectorId.parse(id)),
            fieldId = field.id,
            classification = classification,
            name = assertNotNull(SectorName.parse("Sector $id")),
            geometry = geometry,
            createdAt = Instant.parse("2026-12-30T12:00:00Z"),
            modifiedAt = Instant.parse("2026-12-30T12:00:00Z"),
        )

    private val boundary: FieldBoundary =
        assertNotNull(
            FieldBoundary.create(
                listOf(
                    GeoPoint(-37.82, -58.28),
                    GeoPoint(-37.82, -58.27),
                    GeoPoint(-37.81, -58.27),
                    GeoPoint(-37.81, -58.28),
                ),
            ),
        )

    private val westRing: SectorGeometry =
        assertNotNull(
            SectorGeometry.create(
                listOf(
                    SectorPolygon(
                        listOf(
                            GeoPoint(-37.82, -58.28),
                            GeoPoint(-37.82, -58.275),
                            GeoPoint(-37.81, -58.275),
                            GeoPoint(-37.81, -58.28),
                        ),
                    ),
                ),
            ),
        )
}

private class ProbeHost(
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
        repeat(3) {
            Snapshot.sendApplyNotifications()
            shadowOf(activity.mainLooper).idleFor(Duration.ofMillis(16L))
            view.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(20000, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, 1080, 20000)
            root.measureAndLayoutForTest()
            dialogRoot()?.let { dialogRoot ->
                dialogRoot.measureAndLayoutForTest()
            }
        }
    }

    @Suppress("ReturnCount")
    private fun dialogRoot(): RootForTest? {
        val dialog = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing } ?: return null
        val decor = dialog.window?.decorView ?: return null
        return findComposeRoot(decor)
    }

    fun nodes(): List<SemanticsNode> {
        val result = mutableListOf<SemanticsNode>()

        fun visit(node: SemanticsNode) {
            result.add(node)
            node.children.forEach(::visit)
        }
        visit(root.semanticsOwner.rootSemanticsNode)
        dialogRoot()?.let { dialogRoot ->
            visit(dialogRoot.semanticsOwner.rootSemanticsNode)
        }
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
            generateSequence(labelled) { it.parent }.firstOrNull { it.config.getOrNull(SemanticsActions.OnClick) != null }
        return direct ?: clickableAncestor
    }

    fun clickableNodeWithLabel(label: String): SemanticsNode? {
        val labelled =
            nodes().firstOrNull { label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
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
