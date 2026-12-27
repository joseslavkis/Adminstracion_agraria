package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

@OptIn(ExperimentalCoroutinesApi::class)
class FieldsViewModelTest {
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
    fun mapsFieldsToListItemsWithExactAreaAndDomainClassification() =
        runTest(dispatcher) {
            val repository =
                FakeFieldRepository(
                    listOf(
                        testField("field-1", "Lote Agrícola", "12", agriculture = true, livestock = false),
                        testField("field-2", "Lote Ganadero", "3,5", agriculture = false, livestock = true),
                        testField("field-3", "Lote Mixto", "7.25", agriculture = true, livestock = true),
                    ),
                )
            val viewModel = FieldsViewModel(repository)
            val state =
                assertIs<LoadState.Content<List<FieldListItem>>>(
                    viewModel.uiState.first { it is LoadState.Content },
                )
            assertEquals(
                listOf(
                    FieldListItem(
                        requireNotNull(FieldId.parse("field-1")),
                        "Lote Agrícola",
                        requireNotNull(Hectares.parse("12")),
                        FieldClassification.AGRICULTURAL,
                    ),
                    FieldListItem(
                        requireNotNull(FieldId.parse("field-2")),
                        "Lote Ganadero",
                        requireNotNull(Hectares.parse("3.5")),
                        FieldClassification.LIVESTOCK,
                    ),
                    FieldListItem(
                        requireNotNull(FieldId.parse("field-3")),
                        "Lote Mixto",
                        requireNotNull(Hectares.parse("7.25")),
                        FieldClassification.MIXED,
                    ),
                ),
                state.value,
            )
        }

    @Test
    fun emptyDatabaseShowsEmptyStateAfterLoading() =
        runTest(dispatcher) {
            val viewModel = FieldsViewModel(FakeFieldRepository())
            assertEquals(LoadState.Loading, viewModel.uiState.value)
            assertEquals(LoadState.Empty, viewModel.uiState.first { it !is LoadState.Loading })
        }

    @Test
    fun repositoryFailureShowsErrorState() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository().apply { fieldsFailure = IOException("unreadable") }
            val viewModel = FieldsViewModel(repository)
            assertEquals(LoadState.Error, viewModel.uiState.first { it !is LoadState.Loading })
        }
}
