package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.createField
import com.joseslavkis.agro.mobile.core.domain.fields.editField
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Test
import java.io.IOException
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class T5CreateCompatibilityProbeTest {
    @Test
    fun `invalid forms do not mutate storage and exact boundary values survive`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            try {
                val repository = T5ProbeRepository()
                val model = FieldFormViewModel(repository)
                model.save()
                assertTrue(model.uiState.value.nameError && model.uiState.value.activitiesError)
                for (area in listOf("", "0", "-2", "1.2,3", "0,00001", "922337203685477,5808")) {
                    model.onNameChange("  El Ombú  ")
                    model.onAgricultureChange(true)
                    model.onAreaChange(area)
                    model.save()
                    runCurrent()
                    assertTrue(model.uiState.value.areaError, area)
                    assertEquals(emptyList(), repository.rows.value)
                    assertEquals(0, repository.creates.size)
                }
                model.onAreaChange("922337203685477,5807")
                model.save()
                runCurrent()
                val row = repository.rows.value.single()
                assertEquals("El Ombú", row.name.value)
                assertEquals(Long.MAX_VALUE, row.area.squareMeters)
                assertEquals(FieldClassification.AGRICULTURAL, row.activities.classification)
                assertEquals(row.createdAt, row.modifiedAt)
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `ambiguous live creation retry reuses identity and ignores extra taps`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            try {
                val repository = T5ProbeRepository()
                val model = FieldFormViewModel(repository)
                model.onNameChange("Cañada")
                model.onAreaChange("0,0001")
                model.onLivestockChange(true)
                val reply = CompletableDeferred<Unit>()
                repository.afterWrite = { reply.await() }
                model.save()
                model.save()
                runCurrent()
                assertEquals(FieldSaveStatus.SAVING, model.uiState.value.saveStatus)
                assertFalse(model.uiState.value.canEdit)
                assertEquals(1, repository.creates.size)
                val committed = repository.rows.value.single()
                assertEquals(1L, committed.area.squareMeters)
                assertEquals(FieldClassification.LIVESTOCK, committed.activities.classification)
                reply.completeExceptionally(IOException("reply lost"))
                runCurrent()
                assertEquals(FieldSaveStatus.FAILED, model.uiState.value.saveStatus)
                assertTrue(model.uiState.value.isDirty)
                assertEquals("Cañada", model.uiState.value.name)
                repository.afterWrite = {}
                repository.now = repository.now.plusSeconds(88)
                model.save()
                runCurrent()
                assertEquals(FieldSaveStatus.SAVED, model.uiState.value.saveStatus)
                assertEquals(listOf(committed.id, committed.id), repository.creates)
                assertEquals(committed, repository.rows.value.single())
            } finally {
                Dispatchers.resetMain()
            }
        }
}

internal class T5ProbeRepository : FieldRepository {
    val rows = MutableStateFlow(emptyList<Field>())
    val creates = mutableListOf<FieldId>()
    val edits = mutableListOf<FieldId>()
    var now: Instant = Instant.parse("2026-02-12T10:15:30.123456789Z")
    var beforeWrite: suspend () -> Unit = {}
    var afterWrite: suspend () -> Unit = {}
    var observe: (FieldId) -> kotlinx.coroutines.flow.Flow<Field?> = { id ->
        rows.map { list -> list.find { it.id == id } }
    }

    override fun fields() = rows

    override fun field(id: FieldId) = flow { emitAll(observe(id)) }

    override fun count() = rows.map { it.size }

    override fun totalArea() = rows.map { list -> list.map { it.area }.reduceOrNull(Hectares::plus) }

    override suspend fun create(
        id: FieldId,
        values: FieldValues,
        boundary: com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary?,
    ): FieldSaveResult {
        creates += id
        beforeWrite()
        return commit(createField(rows.value.find { it.id == id }, id, values, now, boundary))
    }

    override suspend fun edit(
        id: FieldId,
        values: FieldValues,
    ): FieldSaveResult {
        edits += id
        beforeWrite()
        return commit(editField(rows.value.find { it.id == id }, id, values, now))
    }

    override suspend fun setBoundary(
        id: FieldId,
        boundary: com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary,
    ): FieldSaveResult {
        beforeWrite()
        return commit(
            com.joseslavkis.agro.mobile.core.domain.fields.setFieldBoundary(
                rows.value.find { it.id == id },
                id,
                boundary,
                now,
            ),
        )
    }

    override suspend fun clearBoundary(id: FieldId): FieldSaveResult {
        beforeWrite()
        return commit(
            com.joseslavkis.agro.mobile.core.domain.fields.clearFieldBoundary(
                rows.value.find { it.id == id },
                id,
                now,
            ),
        )
    }

    private suspend fun commit(result: FieldSaveResult): FieldSaveResult {
        if (result is FieldSaveResult.Saved) {
            val row = result.field
            if (rows.value.any { it.id == row.id }) {
                rows.value = rows.value.map { if (it.id == row.id) row else it }
            } else {
                rows.value = rows.value + row
            }
            afterWrite()
        }
        return result
    }
}
