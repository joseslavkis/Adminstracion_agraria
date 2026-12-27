package com.joseslavkis.agro.mobile.core.data

import androidx.room.Database
import androidx.room.RoomDatabase
import com.joseslavkis.agro.mobile.core.data.fields.FieldDao
import com.joseslavkis.agro.mobile.core.data.fields.FieldEntity

@Database(
    entities = [FieldEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class AgroDatabase : RoomDatabase() {
    internal abstract fun fieldDao(): FieldDao

    companion object {
        const val DATABASE_NAME = "agro.db"
    }
}
