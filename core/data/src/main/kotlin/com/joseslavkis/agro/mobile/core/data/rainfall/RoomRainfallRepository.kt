package com.joseslavkis.agro.mobile.core.data.rainfall

import androidx.room.withTransaction
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallAmount
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallBatch
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRange
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallReading
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRepository
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallValues
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallWriteResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

private const val MAX_INDEXED_SELECTION = 900

class RoomRainfallRepository(
    private val database: AgroDatabase,
    private val clock: Clock = Clock.systemUTC(),
    private val today: () -> LocalDate = LocalDate::now,
) : RainfallRepository {
    private val dao = database.rainfallDao()

    override fun readings(
        fieldIds: Set<FieldId>?,
        range: RainfallRange,
    ): Flow<List<RainfallReading>> {
        val selection = fieldIds?.mapTo(hashSetOf(), FieldId::value)
        val start = range.start.toEpochDay()
        val end = range.endInclusive.toEpochDay()
        val rows =
            when {
                selection == null -> dao.readings(start, end)

                selection.isEmpty() -> flowOf(emptyList())

                selection.size <= MAX_INDEXED_SELECTION -> dao.readingsForFields(selection.toList(), start, end)

                // Keep one date-bounded query without exceeding SQLite's bind variable limit.
                else -> dao.readings(start, end).map { list -> list.filter { it.fieldId in selection } }
            }
        return rows.map { list -> list.map(RainfallEntity::toReading) }
    }

    override suspend fun find(id: RainfallId): RainfallReading? = dao.find(id.value)?.toReading()

    override suspend fun record(batch: RainfallBatch): RainfallWriteResult {
        val digest = batch.payloadDigest()
        return database.withTransaction {
            val recorded = dao.recordedDigest(batch.operationId)
            if (recorded != null) {
                return@withTransaction if (recorded.contentEquals(digest)) {
                    RainfallWriteResult.SAVED
                } else {
                    RainfallWriteResult.OPERATION_CONFLICT
                }
            }
            if (batch.values.on.isAfter(today())) return@withTransaction RainfallWriteResult.FUTURE_DAY
            val now = clock.instant()
            dao.register(RainfallReceipt(batch.operationId, digest))
            dao.insert(batch.fieldIds.map { fieldId -> batch.values.toNewEntity(fieldId, now) })
            RainfallWriteResult.SAVED
        }
    }

    override suspend fun edit(
        id: RainfallId,
        values: RainfallValues,
    ): RainfallWriteResult =
        database.withTransaction {
            val previous = dao.find(id.value) ?: return@withTransaction RainfallWriteResult.NOT_FOUND
            if (values.on.isAfter(today())) return@withTransaction RainfallWriteResult.FUTURE_DAY
            val changed =
                previous.copy(
                    epochDay = values.on.toEpochDay(),
                    tenths = values.amount.tenths,
                    notes = normalizeNotes(values.notes),
                )
            if (changed != previous) {
                val lastModified = Instant.ofEpochSecond(previous.modifiedAtSeconds, previous.modifiedAtNanos.toLong())
                val now = maxOf(clock.instant(), lastModified)
                dao.update(changed.copy(modifiedAtSeconds = now.epochSecond, modifiedAtNanos = now.nano))
            }
            RainfallWriteResult.SAVED
        }

    override suspend fun delete(id: RainfallId): Boolean = dao.delete(id.value) == 1
}

private fun normalizeNotes(notes: String?): String? = notes?.trim()?.takeIf(String::isNotEmpty)

private fun RainfallBatch.payloadDigest(): ByteArray {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { output ->
        // Keep this framing stable so a committed operation remains retryable across releases.
        output.writeLong(values.on.toEpochDay())
        output.writeLong(values.amount.tenths)
        output.writeFramed(normalizeNotes(values.notes).orEmpty())
        output.writeInt(fieldIds.size)
        fieldIds.map(FieldId::value).sorted().forEach(output::writeFramed)
    }
    return MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())
}

private fun DataOutputStream.writeFramed(value: String) {
    writeInt(value.length)
    writeChars(value)
}

private fun RainfallValues.toNewEntity(
    fieldId: FieldId,
    now: Instant,
) = RainfallEntity(
    id = RainfallId.generate().value,
    fieldId = fieldId.value,
    epochDay = on.toEpochDay(),
    tenths = amount.tenths,
    notes = normalizeNotes(notes),
    createdAtSeconds = now.epochSecond,
    createdAtNanos = now.nano,
    modifiedAtSeconds = now.epochSecond,
    modifiedAtNanos = now.nano,
)

private fun RainfallEntity.toReading() =
    RainfallReading(
        id = requireNotNull(RainfallId.parse(id)),
        fieldId = requireNotNull(FieldId.parse(fieldId)),
        on = LocalDate.ofEpochDay(epochDay),
        amount = requireNotNull(RainfallAmount.fromTenths(tenths)),
        notes = notes,
        createdAt = Instant.ofEpochSecond(createdAtSeconds, createdAtNanos.toLong()),
        modifiedAt = Instant.ofEpochSecond(modifiedAtSeconds, modifiedAtNanos.toLong()),
    )
