@file:Suppress("MaxLineLength")

package com.joseslavkis.agro.mobile.fields

import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.sectorDistribution
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockDensity
import com.joseslavkis.agro.mobile.core.domain.livestock.livestockDensity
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
class SectorMapLivestockVerifierProbeTest {
    private val at: Instant = Instant.parse("2027-01-01T12:00:00Z")
    private val boundary: FieldBoundary =
        requireNotNull(
            FieldBoundary.create(
                listOf(
                    GeoPointHelper.lat(-37.82, -58.28),
                    GeoPointHelper.lat(-37.82, -58.26),
                    GeoPointHelper.lat(-37.80, -58.26),
                    GeoPointHelper.lat(-37.80, -58.28),
                ),
            ),
        )

    @Test
    fun unknownSectorShowsUnknownStockAndDensityAndAllActions() {
        val field = field(true, true)
        val cow = sector("cow", field.id, SectorClassification.LIVESTOCK, "Potrero")
        val item = field.toListItem(listOf(cow), field.sectorDistribution(listOf(cow)))
        val clicks = mutableListOf<String>()
        val host =
            host {
                SectorSelectionPanel(
                    item = item,
                    measured = item.distribution as com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution.Measured,
                    selection = SectorSelection.Sector(cow.id),
                    stockBySector = emptyMap(),
                    livestockActions =
                        MapLivestockActions(
                            registerSector = { clicks += "register" },
                            openSectorHistory = { clicks += "history" },
                            openSectorSummary = { clicks += "summary" },
                        ),
                )
            }
        assertNotNull(host.nodeWithText("Existencias actuales: Sin registros"))
        assertNotNull(host.nodeWithText("Cabezas/ha: Sin registros"))
        assertNull(host.nodeWithText("Cabezas/ha: 0,00"))
        host.click(assertNotNull(host.clickableNodeWithText("Registrar ganado")))
        host.click(assertNotNull(host.clickableNodeWithText("Ver historial")))
        host.click(assertNotNull(host.clickableNodeWithText("Ver resumen ganadero")))
        assertEquals(listOf("register", "history", "summary"), clicks)
        host.close()
    }

    @Test
    fun knownZeroAndPartialRenderExactValuesAndGeometryChangeRecalculates() {
        val field = field(false, true)
        val cow = sector("cow", field.id, SectorClassification.LIVESTOCK, "Potrero", span = 0.001)
        val zeroStock = summaryStock(cow, CattleCategory.COW to 0L)
        val item = field.toListItem(listOf(cow), field.sectorDistribution(listOf(cow)))
        val zeroHost =
            host {
                SectorSelectionPanel(
                    item = item,
                    measured = item.distribution as com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution.Measured,
                    selection = SectorSelection.Sector(cow.id),
                    stockBySector = mapOf(cow.id to zeroStock),
                    livestockActions = MapLivestockActions(registerSector = {}),
                )
            }
        assertNotNull(zeroHost.nodeWithText("Existencias actuales: 0"))
        assertNotNull(zeroHost.nodeWithText("Cabezas/ha: 0,00"))
        assertNull(zeroHost.nodeWithText("Existencias actuales: Sin registros"))
        assertNull(zeroHost.nodeWithText("Las existencias son parciales: falta completar la carga inicial."))
        assertNotNull(zeroHost.clickableNodeWithText("Registrar movimiento"))
        zeroHost.close()

        val partial = summaryStock(cow, CattleCategory.COW to 3L, baseline = false)
        val partialHost =
            host {
                SectorSelectionPanel(
                    item = item,
                    measured = item.distribution as com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution.Measured,
                    selection = SectorSelection.Sector(cow.id),
                    stockBySector = mapOf(cow.id to partial),
                    livestockActions = MapLivestockActions(registerSector = {}),
                )
            }
        assertNotNull(partialHost.nodeWithText("Existencias actuales: 3"))
        assertNotNull(partialHost.nodeWithText("Las existencias son parciales: falta completar la carga inicial."))
        partialHost.close()

        val bigger = sector("cow", field.id, SectorClassification.LIVESTOCK, "Potrero", span = 0.002)
        val facts = mapSectorFacts(bigger, mapOf(bigger.id to partial))
        assertEquals(LivestockDensity.Available(3.0 * 10_000.0 / bigger.areaSquareMeters), facts.density)
        assertTrue(bigger.areaSquareMeters > 3.0 * cow.areaSquareMeters)
    }

    @Test
    fun wholeFieldWithOnlyArchivedSectorStartsWholeFieldNotArchived() {
        val field = field(false, true)
        val archived = sector("old", field.id, SectorClassification.LIVESTOCK, "Viejo").copy(archived = true)
        val item = field.toListItem(listOf(archived), field.sectorDistribution(emptyList()))
        val registered = mutableListOf<String>()
        val host =
            host {
                SectorSelectionPanel(
                    item = item,
                    measured = item.distribution as com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution.Measured,
                    selection = SectorSelection.Field,
                    livestockActions =
                        MapLivestockActions(
                            registerField = { registered += "field" },
                            registerSector = { registered += "sector:${it.id.value}" },
                        ),
                )
            }
        assertNull(host.nodeWithText("Elegí un sector ganadero"))
        host.click(assertNotNull(host.clickableNodeWithText("Registrar ganado")))
        assertEquals(listOf("field"), registered)
        host.close()
    }

