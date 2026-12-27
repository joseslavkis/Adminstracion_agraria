package com.joseslavkis.agro.mobile

import android.app.Application
import android.content.Context
import androidx.room.Room
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.fields.RoomFieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository

class AgroApplication : Application() {
    val container: AgroContainer by lazy { AgroContainer(this) }
}

class AgroContainer(
    context: Context,
) {
    private val database: AgroDatabase =
        Room
            .databaseBuilder(context.applicationContext, AgroDatabase::class.java, AgroDatabase.DATABASE_NAME)
            .build()

    val fieldRepository: FieldRepository = RoomFieldRepository(database)
}
