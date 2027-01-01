@file:Suppress("MaxLineLength")

package com.joseslavkis.agro.mobile.livestock.history

import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockHistoryFilter
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockOperation
import com.joseslavkis.agro.mobile.fields.FakeFieldRepository
import com.joseslavkis.agro.mobile.fields.FakeSectorRepository
import com.joseslavkis.agro.mobile.fields.testField
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.io.IOException
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LivestockHistoryViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val fields =
        listOf(
            testField("f1", "Campo Norte", "100", agriculture = false, livestock = true),
            testField("f2", "Campo Sur", "50", agriculture = false, livestock = true),
        )
    private val sectors =
        listOf(
            testSector("a1", "f1", "Lote 1"),
            testSector("a2", "f1", "Lote 2"),
            testSector("b1", "f2", "Lote 3"),
        )

    private fun TestScope.start(viewModel: LivestockHistoryViewModel) {
        backgroundScope.launch { viewModel.uiState.collect() }
        runCurrent()
    }

    private fun viewModel(
        repository: FakeLivestockRepository,
        scope: LivestockHistoryScope = LivestockHistoryScope.Global,
        fieldRepository: FakeFieldRepository = FakeFieldRepository(fields),
        sectorRepository: FakeSectorRepository = FakeSectorRepository(sectors),
        today: () -> LocalDate = { TEST_TODAY },
    ): LivestockHistoryViewModel =
        LivestockHistoryViewModel(
            livestockRepository = repository,
            fieldRepository = fieldRepository,
            sectorRepository = sectorRepository,
            scope = scope,
            today = today,
            computeDispatcher = dispatcher,
        )

    @Test
    fun `initial load exposes loading then resolved history and labels`() =
        runTest(dispatcher) {
            val repository =
                FakeLivestockRepository(
                    listOf(
                        operation("op1", LivestockMovementType.ADDITION, listOf(entry("f1", "a1", CattleCategory.COW, 2))),
                    ),
                )
            repository.gate = CompletableDeferred()
            val viewModel = viewModel(repository)
            assertEquals(true, viewModel.uiState.value.isLoading)
            assertTrue(
                viewModel.uiState.value.operations
                    .isEmpty(),
            )

            start(viewModel)
            assertTrue(viewModel.uiState.value.isLoading)
            repository.gate?.complete(Unit)
            runCurrent()

            val state = viewModel.uiState.value
            assertFalse(state.isLoading)
            assertEquals(1, state.operations.size)
            assertEquals("Incorporación", state.operations.single().title)
            assertEquals(mapOf(fieldIdOf("f1") to "Campo Norte", fieldIdOf("f2") to "Campo Sur"), state.names.fieldNames)
            assertEquals(
                mapOf(
                    sectorIdOf("a1") to "Lote 1",
                    sectorIdOf("a2") to "Lote 2",
                    sectorIdOf("b1") to "Lote 3",
                ),
                state.names.sectorNames,
            )
            assertEquals(listOf(sectorIdOf("a1"), sectorIdOf("a2")), state.names.sectorsByField[fieldIdOf("f1")])
            assertEquals(HistoryFilters(), state.filters)
            assertEquals(50, viewModel.limit.value)
            assertFalse(state.canLoadMore)
            assertFalse(state.loadFailed)
            assertEquals(LivestockHistoryScope.Global, state.scope)
        }

    @Test
    fun `sector scope shows a transfer once from both ends with its own filter`() =
        runTest(dispatcher) {
            val transfer =
                operation(
                    "op-transfer",
                    LivestockMovementType.TRANSFER,
                    listOf(
                        entry("f1", "a1", CattleCategory.COW, -3),
                        entry("f2", "b1", CattleCategory.COW, 3),
                    ),
                )
            val additionA =
                operation("op-a", LivestockMovementType.ADDITION, listOf(entry("f1", "a1", CattleCategory.COW, 1)))
            val additionB =
                operation("op-b", LivestockMovementType.ADDITION, listOf(entry("f2", "b1", CattleCategory.COW, 1)))

            val originRepository = FakeLivestockRepository(listOf(transfer, additionA, additionB))
            val originViewModel = viewModel(originRepository, LivestockHistoryScope.SectorScope(sectorIdOf("a1")))
            start(originViewModel)
            assertEquals(LivestockHistoryFilter(sectorId = sectorIdOf("a1")), originRepository.requests.last().filter)
            val originCards = originViewModel.uiState.value.operations
            assertEquals(listOf("op-transfer", "op-a"), originCards.map { it.id.value })
            val originTransfer = originCards.single { it.id.value == "op-transfer" }
            assertEquals("Salen 3 cabezas", originTransfer.direction)
            assertEquals("Campo Norte · Lote 1 → Campo Sur · Lote 3", originTransfer.location)
            assertEquals(listOf("3 vacas"), originTransfer.quantities)

            val destinationRepository = FakeLivestockRepository(listOf(transfer, additionA, additionB))
            val destinationViewModel = viewModel(destinationRepository, LivestockHistoryScope.SectorScope(sectorIdOf("b1")))
            start(destinationViewModel)
            assertEquals(
                LivestockHistoryFilter(sectorId = sectorIdOf("b1")),
                destinationRepository.requests.last().filter,
            )
            val destinationCards = destinationViewModel.uiState.value.operations
            assertEquals(listOf("op-transfer", "op-b"), destinationCards.map { it.id.value })
            assertEquals("Entran 3 cabezas", destinationCards.single { it.id.value == "op-transfer" }.direction)
            assertEquals(1, destinationCards.count { it.id.value == "op-transfer" })
        }

    @Test
    fun `field scope filters by field and keeps same field transfer with net zero`() =
        runTest(dispatcher) {
            val sameFieldTransfer =
                operation(
                    "op-move",
                    LivestockMovementType.TRANSFER,
                    listOf(
                        entry("f1", "a1", CattleCategory.COW, -2),
                        entry("f1", "a2", CattleCategory.COW, 2),
                    ),
                )
            val otherField =
                operation("op-other", LivestockMovementType.ADDITION, listOf(entry("f2", "b1", CattleCategory.COW, 1)))
            val repository = FakeLivestockRepository(listOf(sameFieldTransfer, otherField))
            val viewModel = viewModel(repository, LivestockHistoryScope.FieldScope(fieldIdOf("f1")))
            start(viewModel)

            assertEquals(LivestockHistoryFilter(fieldId = fieldIdOf("f1")), repository.requests.last().filter)
            val cards = viewModel.uiState.value.operations
            assertEquals(listOf("op-move"), cards.map { it.id.value })
            assertEquals("Sin cambios en el campo", cards.single().direction)
            assertEquals("Campo Norte · Lote 1 → Campo Norte · Lote 2", cards.single().location)
        }

    @Test
    fun `global scope shows a transfer once with both endpoints and no direction`() =
        runTest(dispatcher) {
            val transfer =
                operation(
                    "op-transfer",
                    LivestockMovementType.TRANSFER,
                    listOf(
                        entry("f1", "a1", CattleCategory.COW, -2),
                        entry("f2", "b1", CattleCategory.COW, 2),
                    ),
                )
            val repository = FakeLivestockRepository(listOf(transfer))
            val viewModel = viewModel(repository)
            start(viewModel)

            assertEquals(LivestockHistoryFilter(), repository.requests.last().filter)
            val cards = viewModel.uiState.value.operations
            assertEquals(1, cards.size)
            assertEquals("Campo Norte · Lote 1 → Campo Sur · Lote 3", cards.single().location)
            assertNull(cards.single().direction)
            assertEquals(listOf("2 vacas"), cards.single().quantities)
        }

    @Test
    @Suppress("LongMethod")
    fun `category and period filters map to the filter and clear resets them`() =
        runTest(dispatcher) {
            val recent = operation("op-recent", LivestockMovementType.ADDITION, listOf(entry("f1", "a1", CattleCategory.COW, 1)))
            val old =
                operation(
                    "op-old",
                    LivestockMovementType.ADDITION,
                    listOf(entry("f1", "a1", CattleCategory.HEIFER, 1)),
                    effectiveOn = TEST_TODAY.minusDays(40),
                )
            val repository = FakeLivestockRepository(listOf(recent, old))
            val viewModel = viewModel(repository)
            start(viewModel)
            assertEquals(
                listOf("op-recent", "op-old"),
                viewModel.uiState.value.operations
                    .map { it.id.value },
            )

            viewModel.selectCategory(CattleCategory.COW)
            runCurrent()
            assertEquals(
                LivestockHistoryFilter(category = CattleCategory.COW),
                repository.requests.last().filter,
            )
            assertEquals(
                listOf("op-recent"),
                viewModel.uiState.value.operations
                    .map { it.id.value },
            )
            assertEquals(1, viewModel.uiState.value.filters.activeCount)

            viewModel.selectPeriod(HistoryPeriod.LAST_30_DAYS)
            runCurrent()
            assertEquals(
                LivestockHistoryFilter(
                    category = CattleCategory.COW,
                    fromInclusive = LocalDate.of(2026, 12, 1),
                    toInclusive = TEST_TODAY,
                ),
                repository.requests.last().filter,
            )
            assertEquals(2, viewModel.uiState.value.filters.activeCount)

            viewModel.selectCategory(null)
            runCurrent()
            assertEquals(
                listOf("op-recent"),
                viewModel.uiState.value.operations
                    .map { it.id.value },
            )

            viewModel.selectPeriod(HistoryPeriod.LAST_90_DAYS)
            runCurrent()
            assertEquals(
                listOf("op-recent", "op-old"),
                viewModel.uiState.value.operations
                    .map { it.id.value },
            )

            viewModel.clearFilters()
            runCurrent()
            assertEquals(LivestockHistoryFilter(), repository.requests.last().filter)
            assertEquals(HistoryFilters(), viewModel.uiState.value.filters)
            assertEquals(0, viewModel.uiState.value.filters.activeCount)
        }

    @Test
    @Suppress("LongMethod")
    fun `location filters respect scope and never combine sector with field`() =
        runTest(dispatcher) {
            val opA1 = operation("op-a1", LivestockMovementType.ADDITION, listOf(entry("f1", "a1", CattleCategory.COW, 1)))
            val opA2 = operation("op-a2", LivestockMovementType.ADDITION, listOf(entry("f1", "a2", CattleCategory.COW, 1)))
            val opB1 = operation("op-b1", LivestockMovementType.ADDITION, listOf(entry("f2", "b1", CattleCategory.COW, 1)))

            val globalRepository = FakeLivestockRepository(listOf(opA1, opA2, opB1))
            val globalViewModel = viewModel(globalRepository)
            start(globalViewModel)

            globalViewModel.selectFieldFilter(fieldIdOf("f1"))
            runCurrent()
            assertEquals(
                LivestockHistoryFilter(fieldId = fieldIdOf("f1")),
                globalRepository.requests.last().filter,
            )
            assertNull(
                globalRepository.requests
                    .last()
                    .filter.sectorId,
            )
            assertEquals(
                listOf("op-a1", "op-a2"),
                globalViewModel.uiState.value.operations
                    .map { it.id.value },
            )

            val requestsAfterField = globalRepository.requests.size
            globalViewModel.selectSectorFilter(sectorIdOf("a2"))
            runCurrent()
            assertEquals(requestsAfterField, globalRepository.requests.size)
            assertNull(globalViewModel.uiState.value.filters.sectorId)

            val fieldRepository = FakeLivestockRepository(listOf(opA1, opA2, opB1))
            val fieldViewModel = viewModel(fieldRepository, LivestockHistoryScope.FieldScope(fieldIdOf("f1")))
            start(fieldViewModel)

            fieldViewModel.selectSectorFilter(sectorIdOf("a2"))
            runCurrent()
            assertEquals(
                LivestockHistoryFilter(sectorId = sectorIdOf("a2")),
                fieldRepository.requests.last().filter,
            )
            assertNull(
                fieldRepository.requests
                    .last()
                    .filter.fieldId,
            )
            assertEquals(
                listOf("op-a2"),
                fieldViewModel.uiState.value.operations
                    .map { it.id.value },
            )
            assertEquals(1, fieldViewModel.uiState.value.filters.activeCount)

            val requestsAfterSector = fieldRepository.requests.size
            fieldViewModel.selectFieldFilter(fieldIdOf("f2"))
            runCurrent()
            assertEquals(requestsAfterSector, fieldRepository.requests.size)
            assertNull(fieldViewModel.uiState.value.filters.fieldId)

            fieldViewModel.clearFilters()
            runCurrent()
            assertEquals(LivestockHistoryFilter(fieldId = fieldIdOf("f1")), fieldRepository.requests.last().filter)

            val sectorRepository = FakeLivestockRepository(listOf(opA1, opA2, opB1))
            val sectorViewModel = viewModel(sectorRepository, LivestockHistoryScope.SectorScope(sectorIdOf("a1")))
            start(sectorViewModel)
            val sectorRequests = sectorRepository.requests.size
            sectorViewModel.selectSectorFilter(sectorIdOf("a2"))
            sectorViewModel.selectFieldFilter(fieldIdOf("f1"))
            runCurrent()
            assertEquals(sectorRequests, sectorRepository.requests.size)
            assertEquals(HistoryFilters(), sectorViewModel.uiState.value.filters)
        }

    @Test
    fun `filter change keeps loaded operations and isLoading false until new result arrives`() =
        runTest(dispatcher) {
            val security = mutableListOf<LivestockOperation>()
            val cow = operation("op-cow", LivestockMovementType.ADDITION, listOf(entry("f1", "a1", CattleCategory.COW, 1)))
            val heifer = operation("op-heifer", LivestockMovementType.ADDITION, listOf(entry("f1", "a1", CattleCategory.HEIFER, 1)))
            security += listOf(cow, heifer)
            val repository = FakeLivestockRepository(security)
            val viewModel = viewModel(repository)
            start(viewModel)
            assertEquals(2, viewModel.uiState.value.operations.size)
            assertFalse(viewModel.uiState.value.isLoading)

            val gate = CompletableDeferred<Unit>()
            repository.gate = gate
            viewModel.selectCategory(CattleCategory.COW)
            runCurrent()

            val pending = viewModel.uiState.value
            assertEquals(CattleCategory.COW, pending.filters.category)
            assertEquals(2, pending.operations.size)
            assertFalse(pending.isLoading)

            gate.complete(Unit)
            runCurrent()
            val loaded = viewModel.uiState.value
            assertEquals(listOf("op-cow"), loaded.operations.map { it.id.value })
            assertFalse(loaded.isLoading)
            repository.gate = null
        }

    @Test
    fun `repository failure exposes failed state without crashing`() =
        runTest(dispatcher) {
            val repository =
                FakeLivestockRepository(
                    listOf(operation("op1", LivestockMovementType.ADDITION, listOf(entry("f1", "a1", CattleCategory.COW, 1)))),
                ).apply { failure = IOException("disk unavailable") }
            val viewModel = viewModel(repository)
            start(viewModel)

            assertTrue(viewModel.uiState.value.loadFailed)
            assertFalse(viewModel.uiState.value.isLoading)
            assertTrue(
                viewModel.uiState.value.operations
                    .isEmpty(),
            )
            assertFalse(viewModel.uiState.value.canLoadMore)
        }

    @Test
    fun `filter change resets limit to first page`() =
        runTest(dispatcher) {
            val operations = operations(120)
            val repository = FakeLivestockRepository(operations)
            val viewModel = viewModel(repository)
            start(viewModel)
            assertEquals(50, viewModel.uiState.value.operations.size)
            assertTrue(viewModel.uiState.value.canLoadMore)

            viewModel.loadMore()
            runCurrent()
            assertEquals(100, viewModel.limit.value)
            assertEquals(100, viewModel.uiState.value.operations.size)

            viewModel.selectCategory(CattleCategory.COW)
            runCurrent()
            assertEquals(50, viewModel.limit.value)
            assertEquals(50, viewModel.uiState.value.operations.size)
            assertEquals(50, repository.requests.last().limit)
            assertEquals(
                CattleCategory.COW,
                repository.requests
                    .last()
                    .filter.category,
            )
        }

    @Test
    fun `load more increments by fifty up to five hundred and stops`() =
        runTest(dispatcher) {
            val repository = FakeLivestockRepository(operations(600))
            val viewModel = viewModel(repository)
            start(viewModel)
            assertEquals(50, viewModel.limit.value)
            assertEquals(50, viewModel.uiState.value.operations.size)
            assertTrue(viewModel.uiState.value.canLoadMore)

            for (expected in listOf(100, 150, 200, 250, 300, 350, 400, 450, 500)) {
                viewModel.loadMore()
                runCurrent()
                assertEquals(expected, viewModel.limit.value)
                assertEquals(expected, viewModel.uiState.value.operations.size)
                assertEquals(expected < 500, viewModel.uiState.value.canLoadMore)
            }

            viewModel.loadMore()
            runCurrent()
            assertEquals(500, viewModel.limit.value)
            assertEquals(listOf(50, 100, 150, 200, 250, 300, 350, 400, 450, 500), repository.requests.map { it.limit })
        }

    @Test
    fun `load more does nothing when the page is smaller than the limit`() =
        runTest(dispatcher) {
            val repository = FakeLivestockRepository(operations(30))
            val viewModel = viewModel(repository)
            start(viewModel)
            assertEquals(30, viewModel.uiState.value.operations.size)
            assertFalse(viewModel.uiState.value.canLoadMore)

            viewModel.loadMore()
            runCurrent()
            assertEquals(50, viewModel.limit.value)
            assertEquals(listOf(50), repository.requests.map { it.limit })
        }

    @Test
    fun `missing historical sector and failed sector lookup fall back without crashing`() =
        runTest(dispatcher) {
            val op =
                operation(
                    "op1",
                    LivestockMovementType.ADDITION,
                    listOf(entry("f1", "removed-sector", CattleCategory.COW, 1)),
                )
            val repository = FakeLivestockRepository(listOf(op))
            val sectorRepository = FakeSectorRepository(sectors).apply { sectorsFailure = IOException("gone") }
            val viewModel = viewModel(repository, sectorRepository = sectorRepository)
            start(viewModel)

            val state = viewModel.uiState.value
            assertEquals(1, state.operations.size)
            assertTrue(state.names.sectorNames.isEmpty())
            assertEquals("Campo Norte · Sector sin nombre", state.operations.single().location)
        }

    @Test
    fun `empty history distinguishes no records from no filter matches`() =
        runTest(dispatcher) {
            val repository = FakeLivestockRepository()
            val viewModel = viewModel(repository)
            start(viewModel)

            val empty = viewModel.uiState.value
            assertTrue(empty.operations.isEmpty())
            assertFalse(empty.loadFailed)
            assertFalse(empty.filters.activeCount > 0)
            assertFalse(empty.isLoading)

            viewModel.selectCategory(CattleCategory.COW)
            runCurrent()
            val filtered = viewModel.uiState.value
            assertTrue(filtered.operations.isEmpty())
            assertTrue(filtered.filters.activeCount > 0)
            assertEquals(1, filtered.filters.activeCount)
        }

    private fun operations(count: Int): List<LivestockOperation> =
        (1..count).map { index ->
            operation(
                id = "op-$index",
                type = LivestockMovementType.ADDITION,
                entries = listOf(entry("f1", "a1", CattleCategory.COW, 1)),
                sequence = index.toLong(),
            )
        }

    @Test
    fun archivedSectorNamesResolveInLabelsWithoutMixingIntoActiveFilterOptions() =
        runTest(dispatcher) {
            val archivedId = sectorIdOf("arch-1")
            val archivedSector = testSector("arch-1", "f1", "Potrero Viejo").copy(archived = true)
            val sectorRepo = FakeSectorRepository(sectors + archivedSector)
            val vm =
                viewModel(
                    repository = FakeLivestockRepository(),
                    sectorRepository = sectorRepo,
                )
            start(vm)

            val state = vm.uiState.value
            assertEquals("Potrero Viejo", state.names.sectorNames[archivedId])
            assertFalse(archivedId in state.names.sectorsByField[fieldIdOf("f1")].orEmpty())
        }
}
