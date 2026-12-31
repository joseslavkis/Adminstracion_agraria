package com.joseslavkis.agro.mobile.core.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.joseslavkis.agro.mobile.core.data.fields.FieldDao
import com.joseslavkis.agro.mobile.core.data.fields.FieldEntity
import com.joseslavkis.agro.mobile.core.data.fields.FieldSectorDao
import com.joseslavkis.agro.mobile.core.data.fields.FieldSectorEntity
import com.joseslavkis.agro.mobile.core.data.rainfall.RainfallDao
import com.joseslavkis.agro.mobile.core.data.rainfall.RainfallEntity
import com.joseslavkis.agro.mobile.core.data.rainfall.RainfallReceipt

private const val RAINFALL_SCHEMA_VERSION = 3
private const val SECTOR_SCHEMA_VERSION = 4

@Database(
    entities = [FieldEntity::class, FieldSectorEntity::class, RainfallEntity::class, RainfallReceipt::class],
    version = SECTOR_SCHEMA_VERSION,
    exportSchema = true,
)
abstract class AgroDatabase : RoomDatabase() {
    internal abstract fun fieldDao(): FieldDao

    internal abstract fun fieldSectorDao(): FieldSectorDao

    internal abstract fun rainfallDao(): RainfallDao

    companion object {
        const val DATABASE_NAME = "agro.db"

        val MIGRATION_1_2 =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `fields` ADD COLUMN `boundaryGeoJson` TEXT")
                }
            }

        val MIGRATION_2_3 =
            object : Migration(2, RAINFALL_SCHEMA_VERSION) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `rainfall_readings` (
                            `id` TEXT NOT NULL, `fieldId` TEXT NOT NULL, `epochDay` INTEGER NOT NULL,
                            `tenths` INTEGER NOT NULL, `notes` TEXT, `createdAtSeconds` INTEGER NOT NULL,
                            `createdAtNanos` INTEGER NOT NULL, `modifiedAtSeconds` INTEGER NOT NULL,
                            `modifiedAtNanos` INTEGER NOT NULL, PRIMARY KEY(`id`),
                            FOREIGN KEY(`fieldId`) REFERENCES `fields`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT
                        )
                        """.trimIndent(),
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_rainfall_readings_fieldId_epochDay` " +
                            "ON `rainfall_readings` (`fieldId`, `epochDay`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_rainfall_readings_epochDay` " +
                            "ON `rainfall_readings` (`epochDay`)",
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `rainfall_receipts` " +
                            "(`operationId` TEXT NOT NULL PRIMARY KEY, `payloadDigest` BLOB NOT NULL)",
                    )
                }
            }

        val MIGRATION_3_4 =
            object : Migration(RAINFALL_SCHEMA_VERSION, SECTOR_SCHEMA_VERSION) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `field_sectors` (" +
                            "`id` TEXT NOT NULL, `fieldId` TEXT NOT NULL, `classification` TEXT NOT NULL, " +
                            "`name` TEXT, `geometryGeoJson` TEXT NOT NULL, `createdAtSeconds` INTEGER NOT NULL, " +
                            "`createdAtNanos` INTEGER NOT NULL, `modifiedAtSeconds` INTEGER NOT NULL, " +
                            "`modifiedAtNanos` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
                            "FOREIGN KEY(`fieldId`) REFERENCES `fields`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_field_sectors_fieldId` ON `field_sectors` (`fieldId`)",
                    )
                }
            }
    }
}
