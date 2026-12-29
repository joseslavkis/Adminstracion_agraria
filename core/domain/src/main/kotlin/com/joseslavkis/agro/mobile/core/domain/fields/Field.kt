package com.joseslavkis.agro.mobile.core.domain.fields

import java.time.Instant
import java.util.UUID

@JvmInline
value class FieldId private constructor(
    val value: String,
) {
    companion object {
        fun parse(raw: String): FieldId? = raw.takeIf { it.isNotBlank() }?.let { FieldId(it) }

        fun generate(): FieldId = FieldId(UUID.randomUUID().toString())
    }
}

@JvmInline
value class FieldName private constructor(
    val value: String,
) {
    companion object {
        fun parse(raw: String): FieldName? {
            val normalized = raw.trim()
            return normalized.takeIf { it.isNotEmpty() }?.let { FieldName(it) }
        }
    }
}

/**
 * Exact area in hectares with four decimal places (0.0001 ha = 1 m²).
 *
 * Stored as whole square meters to avoid floating-point errors. Non-positive values, precision
 * beyond four decimal places and [Long] overflows are rejected.
 */
@JvmInline
value class Hectares private constructor(
    val squareMeters: Long,
) {
    operator fun plus(other: Hectares): Hectares = Hectares(Math.addExact(squareMeters, other.squareMeters))

    override fun toString(): String {
        val whole = squareMeters / SQUARE_METERS_PER_HECTARE
        val fraction = squareMeters % SQUARE_METERS_PER_HECTARE
        if (fraction == 0L) return whole.toString()
        val fractionText = fraction.toString().padStart(MAX_FRACTION_DIGITS, '0').trimEnd('0')
        return "$whole.$fractionText"
    }

    companion object {
        private const val SQUARE_METERS_PER_HECTARE = 10_000L
        private const val MAX_FRACTION_DIGITS = 4
        private const val DECIMAL_BASE = 10L

        fun parse(raw: String): Hectares? = splitDecimal(raw.trim())?.let(::parseSquareMeters)

        fun fromSquareMeters(squareMeters: Long): Hectares? = squareMeters.takeIf { it > 0L }?.let { Hectares(it) }

        private fun splitDecimal(text: String): Pair<String, String>? {
            val dot = text.indexOf('.')
            val comma = text.indexOf(',')
            if (text.isEmpty() || (dot >= 0 && comma >= 0)) return null

            val separator = if (dot >= 0) dot else comma
            val parts =
                if (separator >= 0) {
                    text.substring(0, separator) to text.substring(separator + 1)
                } else {
                    text to ""
                }
            val validInteger = parts.first.isEmpty() || parts.first.isAsciiDigits()
            val validFraction =
                separator < 0 ||
                    (parts.second.length in 1..MAX_FRACTION_DIGITS && parts.second.isAsciiDigits())
            return parts.takeIf { validInteger && validFraction }
        }

        private fun parseSquareMeters(parts: Pair<String, String>): Hectares? {
            val wholeMeters = parseWholeSquareMeters(parts.first) ?: return null
            val fractionalMeters = parts.second.padEnd(MAX_FRACTION_DIGITS, '0').toLong()
            val total = wholeMeters.takeIf { it <= Long.MAX_VALUE - fractionalMeters }?.plus(fractionalMeters)
            return total?.takeIf { it > 0L }?.let(::Hectares)
        }

        private fun parseWholeSquareMeters(digits: String): Long? {
            var value = 0L
            for (char in digits) {
                value = value.plusDecimalDigit(char) ?: return null
            }
            return value.takeIf { it <= Long.MAX_VALUE / SQUARE_METERS_PER_HECTARE }?.times(SQUARE_METERS_PER_HECTARE)
        }

        private fun Long.plusDecimalDigit(char: Char): Long? {
            val digit = (char - '0').toLong()
            return takeIf { this <= (Long.MAX_VALUE - digit) / DECIMAL_BASE }?.times(DECIMAL_BASE)?.plus(digit)
        }

        private fun String.isAsciiDigits(): Boolean = isNotEmpty() && all { it in '0'..'9' }
    }
}

enum class FieldClassification {
    AGRICULTURAL,
    LIVESTOCK,
    MIXED,
}

data class FieldActivities(
    val agriculture: Boolean,
    val livestock: Boolean,
) {
    init {
        require(agriculture || livestock) {
            "At least one productive activity is required"
        }
    }

    val classification: FieldClassification
        get() =
            when {
                agriculture && livestock -> FieldClassification.MIXED
                agriculture -> FieldClassification.AGRICULTURAL
                else -> FieldClassification.LIVESTOCK
            }

    companion object {
        fun of(
            agriculture: Boolean,
            livestock: Boolean,
        ): FieldActivities? = if (agriculture || livestock) FieldActivities(agriculture, livestock) else null
    }
}

data class FieldValues(
    val name: FieldName,
    val area: Hectares,
    val activities: FieldActivities,
)

data class Field(
    val id: FieldId,
    val name: FieldName,
    val area: Hectares,
    val activities: FieldActivities,
    val createdAt: Instant,
    val modifiedAt: Instant,
    val boundary: FieldBoundary? = null,
) {
    init {
        require(!modifiedAt.isBefore(createdAt)) {
            "The modification timestamp cannot precede the creation timestamp"
        }
    }

    fun edited(
        values: FieldValues,
        at: Instant,
    ): Field =
        copy(
            name = values.name,
            area = values.area,
            activities = values.activities,
            // Keep the modification timestamp monotonic if the device clock moves backwards.
            modifiedAt = maxOf(modifiedAt, at),
        )

    fun withBoundary(
        boundary: FieldBoundary?,
        at: Instant,
    ): Field =
        copy(
            boundary = boundary,
            modifiedAt = maxOf(modifiedAt, at),
        )

    companion object {
        fun create(
            id: FieldId,
            values: FieldValues,
            at: Instant,
            boundary: FieldBoundary? = null,
        ): Field =
            Field(
                id = id,
                name = values.name,
                area = values.area,
                activities = values.activities,
                createdAt = at,
                modifiedAt = at,
                boundary = boundary,
            )
    }
}
