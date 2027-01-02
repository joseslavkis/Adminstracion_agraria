package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FieldSectorNoticeTest {
    private val dispatcher = StandardTestDispatcher()
    private val at = Instant.parse("2026-12-30T12:00:00Z")
    private val boundaryRing =
        listOf(
            GeoPoint(-37.82, -58.28),
            GeoPoint(-37.82, -58.27),
            GeoPoint(-37.81, -58.27),
            GeoPoint(-37.81, -58.28),
        )
    private val boundary = requireNotNull(FieldBoundary.create(boundaryRing))

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun resolvesNoticeByPerimeterSectorsAndDismissal() {
        val field = field("field-1")
        assertNull(resolveFieldSectorNotice(null, emptyList(), false, false))
        assertEquals(
            FieldSectorNotice.NeedsPerimeter,
            resolveFieldSectorNotice(field("field-1", boundaryValue = null), emptyList(), false, false),
        )
        assertEquals(
            FieldSectorNotice.OfferSectors(FieldClassification.AGRICULTURAL),
            resolveFieldSectorNotice(field, emptyList(), false, false),
        )
        assertNull(resolveFieldSectorNotice(field, listOf(sector("s1", field.id)), false, false))
        assertNull(resolveFieldSectorNotice(field, emptyList(), postponed = true, dismissed = false))
        assertNull(resolveFieldSectorNotice(field, emptyList(), postponed = false, dismissed = true))
        assertNull(resolveFieldSectorNotice(field, emptyList(), postponed = false, dismissed = null))
    }

    @Test
    fun suppressesOfferForExclusiveLivestockFieldWithoutActiveSectors() {
        val livestock = field("livestock", agriculture = false, livestock = true)
        assertNull(resolveFieldSectorNotice(livestock, emptyList(), false, false))
        assertEquals(
            FieldSectorNotice.NeedsPerimeter,
            resolveFieldSectorNotice(
                field("livestock-no-boundary", boundaryValue = null, agriculture = false, livestock = true),
                emptyList(),
                false,
                false,
            ),
        )
        assertEquals(
            FieldSectorNotice.OfferSectors(FieldClassification.MIXED),
            resolveFieldSectorNotice(field("mixed", agriculture = true, livestock = true), emptyList(), false, false),
        )
        assertNull(
            resolveFieldSectorNotice(livestock, listOf(sector("s1", livestock.id)), false, false),
        )
    }

    @Test
    fun postponesForTheVisitAndPersistsPermanentDismissalPerField() =
        runTest(dispatcher) {
            val field = field("field-1")
            val fields = FakeFieldRepository(listOf(field))
            val sectors = FakeSectorRepository()
            val dismissal = FakeSectorNoticeDismissal()
            val first = FieldDetailViewModel(fields, field.id, sectors, dispatcher, dismissal)
            val offered =
                assertIs<FieldSectorNotice.OfferSectors>(
                    first.sectorNotice.first { it.notice != null }.notice,
                )
            assertEquals(FieldClassification.AGRICULTURAL, offered.classification)
            first.postponeSectorNotice()
            runCurrent()
            assertNull(first.sectorNotice.first().notice)
            val reentered = FieldDetailViewModel(fields, field.id, sectors, dispatcher, dismissal)
            assertNotNull(reentered.sectorNotice.first { it.notice != null }.notice)
            reentered.dismissSectorNotice()
            assertNull(reentered.sectorNotice.first { it.notice == null }.notice)
            assertTrue(field.id.value in dismissal.dismissed)
            val afterRestart = FieldDetailViewModel(fields, field.id, sectors, dispatcher, dismissal)
            runCurrent()
            assertNull(afterRestart.sectorNotice.value.notice)
            val other = field("field-2")
            val otherViewModel =
                FieldDetailViewModel(
                    FakeFieldRepository(listOf(other)),
                    other.id,
                    FakeSectorRepository(),
                    dispatcher,
                    dismissal,
                )
            assertNotNull(otherViewModel.sectorNotice.first { it.notice != null }.notice)
        }

    @Test
    fun savingSectorHidesNoticeAndDeletingItKeepsPermanentDismissal() =
        runTest(dispatcher) {
            val field = field("field-1")
            val fields = FakeFieldRepository(listOf(field))
            val sectors = FakeSectorRepository()
            val dismissal = FakeSectorNoticeDismissal()
            val viewModel = FieldDetailViewModel(fields, field.id, sectors, dispatcher, dismissal)
            assertNotNull(viewModel.sectorNotice.first { it.notice != null }.notice)
            val saved = sector("s1", field.id)
            sectors.replaceStored(listOf(saved))
            viewModel.uiState.first { state -> state is LoadState.Content && state.value.sectors.isNotEmpty() }
            assertNull(viewModel.sectorNotice.first { it.notice == null }.notice)
            sectors.replaceStored(emptyList())
            viewModel.uiState.first { state -> state is LoadState.Content && state.value.sectors.isEmpty() }
            assertNotNull(viewModel.sectorNotice.first { it.notice != null }.notice)
            viewModel.dismissSectorNotice()
            viewModel.sectorNotice.first { it.notice == null }
            sectors.replaceStored(listOf(saved))
            viewModel.uiState.first { state -> state is LoadState.Content && state.value.sectors.isNotEmpty() }
            sectors.replaceStored(emptyList())
            viewModel.uiState.first { state -> state is LoadState.Content && state.value.sectors.isEmpty() }
            runCurrent()
            assertNull(viewModel.sectorNotice.value.notice)
        }

    @Test
    fun showsOnlyPerimeterInvitationWithoutBoundaryAndReportsDismissFailure() =
        runTest(dispatcher) {
            val noPerimeter = field("field-1", boundaryValue = null)
            val noPerimeterViewModel =
                FieldDetailViewModel(
                    FakeFieldRepository(listOf(noPerimeter)),
                    noPerimeter.id,
                    FakeSectorRepository(),
                    dispatcher,
                )
            assertEquals(
                FieldSectorNotice.NeedsPerimeter,
                noPerimeterViewModel.sectorNotice.first { it.notice != null }.notice,
            )
            val field = field("field-2")
            val failingDismissal = FakeSectorNoticeDismissal(fail = true)
            val viewModel =
                FieldDetailViewModel(
                    FakeFieldRepository(listOf(field)),
                    field.id,
                    FakeSectorRepository(),
                    dispatcher,
                    failingDismissal,
                )
            assertNotNull(viewModel.sectorNotice.first { it.notice != null }.notice)
            viewModel.dismissSectorNotice()
            val failed = viewModel.sectorNotice.first { it.dismissFailed }
            assertNotNull(failed.notice)
            assertTrue(failed.dismissFailed)
        }

    private fun field(
        id: String,
        boundaryValue: FieldBoundary? = boundary,
        agriculture: Boolean = true,
        livestock: Boolean = false,
    ): Field =
        Field.create(
            id = requireNotNull(FieldId.parse(id)),
            values =
                FieldValues(
                    name = requireNotNull(FieldName.parse("La Esperanza")),
                    area = requireNotNull(Hectares.parse("90")),
                    activities = requireNotNull(FieldActivities.of(agriculture, livestock)),
                ),
            at = at,
            boundary = boundaryValue,
        )

    private fun sector(
        id: String,
        fieldId: FieldId,
    ): FieldSector =
        FieldSector(
            id = requireNotNull(SectorId.parse(id)),
            fieldId = fieldId,
            classification = SectorClassification.AGRICULTURAL,
            name = null,
            geometry = requireNotNull(SectorGeometry.create(listOf(SectorPolygon(boundaryRing)))),
            createdAt = at,
            modifiedAt = at,
        )

    private class FakeSectorNoticeDismissal(
        val dismissed: MutableSet<String> = mutableSetOf(),
        private val fail: Boolean = false,
    ) : SectorNoticeDismissal {
        override suspend fun isDismissed(fieldId: FieldId): Boolean = fieldId.value in dismissed

        override suspend fun dismiss(fieldId: FieldId): Boolean {
            if (fail) return false
            dismissed.add(fieldId.value)
            return true
        }
    }
}
