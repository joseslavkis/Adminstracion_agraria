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
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.sectorDistribution
import com.joseslavkis.agro.mobile.livestock.summary.formatDensityNumber
import com.joseslavkis.agro.mobile.livestock.summary.summaryStock
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SectorMapLivestockTest {
    private val at = Instant.parse("2027-01-01T12:00:00Z")
    private val boundary =
        requireNotNull(
            FieldBoundary.create(
                listOf(
                    GeoPoint(-37.82, -58.28),
                    GeoPoint(-37.82, -58.26),
                    GeoPoint(-37.80, -58.26),
                    GeoPoint(-37.80, -58.28),
                ),
            ),
        )

    @Test
    fun onlyActiveLivestockSectorsOfLivestockCapableFieldsAreOffered() {
        val fieldId =
            requireNotNull(
                SectorClassification.LIVESTOCK.let {
                    com.joseslavkis.agro.mobile.core.domain.fields.FieldId
                        .parse("f1")
                },
            )
        val cow = sector("cow", fieldId, SectorClassification.LIVESTOCK, "Potrero")
        val crop = sector("crop", fieldId, SectorClassification.AGRICULTURAL, "Lote")
        val lagoon = sector("lagoon", fieldId, SectorClassification.NON_PRODUCTIVE, "Laguna")
        val archivedCow = cow.copy(id = requireNotNull(SectorId.parse("old-cow")), archived = true)
        val mixed =
            field(fieldId, "Mixto", agriculture = true, livestock = true)
                .toListItem()
                .copy(sectors = listOf(cow, crop, lagoon, archivedCow))

        assertEquals(listOf(cow), mixed.livestockMapSectors())
        assertTrue(mixed.isMapLivestockSector(cow))
        assertFalse(mixed.isMapLivestockSector(crop))
        assertFalse(mixed.isMapLivestockSector(archivedCow))
        val agricultural =
            field(fieldId, "Agrícola", agriculture = true, livestock = false).toListItem().copy(sectors = listOf(cow))
        assertEquals(emptyList(), agricultural.livestockMapSectors())
        assertFalse(agricultural.isMapLivestockSector(cow))
    }

    @Test
    fun wholeFieldRegistrationIsOfferedOnlyForExclusiveLivestockWithBoundaryAndNoActiveSectors() {
        val id =
            requireNotNull(
                com.joseslavkis.agro.mobile.core.domain.fields.FieldId
                    .parse("f1"),
            )
        val exclusive = field(id, "Ganadero", agriculture = false, livestock = true)
        val activeCrop = sector("crop", id, SectorClassification.AGRICULTURAL, "Lote")
        val archived = sector("old", id, SectorClassification.LIVESTOCK, "Viejo").copy(archived = true)

        assertTrue(exclusive.toListItem().canStartWholeFieldLivestock())
        assertFalse(exclusive.copy(boundary = null).toListItem().canStartWholeFieldLivestock())
        assertFalse(exclusive.toListItem().copy(sectors = listOf(activeCrop)).canStartWholeFieldLivestock())
        assertFalse(field(id, "Mixto", agriculture = true, livestock = true).toListItem().canStartWholeFieldLivestock())
        assertTrue(exclusive.toListItem().copy(sectors = listOf(archived)).canStartWholeFieldLivestock())
    }

    @Test
    fun unknownPartialAndKnownZeroStockRemainDistinct() {
        val fieldId =
            requireNotNull(
                com.joseslavkis.agro.mobile.core.domain.fields.FieldId
                    .parse("f1"),
            )
        val cow = sector("cow", fieldId, SectorClassification.LIVESTOCK, "Potrero")
        val unknown = mapSectorFacts(cow, emptyMap())
        assertFalse(unknown.hasRecorded)
        assertEquals(0L, unknown.head)
        assertEquals(com.joseslavkis.agro.mobile.core.domain.livestock.LivestockDensity.Unavailable, unknown.density)
        assertFalse(unknown.partial)

        val zero = summaryStock(cow, com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory.COW to 0L)
        val knownZero = mapSectorFacts(cow, mapOf(cow.id to zero))
        assertTrue(knownZero.hasRecorded)
        assertEquals(0L, knownZero.head)
        assertEquals(
            com.joseslavkis.agro.mobile.core.domain.livestock.LivestockDensity
                .Available(0.0),
            knownZero.density,
        )
        assertFalse(knownZero.partial)

        val partial = summaryStock(cow, com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory.COW to 3L, baseline = false)
        val partialFacts = mapSectorFacts(cow, mapOf(cow.id to partial))
        assertTrue(partialFacts.hasRecorded)
        assertEquals(3L, partialFacts.head)
        assertTrue(partialFacts.partial)
        assertEquals(
            com.joseslavkis.agro.mobile.core.domain.livestock.LivestockDensity
                .Available(3.0 / (cow.areaSquareMeters / 10_000.0)),
            partialFacts.density,
        )
    }

    @Test
    fun selectedLivestockSectorShowsCompactFactsAndActions() {
        val field =
            field(
                requireNotNull(
                    com.joseslavkis.agro.mobile.core.domain.fields.FieldId
                        .parse("f1"),
                ),
                "Ganadero",
                agriculture = false,
                livestock = true,
            )
        val cow = sector("cow", field.id, SectorClassification.LIVESTOCK, "Potrero")
        val stock = summaryStock(cow, com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory.COW to 17L)
        val item = field.toListItem(listOf(cow), field.sectorDistribution(listOf(cow)))
        val clicks = mutableListOf<String>()
        val actions =
            MapLivestockActions(
                registerSector = { clicks += "register" },
                openSectorHistory = { clicks += "history" },
                openSectorSummary = { clicks += "summary" },
            )
        val host =
            Host {
                SectorSelectionPanel(
                    item = item,
                    measured = item.distribution as com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution.Measured,
                    selection = SectorSelection.Sector(cow.id),
                    stockBySector = mapOf(cow.id to stock),
                    livestockActions = actions,
                )
            }
        val facts = mapSectorFacts(cow, mapOf(cow.id to stock))
        assertNotNull(host.nodeWithText("Existencias actuales: 17"))
        val density = assertNotNull(formatDensityNumber(facts.density))
        assertNotNull(host.nodeWithText(host.string(R.string.livestock_map_density, density)))
        host.click(assertNotNull(host.clickableNodeWithText("Registrar movimiento")))
        host.click(assertNotNull(host.clickableNodeWithText("Ver historial")))
        host.click(assertNotNull(host.clickableNodeWithText("Ver resumen ganadero")))
        assertEquals(listOf("register", "history", "summary"), clicks)
        host.close()
    }

    @Test
    fun unknownSectorOffersRegisterGanadoWithoutShowingKnownZero() {
        val field =
            field(
                requireNotNull(
                    com.joseslavkis.agro.mobile.core.domain.fields.FieldId
                        .parse("f1"),
                ),
                "Ganadero",
                agriculture = false,
                livestock = true,
            )
        val cow = sector("cow", field.id, SectorClassification.LIVESTOCK, "Potrero")
        val item = field.toListItem(listOf(cow), field.sectorDistribution(listOf(cow)))
        var registered = 0
        val host =
            Host {
                SectorSelectionPanel(
                    item = item,
                    measured = item.distribution as com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution.Measured,
                    selection = SectorSelection.Sector(cow.id),
                    livestockActions = MapLivestockActions(registerSector = { registered++ }),
                )
            }
        assertNotNull(host.nodeWithText(host.string(R.string.livestock_map_stock, host.string(R.string.livestock_summary_no_records))))
        host.click(assertNotNull(host.clickableNodeWithText("Registrar ganado")))
        assertEquals(1, registered)
        host.close()
    }

    @Test
    fun fieldWithSingleLivestockSectorUsesThatSectorWithoutChoice() {
        val field =
            field(
                requireNotNull(
                    com.joseslavkis.agro.mobile.core.domain.fields.FieldId
                        .parse("f1"),
                ),
                "Ganadero",
                agriculture = false,
                livestock = true,
            )
        val cow = sector("cow", field.id, SectorClassification.LIVESTOCK, "Potrero")
        val item = field.toListItem(listOf(cow), field.sectorDistribution(listOf(cow)))
        val selected = mutableListOf<FieldSector>()
        val host =
            Host {
                SectorSelectionPanel(
                    item = item,
                    measured = item.distribution as com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution.Measured,
                    selection = SectorSelection.Field,
                    livestockActions = MapLivestockActions(registerSector = { selected += it }),
                )
            }
        assertNull(host.nodeWithText(host.string(R.string.livestock_map_choose_sector)))
        host.click(assertNotNull(host.clickableNodeWithText("Registrar ganado")))
        assertEquals(listOf(cow), selected)
        host.close()
    }

    @Test
    fun fieldWithMultipleSectorsListsOnlyEligibleSectorsAndSelectsOne() {
        val field =
            field(
                requireNotNull(
                    com.joseslavkis.agro.mobile.core.domain.fields.FieldId
                        .parse("f1"),
                ),
                "Mixto",
                agriculture = true,
                livestock = true,
            )
        val cowA = sector("cow-a", field.id, SectorClassification.LIVESTOCK, "Potrero A")
        val cowB = sector("cow-b", field.id, SectorClassification.LIVESTOCK, "Potrero B")
        val crop = sector("crop", field.id, SectorClassification.AGRICULTURAL, "Lote")
        val item = field.toListItem(listOf(cowA, cowB, crop), field.sectorDistribution(listOf(cowA, cowB, crop)))
        val choices = mutableListOf<SectorSelection>()
        val host =
            Host {
                SectorSelectionPanel(
                    item = item,
                    measured = item.distribution as com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution.Measured,
                    selection = SectorSelection.Field,
                    livestockActions = MapLivestockActions(),
                    onSelect = { choices += it },
                )
            }
        assertNotNull(host.nodeWithText(host.string(R.string.livestock_map_choose_sector)))
        assertNotNull(host.nodeWithText("Potrero A"))
        assertNotNull(host.nodeWithText("Potrero B"))
        assertNull(host.nodeWithText("Lote"))
        host.click(assertNotNull(host.clickableNodeWithText("Potrero B")))
        assertEquals(listOf<SectorSelection>(SectorSelection.Sector(cowB.id)), choices)
        host.close()
    }

    @Test
    @Suppress("LongMethod")
    fun wholeFieldStartsRegistrationAndSummaryOnlyWhenEligible() {
        val field =
            field(
                requireNotNull(
                    com.joseslavkis.agro.mobile.core.domain.fields.FieldId
                        .parse("f1"),
                ),
                "Ganadero",
                agriculture = false,
                livestock = true,
            )
        val item = field.toListItem()
        val actions = mutableListOf<String>()
        val host =
            Host {
                SectorSelectionPanel(
                    item = item,
                    measured =
                        field.sectorDistribution(
                            emptyList(),
                        ) as com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution.Measured,
                    selection = SectorSelection.Field,
                    livestockActions =
                        MapLivestockActions(
                            registerField = { actions += "register" },
                            openFieldSummary = { actions += "summary" },
                        ),
                )
            }
        assertNotNull(host.nodeWithText(host.string(R.string.livestock_map_whole_field_hint)))
        host.click(assertNotNull(host.clickableNodeWithText("Registrar ganado")))
        host.click(assertNotNull(host.clickableNodeWithText("Ver resumen ganadero")))
        assertEquals(listOf("register", "summary"), actions)
        host.close()

        val mixed =
            field(
                requireNotNull(
                    com.joseslavkis.agro.mobile.core.domain.fields.FieldId
                        .parse("f2"),
                ),
                "Mixto",
                agriculture = true,
                livestock = true,
            )
        val mixedItem = mixed.toListItem()
        val mixedHost =
            Host {
                SectorSelectionPanel(
                    item = mixedItem,
                    measured =
                        mixed.sectorDistribution(
                            emptyList(),
                        ) as com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution.Measured,
                    selection = SectorSelection.Field,
                    livestockActions = MapLivestockActions(registerField = { error("mixed field must not register whole field") }),
                )
            }
        assertNull(mixedHost.nodeWithText(host.string(R.string.livestock_map_whole_field_hint)))
        assertNull(mixedHost.clickableNodeWithText("Registrar ganado"))
        mixedHost.close()
    }

    @Test
    fun viewerControlsExposeWholeFieldEvenWhenSectorsCoverEverything() {
        var selectedField = 0
        val host =
            Host {
                SectorViewerControls(
                    layer = BoundaryBaseLayer.NONE,
                    showSectors = true,
                    fieldSelected = false,
                    onCycleLayer = {},
                    onToggleSectors = {},
                    onCenter = {},
                    onSelectField = { selectedField++ },
                    onEditBoundary = {},
                    onAddSector = {},
                )
            }
        host.click(assertNotNull(host.clickableNodeWithText(host.string(R.string.sector_viewer_select_field))))
        assertEquals(1, selectedField)
        host.close()
    }

    @Test
    fun livestockRoutesCarryFieldAndSectorScope() {
        val fieldId =
            requireNotNull(
                com.joseslavkis.agro.mobile.core.domain.fields.FieldId
                    .parse("field-1"),
            )
        val sectorId = requireNotNull(SectorId.parse("sector-1"))
        assertEquals(
            "ganaderia/campos/field-1/sectores/sector-1",
            com.joseslavkis.agro.mobile.AgroDestination.SectorLivestock
                .withSectorId(fieldId, sectorId),
        )
        assertEquals(
            "ganaderia/historial?fieldId=field-1&sectorId=sector-1",
            com.joseslavkis.agro.mobile
                .livestockHistoryRoute(fieldId, sectorId),
        )
        assertTrue(
            com.joseslavkis.agro.mobile
                .livestockOperationRoute(fieldId, sectorId)
                .startsWith("ganaderia/operacion?"),
        )
    }

    private fun field(
        id: com.joseslavkis.agro.mobile.core.domain.fields.FieldId,
        name: String,
        agriculture: Boolean,
        livestock: Boolean,
    ): Field =
        Field.create(
            id = id,
            values =
                com.joseslavkis.agro.mobile.core.domain.fields.FieldValues(
                    requireNotNull(
                        com.joseslavkis.agro.mobile.core.domain.fields.FieldName
                            .parse(name),
                    ),
                    requireNotNull(
                        com.joseslavkis.agro.mobile.core.domain.fields.Hectares
                            .parse("100"),
                    ),
                    requireNotNull(
                        com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
                            .of(agriculture, livestock),
                    ),
                ),
            at = at,
            boundary = boundary,
        )

    private fun sector(
        id: String,
        fieldId: com.joseslavkis.agro.mobile.core.domain.fields.FieldId,
        classification: SectorClassification,
        name: String,
    ): FieldSector {
        val slot =
            when (id) {
                "cow-b" -> 1
                "crop" -> 2
                "lagoon" -> 2
                else -> 0
            }
        val origin = slot * 0.004
        val points =
            listOf(
                GeoPoint(-37.82 + origin, -58.28 + origin),
                GeoPoint(-37.82 + origin, -58.2795 + origin),
                GeoPoint(-37.8195 + origin, -58.2795 + origin),
                GeoPoint(-37.8195 + origin, -58.28 + origin),
            )
        return FieldSector(
            id = requireNotNull(SectorId.parse(id)),
            fieldId = fieldId,
            classification = classification,
            name = requireNotNull(SectorName.parse(name)),
            geometry = requireNotNull(SectorGeometry.create(listOf(SectorPolygon(points)))),
            createdAt = at,
            modifiedAt = at,
        )
    }

    private class Host(
        content: @Composable () -> Unit,
    ) : AutoCloseable {
        private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        private val root: RootForTest
        private val view: View

        init {
            Settings.Global.putFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
            activity.setContent {
                AgroTheme {
                    CompositionLocalProvider(LocalDensity provides Density(2.625f, 1f)) {
                        Box(Modifier.fillMaxSize()) { content() }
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
                shadowOf(activity.mainLooper).idleFor(Duration.ofMillis(16))
                view.measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(4000, View.MeasureSpec.EXACTLY),
                )
                view.layout(0, 0, 1080, 4000)
                root.measureAndLayoutForTest()
            }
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

        private fun texts(node: SemanticsNode): List<String> =
            node.config
                .getOrNull(SemanticsProperties.Text)
                .orEmpty()
                .map { it.text }

        fun nodeWithText(text: String): SemanticsNode? = nodes().firstOrNull { node -> text in texts(node) }

        fun clickableNodeWithText(text: String): SemanticsNode? {
            val labelled = nodes().firstOrNull { text in texts(it) } ?: return null
            return generateSequence(labelled) { it.parent }
                .firstOrNull { it.config.getOrNull(SemanticsActions.OnClick) != null }
        }

        fun click(node: SemanticsNode) {
            val action = assertNotNull(node.config.getOrNull(SemanticsActions.OnClick))
            assertEquals(true, action.action?.invoke())
            pump()
        }

        override fun close() {
            shadowOf(activity.mainLooper).idle()
            activity.finish()
        }

        private fun findComposeRoot(view: View): RootForTest? =
            when {
                view is RootForTest -> view
                view is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findComposeRoot(view.getChildAt(it)) }
                else -> null
            }
    }
}
