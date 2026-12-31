package com.joseslavkis.agro.mobile.livestock.archive

import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPartitionIssue
import com.joseslavkis.agro.mobile.core.domain.fields.SectorProblem
import com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
import com.joseslavkis.agro.mobile.livestock.history.testSector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class ArchivedSectorDeletionViewModelTest {
    @Test
    fun `confirmed deletion forwards the selected identity once and reports protected history`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            try {
                val id = testSector("s-1", "f1", "Potrero").id
                val calls = mutableListOf<SectorId>()
                val model =
                    ArchivedSectorDeletionViewModel {
                        calls.add(it)
                        SectorSaveResult.Rejected(
                            listOf(SectorPartitionIssue.Invalid(it, SectorProblem.LIVESTOCK_HISTORY)),
                        )
                    }
                model.delete(id)
                model.delete(id)
                runCurrent()
                assertEquals(listOf(id), calls)
                assertEquals(ArchivedSectorDeletionViewModel.Status.PROTECTED, model.status.value)
                model.clearStatus()
                assertEquals(ArchivedSectorDeletionViewModel.Status.IDLE, model.status.value)
            } finally {
                Dispatchers.resetMain()
            }
        }
}
