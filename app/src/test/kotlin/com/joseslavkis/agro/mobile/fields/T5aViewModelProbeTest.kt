@file:Suppress("LongMethod", "MaxLineLength", "ReturnCount")

package com.joseslavkis.agro.mobile.fields

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldEditWithBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveRejection
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.FieldWholeFieldPerimeterRepository
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.WholeFieldPerimeterAdjustment
import com.joseslavkis.agro.mobile.core.domain.fields.clearFieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.createField
import com.joseslavkis.agro.mobile.core.domain.fields.editField
import com.joseslavkis.agro.mobile.core.domain.fields.editFieldWithBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.matchesGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.setFieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.validateFieldSectors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class T5aViewModelProbeTest {
    private val dispatcher = StandardTestDispatcher()
    private val t0 = Instant.parse("2027-01-02T12:00:00Z")

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun externalPerimeterExpansionAfterOfferRejectsStaleConsentAndUserCanRecover(): Unit =
        runTest(dispatcher) {
            val field = livestockField()
            val whole = sectorFor(field.id, oldBoundary, wholeField = true)
            val repo = PremiseRepository(listOf(field), listOf(whole))
            val vm =
                FieldBoundaryEditorViewModel(
                    repo,
                    SavedStateHandle(),
                    field.id,
                    calculationDispatcher = dispatcher,
                    sectorRepository = SectorRepoFlow(listOf(whole)),
                )
            advanceUntilIdle()
            vm.moveVertex(0, GeoPoint(-37.816, -58.276))
            advanceUntilIdle()
            vm.saveExisting()
            advanceUntilIdle()
            assertNotNull(vm.uiState.value.wholeFieldAdjustment)
            assertFalse(vm.uiState.value.saved)

            // Concurrent external expansion to a larger perimeter where sector still fits -> setBoundary succeeds
            val expanded = expandedBoundary()
            assertEquals(FieldSaveResult.Saved(field.copy(boundary = expanded)), repo.setBoundary(field.id, expanded))
            assertEquals(expanded, repo.field(field.id).first()?.boundary)

            vm.confirmWholeFieldAdjustment()
            advanceUntilIdle()
            assertFalse(vm.uiState.value.saved, "stale consent must not report saved")
            assertEquals(expanded, repo.field(field.id).first()!!.boundary, "stale confirm must not overwrite concurrent perimeter")
            assertTrue(oldBoundary.matchesGeometry(repo.sectorsList().first().geometry), "stale confirm must not move sector")

            // Retry after external expansion: sector still has old B0 geometry while current perimeter is expanded,
            // so sector no longer coincides with current perimeter and adjustment is NOT re-offered.
            vm.saveExisting()
            advanceUntilIdle()
            assertNull(vm.uiState.value.wholeFieldAdjustment, "sector detached from expanded perimeter is not re-offered")
            assertFalse(vm.uiState.value.saved)
            assertEquals(expanded, repo.field(field.id).first()!!.boundary)
        }

    @Test
    fun doubleConfirmRunsSingleTransactionAndCancelWritesNothing(): Unit =
        runTest(dispatcher) {
            val field = livestockField()
            val whole = sectorFor(field.id, oldBoundary, wholeField = true)
            val repo = PremiseRepository(listOf(field), listOf(whole))
            val vm =
                FieldBoundaryEditorViewModel(
                    repo,
                    SavedStateHandle(),
                    field.id,
                    calculationDispatcher = dispatcher,
                    sectorRepository = SectorRepoFlow(listOf(whole)),
                )
            advanceUntilIdle()
            vm.moveVertex(0, GeoPoint(-37.816, -58.276))
            advanceUntilIdle()
            vm.saveExisting()
            advanceUntilIdle()
            val fieldSnapshot = repo.field(field.id).first()
            val sectorSnapshot = repo.sectorsList()
            vm.cancelWholeFieldAdjustment()
            assertNull(vm.uiState.value.wholeFieldAdjustment)
            // Screen branch: wholeFieldAdjustment == null && blockedSectors.isNotEmpty() -> SectorConflictDialog shows
            assertTrue(
                vm.uiState.value.blockedSectors
                    .isNotEmpty(),
            )
            assertEquals(fieldSnapshot, repo.field(field.id).first())
            assertEquals(sectorSnapshot, repo.sectorsList())

            vm.saveExisting()
            advanceUntilIdle()
            assertNotNull(vm.uiState.value.wholeFieldAdjustment)
            vm.confirmWholeFieldAdjustment()
            vm.confirmWholeFieldAdjustment()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.saved)
            assertEquals(1, repo.adjustmentCalls, "double tap before coroutine resumes must write once")
        }

    @Test
    fun perimeterExpansionSavesWithoutConsentAndDetachesWholeFieldSectorGeometry(): Unit =
        runTest(dispatcher) {
            val field = livestockField()
            val whole = sectorFor(field.id, oldBoundary, wholeField = true)
            val repo = PremiseRepository(listOf(field), listOf(whole))
            val vm =
                FieldBoundaryEditorViewModel(
                    repo,
                    SavedStateHandle(),
                    field.id,
                    calculationDispatcher = dispatcher,
                    sectorRepository = SectorRepoFlow(listOf(whole)),
                )
            advanceUntilIdle()
            // Expand vertex 0 outward (from -37.82,-58.28 to -37.83,-58.29)
            vm.moveVertex(0, GeoPoint(-37.83, -58.29))
            advanceUntilIdle()
            vm.saveExisting()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.saved, "expansion saves directly")
            assertNull(vm.uiState.value.wholeFieldAdjustment)
            val after = repo.sectorsList().single()
            assertTrue(after.wholeField, "flag stays true")
            assertFalse(
                repo
                    .field(field.id)
                    .first()!!
                    .boundary!!
                    .matchesGeometry(after.geometry),
                "sector geometry no longer equals perimeter",
            )
        }

    @Test
    fun dialogSemanticsExposeSpanishLabelsAndInvokeCallbacks() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        var confirmed = 0
        var dismissed = 0
        activity.setContent {
            AgroTheme {
                WholeFieldAdjustmentDialog(onConfirm = { confirmed++ }, onDismiss = { dismissed++ })
            }
        }
        shadowOf(activity.mainLooper).idle()
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        val dialogDecor = ShadowDialog.getLatestDialog()?.window?.decorView ?: error("no dialog")
        val root = findRoot(dialogDecor) ?: error("no RootForTest")
        val all = mutableListOf<SemanticsNode>()

        fun visit(n: SemanticsNode) {
            all += n
            n.children.forEach(::visit)
        }
        visit(root.semanticsOwner.rootSemanticsNode)

        fun texts(n: SemanticsNode) =
            n.config
                .getOrNull(SemanticsProperties.Text)
                .orEmpty()
                .map { it.text }
        assertTrue(all.any { texts(it).any { t -> t.contains("¿Ajustar también el sector al nuevo perímetro?") } })
        assertTrue(all.any { texts(it).any { t -> t.contains("conservará su historial y existencias") } })
        val confirmLabel = all.first { texts(it).contains("Ajustar sector") }
        val cancelLabel = all.first { texts(it).contains("Cancelar") }
        val confirmClickable = generateSequence(confirmLabel) { it.parent }.first { it.config.getOrNull(SemanticsActions.OnClick) != null }
        val cancelClickable = generateSequence(cancelLabel) { it.parent }.first { it.config.getOrNull(SemanticsActions.OnClick) != null }
        confirmClickable.config
            .getOrNull(SemanticsActions.OnClick)!!
            .action!!
            .invoke()
        cancelClickable.config
            .getOrNull(SemanticsActions.OnClick)!!
            .action!!
            .invoke()
        assertEquals(1, confirmed)
        assertEquals(1, dismissed)
        activity.finish()
    }

    private fun findRoot(view: View): RootForTest? =
        when {
            view is RootForTest -> view
            view is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findRoot(view.getChildAt(it)) }
            else -> null
        }

    private class SectorRepoFlow(
        private val items: List<FieldSector>,
    ) : com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository {
        override fun sectors(fieldId: FieldId): Flow<List<FieldSector>> =
            MutableStateFlow(
                items.filter {
                    it.fieldId == fieldId &&
                        !it.archived
                },
            )

        override fun archivedSectors(fieldId: FieldId): Flow<List<FieldSector>> = MutableStateFlow(emptyList())

        override fun sector(
            fieldId: FieldId,
            sectorId: SectorId,
        ): Flow<FieldSector?> =
            MutableStateFlow(
                items.firstOrNull {
                    it.id ==
                        sectorId
                },
            )

        override suspend fun create(
            fieldId: FieldId,
            sector: FieldSector,
        ) = com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
            .Saved(items)

        override suspend fun edit(
            fieldId: FieldId,
            sector: FieldSector,
        ) = com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
            .Saved(items)

        override suspend fun delete(
            fieldId: FieldId,
            sectorId: SectorId,
        ) = com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
            .Saved(items)

        override suspend fun archive(
            fieldId: FieldId,
            sectorId: SectorId,
        ) = com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
            .Saved(items)

        override suspend fun replace(
            fieldId: FieldId,
            expected: List<FieldSector>,
            proposed: List<FieldSector>,
        ) = com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
            .Saved(items)

        override suspend fun deleteArchived(
            fieldId: FieldId,
            sectorId: SectorId,
        ) = com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
            .Saved(items)
    }

    private class PremiseRepository(
        initialFields: List<Field>,
        private val initialSectors: List<FieldSector>,
        private val clock: Clock = Clock.fixed(Instant.parse("2027-01-02T12:00:00Z"), ZoneOffset.UTC),
    ) : FieldRepository,
        FieldEditWithBoundary,
        FieldWholeFieldPerimeterRepository {
        private val stored = MutableStateFlow(initialFields)
        private val sectors = MutableStateFlow(initialSectors)
        var adjustmentCalls = 0

        fun sectorsList(): List<FieldSector> = sectors.value

        override fun fields(): Flow<List<Field>> = stored

        override fun field(id: FieldId): Flow<Field?> = stored.map { it.firstOrNull { f -> f.id == id } }

        override fun count(): Flow<Int> = stored.map { it.size }

        override fun totalArea(): Flow<Hectares?> = stored.map { list -> list.map { it.area }.reduceOrNull(Hectares::plus) }

        override suspend fun create(
            id: FieldId,
            values: FieldValues,
            boundary: FieldBoundary?,
        ) = FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT)

        override suspend fun edit(
            id: FieldId,
            values: FieldValues,
        ): FieldSaveResult {
            val ex = stored.value.first { it.id == id }
            val r = editField(ex, id, values, clock.instant())
            if (r is FieldSaveResult.Saved) stored.value = stored.value.map { f -> if (f.id == id) r.field else f }
            return r
        }

        override suspend fun setBoundary(
            id: FieldId,
            boundary: FieldBoundary,
        ): FieldSaveResult {
            val ex = stored.value.first { it.id == id }
            val r = setFieldBoundary(ex, id, boundary, clock.instant())
            if (r is FieldSaveResult.Saved) {
                if (validateFieldSectors(r.field, sectors.value.filterNot { it.archived }).isNotEmpty()) {
                    return FieldSaveResult.Rejected(FieldSaveRejection.INCOMPATIBLE_SECTORS)
                }
                stored.value = stored.value.map { f -> if (f.id == id) r.field else f }
            }
            return r
        }

        override suspend fun clearBoundary(id: FieldId): FieldSaveResult = FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT)

        override suspend fun editWithBoundary(
            id: FieldId,
            values: FieldValues,
            boundary: FieldBoundary?,
        ): FieldSaveResult {
            val ex = stored.value.first { it.id == id }
            val r = editFieldWithBoundary(ex, id, values, boundary, clock.instant())
            if (r is FieldSaveResult.Saved) {
                if (validateFieldSectors(r.field, sectors.value.filterNot { it.archived }).isNotEmpty()) {
                    return FieldSaveResult.Rejected(FieldSaveRejection.INCOMPATIBLE_SECTORS)
                }
                stored.value = stored.value.map { f -> if (f.id == id) r.field else f }
            }
            return r
        }

        override suspend fun setBoundaryWithWholeField(
            id: FieldId,
            adjustment: WholeFieldPerimeterAdjustment,
        ): FieldSaveResult =
            run {
                adjustmentCalls++
                val ex = stored.value.firstOrNull { it.id == id } ?: return FieldSaveResult.Rejected(FieldSaveRejection.NOT_FOUND)
                if (ex.boundary != adjustment.expectedBoundary) {
                    return if (ex.boundary ==
                        adjustment.boundary
                    ) {
                        FieldSaveResult.Saved(ex)
                    } else {
                        FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT)
                    }
                }
                val r = setFieldBoundary(ex, id, adjustment.boundary, clock.instant())
                if (r !is FieldSaveResult.Saved) return r
                val s =
                    sectors.value.singleOrNull { it.id == adjustment.sectorId && it.wholeField }
                        ?: return FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT)
                val updatedSector = s.edited(s.classification, s.name, adjustment.geometry, clock.instant())
                if (validateFieldSectors(
                        r.field,
                        sectors.value.filterNot { it.archived }.map {
                            if (it.id ==
                                updatedSector.id
                            ) {
                                updatedSector
                            } else {
                                it
                            }
                        },
                    ).isNotEmpty()
                ) {
                    return FieldSaveResult.Rejected(FieldSaveRejection.INCOMPATIBLE_SECTORS)
                }
                stored.value = stored.value.map { f -> if (f.id == id) r.field else f }
                sectors.value = sectors.value.map { if (it.id == updatedSector.id) updatedSector else it }
                r
            }

        override suspend fun editWithBoundaryAndWholeField(
            id: FieldId,
            values: FieldValues,
            adjustment: WholeFieldPerimeterAdjustment,
        ): FieldSaveResult {
            val ex = stored.value.first { it.id == id }
            if (ex.boundary != adjustment.expectedBoundary) return FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT)
            val r = editFieldWithBoundary(ex, id, values, adjustment.boundary, clock.instant())
            if (r is FieldSaveResult.Saved) {
                val s = sectors.value.single { it.id == adjustment.sectorId }
                val updatedSector = s.edited(s.classification, s.name, adjustment.geometry, clock.instant())
                stored.value = stored.value.map { f -> if (f.id == id) r.field else f }
                sectors.value = sectors.value.map { if (it.id == updatedSector.id) updatedSector else it }
            }
            return r
        }
    }

    private fun livestockField(): Field =
        Field.create(
            id = FieldId.parse("f1")!!,
            values = FieldValues(FieldName.parse("Campo Ganadero")!!, Hectares.parse("90")!!, FieldActivities(false, true)),
            at = t0,
            boundary = oldBoundary,
        )

    private fun sectorFor(
        id: FieldId,
        b: FieldBoundary,
        wholeField: Boolean,
    ) = FieldSector(
        SectorId.parse("s1")!!,
        id,
        SectorClassification.LIVESTOCK,
        SectorName.parse("Campo completo")!!,
        SectorGeometry.create(listOf(SectorPolygon(b.vertices)))!!,
        t0,
        t0,
        wholeField = wholeField,
    )

    companion object {
        private val oldPoints =
            listOf(
                GeoPoint(-37.82, -58.28),
                GeoPoint(-37.82, -58.27),
                GeoPoint(-37.81, -58.27),
                GeoPoint(-37.81, -58.28),
            )
        val oldBoundary: FieldBoundary = FieldBoundary.create(oldPoints)!!

        private fun expandedBoundary() =
            FieldBoundary.create(
                listOf(GeoPoint(-37.83, -58.29), GeoPoint(-37.83, -58.26), GeoPoint(-37.80, -58.26), GeoPoint(-37.80, -58.29)),
            )!!
    }
}
