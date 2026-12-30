package com.joseslavkis.agro.mobile.core.domain.rainfall

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RainfallTest {
    private val a = requireNotNull(FieldId.parse("A"))
    private val b = requireNotNull(FieldId.parse("B"))
    private val day = LocalDate.of(2024, 2, 29)

    @Test
    fun `accepts exact tenths with Argentine or dot notation including explicit zero`() {
        mapOf("12" to 120L, " 12,5 " to 125L, "0.20" to 2L, "0" to 0L, "00,00" to 0L).forEach { (raw, expected) ->
            assertEquals(expected, RainfallAmount.parse(raw)?.tenths)
        }
        assertEquals("12.5", RainfallAmount.parse("12,500").toString())
        assertEquals(Long.MAX_VALUE, RainfallAmount.parse("922337203685477580,7")?.tenths)
    }

    @Test
    fun `rejects malformed negative overflowing and inexact readings without rounding`() {
        listOf("", "-0", "-0,1", "+1", "1,2.3", "1e2", "1 000", "1,", ",2", "0,25", "922337203685477580,8")
            .forEach { assertNull(RainfallAmount.parse(it), it) }
        assertNull(RainfallAmount.fromTenths(-1))
    }

    @Test
    fun `accepts past and current civil dates but rejects invalid or future days and reversed ranges`() {
        assertNull(parseRainfallDay("2023-02-29", day))
        assertNull(parseRainfallDay("2024-03-01", day))
        assertEquals(day, parseRainfallDay("2024-02-29", day))
        assertEquals(day.minusDays(1), parseRainfallDay("2024-02-28", day))
        assertFailsWith<IllegalArgumentException> { RainfallRange(day, day.minusDays(1)) }
    }

    @Test
    fun `sums multiple readings on one day but keeps fields separate and displays missing differently from zero`() {
        val c = requireNotNull(FieldId.parse("C"))
        val stats =
            summarizeRainfall(
                fieldIds = listOf(a, b, c, a),
                range = RainfallRange(day.minusDays(1), day.plusDays(1)),
                readings =
                    listOf(
                        reading(a, day, "10,5"),
                        reading(a, day, "12.5"),
                        reading(a, day.plusDays(1), "0"),
                        reading(b, day, "23"),
                    ),
                granularity = RainfallGranularity.DAY,
            )
        assertEquals(listOf(a, b, c), stats.map { it.fieldId })
        val (first, second, absent) = stats
        assertEquals(230.toBigInteger(), first.totalTenths)
        assertEquals(230.toBigInteger(), second.totalTenths)
        assertEquals(1, first.rainyDays)
        assertEquals(day, first.wettestDay?.start)
        assertEquals(day.plusDays(1), first.lastRecordedOn)
        assertEquals(listOf(230.toBigInteger(), BigInteger.ZERO), first.buckets.map { it.tenths })
        assertEquals(listOf(230.toBigInteger(), 230.toBigInteger()), first.buckets.map { it.cumulativeTenths })
        assertNull(absent.totalTenths)
        assertEquals(emptyList(), absent.buckets)
    }

    @Test
    fun `groups only in-range observations by Monday calendar month or calendar year`() {
        val range = RainfallRange(day.minusDays(2), day.plusDays(1))
        val data = listOf(reading(a, day.minusDays(3), "9"), reading(a, day, "2"), reading(a, day.plusDays(1), "3"))

        fun groups(unit: RainfallGranularity) = summarizeRainfall(listOf(a), range, data, unit).single().buckets

        assertEquals(
            listOf(LocalDate.of(2024, 2, 26) to 50.toBigInteger()),
            groups(RainfallGranularity.WEEK).map { it.start to it.tenths },
        )
        assertEquals(
            listOf(LocalDate.of(2024, 2, 1), LocalDate.of(2024, 3, 1)),
            groups(RainfallGranularity.MONTH).map { it.start },
        )
        assertEquals(
            listOf(LocalDate.of(2024, 1, 1) to 50.toBigInteger()),
            groups(RainfallGranularity.YEAR).map { it.start to it.tenths },
        )
    }

    @Test
    fun `checks cancellation during daily grouping and while producing buckets`() {
        val days = List(20) { day.plusDays(it.toLong()) }
        val readings = days.map { reading(a, it, "1") }
        val range = RainfallRange(days.first(), days.last())
        val cancellationPoints = listOf(3, readings.size + 3, readings.size + days.size + 3)

        cancellationPoints.forEach { cancelAt ->
            var checks = 0
            assertFailsWith<CancellationException> {
                summarizeRainfall(listOf(a), range, readings, RainfallGranularity.DAY) {
                    if (++checks == cancelAt) throw CancellationException("Scale changed")
                }
            }
            assertEquals(cancelAt, checks)
        }
    }

    @Test
    fun `computes exact totals even when a valid set exceeds a single reading storage unit`() {
        val largest = "922337203685477580,7"
        val summary =
            summarizeRainfall(
                listOf(a),
                RainfallRange(day, day),
                listOf(reading(a, day, largest), reading(a, day, "0.1")),
                RainfallGranularity.DAY,
            ).single()
        assertEquals(Long.MAX_VALUE.toBigInteger() + BigInteger.ONE, summary.totalTenths)
    }

    private fun reading(
        fieldId: FieldId,
        on: LocalDate,
        amount: String,
    ) = RainfallReading(
        id = RainfallId.generate(),
        fieldId = fieldId,
        on = on,
        amount = assertNotNull(RainfallAmount.parse(amount)),
        notes = null,
        createdAt = Instant.EPOCH,
        modifiedAt = Instant.EPOCH,
    )
}
