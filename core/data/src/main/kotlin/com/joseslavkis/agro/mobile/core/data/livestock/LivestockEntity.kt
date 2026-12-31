package com.joseslavkis.agro.mobile.core.data.livestock

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import com.joseslavkis.agro.mobile.core.data.fields.FieldSectorEntity
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "livestock_operations",
    foreignKeys = [
        ForeignKey(
            entity = LivestockOperationEntity::class,
            parentColumns = ["id"],
            childColumns = ["correctsOperationId"],
            onDelete = ForeignKey.RESTRICT,
            onUpdate = ForeignKey.NO_ACTION,
        ),
    ],
    indices = [
        Index(value = ["sequenceOrder"], unique = true),
        Index(value = ["effectiveOn", "sequenceOrder"]),
        Index(value = ["correctsOperationId"]),
    ],
)
internal data class LivestockOperationEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val effectiveOn: Long,
    val sequenceOrder: Long,
    val recordedAtSeconds: Long,
    val recordedAtNanos: Int,
    val observation: String?,
    val correctsOperationId: String?,
    val payloadDigest: ByteArray,
)

@Entity(
    tableName = "livestock_entries",
    foreignKeys = [
        ForeignKey(
            entity = LivestockOperationEntity::class,
            parentColumns = ["id"],
            childColumns = ["operationId"],
            onDelete = ForeignKey.RESTRICT,
            onUpdate = ForeignKey.NO_ACTION,
        ),
        ForeignKey(
            entity = FieldSectorEntity::class,
            parentColumns = ["id"],
            childColumns = ["sectorId"],
            onDelete = ForeignKey.RESTRICT,
            onUpdate = ForeignKey.NO_ACTION,
        ),
    ],
    indices = [
        Index(value = ["operationId"]),
        Index(value = ["sectorId", "categoryId"]),
        Index(value = ["fieldId"]),
    ],
)
internal data class LivestockEntryEntity(
    @PrimaryKey val id: String,
    val operationId: String,
    val sectorId: String,
    val fieldId: String,
    val categoryId: String,
    val deltaHead: Long,
)

internal data class SectorCategorySumRow(
    val sectorId: String,
    val fieldId: String,
    val categoryId: String,
    val head: Long,
)

internal data class DailyDeltaRow(
    val epochDay: Long,
    val deltaHead: Long,
)

internal data class LedgerJoinRow(
    @Embedded val entry: LivestockEntryEntity,
    val effectiveOn: Long,
    val sequenceOrder: Long,
)

// One ledger DAO keeps operation and entry reads inside the repository transaction.
@Suppress("TooManyFunctions")
@Dao
internal interface LivestockDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertOperation(operation: LivestockOperationEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertEntries(entries: List<LivestockEntryEntity>)

    @Query("SELECT payloadDigest FROM livestock_operations WHERE id = :id")
    suspend fun operationDigest(id: String): ByteArray?

    @Query("SELECT * FROM livestock_operations WHERE id = :id")
    suspend fun findOperation(id: String): LivestockOperationEntity?

    @Query("SELECT COALESCE(MAX(sequenceOrder), 0) + 1 FROM livestock_operations")
    suspend fun nextSequenceOrder(): Long

    @Query("SELECT * FROM livestock_entries WHERE operationId = :operationId ORDER BY rowid ASC")
    suspend fun entriesForOperation(operationId: String): List<LivestockEntryEntity>

    @Query("SELECT * FROM livestock_entries WHERE operationId IN (:operationIds) ORDER BY rowid ASC")
    suspend fun entriesForOperations(operationIds: List<String>): List<LivestockEntryEntity>

    @Query(
        "SELECT e.*, o.effectiveOn AS effectiveOn, o.sequenceOrder AS sequenceOrder " +
            "FROM livestock_entries e INNER JOIN livestock_operations o ON o.id = e.operationId " +
            "WHERE e.sectorId IN (:sectorIds) " +
            "ORDER BY o.effectiveOn ASC, o.sequenceOrder ASC, e.rowid ASC",
    )
    suspend fun ledgerRowsForSectors(sectorIds: List<String>): List<LedgerJoinRow>

    @Query(
        "SELECT sectorId, fieldId, categoryId, SUM(deltaHead) AS head FROM livestock_entries " +
            "GROUP BY sectorId, categoryId ORDER BY sectorId ASC, categoryId ASC",
    )
    fun sectorCategorySums(): Flow<List<SectorCategorySumRow>>

    @Query(
        "SELECT DISTINCT e.sectorId FROM livestock_entries e " +
            "INNER JOIN livestock_operations o ON o.id = e.operationId " +
            "WHERE o.kind = 'initial_load' ORDER BY e.sectorId ASC",
    )
    fun baselineSectorIds(): Flow<List<String>>

    @Query(
        "SELECT o.* FROM livestock_operations o " +
            "WHERE (:sectorId IS NULL OR EXISTS (" +
            "SELECT 1 FROM livestock_entries e WHERE e.operationId = o.id AND e.sectorId = :sectorId)) " +
            "AND (:fieldId IS NULL OR EXISTS (" +
            "SELECT 1 FROM livestock_entries e WHERE e.operationId = o.id AND e.fieldId = :fieldId)) " +
            "AND (:categoryId IS NULL OR EXISTS (" +
            "SELECT 1 FROM livestock_entries e WHERE e.operationId = o.id AND e.categoryId = :categoryId)) " +
            "AND (:fromEpoch IS NULL OR o.effectiveOn >= :fromEpoch) " +
            "AND (:toEpoch IS NULL OR o.effectiveOn <= :toEpoch) " +
            "ORDER BY o.effectiveOn DESC, o.sequenceOrder DESC LIMIT :limit",
    )
    @Suppress("LongParameterList")
    fun historyOperations(
        sectorId: String?,
        fieldId: String?,
        categoryId: String?,
        fromEpoch: Long?,
        toEpoch: Long?,
        limit: Int,
    ): Flow<List<LivestockOperationEntity>>

    @Query(
        "SELECT o.effectiveOn AS epochDay, SUM(e.deltaHead) AS deltaHead " +
            "FROM livestock_entries e INNER JOIN livestock_operations o ON o.id = e.operationId " +
            "WHERE o.effectiveOn <= :toEpoch " +
            "AND (:sectorId IS NULL OR e.sectorId = :sectorId) " +
            "AND (:fieldId IS NULL OR e.fieldId = :fieldId) " +
            "AND (:categoryId IS NULL OR e.categoryId = :categoryId) " +
            "GROUP BY o.effectiveOn ORDER BY o.effectiveOn ASC",
    )
    fun dailyDeltas(
        sectorId: String?,
        fieldId: String?,
        categoryId: String?,
        toEpoch: Long,
    ): Flow<List<DailyDeltaRow>>

    @Query("SELECT EXISTS(SELECT 1 FROM livestock_entries WHERE fieldId = :fieldId)")
    fun hasFieldEntries(fieldId: String): Flow<Boolean>

    @Query("SELECT COUNT(*) FROM livestock_entries WHERE sectorId IN (:sectorIds)")
    suspend fun countEntriesForSectors(sectorIds: List<String>): Int

    @Query("SELECT COALESCE(SUM(deltaHead), 0) FROM livestock_entries WHERE sectorId = :sectorId")
    suspend fun headSumForSector(sectorId: String): Long

    @Query("SELECT COUNT(*) FROM livestock_entries WHERE fieldId = :fieldId")
    suspend fun countEntriesForField(fieldId: String): Int
}
