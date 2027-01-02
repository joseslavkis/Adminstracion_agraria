package com.joseslavkis.agro.mobile.core.data.fields

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "field_sectors",
    foreignKeys = [
        ForeignKey(
            entity = FieldEntity::class,
            parentColumns = ["id"],
            childColumns = ["fieldId"],
            onDelete = ForeignKey.RESTRICT,
            onUpdate = ForeignKey.NO_ACTION,
        ),
    ],
    indices = [Index("fieldId")],
)
internal data class FieldSectorEntity(
    @PrimaryKey val id: String,
    val fieldId: String,
    val classification: String,
    val name: String?,
    val geometryGeoJson: String,
    val createdAtSeconds: Long,
    val createdAtNanos: Int,
    val modifiedAtSeconds: Long,
    val modifiedAtNanos: Int,
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false,
    @ColumnInfo(defaultValue = "0") val wholeField: Boolean = false,
)

@Dao
internal interface FieldSectorDao {
    @Query(
        "SELECT * FROM field_sectors WHERE fieldId = :fieldId AND archived = 0 " +
            "ORDER BY createdAtSeconds ASC, createdAtNanos ASC, id ASC",
    )
    fun sectors(fieldId: String): Flow<List<FieldSectorEntity>>

    @Query(
        "SELECT * FROM field_sectors WHERE fieldId = :fieldId AND archived = 1 " +
            "ORDER BY createdAtSeconds ASC, createdAtNanos ASC, id ASC",
    )
    fun archivedSectors(fieldId: String): Flow<List<FieldSectorEntity>>

    @Query("SELECT * FROM field_sectors WHERE id = :id")
    fun sector(id: String): Flow<FieldSectorEntity?>

    @Query(
        "SELECT * FROM field_sectors WHERE fieldId = :fieldId " +
            "ORDER BY createdAtSeconds ASC, createdAtNanos ASC, id ASC",
    )
    suspend fun findForField(fieldId: String): List<FieldSectorEntity>

    @Query("SELECT * FROM field_sectors WHERE id = :id")
    suspend fun find(id: String): FieldSectorEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(sector: FieldSectorEntity)

    @Update
    suspend fun update(sector: FieldSectorEntity): Int

    @Query("DELETE FROM field_sectors WHERE id = :id")
    suspend fun delete(id: String): Int
}

internal fun FieldSectorEntity.toSector(): FieldSector =
    FieldSector(
        id = SectorId.parse(id) ?: error("Stored sector id must not be blank"),
        fieldId = FieldId.parse(fieldId) ?: error("Stored sector field id must not be blank"),
        classification =
            SectorClassification.entries.singleOrNull { it.name == classification }
                ?: error("Stored sector classification is invalid"),
        name = name?.let { SectorName.parse(it) ?: error("Stored sector name must not be blank") },
        geometry =
            SectorGeometryGeoJson.decode(geometryGeoJson)
                ?: error("Stored sector geometry must be valid WGS84 GeoJSON"),
        createdAt = storedInstant(createdAtSeconds, createdAtNanos),
        modifiedAt = storedInstant(modifiedAtSeconds, modifiedAtNanos),
        archived = archived,
        wholeField = wholeField,
    )

internal fun FieldSector.toEntity(): FieldSectorEntity =
    FieldSectorEntity(
        id = id.value,
        fieldId = fieldId.value,
        classification = classification.name,
        name = name?.value,
        geometryGeoJson = SectorGeometryGeoJson.encode(geometry),
        createdAtSeconds = createdAt.epochSecond,
        createdAtNanos = createdAt.nano,
        modifiedAtSeconds = modifiedAt.epochSecond,
        modifiedAtNanos = modifiedAt.nano,
        archived = archived,
        wholeField = wholeField,
    )
