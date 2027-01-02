package com.joseslavkis.agro.mobile.livestock.operation

import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory.BULL
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory.COW
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory.HEIFER
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory.MALE_CALF
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory.STEER
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleOperationId
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockCommand
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockEntry
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockError
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockOperation
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockPlanResult
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockRepository
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockWriteResult
import com.joseslavkis.agro.mobile.core.domain.livestock.SectorLivestockStock
import com.joseslavkis.agro.mobile.core.domain.livestock.WholeFieldLivestockLocation
import com.joseslavkis.agro.mobile.core.domain.livestock.WholeFieldLivestockRepository
import com.joseslavkis.agro.mobile.fields.FakeFieldRepository
import com.joseslavkis.agro.mobile.fields.FakeSectorRepository
import com.joseslavkis.agro.mobile.fields.testField
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationError.CONFLICT
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationError.FUTURE_DATE
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationError.INELIGIBLE_SECTOR
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationError.INVALID_QUANTITIES
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationError.MISSING_DESTINATION
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationError.NEGATIVE_STOCK
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationError.NO_CHANGES
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationError.SAME_CATEGORY
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationError.SAME_TRANSFER_SECTORS
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationError.STORAGE
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationMode.ADDITION
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationMode.INITIAL_LOAD
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationMode.MORTALITY
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationMode.OPERATION_CORRECTION
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationMode.RECLASSIFICATION
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationMode.RECOUNT_CORRECTION
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationMode.TRANSFER
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LargeClass") // Shared fixtures keep livestock operation scenarios readable.
class LivestockOperationViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val today = LocalDate.of(2026, 12, 31)
    private val field1Id = testFieldId("field-1")
    private val field2Id = testFieldId("field-2")
    private val fieldAgId = testFieldId("field-ag")
    private val field1 = testField("field-1", "El Bajo", "10", agriculture = true, livestock = true)
    private val field2 = testField("field-2", "La Loma", "8", agriculture = false, livestock = true)
    private val fieldAg = testField("field-ag", "Cultivos", "5", agriculture = true, livestock = false)
    private val sectorA = testSector("a", field1Id, SectorClassification.LIVESTOCK, "Potrero A")
    private val sectorB = testSector("b", field1Id, SectorClassification.LIVESTOCK, "Potrero B")
    private val sectorCrop = testSector("crop", field1Id, SectorClassification.AGRICULTURAL, "Lote 1")
    private val sectorD = testSector("d", field2Id, SectorClassification.LIVESTOCK, "Potrero D")
    private val sectorAg = testSector("ag", fieldAgId, SectorClassification.LIVESTOCK, "Sector agrícola")

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun wholeFieldConfirmationKeepsTheSameDraftAcrossRecreationWithoutWritingUntilSave() =
        runTest(dispatcher) {
            val ring = sectorD.geometry.polygons.single()
            val boundary = assertNotNull(FieldBoundary.create(ring.shell))
            val fields = FakeFieldRepository(listOf(field2.copy(boundary = boundary)))
            val sectors = FakeSectorRepository()
            val saved = SavedStateHandle()
            val calls = mutableListOf<Pair<LivestockCommand, WholeFieldLivestockLocation>>()
            val repository =
                object :
                    WholeFieldLivestockRepository,
                    LivestockRepository by FakeLivestockRepository() {
                    override suspend fun recordWithWholeField(
                        command: LivestockCommand,
                        location: WholeFieldLivestockLocation,
                    ): LivestockWriteResult {
                        calls += command to location
                        return LivestockWriteResult.OperationConflict
                    }
                }

            fun model() =
                LivestockOperationViewModel(
                    repository,
                    fields,
                    sectors,
                    saved,
                    { today },
                    initialFieldId = field2Id,
                )

            val first = model()
            runCurrent()
            val name = assertNotNull(SectorName.parse("Campo completo"))
            first.useWholeField(name)
            first.updateQuantity(COW, "4")
            runCurrent()
            assertTrue(calls.isEmpty())
            assertEquals(INITIAL_LOAD, first.uiState.value.activeMode)
            val draftSector = assertNotNull(first.uiState.value.sectorId)
            val restored = model()
            runCurrent()
            restored.confirm()
            runCurrent()
            val (command, location) = calls.single()
            assertEquals(draftSector, assertIs<LivestockCommand.InitialLoad>(command).sectorId)
            assertEquals(WholeFieldLivestockLocation(field2Id, boundary, name), location)
            assertEquals(4L, command.quantities[COW])
        }

    @Test
    fun initialLoadRecordsEveryCategoryAndOffersOnlyInitialLoadForEmptySector() =
        runTest(dispatcher) {
            val repo = FakeLivestockRepository()
            val model = model(repo, initialSectorId = sectorA.id)
            runCurrent()
            var state = model.uiState.value
            assertEquals(listOf(INITIAL_LOAD), state.availableModes)
            assertEquals(INITIAL_LOAD, state.activeMode)
            assertNull(state.originStock)
            model.updateQuantity(COW, "10")
            model.updateQuantity(MALE_CALF, "5")
            state = model.uiState.value
            assertEquals(15L, state.enteredTotal)
            assertEquals(15L, state.resultingTotal)
            model.confirm()
            runCurrent()
            val command = assertIs<LivestockCommand.InitialLoad>(repo.recorded.single())
            assertEquals(CattleCategory.entries.toSet(), command.quantities.keys)
            assertEquals(10L, command.quantities[COW])
            assertEquals(5L, command.quantities[MALE_CALF])
            assertEquals(0L, command.quantities[BULL])
            assertEquals(sectorA.id, command.sectorId)
            assertEquals(today, command.effectiveOn)
            assertNull(command.observation)
            assertEquals(
                command.operationId,
                model.uiState.value.saved
                    ?.id,
            )
            assertTrue(
                model.uiState.value.quantities
                    .isEmpty(),
            )
        }

    @Test
    fun additionSumsOnCurrentStockAndPartialSectorCannotUseInitialLoad() =
        runTest(dispatcher) {
            val baselineRepo = FakeLivestockRepository(mapOf(sectorA.id to stockOf(sectorA, true, COW to 100L)))
            val baseline =
                model(baselineRepo, initialSectorId = sectorA.id, initialMode = INITIAL_LOAD)
            runCurrent()
            var state = baseline.uiState.value
            assertFalse(INITIAL_LOAD in state.availableModes)
            assertTrue(ADDITION in state.availableModes)
            assertEquals(ADDITION, state.activeMode)
            assertEquals(100L, state.currentTotal)
            baseline.updateQuantity(COW, "20")
            state = baseline.uiState.value
            assertEquals(120L, state.resultingTotal)
            baseline.confirm()
            runCurrent()
            val addition = assertIs<LivestockCommand.Addition>(baselineRepo.recorded.single())
            assertEquals(mapOf(COW to 20L), addition.quantities)

            val partial = stockOf(sectorA, baseline = false, COW to 30L, STEER to 5L)
            val partialRepo = FakeLivestockRepository(mapOf(sectorA.id to partial))
            val partialModel =
                model(partialRepo, initialSectorId = sectorA.id, initialMode = INITIAL_LOAD)
            runCurrent()
            state = partialModel.uiState.value
            assertTrue(partial.isPartial)
            assertFalse(INITIAL_LOAD in state.availableModes)
            assertEquals(ADDITION, state.activeMode)
            assertTrue(RECOUNT_CORRECTION in state.availableModes)
            partialModel.selectMode(INITIAL_LOAD)
            assertEquals(ADDITION, partialModel.uiState.value.activeMode)
            partialModel.updateQuantity(COW, "10")
            partialModel.confirm()
            runCurrent()
            assertEquals(
                mapOf(COW to 10L),
                assertIs<LivestockCommand.Addition>(partialRepo.recorded.single()).quantities,
            )
        }

    @Test
    fun additionIgnoresBlankAndZeroInputsAndRejectsEmptyEntry() =
        runTest(dispatcher) {
            val repo = FakeLivestockRepository(mapOf(sectorA.id to stockOf(sectorA, true, COW to 100L)))
            val model = model(repo, initialSectorId = sectorA.id)
            runCurrent()
            model.updateQuantity(COW, "0")
            model.updateQuantity(STEER, "  ")
            model.confirm()
            runCurrent()
            assertEquals(INVALID_QUANTITIES, model.uiState.value.error)
            assertTrue(repo.recorded.isEmpty())
            model.updateQuantity(COW, "4")
            model.updateQuantity(STEER, "0")
            model.updateQuantity(HEIFER, "2")
            assertNull(model.uiState.value.error)
            model.confirm()
            runCurrent()
            val command = assertIs<LivestockCommand.Addition>(repo.recorded.single())
            assertEquals(mapOf(COW to 4L, HEIFER to 2L), command.quantities)
        }

    @Test
    fun invalidQuantitiesAreRejectedBeforeRepository() =
        runTest(dispatcher) {
            listOf("1,5", "2.0", "-3", "+5", "abc").forEach { raw ->
                val repo = FakeLivestockRepository(mapOf(sectorA.id to stockOf(sectorA, true, COW to 100L)))
                val model = model(repo, initialSectorId = sectorA.id)
                runCurrent()
                model.updateQuantity(COW, raw)
                model.confirm()
                runCurrent()
                assertEquals(INVALID_QUANTITIES, model.uiState.value.error, raw)
                assertTrue(repo.recorded.isEmpty(), raw)
                assertEquals(raw, model.uiState.value.quantities[COW])
            }
            val initialRepo = FakeLivestockRepository()
            val initial = model(initialRepo, initialSectorId = sectorA.id)
            runCurrent()
            initial.updateQuantity(COW, "1,5")
            initial.confirm()
            runCurrent()
            assertEquals(INVALID_QUANTITIES, initial.uiState.value.error)
            assertTrue(initialRepo.recorded.isEmpty())
        }

    @Test
    fun futureDateIsRejectedBeforeRepositoryAndPastDateIsAccepted() =
        runTest(dispatcher) {
            val repo = FakeLivestockRepository(mapOf(sectorA.id to stockOf(sectorA, true, COW to 100L)))
            val model = model(repo, initialSectorId = sectorA.id)
            runCurrent()
            model.updateDate(today.plusDays(1))
            model.updateQuantity(COW, "5")
            model.confirm()
            runCurrent()
            assertEquals(FUTURE_DATE, model.uiState.value.error)
            assertFalse(model.uiState.value.saving)
            assertTrue(repo.recorded.isEmpty())
            model.updateDate(today.minusDays(2))
            model.confirm()
            runCurrent()
            val command = assertIs<LivestockCommand.Addition>(repo.recorded.single())
            assertEquals(today.minusDays(2), command.effectiveOn)
            assertNull(model.uiState.value.error)
        }

    @Test
    fun initialContextFlagsPreselectFieldAndSectorForThreeOrigins() =
        runTest(dispatcher) {
            val repo = FakeLivestockRepository()
            val global = model(repo)
            runCurrent()
            val globalState = global.uiState.value
            assertFalse(globalState.fieldLocked)
            assertFalse(globalState.sectorLocked)
            assertTrue(globalState.availableModes.isEmpty())
            assertNull(globalState.activeMode)
            global.selectField(field1Id)
            assertEquals(field1Id, global.uiState.value.fieldId)
            assertNull(global.uiState.value.sectorId)
            global.selectSector(sectorA.id)
            assertEquals(field1Id, global.uiState.value.fieldId)
            assertTrue(INITIAL_LOAD in global.uiState.value.availableModes)
            global.selectField(field2Id)
            assertNull(global.uiState.value.sectorId)
            assertNull(global.uiState.value.activeMode)

            val fieldModel = model(repo, initialFieldId = field1Id)
            runCurrent()
            assertEquals(true, fieldModel.uiState.value.fieldLocked)
            assertFalse(fieldModel.uiState.value.sectorLocked)
            assertEquals(
                field1Id,
                fieldModel.uiState.value.originField
                    ?.id,
            )
            assertNull(fieldModel.uiState.value.activeMode)
            fieldModel.selectSector(sectorB.id)
            assertTrue(INITIAL_LOAD in fieldModel.uiState.value.availableModes)

            val sectorModel = model(repo, initialFieldId = field1Id, initialSectorId = sectorA.id)
            runCurrent()
            val sectorState = sectorModel.uiState.value
            assertTrue(sectorState.fieldLocked)
            assertTrue(sectorState.sectorLocked)
            assertEquals(sectorA.id, sectorState.originSector?.id)
            assertEquals(field1Id, sectorState.originField?.id)
            assertEquals(listOf(INITIAL_LOAD), sectorState.availableModes)
        }

    @Test
    fun transferOptionsFilterByFieldSectorAndExcludeOrigin() =
        runTest(dispatcher) {
            val repo =
                FakeLivestockRepository(mapOf(sectorA.id to stockOf(sectorA, true, COW to 100L, STEER to 50L)))
            val model = model(repo, initialSectorId = sectorA.id, initialMode = TRANSFER)
            runCurrent()
            val state = model.uiState.value
            val options = assertNotNull(state.transferOptions)
            assertEquals(listOf(sectorB.id), options.sameFieldSectors.map { it.id })
            assertEquals(listOf(field2Id), options.otherFieldOptions.map { it.field.id })
            assertEquals(
                listOf(sectorD.id),
                options.otherFieldOptions
                    .single()
                    .sectors
                    .map { it.id },
            )
            assertEquals(listOf(TransferScope.SAME_FIELD, TransferScope.OTHER_FIELD), state.availableScopes)
            assertTrue(options.hasAnyDestination)
            assertFalse(options.sameFieldSectors.any { it.id == sectorA.id })
            assertFalse(options.otherFieldOptions.any { it.field.id == fieldAgId })

            model.selectTransferScope(TransferScope.SAME_FIELD)
            model.selectDestinationSector(sectorB.id)
            model.updateQuantity(COW, "20")
            model.updateQuantity(STEER, "10")
            model.confirm()
            runCurrent()
            val sameField = assertIs<LivestockCommand.Transfer>(repo.recorded.single())
            assertEquals(sectorA.id, sameField.fromSectorId)
            assertEquals(sectorB.id, sameField.toSectorId)
            assertEquals(mapOf(COW to 20L, STEER to 10L), sameField.quantities)

            val crossRepo = FakeLivestockRepository(mapOf(sectorA.id to stockOf(sectorA, true, COW to 100L)))
            val cross = model(crossRepo, initialSectorId = sectorA.id, initialMode = TRANSFER)
            runCurrent()
            cross.selectTransferScope(TransferScope.OTHER_FIELD)
            cross.selectDestinationField(field2Id)
            assertNull(cross.uiState.value.destinationSectorId)
            cross.selectDestinationSector(sectorD.id)
            cross.updateQuantity(COW, "10")
            cross.confirm()
            runCurrent()
            val crossField = assertIs<LivestockCommand.Transfer>(crossRepo.recorded.single())
            assertEquals(sectorA.id, crossField.fromSectorId)
            assertEquals(sectorD.id, crossField.toSectorId)
            assertEquals(mapOf(COW to 10L), crossField.quantities)
        }

    @Test
    fun transferRejectsMissingOriginIneligibleAndInsufficientDestinations() =
        runTest(dispatcher) {
            val repo = FakeLivestockRepository(mapOf(sectorA.id to stockOf(sectorA, true, COW to 100L)))
            val model = model(repo, initialSectorId = sectorA.id, initialMode = TRANSFER)
            runCurrent()
            model.updateQuantity(COW, "5")
            model.confirm()
            runCurrent()
            assertEquals(MISSING_DESTINATION, model.uiState.value.error)
            model.selectDestinationSector(sectorA.id)
            model.confirm()
            runCurrent()
            assertEquals(SAME_TRANSFER_SECTORS, model.uiState.value.error)
            model.selectDestinationSector(sectorCrop.id)
            model.confirm()
            runCurrent()
            assertEquals(INELIGIBLE_SECTOR, model.uiState.value.error)
            model.selectDestinationSector(sectorAg.id)
            model.confirm()
            runCurrent()
            assertEquals(INELIGIBLE_SECTOR, model.uiState.value.error)
            model.selectDestinationSector(sectorB.id)
            model.updateQuantity(COW, "101")
            model.confirm()
            runCurrent()
            assertEquals(NEGATIVE_STOCK, model.uiState.value.error)
            assertTrue(repo.recorded.isEmpty())
        }

    @Test
    fun transferWithoutEligibleDestinationReportsEmptyOptions() =
        runTest(dispatcher) {
            val repo = FakeLivestockRepository(mapOf(sectorA.id to stockOf(sectorA, true, COW to 100L)))
            val model =
                model(
                    repo,
                    fields = listOf(field1),
                    sectors = listOf(sectorA, sectorCrop),
                    initialSectorId = sectorA.id,
                )
            runCurrent()
            val state = model.uiState.value
            assertEquals(false, state.transferOptions?.hasAnyDestination)
            assertTrue(state.availableScopes.isEmpty())
            assertNull(state.transferScope)
            model.selectMode(TRANSFER)
            model.updateQuantity(COW, "5")
            model.confirm()
            runCurrent()
            assertEquals(MISSING_DESTINATION, model.uiState.value.error)
            assertTrue(repo.recorded.isEmpty())
        }

    @Test
    fun reclassificationValidatesCategoriesHeadAndAvailableStock() =
        runTest(dispatcher) {
            val repo =
                FakeLivestockRepository(
                    mapOf(sectorA.id to stockOf(sectorA, true, COW to 100L, STEER to 20L)),
                )
            val model = model(repo, initialSectorId = sectorA.id, initialMode = RECLASSIFICATION)
            runCurrent()
            model.selectFromCategory(COW)
            model.selectToCategory(COW)
            model.updateHead("5")
            model.confirm()
            runCurrent()
            assertEquals(SAME_CATEGORY, model.uiState.value.error)
            model.selectToCategory(STEER)
            model.updateHead("101")
            model.confirm()
            runCurrent()
            assertEquals(NEGATIVE_STOCK, model.uiState.value.error)
            model.updateHead("0")
            model.confirm()
            runCurrent()
            assertEquals(INVALID_QUANTITIES, model.uiState.value.error)
            model.updateHead("-2")
            model.confirm()
            runCurrent()
            assertEquals(INVALID_QUANTITIES, model.uiState.value.error)
            model.updateHead("5")
            model.confirm()
            runCurrent()
            val command = assertIs<LivestockCommand.Reclassification>(repo.recorded.single())
            assertEquals(sectorA.id, command.sectorId)
            assertEquals(COW, command.fromCategory)
            assertEquals(STEER, command.toCategory)
            assertEquals(5L, command.head)
            assertNull(command.observation)

            model.consumeSaved()
            model.selectFromCategory(COW)
            model.updateHead("1")
            model.confirm()
            runCurrent()
            assertEquals(SAME_CATEGORY, model.uiState.value.error)
            assertEquals(1, repo.recorded.size)
        }

    @Test
    fun mortalityRecordsMultipleCategoriesAndNormalizesObservation() =
        runTest(dispatcher) {
            val repo =
                FakeLivestockRepository(
                    mapOf(sectorA.id to stockOf(sectorA, true, COW to 10L, STEER to 5L)),
                )
            val model = model(repo, initialSectorId = sectorA.id, initialMode = MORTALITY)
            runCurrent()
            model.updateQuantity(COW, "2")
            model.updateQuantity(STEER, "1")
            model.updateObservation("  Tormenta  ")
            val state = model.uiState.value
            assertEquals(15L, state.currentTotal)
            assertEquals(3L, state.enteredTotal)
            assertEquals(12L, state.resultingTotal)
            model.confirm()
            runCurrent()
            val command = assertIs<LivestockCommand.Mortality>(repo.recorded.single())
            assertEquals(mapOf(COW to 2L, STEER to 1L), command.quantities)
            assertEquals("Tormenta", command.observation)
        }

    @Test
    fun mortalityRejectsQuantityAboveAvailableStock() =
        runTest(dispatcher) {
            val repo = FakeLivestockRepository(mapOf(sectorA.id to stockOf(sectorA, true, COW to 10L)))
            val model = model(repo, initialSectorId = sectorA.id, initialMode = MORTALITY)
            runCurrent()
            model.updateQuantity(COW, "11")
            model.confirm()
            runCurrent()
            assertEquals(NEGATIVE_STOCK, model.uiState.value.error)
            assertFalse(model.uiState.value.saving)
            assertEquals("11", model.uiState.value.quantities[COW])
            assertTrue(repo.recorded.isEmpty())
        }

    @Test
    fun recountShowsSignedDifferencesAndRecordsAdjustedCounts() =
        runTest(dispatcher) {
            val repo =
                FakeLivestockRepository(
                    mapOf(sectorA.id to stockOf(sectorA, true, COW to 100L, STEER to 20L)),
                )
            val model = model(repo, initialSectorId = sectorA.id, initialMode = RECOUNT_CORRECTION)
            runCurrent()
            model.updateQuantity(COW, "98")
            assertEquals(-2L, model.uiState.value.countedDifference(COW))
            assertNull(model.uiState.value.countedDifference(STEER))
            model.updateQuantity(STEER, "24")
            assertEquals(4L, model.uiState.value.countedDifference(STEER))
            model.confirm()
            runCurrent()
            val command = assertIs<LivestockCommand.RecountCorrection>(repo.recorded.single())
            assertEquals(mapOf(COW to 98L, STEER to 24L), command.counted)
            assertNull(command.correctsOperationId)

            val zeroRepo =
                FakeLivestockRepository(
                    mapOf(sectorA.id to stockOf(sectorA, true, STEER to 20L)),
                )
            val zeroModel = model(zeroRepo, initialSectorId = sectorA.id, initialMode = RECOUNT_CORRECTION)
            runCurrent()
            zeroModel.updateQuantity(STEER, "0")
            assertEquals(-20L, zeroModel.uiState.value.countedDifference(STEER))
            zeroModel.confirm()
            runCurrent()
            val zeroCommand = assertIs<LivestockCommand.RecountCorrection>(zeroRepo.recorded.single())
            assertEquals(mapOf(STEER to 0L), zeroCommand.counted)
        }

    @Test
    fun recountRejectsNoChangesBlankAndInvalidValues() =
        runTest(dispatcher) {
            val stock = mapOf(sectorA.id to stockOf(sectorA, true, COW to 100L, STEER to 20L))
            val repo = FakeLivestockRepository(stock)
            val model = model(repo, initialSectorId = sectorA.id, initialMode = RECOUNT_CORRECTION)
            runCurrent()
            model.updateQuantity(COW, "100")
            model.confirm()
            runCurrent()
            assertEquals(NO_CHANGES, model.uiState.value.error)
            model.updateQuantity(COW, "")
            model.updateQuantity(BULL, "0")
            model.confirm()
            runCurrent()
            assertEquals(NO_CHANGES, model.uiState.value.error)
            model.updateQuantity(BULL, "")
            model.confirm()
            runCurrent()
            assertEquals(INVALID_QUANTITIES, model.uiState.value.error)
            model.updateQuantity(COW, "-1")
            model.confirm()
            runCurrent()
            assertEquals(INVALID_QUANTITIES, model.uiState.value.error)
            model.updateQuantity(COW, "1,5")
            model.confirm()
            runCurrent()
            assertEquals(INVALID_QUANTITIES, model.uiState.value.error)
            assertTrue(repo.recorded.isEmpty())
        }

    @Test
    fun operationCorrectionBuildsCompensatingCommandAndShowsTarget() =
        runTest(dispatcher) {
            val targetId = testOperationId("target-op")
            val targetOperation =
                LivestockOperation(
                    id = targetId,
                    type = LivestockMovementType.TRANSFER,
                    effectiveOn = today.minusDays(3),
                    sequenceOrder = 2L,
                    recordedAt = Instant.parse("2026-12-28T12:00:00Z"),
                    observation = null,
                    correctsOperationId = null,
                    entries =
                        listOf(
                            LivestockEntry(sectorA.id, field1Id, COW, -5L),
                            LivestockEntry(sectorB.id, field1Id, COW, 5L),
                        ),
                )
            val repo = FakeLivestockRepository(history = listOf(targetOperation))
            val model = model(repo, targetOperationId = targetId)
            runCurrent()
            val state = model.uiState.value
            assertEquals(listOf(OPERATION_CORRECTION), state.availableModes)
            assertEquals(OPERATION_CORRECTION, state.activeMode)
            assertEquals(targetOperation, state.target)
            model.updateObservation("  Carga equivocada  ")
            model.updateDate(today.minusDays(1))
            model.confirm()
            runCurrent()
            val command = assertIs<LivestockCommand.OperationCorrection>(repo.recorded.single())
            assertEquals(targetId, command.targetOperationId)
            assertEquals(today.minusDays(1), command.effectiveOn)
            assertEquals("Carga equivocada", command.observation)
            assertNotEquals(targetId, command.operationId)

            val futureRepo = FakeLivestockRepository()
            val future = model(futureRepo, targetOperationId = targetId)
            runCurrent()
            assertNull(future.uiState.value.target)
            future.updateDate(today.plusDays(1))
            future.confirm()
            runCurrent()
            assertEquals(FUTURE_DATE, future.uiState.value.error)
            assertTrue(futureRepo.recorded.isEmpty())
            future.updateDate(today)
            future.confirm()
            runCurrent()
            val plain = assertIs<LivestockCommand.OperationCorrection>(futureRepo.recorded.single())
            assertEquals(targetId, plain.targetOperationId)
            assertNull(plain.observation)
        }

    @Test
    fun retryAfterRejectionReusesOperationIdAcrossRecreation() =
        runTest(dispatcher) {
            val repo = FakeLivestockRepository(mapOf(sectorA.id to stockOf(sectorA, true, COW to 100L)))
            var attempts = 0
            repo.result = { command ->
                attempts++
                if (attempts == 1) {
                    LivestockWriteResult.Rejected(LivestockPlanResult.Rejected(LivestockError.NEGATIVE_STOCK))
                } else {
                    LivestockWriteResult.Saved(operationFor(command), false)
                }
            }
            val saved = SavedStateHandle()
            val model = model(repo, savedState = saved, initialSectorId = sectorA.id)
            runCurrent()
            model.updateQuantity(COW, "5")
            model.updateObservation("  vaquillas  ")
            model.updateDate(today.minusDays(1))
            model.confirm()
            runCurrent()
            val first = repo.recorded.single()
            assertEquals(NEGATIVE_STOCK, model.uiState.value.error)
            assertFalse(model.uiState.value.saving)
            assertEquals("5", model.uiState.value.quantities[COW])
            assertEquals("  vaquillas  ", model.uiState.value.observation)

            val recreated = model(repo, savedState = saved, initialSectorId = sectorA.id)
            runCurrent()
            val restored = recreated.uiState.value
            assertFalse(restored.saving)
            assertEquals(ADDITION, restored.activeMode)
            assertEquals(sectorA.id, restored.sectorId)
            assertEquals(today.minusDays(1), restored.effectiveOn)
            assertEquals("5", restored.quantities[COW])
            assertEquals("  vaquillas  ", restored.observation)
            recreated.confirm()
            runCurrent()
            assertEquals(2, repo.recorded.size)
            assertEquals(first.operationId, repo.recorded[1].operationId)
            assertEquals(mapOf(COW to 5L), assertIs<LivestockCommand.Addition>(repo.recorded[1]).quantities)
            assertEquals("vaquillas", repo.recorded[1].observation)
            assertNotNull(recreated.uiState.value.saved)
            assertNull(recreated.uiState.value.error)
            assertTrue(
                recreated.uiState.value.quantities
                    .isEmpty(),
            )
            assertEquals("", recreated.uiState.value.observation)
            recreated.consumeSaved()
            assertNull(recreated.uiState.value.saved)
            recreated.updateQuantity(COW, "3")
            recreated.confirm()
            runCurrent()
            assertEquals(3, repo.recorded.size)
            assertNotEquals(repo.recorded[0].operationId, repo.recorded[2].operationId)
        }

    @Test
    fun exceptionAndConflictKeepDraftAndReuseOperationId() =
        runTest(dispatcher) {
            val repo = FakeLivestockRepository(mapOf(sectorA.id to stockOf(sectorA, true, COW to 100L)))
            repo.failure = IOException("disk full")
            val model = model(repo, initialSectorId = sectorA.id)
            runCurrent()
            model.updateQuantity(COW, "5")
            model.confirm()
            runCurrent()
            assertEquals(STORAGE, model.uiState.value.error)
            assertFalse(model.uiState.value.saving)
            assertEquals("5", model.uiState.value.quantities[COW])
            repo.failure = null
            model.confirm()
            runCurrent()
            assertEquals(2, repo.recorded.size)
            assertEquals(repo.recorded[0].operationId, repo.recorded[1].operationId)
            assertNotNull(model.uiState.value.saved)

            val conflictRepo = FakeLivestockRepository(mapOf(sectorA.id to stockOf(sectorA, true, COW to 100L)))
            conflictRepo.result = { LivestockWriteResult.OperationConflict }
            val conflict = model(conflictRepo, initialSectorId = sectorA.id)
            runCurrent()
            conflict.updateQuantity(COW, "6")
            conflict.confirm()
            runCurrent()
            assertEquals(CONFLICT, conflict.uiState.value.error)
            assertFalse(conflict.uiState.value.saving)
            assertEquals("6", conflict.uiState.value.quantities[COW])
            conflictRepo.result = { LivestockWriteResult.Saved(operationFor(it), false) }
            conflict.confirm()
            runCurrent()
            assertEquals(2, conflictRepo.recorded.size)
            assertEquals(conflictRepo.recorded[0].operationId, conflictRepo.recorded[1].operationId)
            assertNotNull(conflict.uiState.value.saved)
        }

    @Test
    fun alreadyExistedSavedResultClearsDraftAndGeneratesFreshOperationId() =
        runTest(dispatcher) {
            val repo = FakeLivestockRepository(mapOf(sectorA.id to stockOf(sectorA, true, COW to 100L)))
            repo.result = { LivestockWriteResult.Saved(operationFor(it), alreadyExisted = true) }
            val model = model(repo, initialSectorId = sectorA.id)
            runCurrent()
            model.updateQuantity(COW, "2")
            model.confirm()
            runCurrent()
            val first = repo.recorded.single()
            assertEquals(
                first.operationId,
                model.uiState.value.saved
                    ?.id,
            )
            assertTrue(
                model.uiState.value.quantities
                    .isEmpty(),
            )
            assertFalse(model.uiState.value.saving)
            model.consumeSaved()
            model.updateQuantity(COW, "2")
            model.confirm()
            runCurrent()
            assertEquals(2, repo.recorded.size)
            assertNotEquals(repo.recorded[0].operationId, repo.recorded[1].operationId)
        }

    @Test
    fun savingStateBlocksEditsDuplicateConfirmsAndReportsSaving() =
        runTest(dispatcher) {
            val repo = FakeLivestockRepository(mapOf(sectorA.id to stockOf(sectorA, true, COW to 100L)))
            val gate = CompletableDeferred<Unit>()
            repo.gate = gate
            val model = model(repo, initialSectorId = sectorA.id)
            runCurrent()
            model.updateQuantity(COW, "5")
            model.confirm()
            assertTrue(model.uiState.value.saving)
            model.confirm()
            model.updateQuantity(COW, "9")
            model.selectSector(sectorB.id)
            model.updateDate(today.minusDays(1))
            model.updateObservation("changed")
            model.selectMode(TRANSFER)
            val locked = model.uiState.value
            assertTrue(locked.saving)
            assertEquals("5", locked.quantities[COW])
            assertEquals(sectorA.id, locked.sectorId)
            assertEquals(today, locked.effectiveOn)
            assertEquals("", locked.observation)
            assertEquals(ADDITION, locked.activeMode)
            runCurrent()
            assertEquals(1, repo.recorded.size)
            gate.complete(Unit)
            runCurrent()
            assertFalse(model.uiState.value.saving)
            assertNotNull(model.uiState.value.saved)
            assertEquals(mapOf(COW to 5L), assertIs<LivestockCommand.Addition>(repo.recorded.single()).quantities)
        }

    @Test
    fun recreationRestoresModeQuantitiesDateSectorAndTransferSelections() =
        runTest(dispatcher) {
            val partial = stockOf(sectorA, baseline = false, COW to 30L, STEER to 5L)
            val repo = FakeLivestockRepository(mapOf(sectorA.id to partial))
            val saved = SavedStateHandle()
            val model = model(repo, savedState = saved, initialSectorId = sectorA.id, initialMode = TRANSFER)
            runCurrent()
            model.selectTransferScope(TransferScope.OTHER_FIELD)
            model.selectDestinationField(field2Id)
            model.selectDestinationSector(sectorD.id)
            model.updateQuantity(STEER, "2")
            model.updateObservation("al campo 2")
            val recreated = model(repo, savedState = saved, initialSectorId = sectorA.id)
            runCurrent()
            val state = recreated.uiState.value
            assertEquals(TRANSFER, state.activeMode)
            assertEquals(TransferScope.OTHER_FIELD, state.transferScope)
            assertEquals(field2Id, state.destinationFieldId)
            assertEquals(sectorD.id, state.destinationSectorId)
            assertEquals("2", state.quantities[STEER])
            assertEquals("al campo 2", state.observation)
            recreated.confirm()
            runCurrent()
            val command = assertIs<LivestockCommand.Transfer>(repo.recorded.single())
            assertEquals(sectorA.id, command.fromSectorId)
            assertEquals(sectorD.id, command.toSectorId)
            assertEquals(mapOf(STEER to 2L), command.quantities)
            recreated.consumeSaved()
            recreated.selectMode(RECLASSIFICATION)
            recreated.selectFromCategory(COW)
            recreated.selectToCategory(STEER)
            recreated.updateHead("4")
            val reclassRestored = model(repo, savedState = saved, initialSectorId = sectorA.id)
            runCurrent()
            val reclassState = reclassRestored.uiState.value
            assertEquals(RECLASSIFICATION, reclassState.activeMode)
            assertEquals(COW, reclassState.fromCategory)
            assertEquals(STEER, reclassState.toCategory)
            assertEquals("4", reclassState.head)
        }

    @Test
    fun cancelWithoutConfirmNeverRecordsAnything() =
        runTest(dispatcher) {
            val repo = FakeLivestockRepository(mapOf(sectorA.id to stockOf(sectorA, true, COW to 100L)))
            val model = model(repo, initialSectorId = sectorA.id)
            runCurrent()
            model.updateQuantity(COW, "5")
            model.updateObservation("borrador")
            model.updateDate(today.minusDays(1))
            model.selectMode(MORTALITY)
            model.updateQuantity(STEER, "1")
            assertTrue(repo.recorded.isEmpty())
            assertNull(model.uiState.value.saved)
            assertFalse(model.uiState.value.saving)
        }

    @Test
    @Suppress("LongMethod") // Exhaustive mapping over every domain error is intentional.
    fun errorMappingCoversEveryLivestockErrorAndRepositoryRejection() =
        runTest(dispatcher) {
            val mapped = LivestockError.entries.map { it.toOperationError() }
            assertEquals(LivestockError.entries.map { it.name }, mapped.map { it.name })
            val extras =
                listOf(
                    LivestockOperationError.MISSING_DESTINATION,
                    LivestockOperationError.CONFLICT,
                    LivestockOperationError.STORAGE,
                )
            assertEquals(LivestockError.entries.size + extras.size, LivestockOperationError.entries.size)
            for (error in LivestockError.entries) {
                val repo = FakeLivestockRepository(mapOf(sectorA.id to stockOf(sectorA, true, COW to 100L)))
                repo.result = { LivestockWriteResult.Rejected(LivestockPlanResult.Rejected(error)) }
                val model = model(repo, initialSectorId = sectorA.id)
                runCurrent()
                model.updateQuantity(COW, "1")
                model.confirm()
                runCurrent()
                assertEquals(error.toOperationError(), model.uiState.value.error, error.name)
                assertFalse(model.uiState.value.saving)
                assertEquals("1", model.uiState.value.quantities[COW])
                assertEquals(1, repo.recorded.size)
            }
        }

    private fun stockOf(
        sector: FieldSector,
        baseline: Boolean,
        vararg heads: Pair<CattleCategory, Long>,
    ): SectorLivestockStock =
        SectorLivestockStock(
            sectorId = sector.id,
            fieldId = sector.fieldId,
            totals = heads.toMap(),
            knownCategories = heads.map { it.first }.toSet(),
            hasBaseline = baseline,
        )

    @Suppress("LongParameterList") // Fixture helper mirrors every view model context input.
    private fun model(
        repository: FakeLivestockRepository,
        fields: List<Field> = listOf(field1, field2, fieldAg),
        sectors: List<FieldSector> = listOf(sectorA, sectorB, sectorCrop, sectorD, sectorAg),
        savedState: SavedStateHandle = SavedStateHandle(),
        initialFieldId: FieldId? = null,
        initialSectorId: SectorId? = null,
        initialMode: LivestockOperationMode? = null,
        targetOperationId: CattleOperationId? = null,
    ): LivestockOperationViewModel =
        LivestockOperationViewModel(
            livestockRepository = repository,
            fieldRepository = FakeFieldRepository(fields),
            sectorRepository = FakeSectorRepository(sectors),
            savedStateHandle = savedState,
            today = { today },
            initialFieldId = initialFieldId,
            initialSectorId = initialSectorId,
            initialMode = initialMode,
            targetOperationId = targetOperationId,
        )
}
