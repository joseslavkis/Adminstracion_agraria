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
import androidx.compose.ui.semantics.LiveRegionMode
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
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.DailyLivestockDelta
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockCommand
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockHistoryFilter
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockOperation
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockRepository
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockWriteResult
import com.joseslavkis.agro.mobile.core.domain.livestock.SectorLivestockStock
import com.joseslavkis.agro.mobile.livestock.LivestockFieldNotice
import com.joseslavkis.agro.mobile.livestock.LivestockNoticeDismissal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LivestockFieldNoticeWiringTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun showsNoticeForLivestockAndMixedFieldsWithEmptyHistory() =
        runTest(dispatcher) {
            val livestockField = noticeField("livestock", agriculture = false, livestock = true)
            val livestockSector = noticeSector("s-livestock", livestockField.id)
            val livestockViewModel =
                newViewModel(livestockField, FakeSectorRepository(listOf(livestockSector)))
            assertEquals(
                LivestockFieldNotice(hasEligibleLivestockSectors = true),
                livestockViewModel.livestockNotice.first { it != null },
            )

            val mixedField = noticeField("mixed", agriculture = true, livestock = true)
            val mixedSector = noticeSector("s-agri", mixedField.id, SectorClassification.AGRICULTURAL)
            val mixedViewModel = newViewModel(mixedField, FakeSectorRepository(listOf(mixedSector)))
            assertEquals(
                LivestockFieldNotice(hasEligibleLivestockSectors = false),
                mixedViewModel.livestockNotice.first { it != null },
            )
        }

    @Test
    fun hidesNoticeForNonLivestockField() =
        runTest(dispatcher) {
            val field = noticeField("agricultural", agriculture = true, livestock = false)
            val sector = noticeSector("s-agri", field.id, SectorClassification.AGRICULTURAL)
            val viewModel = newViewModel(field, FakeSectorRepository(listOf(sector)))
            val values = mutableListOf<LivestockFieldNotice?>()
            backgroundScope.launch { viewModel.livestockNotice.collect { values += it } }
            runCurrent()
            assertTrue(values.all { it == null })
        }

    @Test
    fun hidesNoticeWhileHistoryOrDismissalIsLoading() =
        runTest(dispatcher) {
            val field = noticeField("livestock", agriculture = false, livestock = true)
            val sector = noticeSector("s-livestock", field.id)
            val livestock =
                FakeNoticeLivestockRepository(initialHistory = false).apply {
                    historyGate = CompletableDeferred()
                }
            val dismissal =
                FakeLivestockNoticeDismissal().apply {
                    readGate = CompletableDeferred()
                }
            val viewModel =
                newViewModel(
                    field = field,
                    sectors = FakeSectorRepository(listOf(sector)),
                    livestockRepository = livestock,
                    dismissal = dismissal,
                )
            val values = mutableListOf<LivestockFieldNotice?>()
            backgroundScope.launch { viewModel.livestockNotice.collect { values += it } }
            runCurrent()
            assertTrue(values.all { it == null }, "notice must stay hidden while history loads")

            livestock.historyGate?.complete(Unit)
            runCurrent()
            assertTrue(values.all { it == null }, "notice must stay hidden while dismissal loads")

            dismissal.readGate?.complete(Unit)
            runCurrent()
            assertEquals(LivestockFieldNotice(hasEligibleLivestockSectors = true), values.last())
        }

    @Test
    fun wholeFieldLivestockNoticeReplacesSectorNoticeButDefersToPerimeter() =
        runTest(dispatcher) {
            val wholeField = noticeField("whole-field", agriculture = false, livestock = true)
            val wholeFieldViewModel = newViewModel(wholeField, FakeSectorRepository())
            assertEquals(
                LivestockFieldNotice(hasEligibleLivestockSectors = false, canUseWholeField = true),
                wholeFieldViewModel.livestockNotice.first { it != null },
            )
            assertNull(wholeFieldViewModel.sectorNotice.value.notice)

            val mixed = noticeField("mixed", agriculture = true, livestock = true)
            val mixedViewModel = newViewModel(mixed, FakeSectorRepository())
            assertEquals(
                FieldSectorNotice.OfferSectors(FieldClassification.MIXED),
                mixedViewModel.sectorNotice.first { it.notice != null }.notice,
            )
            assertNull(mixedViewModel.livestockNotice.value)

            val missingBoundary =
                noticeField("missing-boundary", agriculture = false, livestock = true, boundary = null)
            val boundaryViewModel = newViewModel(missingBoundary, FakeSectorRepository())
            val boundaryValues = mutableListOf<LivestockFieldNotice?>()
            backgroundScope.launch { boundaryViewModel.livestockNotice.collect { boundaryValues += it } }
            runCurrent()
            assertTrue(boundaryValues.all { it == null })
            assertEquals(
                FieldSectorNotice.NeedsPerimeter,
                boundaryViewModel.sectorNotice.first { it.notice != null }.notice,
            )
        }

    @Test
    fun legacyCallersWithoutLivestockRepositoryNeverSeeLivestockNotice() =
        runTest(dispatcher) {
            val field = noticeField("livestock", agriculture = false, livestock = true)
            val sector = noticeSector("s-livestock", field.id)
            val viewModel =
                FieldDetailViewModel(
                    fieldRepository = FakeFieldRepository(listOf(field)),
                    fieldId = field.id,
                    sectorRepository = FakeSectorRepository(listOf(sector)),
                    computeDispatcher = dispatcher,
                )
            val values = mutableListOf<LivestockFieldNotice?>()
            backgroundScope.launch { viewModel.livestockNotice.collect { values += it } }
            runCurrent()
            assertTrue(values.all { it == null })
        }

    @Test
    fun hidesNoticeWhenFieldAlreadyHasLivestockHistory() =
        runTest(dispatcher) {
            val field = noticeField("livestock", agriculture = false, livestock = true)
            val sector = noticeSector("s-livestock", field.id)
            val viewModel =
                newViewModel(
                    field = field,
                    sectors = FakeSectorRepository(listOf(sector)),
                    livestockRepository = FakeNoticeLivestockRepository(initialHistory = true),
                )
            val values = mutableListOf<LivestockFieldNotice?>()
            backgroundScope.launch { viewModel.livestockNotice.collect { values += it } }
            runCurrent()
            assertTrue(values.all { it == null })
        }

    @Test
    fun historyKeepsNoticeHiddenAfterStockDropsToZero() =
        runTest(dispatcher) {
            val field = noticeField("livestock", agriculture = false, livestock = true)
            val sector = noticeSector("s-livestock", field.id)
            val livestock = FakeNoticeLivestockRepository(initialHistory = false)
            livestock.stock.value =
                mapOf(
                    sector.id to
                        SectorLivestockStock(
                            sectorId = sector.id,
                            fieldId = field.id,
                            totals = mapOf(CattleCategory.COW to 4L),
                            knownCategories = setOf(CattleCategory.COW),
                            hasBaseline = true,
                        ),
                )
            val sectors = FakeSectorRepository(listOf(sector))
            val viewModel = newViewModel(field, sectors, livestockRepository = livestock)
            val values = mutableListOf<LivestockFieldNotice?>()
            backgroundScope.launch { viewModel.livestockNotice.collect { values += it } }
            runCurrent()
            assertEquals(LivestockFieldNotice(hasEligibleLivestockSectors = true), values.last())

            livestock.historyFlag.value = true
            runCurrent()
            assertNull(values.last())

            livestock.stock.value =
                mapOf(
                    sector.id to
                        SectorLivestockStock(
                            sectorId = sector.id,
                            fieldId = field.id,
                            totals = mapOf(CattleCategory.COW to 0L),
                            knownCategories = setOf(CattleCategory.COW),
                            hasBaseline = true,
                        ),
                )
            runCurrent()
            assertNull(values.last())

            val fresh = newViewModel(field, sectors, livestockRepository = livestock)
            val freshValues = mutableListOf<LivestockFieldNotice?>()
            backgroundScope.launch { fresh.livestockNotice.collect { freshValues += it } }
            runCurrent()
            assertTrue(freshValues.all { it == null })
        }

    @Test
    fun postponeHidesForCurrentVisitWithoutPersistingDismissal() =
        runTest(dispatcher) {
            val field = noticeField("livestock", agriculture = false, livestock = true)
            val sector = noticeSector("s-livestock", field.id)
            val fields = FakeFieldRepository(listOf(field))
            val sectors = FakeSectorRepository(listOf(sector))
            val livestock = FakeNoticeLivestockRepository()
            val dismissal = FakeLivestockNoticeDismissal()
            val viewModel =
                newViewModel(
                    field = field,
                    sectors = sectors,
                    fieldRepository = fields,
                    livestockRepository = livestock,
                    dismissal = dismissal,
                )
            assertEquals(
                LivestockFieldNotice(hasEligibleLivestockSectors = true),
                viewModel.livestockNotice.first { it != null },
            )

            viewModel.postponeLivestockNotice()
            runCurrent()
            assertNull(viewModel.livestockNotice.first { it == null })
            assertEquals(0, dismissal.dismissCalls)
            assertTrue(dismissal.dismissed.isEmpty())

            val revisited =
                newViewModel(
                    field = field,
                    sectors = sectors,
                    fieldRepository = fields,
                    livestockRepository = livestock,
                    dismissal = dismissal,
                )
            assertEquals(
                LivestockFieldNotice(hasEligibleLivestockSectors = true),
                revisited.livestockNotice.first { it != null },
            )
        }

    @Test
    fun dismissPersistsForFutureVisitsWithoutAffectingOtherFields() =
        runTest(dispatcher) {
            val field = noticeField("f1", agriculture = false, livestock = true)
            val sector = noticeSector("s-1", field.id)
            val other = noticeField("f2", agriculture = false, livestock = true)
            val otherSector = noticeSector("s-2", other.id)
            val fields = FakeFieldRepository(listOf(field, other))
            val sectors = FakeSectorRepository(listOf(sector, otherSector))
            val livestock = FakeNoticeLivestockRepository()
            val dismissal = FakeLivestockNoticeDismissal()
            val viewModel =
                newViewModel(
                    field = field,
                    sectors = sectors,
                    fieldRepository = fields,
                    livestockRepository = livestock,
                    dismissal = dismissal,
                )
            assertEquals(
                LivestockFieldNotice(hasEligibleLivestockSectors = true),
                viewModel.livestockNotice.first { it != null },
            )

            viewModel.dismissLivestockNotice()
            viewModel.dismissLivestockNotice()
            runCurrent()
            assertNull(viewModel.livestockNotice.first { it == null })
            assertFalse(viewModel.livestockNoticeDismissError.value)
            assertTrue(field.id.value in dismissal.dismissed)

            val afterRestart =
                newViewModel(
                    field = field,
                    sectors = sectors,
                    fieldRepository = fields,
                    livestockRepository = livestock,
                    dismissal = dismissal,
                )
            val restartValues = mutableListOf<LivestockFieldNotice?>()
            backgroundScope.launch { afterRestart.livestockNotice.collect { restartValues += it } }
            runCurrent()
            assertTrue(restartValues.all { it == null })

            val otherViewModel =
                newViewModel(
                    field = other,
                    sectors = sectors,
                    fieldRepository = fields,
                    livestockRepository = livestock,
                    dismissal = dismissal,
                )
            assertEquals(
                LivestockFieldNotice(hasEligibleLivestockSectors = true),
                otherViewModel.livestockNotice.first { it != null },
            )
        }

    @Test
    fun dismissFailureKeepsNoticeVisibleAndRetrySucceeds() =
        runTest(dispatcher) {
            val field = noticeField("livestock", agriculture = false, livestock = true)
            val sector = noticeSector("s-livestock", field.id)
            val dismissal = FakeLivestockNoticeDismissal(failDismiss = true)
            val viewModel =
                newViewModel(
                    field = field,
                    sectors = FakeSectorRepository(listOf(sector)),
                    dismissal = dismissal,
                )
            val values = mutableListOf<LivestockFieldNotice?>()
            backgroundScope.launch { viewModel.livestockNotice.collect { values += it } }
            runCurrent()
            assertEquals(LivestockFieldNotice(hasEligibleLivestockSectors = true), values.last())

            viewModel.dismissLivestockNotice()
            runCurrent()
            assertTrue(viewModel.livestockNoticeDismissError.value)
            assertEquals(LivestockFieldNotice(hasEligibleLivestockSectors = true), values.last())
            assertTrue(dismissal.dismissed.isEmpty())

            dismissal.failDismiss = false
            viewModel.dismissLivestockNotice()
            runCurrent()
            assertFalse(viewModel.livestockNoticeDismissError.value)
            assertNull(values.last())
            assertTrue(field.id.value in dismissal.dismissed)
        }

    @Test
    fun dismissWithoutStoreReportsErrorAndKeepsNoticeVisible() =
        runTest(dispatcher) {
            val field = noticeField("livestock", agriculture = false, livestock = true)
            val sector = noticeSector("s-livestock", field.id)
            val viewModel =
                newViewModel(
                    field = field,
                    sectors = FakeSectorRepository(listOf(sector)),
                    dismissal = null,
                )
            val values = mutableListOf<LivestockFieldNotice?>()
            backgroundScope.launch { viewModel.livestockNotice.collect { values += it } }
            runCurrent()
            assertEquals(LivestockFieldNotice(hasEligibleLivestockSectors = true), values.last())

            viewModel.dismissLivestockNotice()
            runCurrent()
            assertTrue(viewModel.livestockNoticeDismissError.value)
            assertEquals(LivestockFieldNotice(hasEligibleLivestockSectors = true), values.last())
        }

    @Test
    fun cancellationIsNotTreatedAsGenericDismissFailure() =
        runTest(dispatcher) {
            val field = noticeField("livestock", agriculture = false, livestock = true)
            val sector = noticeSector("s-livestock", field.id)
            val sectors = FakeSectorRepository(listOf(sector))
            val cancelledRead =
                FakeLivestockNoticeDismissal().apply {
                    readFailure = CancellationException("cancelled read")
                }
            val readViewModel =
                newViewModel(
                    field = field,
                    sectors = sectors,
                    dismissal = cancelledRead,
                )
            val readValues = mutableListOf<LivestockFieldNotice?>()
            backgroundScope.launch { readViewModel.livestockNotice.collect { readValues += it } }
            runCurrent()
            assertTrue(readValues.all { it == null })
            assertFalse(readViewModel.livestockNoticeDismissError.value)

            val cancelledDismiss =
                FakeLivestockNoticeDismissal().apply {
                    dismissFailure = CancellationException("cancelled write")
                }
            val dismissViewModel =
                newViewModel(
                    field = field,
                    sectors = sectors,
                    dismissal = cancelledDismiss,
                )
            assertEquals(
                LivestockFieldNotice(hasEligibleLivestockSectors = true),
                dismissViewModel.livestockNotice.first { it != null },
            )
            dismissViewModel.dismissLivestockNotice()
            runCurrent()
            assertFalse(dismissViewModel.livestockNoticeDismissError.value)
            assertTrue(cancelledDismiss.dismissed.isEmpty())
            assertEquals(
                LivestockFieldNotice(hasEligibleLivestockSectors = true),
                dismissViewModel.livestockNotice.first(),
            )
        }

    @Test
    fun readFailureKeepsNoticeHiddenAndReportsError() =
        runTest(dispatcher) {
            val field = noticeField("livestock", agriculture = false, livestock = true)
            val sector = noticeSector("s-livestock", field.id)
            val dismissal =
                FakeLivestockNoticeDismissal().apply {
                    readFailure = IllegalStateException("preferences unavailable")
                }
            val viewModel =
                newViewModel(
                    field = field,
                    sectors = FakeSectorRepository(listOf(sector)),
                    dismissal = dismissal,
                )
            val values = mutableListOf<LivestockFieldNotice?>()
            backgroundScope.launch { viewModel.livestockNotice.collect { values += it } }
            runCurrent()
            assertTrue(values.all { it == null })
            assertTrue(viewModel.livestockNoticeDismissError.value)
        }

    @Test
    fun startLivestockRegistrationOnlyUsesRegistrationWhenEligibleAndWired() {
        var registered = 0
        var added = 0
        startLivestockRegistration(
            notice = LivestockFieldNotice(hasEligibleLivestockSectors = true),
            onRegisterLivestock = { registered += 1 },
            onAddSector = { added += 1 },
        )
        assertEquals(1, registered)
        assertEquals(0, added)

        startLivestockRegistration(
            notice = LivestockFieldNotice(hasEligibleLivestockSectors = true),
            onRegisterLivestock = null,
            onAddSector = { added += 1 },
        )
        assertEquals(1, registered)
        assertEquals(1, added)

        startLivestockRegistration(
            notice = LivestockFieldNotice(hasEligibleLivestockSectors = false),
            onRegisterLivestock = { registered += 1 },
            onAddSector = { added += 1 },
        )
        assertEquals(1, registered)
        assertEquals(2, added)

        startLivestockRegistration(
            notice = LivestockFieldNotice(hasEligibleLivestockSectors = false, canUseWholeField = true),
            onRegisterLivestock = { registered += 1 },
            onAddSector = { added += 1 },
        )
        assertEquals(2, registered)
        assertEquals(2, added)

        startLivestockRegistration(
            notice = LivestockFieldNotice(hasEligibleLivestockSectors = false, canUseWholeField = true),
            onRegisterLivestock = null,
            onAddSector = { added += 1 },
        )
        assertEquals(2, registered)
        assertEquals(2, added)
    }

    private fun newViewModel(
        field: Field,
        sectors: FakeSectorRepository,
        fieldRepository: FakeFieldRepository = FakeFieldRepository(listOf(field)),
        livestockRepository: LivestockRepository? = FakeNoticeLivestockRepository(),
        dismissal: LivestockNoticeDismissal? = FakeLivestockNoticeDismissal(),
    ): FieldDetailViewModel =
        FieldDetailViewModel(
            fieldRepository = fieldRepository,
            fieldId = field.id,
            sectorRepository = sectors,
            computeDispatcher = dispatcher,
            livestockRepository = livestockRepository,
            livestockNoticeDismissal = dismissal,
        )
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LivestockFieldNoticeUiTest {
    @Test
    fun cardRendersExactExistingCopyAndInvokesEachActionOnce() {
        var primaryCalls = 0
        var laterCalls = 0
        var dismissCalls = 0
        val host =
            FieldNoticeHost {
                LivestockFieldNoticeCard(
                    notice = LivestockFieldNotice(hasEligibleLivestockSectors = true),
                    dismissError = false,
                    onPrimary = { primaryCalls += 1 },
                    onLater = { laterCalls += 1 },
                    onDismissForever = { dismissCalls += 1 },
                )
            }
        assertNotNull(host.nodeWithText("Registrá el ganado de tu campo"))
        assertNotNull(host.nodeWithText(host.string(R.string.livestock_notice_body)))
        assertNotNull(host.nodeWithText("Registrar ganado"))
        assertNotNull(host.nodeWithText("Más tarde"))
        assertNotNull(host.nodeWithText("No mostrar más"))
        assertNull(host.nodeWithText("No pudimos guardar tu elección. Volvé a intentar."))

        host.click(assertNotNull(host.clickableNodeWithText("Registrar ganado")))
        host.click(assertNotNull(host.clickableNodeWithText("Más tarde")))
        host.click(assertNotNull(host.clickableNodeWithText("No mostrar más")))
        assertEquals(1, primaryCalls)
        assertEquals(1, laterCalls)
        assertEquals(1, dismissCalls)
    }

    @Test
    fun cardShowsDismissErrorWithLiveRegionAndExplainsMissingSectors() {
        val host =
            FieldNoticeHost {
                LivestockFieldNoticeCard(
                    notice = LivestockFieldNotice(hasEligibleLivestockSectors = false),
                    dismissError = true,
                    onPrimary = {},
                    onLater = {},
                    onDismissForever = {},
                )
            }
        val error = assertNotNull(host.nodeWithText("No pudimos guardar tu elección. Volvé a intentar."))
        assertEquals(LiveRegionMode.Polite, error.config.getOrNull(SemanticsProperties.LiveRegion))
        assertNotNull(host.nodeWithText(host.string(R.string.livestock_notice_body_no_sectors)))
    }

    @Test
    fun wholeFieldCardExplainsWholeFieldWithoutAskingToDelimitSectors() {
        val host =
            FieldNoticeHost {
                LivestockFieldNoticeCard(
                    notice = LivestockFieldNotice(hasEligibleLivestockSectors = false, canUseWholeField = true),
                    dismissError = false,
                    onPrimary = {},
                    onLater = {},
                    onDismissForever = {},
                )
            }
        assertNotNull(host.nodeWithText(host.string(R.string.livestock_notice_body_whole_field)))
        assertNull(host.nodeWithText(host.string(R.string.livestock_notice_body_no_sectors)))
        assertNotNull(host.nodeWithText("Más tarde"))
        assertNotNull(host.nodeWithText("No mostrar más"))
    }

    @Test
    fun cardActionsMeetTouchTargetsAndStaySeparatedAtDoubleFontScale() {
        for (fontScale in listOf(1f, 2f)) {
            val host =
                FieldNoticeHost(fontScale) {
                    LivestockFieldNoticeCard(
                        notice = LivestockFieldNotice(hasEligibleLivestockSectors = true),
                        dismissError = true,
                        onPrimary = {},
                        onLater = {},
                        onDismissForever = {},
                    )
                }
            val primary = assertNotNull(host.clickableNodeWithText("Registrar ganado"))
            val later = assertNotNull(host.clickableNodeWithText("Más tarde"))
            val dismiss = assertNotNull(host.clickableNodeWithText("No mostrar más"))
            val buttons = listOf(primary, later, dismiss)
            buttons.forEach { button ->
                assertTrue(button.boundsInRoot.height >= 48f, "height ${button.boundsInRoot.height} at $fontScale")
            }
            assertTrue(primary.boundsInRoot.height >= 56f, "primary height ${primary.boundsInRoot.height} at $fontScale")
            for (first in buttons.indices) {
                for (second in first + 1 until buttons.size) {
                    assertFalse(
                        overlaps(buttons[first], buttons[second]),
                        "actions $first and $second overlap at $fontScale",
                    )
                }
            }
            assertNotNull(host.nodeWithText("No pudimos guardar tu elección. Volvé a intentar."))
        }
    }

    @Test
    fun inlineSlotNeverShowsSectorAndLivestockNoticesTogether() {
        val both =
            FieldNoticeHost {
                FieldInlineNoticeSlot(
                    sectorNotice = FieldSectorNoticeState(FieldSectorNotice.OfferSectors(FieldClassification.MIXED)),
                    sectorActions = FieldSectorNoticeActions({}, {}, {}, {}),
                    livestockNotice = LivestockFieldNotice(hasEligibleLivestockSectors = true),
                    livestockDismissError = false,
                    onLivestockPrimary = {},
                    onLivestockLater = {},
                    onLivestockDismissForever = {},
                )
            }
        assertNotNull(both.nodeWithText(both.string(R.string.sector_notice_offer_title)))
        assertNull(both.nodeWithText("Registrá el ganado de tu campo"))

        var primaryNotice: LivestockFieldNotice? = null
        var laterCalls = 0
        var dismissCalls = 0
        val livestockOnly =
            FieldNoticeHost {
                FieldInlineNoticeSlot(
                    sectorNotice = FieldSectorNoticeState(),
                    sectorActions = FieldSectorNoticeActions({}, {}, {}, {}),
                    livestockNotice = LivestockFieldNotice(hasEligibleLivestockSectors = true),
                    livestockDismissError = false,
                    onLivestockPrimary = { primaryNotice = it },
                    onLivestockLater = { laterCalls += 1 },
                    onLivestockDismissForever = { dismissCalls += 1 },
                )
            }
        assertNotNull(livestockOnly.nodeWithText("Registrá el ganado de tu campo"))
        assertNull(livestockOnly.nodeWithText(livestockOnly.string(R.string.sector_notice_offer_title)))
        livestockOnly.click(assertNotNull(livestockOnly.clickableNodeWithText("Registrar ganado")))
        livestockOnly.click(assertNotNull(livestockOnly.clickableNodeWithText("Más tarde")))
        livestockOnly.click(assertNotNull(livestockOnly.clickableNodeWithText("No mostrar más")))
        assertEquals(LivestockFieldNotice(hasEligibleLivestockSectors = true), primaryNotice)
        assertEquals(1, laterCalls)
        assertEquals(1, dismissCalls)

        val empty =
            FieldNoticeHost {
                FieldInlineNoticeSlot(
                    sectorNotice = FieldSectorNoticeState(),
                    sectorActions = FieldSectorNoticeActions({}, {}, {}, {}),
                    livestockNotice = null,
                    livestockDismissError = false,
                    onLivestockPrimary = {},
                    onLivestockLater = {},
                    onLivestockDismissForever = {},
                )
            }
        assertNull(empty.nodeWithText("Registrá el ganado de tu campo"))
        assertNull(empty.nodeWithText(empty.string(R.string.sector_notice_offer_title)))
    }

    private fun overlaps(
        first: SemanticsNode,
        second: SemanticsNode,
    ): Boolean {
        val a = first.boundsInRoot
        val b = second.boundsInRoot
        return a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom
    }
}

