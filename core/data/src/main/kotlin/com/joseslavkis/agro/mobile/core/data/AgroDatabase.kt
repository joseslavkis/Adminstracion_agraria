package com.joseslavkis.agro.mobile.core.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.joseslavkis.agro.mobile.core.data.fields.FieldDao
import com.joseslavkis.agro.mobile.core.data.fields.FieldEntity
import com.joseslavkis.agro.mobile.core.data.fields.FieldSectorDao
import com.joseslavkis.agro.mobile.core.data.fields.FieldSectorEntity
import com.joseslavkis.agro.mobile.core.data.livestock.LivestockDao
import com.joseslavkis.agro.mobile.core.data.livestock.LivestockEntryEntity
import com.joseslavkis.agro.mobile.core.data.livestock.LivestockOperationEntity
import com.joseslavkis.agro.mobile.core.data.rainfall.RainfallDao
import com.joseslavkis.agro.mobile.core.data.rainfall.RainfallEntity
import com.joseslavkis.agro.mobile.core.data.rainfall.RainfallReceipt

private const val RAINFALL_SCHEMA_VERSION = 3
private const val SECTOR_SCHEMA_VERSION = 4
private const val LIVESTOCK_SCHEMA_VERSION = 5
private const val ARCHIVED_SECTOR_SCHEMA_VERSION = 6
private const val WHOLE_FIELD_SECTOR_SCHEMA_VERSION = 7

@Database(
    entities = [
        FieldEntity::class,
        FieldSectorEntity::class,
        RainfallEntity::class,
        RainfallReceipt::class,
        LivestockOperationEntity::class,
        LivestockEntryEntity::class,
    ],
    version = WHOLE_FIELD_SECTOR_SCHEMA_VERSION,
    exportSchema = true,
)
abstract class AgroDatabase : RoomDatabase() {
    internal abstract fun fieldDao(): FieldDao

    internal abstract fun fieldSectorDao(): FieldSectorDao

    internal abstract fun rainfallDao(): RainfallDao

    internal abstract fun livestockDao(): LivestockDao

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

        val MIGRATION_4_5 =
            object : Migration(SECTOR_SCHEMA_VERSION, LIVESTOCK_SCHEMA_VERSION) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `livestock_operations` (" +
                            "`id` TEXT NOT NULL, `kind` TEXT NOT NULL, `effectiveOn` INTEGER NOT NULL, " +
                            "`sequenceOrder` INTEGER NOT NULL, `recordedAtSeconds` INTEGER NOT NULL, " +
                            "`recordedAtNanos` INTEGER NOT NULL, `observation` TEXT, " +
                            "`correctsOperationId` TEXT, `payloadDigest` BLOB NOT NULL, PRIMARY KEY(`id`), " +
                            "FOREIGN KEY(`correctsOperationId`) REFERENCES `livestock_operations`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE RESTRICT )",
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `livestock_entries` (" +
                            "`id` TEXT NOT NULL, `operationId` TEXT NOT NULL, `sectorId` TEXT NOT NULL, " +
                            "`fieldId` TEXT NOT NULL, `categoryId` TEXT NOT NULL, `deltaHead` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`id`), " +
                            "FOREIGN KEY(`operationId`) REFERENCES `livestock_operations`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE RESTRICT , " +
                            "FOREIGN KEY(`sectorId`) REFERENCES `field_sectors`(`id`) " +
                            "ON UPDATE NO ACTION ON DELETE RESTRICT )",
                    )
                    db.execSQL(
                        "CREATE UNIQUE INDEX IF NOT EXISTS `index_livestock_operations_sequenceOrder` " +
                            "ON `livestock_operations` (`sequenceOrder`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_livestock_operations_effectiveOn_sequenceOrder` " +
                            "ON `livestock_operations` (`effectiveOn`, `sequenceOrder`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_livestock_operations_correctsOperationId` " +
                            "ON `livestock_operations` (`correctsOperationId`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_livestock_entries_operationId` " +
                            "ON `livestock_entries` (`operationId`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_livestock_entries_sectorId_categoryId` " +
                            "ON `livestock_entries` (`sectorId`, `categoryId`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_livestock_entries_fieldId` " +
                            "ON `livestock_entries` (`fieldId`)",
                    )
                }
            }

        val MIGRATION_5_6 =
            object : Migration(LIVESTOCK_SCHEMA_VERSION, ARCHIVED_SECTOR_SCHEMA_VERSION) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "ALTER TABLE `field_sectors` ADD COLUMN `archived` INTEGER NOT NULL DEFAULT 0",
                    )
                }
            }

        val MIGRATION_6_7 =
            object : Migration(ARCHIVED_SECTOR_SCHEMA_VERSION, WHOLE_FIELD_SECTOR_SCHEMA_VERSION) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "ALTER TABLE `field_sectors` ADD COLUMN `wholeField` INTEGER NOT NULL DEFAULT 0",
                    )
                }
            }
    }
}
