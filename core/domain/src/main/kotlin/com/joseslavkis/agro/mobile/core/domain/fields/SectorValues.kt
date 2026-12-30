package com.joseslavkis.agro.mobile.core.domain.fields

import java.util.UUID

@JvmInline
value class SectorId private constructor(
    val value: String,
) {
    companion object {
        fun parse(raw: String): SectorId? = raw.takeIf { it.isNotBlank() }?.let(::SectorId)

        fun generate(): SectorId = SectorId(UUID.randomUUID().toString())
    }
}

@JvmInline
value class SectorName private constructor(
    val value: String,
) {
    companion object {
        fun parse(raw: String): SectorName? = raw.trim().takeIf { it.isNotEmpty() }?.let(::SectorName)
    }
}

enum class SectorClassification {
    AGRICULTURAL,
    LIVESTOCK,
    NON_PRODUCTIVE,
    ;

    fun isAllowedFor(activities: FieldActivities): Boolean =
        when (this) {
            AGRICULTURAL -> activities.agriculture
            LIVESTOCK -> activities.livestock
            NON_PRODUCTIVE -> true
        }

    companion object {
        fun allowedFor(activities: FieldActivities): List<SectorClassification> =
            entries.filter { classification ->
                classification.isAllowedFor(activities)
            }
    }
}