private const val TEST_DENSITY = 1f
private const val HOST_WIDTH = 1080
private const val HOST_HEIGHT = 20000
private const val FRAME_MILLIS = 16L
private val TEST_AT: Instant = Instant.parse("2026-12-30T12:00:00Z")
private val TEST_RING =
    listOf(
        GeoPoint(-37.82, -58.28),
        GeoPoint(-37.82, -58.27),
        GeoPoint(-37.81, -58.27),
        GeoPoint(-37.81, -58.28),
    )
private val TEST_BOUNDARY: FieldBoundary = requireNotNull(FieldBoundary.create(TEST_RING))

private fun noticeField(
    id: String,
    agriculture: Boolean,
    livestock: Boolean,
    boundary: FieldBoundary? = TEST_BOUNDARY,
): Field =
    Field.create(
        id = requireNotNull(FieldId.parse(id)),
        values =
            FieldValues(
                name = requireNotNull(FieldName.parse("La Esperanza")),
                area = requireNotNull(Hectares.parse("90")),
                activities = requireNotNull(FieldActivities.of(agriculture, livestock)),
            ),
        at = TEST_AT,
        boundary = boundary,
    )

private fun noticeSector(
    id: String,
    fieldId: FieldId,
    classification: SectorClassification = SectorClassification.LIVESTOCK,
): FieldSector =
    FieldSector(
        id = requireNotNull(SectorId.parse(id)),
        fieldId = fieldId,
        classification = classification,
        name = null,
        geometry = requireNotNull(SectorGeometry.create(listOf(SectorPolygon(TEST_RING)))),
        createdAt = TEST_AT,
        modifiedAt = TEST_AT,
    )

