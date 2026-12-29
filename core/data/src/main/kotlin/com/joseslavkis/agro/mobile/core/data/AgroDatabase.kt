package com.joseslavkis.agro.mobile.core.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.joseslavkis.agro.mobile.core.data.fields.FieldDao
import com.joseslavkis.agro.mobile.core.data.fields.FieldEntity

@Database(
    entities = [FieldEntity::class],
    version = 2,
    exportSchema = true,
)
abstract class AgroDatabase : RoomDatabase() {
    internal abstract fun fieldDao(): FieldDao

    companion object {
        const val DATABASE_NAME = "agro.db"

        val MIGRATION_1_2 =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `fields` ADD COLUMN `boundaryGeoJson` TEXT")
                }
            }
    }
}
