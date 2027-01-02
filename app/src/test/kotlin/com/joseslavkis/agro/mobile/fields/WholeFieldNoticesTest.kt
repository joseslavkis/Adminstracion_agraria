package com.joseslavkis.agro.mobile.fields

import android.annotation.SuppressLint
import android.content.Context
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
import com.joseslavkis.agro.mobile.livestock.SharedPreferencesLivestockNoticeStore
import com.joseslavkis.agro.mobile.livestock.SharedPreferencesLivestockWelcomeStore
import com.joseslavkis.agro.mobile.livestock.shouldShowLivestockWelcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WholeFieldNoticesTest {
    private val dispatcher = StandardTestDispatcher()
    private val at = Instant.parse("2026-12-30T12:00:00Z")
    private val ring =
        listOf(
            GeoPoint(-37.82, -58.28),
            GeoPoint(-37.82, -58.27),
            GeoPoint(-37.81, -58.27),
            GeoPoint(-37.81, -58.28),
        )
    private val boundary = requireNotNull(FieldBoundary.create(ring))
    private val wholeFieldNotice = LivestockFieldNotice(hasEligibleLivestockSectors = false, canUseWholeField = true)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun wholeFieldNoticeHidesSectorNoticeAndPreservesVisitAndDurableDismissal() =
        runTest(dispatcher) {
            val field = field("field-1")
            val other = field("field-2")
            val fields = FakeFieldRepository(listOf(field, other))
            val sectors = FakeSectorRepository()
            val livestockDismissal = RecordingLivestockDismissal()
            val sectorDismissal = RecordingSectorDismissal()
            val viewModel = newViewModel(field, fields, sectors, sectorDismissal, livestockDismissal)
            assertEquals(wholeFieldNotice, viewModel.livestockNotice.first { it != null })
            assertNull(viewModel.sectorNotice.value.notice)

            viewModel.postponeLivestockNotice()
            assertNull(viewModel.livestockNotice.first { it == null })
            assertEquals(0, livestockDismissal.dismissCalls)
            val revisited = newViewModel(field, fields, sectors, sectorDismissal, livestockDismissal)
            assertEquals(wholeFieldNotice, revisited.livestockNotice.first { it != null })

            revisited.dismissLivestockNotice()
            assertNull(revisited.livestockNotice.first { it == null })
            assertEquals(1, livestockDismissal.dismissCalls)
            assertTrue(field.id.value in livestockDismissal.dismissed)
            assertTrue(sectorDismissal.dismissed.isEmpty())

            val afterRestart = newViewModel(field, fields, sectors, sectorDismissal, livestockDismissal)
            val restartValues = mutableListOf<LivestockFieldNotice?>()
            backgroundScope.launch { afterRestart.livestockNotice.collect { restartValues += it } }
            runCurrent()
            assertTrue(restartValues.all { it == null })

            val otherViewModel = newViewModel(other, fields, sectors, sectorDismissal, livestockDismissal)
            assertEquals(wholeFieldNotice, otherViewModel.livestockNotice.first { it != null })
        }

    @Test
    fun mixedAndAgriculturalFieldsKeepCurrentNoticeBehavior() =
        runTest(dispatcher) {
            val mixed = field("mixed", agriculture = true, livestock = true)
            val mixedViewModel =
                newViewModel(
                    mixed,
                    FakeFieldRepository(listOf(mixed)),
                    FakeSectorRepository(),
                    RecordingSectorDismissal(),
                    RecordingLivestockDismissal(),
                )
            assertEquals(
                FieldSectorNotice.OfferSectors(FieldClassification.MIXED),
                mixedViewModel.sectorNotice.first { it.notice != null }.notice,
            )
            val mixedLivestockValues = mutableListOf<LivestockFieldNotice?>()
            backgroundScope.launch { mixedViewModel.livestockNotice.collect { mixedLivestockValues += it } }
            runCurrent()
            assertTrue(mixedLivestockValues.all { it == null })

            val agricultural = field("agricultural", agriculture = true, livestock = false)
            val agriculturalViewModel =
                newViewModel(
                    agricultural,
                    FakeFieldRepository(listOf(agricultural)),
                    FakeSectorRepository(),
                    RecordingSectorDismissal(),
                    RecordingLivestockDismissal(),
                )
            assertEquals(
                FieldSectorNotice.OfferSectors(FieldClassification.AGRICULTURAL),
                agriculturalViewModel.sectorNotice.first { it.notice != null }.notice,
            )
            assertNull(agriculturalViewModel.livestockNotice.first())
        }

    @Test
    fun livestocksFieldWithActiveSectorKeepsExistingLivestockNotice() =
        runTest(dispatcher) {
            val field = field("livestock")
            val sectors = FakeSectorRepository(listOf(sector("s1", field.id)))
            val viewModel =
                newViewModel(
                    field,
                    FakeFieldRepository(listOf(field)),
                    sectors,
                    RecordingSectorDismissal(),
                    RecordingLivestockDismissal(),
                )
            assertEquals(
                LivestockFieldNotice(hasEligibleLivestockSectors = true),
                viewModel.livestockNotice.first { it != null },
            )
            assertNull(viewModel.sectorNotice.value.notice)
        }

    private fun newViewModel(
        field: Field,
        fields: FakeFieldRepository,
        sectors: FakeSectorRepository,
        sectorDismissal: SectorNoticeDismissal,
        livestockDismissal: LivestockNoticeDismissal,
    ): FieldDetailViewModel =
        FieldDetailViewModel(
            fieldRepository = fields,
            fieldId = field.id,
            sectorRepository = sectors,
            computeDispatcher = dispatcher,
            noticeDismissal = sectorDismissal,
            livestockRepository = NoHistoryLivestockRepository(),
            livestockNoticeDismissal = livestockDismissal,
        )

    private fun field(
        id: String,
        agriculture: Boolean = false,
        livestock: Boolean = true,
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
            boundary = boundary,
        )

    private fun sector(
        id: String,
        fieldId: FieldId,
    ): FieldSector =
        FieldSector(
            id = requireNotNull(SectorId.parse(id)),
            fieldId = fieldId,
            classification = SectorClassification.LIVESTOCK,
            name = null,
            geometry = requireNotNull(SectorGeometry.create(listOf(SectorPolygon(ring)))),
            createdAt = at,
            modifiedAt = at,
        )
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WholeFieldNoticePreferencesTest {
    private val app: Context
        get() = RuntimeEnvironment.getApplication()

    @BeforeTest
    @SuppressLint("ApplySharedPref")
    fun clearDiscoveryPreferences() {
        app
            .getSharedPreferences("feature_discovery", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    @SuppressLint("ApplySharedPref")
    fun wholeFieldNoticesReuseStoredKeysAndKeepAcknowledgedWelcome() =
        runTest {
            val preferences = app.getSharedPreferences("feature_discovery", Context.MODE_PRIVATE)
            preferences
                .edit()
                .putBoolean("livestock_bovine_v1", true)
                .putStringSet("sector_notice_dismissed_fields", setOf("other-field"))
                .putInt("unrelated_key", 7)
                .commit()
            val sectorStore = FieldNoticePreferences(app)
            val livestockStore = SharedPreferencesLivestockNoticeStore(app)
            assertTrue(sectorStore.dismiss(requireNotNull(FieldId.parse("sector-field"))))
            assertTrue(livestockStore.dismiss(requireNotNull(FieldId.parse("livestock-field"))))
            assertTrue(SharedPreferencesLivestockWelcomeStore(app).isAcknowledged())
            assertFalse(shouldShowLivestockWelcome(true, isHomeRoute = true, priorityNoticeVisible = false))
            assertEquals(
                setOf("other-field", "sector-field"),
                preferences.getStringSet("sector_notice_dismissed_fields", emptySet()),
            )
            assertEquals(
                setOf("livestock-field"),
                preferences.getStringSet("livestock_notice_dismissed_fields", emptySet()),
            )
            assertTrue(preferences.getBoolean("livestock_bovine_v1", false))
            assertEquals(7, preferences.getInt("unrelated_key", 0))
        }
}

private class RecordingSectorDismissal(
    val dismissed: MutableSet<String> = mutableSetOf(),
) : SectorNoticeDismissal {
    override suspend fun isDismissed(fieldId: FieldId): Boolean = fieldId.value in dismissed

    override suspend fun dismiss(fieldId: FieldId): Boolean {
        dismissed.add(fieldId.value)
        return true
    }
}

private class RecordingLivestockDismissal(
    val dismissed: MutableSet<String> = mutableSetOf(),
) : LivestockNoticeDismissal {
    var dismissCalls: Int = 0
        private set

    override suspend fun isDismissed(fieldId: FieldId): Boolean = fieldId.value in dismissed

    override suspend fun dismiss(fieldId: FieldId): Boolean {
        dismissCalls += 1
        dismissed.add(fieldId.value)
        return true
    }
}

private class NoHistoryLivestockRepository : LivestockRepository {
    override fun sectorStock(): Flow<Map<SectorId, SectorLivestockStock>> = flowOf(emptyMap())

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

    override fun hasAnyHistory(fieldId: FieldId): Flow<Boolean> = flowOf(false)

    override suspend fun record(command: LivestockCommand): LivestockWriteResult = error("Not used in notice tests")
}
