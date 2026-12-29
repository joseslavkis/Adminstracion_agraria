package com.joseslavkis.agro.mobile.core.data.rainfall

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import com.joseslavkis.agro.mobile.core.data.fields.FieldEntity
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "rainfall_readings",
    foreignKeys = [
        ForeignKey(
            entity = FieldEntity::class,
            parentColumns = ["id"],
            childColumns = ["fieldId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [Index(value = ["fieldId", "epochDay"]), Index(value = ["epochDay"])],
)
internal data class RainfallEntity(
    @PrimaryKey val id: String,
    val fieldId: String,
    val epochDay: Long,
    val tenths: Long,
    val notes: String?,
    val createdAtSeconds: Long,
    val createdAtNanos: Int,
    val modifiedAtSeconds: Long,
    val modifiedAtNanos: Int,
)

// Keep only the retry token and its digest, not a copy of the rainfall or a link between readings.
@Entity(tableName = "rainfall_receipts")
internal data class RainfallReceipt(
    @PrimaryKey val operationId: String,
    val payloadDigest: ByteArray,
)

private const val HISTORY_ORDER = " ORDER BY epochDay DESC, createdAtSeconds DESC, createdAtNanos DESC, id ASC"

@Dao
internal interface RainfallDao {
    @Query("SELECT * FROM rainfall_readings WHERE epochDay BETWEEN :start AND :end" + HISTORY_ORDER)
    fun readings(
        start: Long,
        end: Long,
    ): Flow<List<RainfallEntity>>

    @Query(
        "SELECT * FROM rainfall_readings WHERE fieldId IN (:fieldIds)" +
            " AND epochDay BETWEEN :start AND :end" + HISTORY_ORDER,
    )
    fun readingsForFields(
        fieldIds: List<String>,
        start: Long,
        end: Long,
    ): Flow<List<RainfallEntity>>

    @Query("SELECT * FROM rainfall_readings WHERE id = :id")
    suspend fun find(id: String): RainfallEntity?

    @Query("SELECT payloadDigest FROM rainfall_receipts WHERE operationId = :id")
    suspend fun recordedDigest(id: String): ByteArray?

    @Insert
    suspend fun register(receipt: RainfallReceipt)

    @Insert
    suspend fun insert(readings: List<RainfallEntity>)

    @Update
    suspend fun update(reading: RainfallEntity): Int

    @Query("DELETE FROM rainfall_readings WHERE id = :id")
    suspend fun delete(id: String): Int
}
