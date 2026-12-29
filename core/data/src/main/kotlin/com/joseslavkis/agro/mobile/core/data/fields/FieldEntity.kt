package com.joseslavkis.agro.mobile.core.data.fields

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "fields")
internal data class FieldEntity(
    @PrimaryKey val id: String,
    val name: String,
    val areaSquareMeters: Long,
    val agriculture: Boolean,
    val livestock: Boolean,
    val createdAtSeconds: Long,
    val createdAtNanos: Int,
    val modifiedAtSeconds: Long,
    val modifiedAtNanos: Int,
    val boundaryGeoJson: String? = null,
)

@Dao
internal interface FieldDao {
    @Query("SELECT * FROM fields ORDER BY createdAtSeconds ASC, createdAtNanos ASC, id ASC")
    fun fields(): Flow<List<FieldEntity>>

    @Query("SELECT * FROM fields WHERE id = :id")
    fun field(id: String): Flow<FieldEntity?>

    @Query("SELECT * FROM fields WHERE id = :id")
    suspend fun find(id: String): FieldEntity?

    @Query("SELECT COUNT(*) FROM fields")
    fun count(): Flow<Int>

    @Query("SELECT SUM(areaSquareMeters) FROM fields")
    fun totalAreaSquareMeters(): Flow<Long?>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(field: FieldEntity)

    @Update
    suspend fun update(field: FieldEntity): Int
}
