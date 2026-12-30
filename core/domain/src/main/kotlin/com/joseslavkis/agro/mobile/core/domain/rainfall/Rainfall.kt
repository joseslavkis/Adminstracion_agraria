package com.joseslavkis.agro.mobile.core.domain.rainfall

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.UUID

@JvmInline
value class RainfallId private constructor(
    val value: String,
) {
    companion object {
        fun parse(raw: String): RainfallId? = raw.takeIf { it.isNotBlank() }?.let(::RainfallId)

        fun generate(): RainfallId = RainfallId(UUID.randomUUID().toString())
    }
}

/** Exact precipitation in tenths of a millimeter, including explicit zero. */
@JvmInline
value class RainfallAmount private constructor(
    val tenths: Long,
) {
    override fun toString(): String {
        val whole = tenths / TENTHS_PER_MM
        val remainder = tenths % TENTHS_PER_MM
        return if (remainder == 0L) whole.toString() else "$whole.$remainder"
    }

    companion object {
        private const val TENTHS_PER_MM = 10L
        private val decimal = Regex("([0-9]+)(?:[.,]([0-9])0*)?")

        fun parse(raw: String): RainfallAmount? {
            val match = decimal.matchEntire(raw.trim()) ?: return null
            val (whole, fraction) = match.destructured
            val fixedDigits = whole.trimStart('0') + fraction.ifEmpty { "0" }
            return fixedDigits.toLongOrNull()?.let(::RainfallAmount)
        }

        fun fromTenths(value: Long): RainfallAmount? = value.takeIf { it >= 0L }?.let(::RainfallAmount)
    }
}

data class RainfallReading(
    val id: RainfallId,
    val fieldId: FieldId,
    val on: LocalDate,
    val amount: RainfallAmount,
    val notes: String?,
    val createdAt: Instant,
    val modifiedAt: Instant,
)

fun parseRainfallDay(
    raw: String,
    today: LocalDate,
): LocalDate? =
    try {
        LocalDate.parse(raw).takeUnless { it.isAfter(today) }
    } catch (_: DateTimeParseException) {
        null
    }