    @Test
    fun mixedFieldSingleEligibleUsesLivestockSectorNeverWholeField() {
        val field = field(true, true)
        val cow = sector("cow", field.id, SectorClassification.LIVESTOCK, "Potrero")
        val crop = sector("crop", field.id, SectorClassification.AGRICULTURAL, "Lote")
        val item = field.toListItem(listOf(cow, crop), field.sectorDistribution(listOf(cow, crop)))
        val sectorClicks = mutableListOf<String>()
        var fieldClicks = 0
        val host =
            host {
                SectorSelectionPanel(
                    item = item,
                    measured = item.distribution as com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution.Measured,
                    selection = SectorSelection.Field,
                    livestockActions =
                        MapLivestockActions(
                            registerSector = { sectorClicks += it.id.value },
                            registerField = { fieldClicks++ },
                        ),
                )
            }
        assertNotNull(host.nodeWithText("Potrero · ${formatSectorArea(cow.areaSquareMeters)} ha"))
        host.click(assertNotNull(host.clickableNodeWithText("Registrar ganado")))
        assertEquals(listOf("cow"), sectorClicks)
        assertEquals(0, fieldClicks)
        host.close()
    }

    @Test
    fun agriculturalSectorSelectionHidesLivestockAndKeepsEdit() {
        val field = field(true, true)
        val cow = sector("cow", field.id, SectorClassification.LIVESTOCK, "Potrero")
        val crop = sector("crop", field.id, SectorClassification.AGRICULTURAL, "Lote")
        val item = field.toListItem(listOf(cow, crop), field.sectorDistribution(listOf(cow, crop)))
        val cropStock = summaryStock(crop, CattleCategory.COW to 99L)
        var edits = 0
        val host =
            host {
                SectorSelectionPanel(
                    item = item,
                    measured = item.distribution as com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution.Measured,
                    selection = SectorSelection.Sector(crop.id),
                    onEditSector = { edits++ },
                    stockBySector = mapOf(crop.id to cropStock),
                    livestockActions =
                        MapLivestockActions(
                            registerSector = { error("must not register crop as livestock") },
                            openSectorSummary = { error("must not open crop livestock summary") },
                        ),
                )
            }
        assertNull(host.nodeWithText("Existencias actuales: 99"))
        assertNull(host.clickableNodeWithText("Registrar ganado"))
        assertNull(host.clickableNodeWithText("Registrar movimiento"))
        assertNull(host.clickableNodeWithText("Ver resumen ganadero"))
        host.click(assertNotNull(host.clickableNodeWithText("Editar sector")))
        assertEquals(1, edits)
        host.close()
    }

    @Test
    fun fieldFactsExcludeAgriculturalAndArchivedAndSingleSectorAreaHasOneUnit() {
        val field = field(true, true)
        val cow = sector("cow", field.id, SectorClassification.LIVESTOCK, "Potrero")
        val crop = sector("crop", field.id, SectorClassification.AGRICULTURAL, "Lote")
        val archived = sector("old", field.id, SectorClassification.LIVESTOCK, "Viejo").copy(archived = true)
        val stocks =
            mapOf(
                cow.id to summaryStock(cow, CattleCategory.COW to 10L),
                crop.id to summaryStock(crop, CattleCategory.COW to 50L),
                archived.id to summaryStock(archived, CattleCategory.COW to 70L),
            )
        val facts = mapFieldFacts(listOf(cow, crop, archived), stocks)
        assertEquals(10L, facts.head)
        val expectedDensity = livestockDensity(10L, cow.areaSquareMeters)
        assertEquals(expectedDensity, facts.density)
        assertFalse(facts.partial)

        val item = field.toListItem(listOf(cow, crop), field.sectorDistribution(listOf(cow, crop)))
        val host =
            host {
                SectorSelectionPanel(
                    item = item,
                    measured = item.distribution as com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution.Measured,
                    selection = SectorSelection.Field,
                    livestockActions = MapLivestockActions(registerSector = {}),
                )
            }
        val expectedLabel = "Potrero · ${formatSectorArea(cow.areaSquareMeters)} ha"
        assertNotNull(host.nodeWithText(expectedLabel), "expected $expectedLabel")
        host.close()
    }

    private fun field(
        agriculture: Boolean,
        livestock: Boolean,
    ): Field =
        Field.create(
            id = requireNotNull(FieldId.parse("f1")),
            values =
                FieldValues(
                    name = requireNotNull(FieldName.parse("Campo")),
                    area = requireNotNull(Hectares.parse("100")),
                    activities = requireNotNull(FieldActivities.of(agriculture, livestock)),
                ),
            at = at,
            boundary = boundary,
        )

    private fun sector(
        id: String,
        fieldId: FieldId,
        classification: SectorClassification,
        name: String,
        span: Double = 0.001,
    ): FieldSector {
        val origin = if (id == "crop") 0.004 else 0.0
        val points =
            listOf(
                com.joseslavkis.agro.mobile.core.domain.fields
                    .GeoPoint(-37.82 + origin, -58.28 + origin),
                com.joseslavkis.agro.mobile.core.domain.fields
                    .GeoPoint(-37.82 + origin, -58.28 + origin + span),
                com.joseslavkis.agro.mobile.core.domain.fields
                    .GeoPoint(-37.82 + origin + span, -58.28 + origin + span),
                com.joseslavkis.agro.mobile.core.domain.fields
                    .GeoPoint(-37.82 + origin + span, -58.28 + origin),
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

    private object GeoPointHelper {
        fun lat(
            lat: Double,
            lon: Double,
        ) = com.joseslavkis.agro.mobile.core.domain.fields
            .GeoPoint(lat, lon)
    }

    private fun host(content: @Composable () -> Unit): Host = Host(content)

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

        fun nodeWithText(text: String): SemanticsNode? = nodes().firstOrNull { text in texts(it) }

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