private class FakeNoticeLivestockRepository(
    initialHistory: Boolean = false,
) : LivestockRepository {
    val historyFlag = MutableStateFlow(initialHistory)
    val stock = MutableStateFlow<Map<SectorId, SectorLivestockStock>>(emptyMap())
    var historyGate: CompletableDeferred<Unit>? = null

    override fun hasAnyHistory(fieldId: FieldId): Flow<Boolean> =
        flow {
            historyGate?.await()
            emitAll(historyFlag)
        }

    override fun sectorStock(): Flow<Map<SectorId, SectorLivestockStock>> = stock

    override fun history(
        filter: LivestockHistoryFilter,
        limit: Int,
    ): Flow<List<LivestockOperation>> = flowOf(emptyList())

    override fun dailyDeltas(
        sectorId: SectorId?,
        fieldId: FieldId?,
        category: CattleCategory?,
        toInclusive: LocalDate,
    ): Flow<List<DailyLivestockDelta>> = flowOf(emptyList())

    override suspend fun record(command: LivestockCommand): LivestockWriteResult = error("Not used in livestock notice tests")
}

private class FakeLivestockNoticeDismissal(
    val dismissed: MutableSet<String> = mutableSetOf(),
    var failDismiss: Boolean = false,
    var readFailure: Exception? = null,
    var dismissFailure: Exception? = null,
) : LivestockNoticeDismissal {
    var readGate: CompletableDeferred<Unit>? = null

    var dismissCalls: Int = 0
        private set

    override suspend fun isDismissed(fieldId: FieldId): Boolean {
        readGate?.await()
        readFailure?.let { throw it }
        return fieldId.value in dismissed
    }

    override suspend fun dismiss(fieldId: FieldId): Boolean {
        dismissCalls += 1
        dismissFailure?.let { throw it }
        if (failDismiss) return false
        dismissed.add(fieldId.value)
        return true
    }
}

private class FieldNoticeHost(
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
                View.MeasureSpec.makeMeasureSpec(HOST_WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(HOST_HEIGHT, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, HOST_WIDTH, HOST_HEIGHT)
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
