package com.joseslavkis.agro.mobile.core.data.fields

import android.content.Context
import androidx.room.Room
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

internal class MutableClock(
    var now: Instant,
) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant = now
}

internal class TestDatabases(
    private val context: Context,
) : AutoCloseable {
    private val open = mutableListOf<AgroDatabase>()
    private val fileNames = mutableSetOf<String>()

    fun memory(): AgroDatabase =
        Room
            .inMemoryDatabaseBuilder(context, AgroDatabase::class.java)
            .build()
            .also(open::add)

    fun file(name: String): AgroDatabase {
        fileNames.add(name)
        return Room
            .databaseBuilder(context, AgroDatabase::class.java, name)
            .build()
            .also(open::add)
    }

    fun close(database: AgroDatabase) {
        open.remove(database)
        database.close()
    }

    override fun close() {
        open.forEach(AgroDatabase::close)
        open.clear()
        fileNames.forEach(context::deleteDatabase)
        fileNames.clear()
    }
}

internal fun fieldId(raw: String): FieldId = requireNotNull(FieldId.parse(raw))

internal fun fieldName(raw: String): FieldName = requireNotNull(FieldName.parse(raw))

internal fun hectares(raw: String): Hectares = requireNotNull(Hectares.parse(raw))

internal fun activities(
    agriculture: Boolean,
    livestock: Boolean,
): FieldActivities = requireNotNull(FieldActivities.of(agriculture, livestock))

internal fun values(
    rawName: String,
    rawArea: String,
    agriculture: Boolean,
    livestock: Boolean,
): FieldValues =
    FieldValues(
        name = fieldName(rawName),
        area = hectares(rawArea),
        activities = activities(agriculture, livestock),
    )
