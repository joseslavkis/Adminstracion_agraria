@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase.

package com.joseslavkis.agro.mobile.rainfall

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallGranularity
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRange
import java.math.BigDecimal
import java.math.BigInteger
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val BAR_SHARE = 0.76f
private const val SLOT_CENTER = 0.5f
private val rainfallLocale = Locale.forLanguageTag("es-AR")
private val rainfallDateFormat = DateTimeFormatter.ofPattern("d/M/yyyy", rainfallLocale)
internal val rainfallMonthFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM yyyy", rainfallLocale)

internal fun LocalDate.rainfallLabel(): String = format(rainfallDateFormat)

internal fun BigInteger.rainfallMillimeters(): String {
    val number = BigDecimal(this, 1).stripTrailingZeros().toPlainString()
    return number.replace('.', ',')
}

/**
 * Selected period for the rainfall chart, hoisted above the compact/expanded host branches so
 * expanding, collapsing or changing granularity never resets the inspected period.
 */
@Stable
internal class RainfallChartSelection(
    initialSelectedDay: Long? = null,
) {
    var selectedDay by mutableStateOf(initialSelectedDay)
        private set

    fun select(
        model: RainfallChartModel,
        period: Long,
    ) {
        selectedDay = maxOf(model.range.start, model.startOfPeriod(period)).toEpochDay()
    }

    fun activePeriod(
        model: RainfallChartModel,
        observed: List<Long>,
    ): Long {
        val selected =
            selectedDay
                ?.let(LocalDate::ofEpochDay)
                ?.takeIf { it in model.range }
                ?.let(model::periodOf)
        return selected ?: observed.last()
    }
}

private const val NO_SELECTED_DAY = Long.MIN_VALUE

private val RainfallChartSelectionSaver =
    listSaver<RainfallChartSelection, Long>(
        save = { listOf(it.selectedDay ?: NO_SELECTED_DAY) },
        restore = { saved -> RainfallChartSelection(saved.first().takeUnless { it == NO_SELECTED_DAY }) },
    )

@Composable
internal fun rememberRainfallChartSelection(range: RainfallRange): RainfallChartSelection =
    rememberSaveable(
        range.start.toEpochDay(),
        range.endInclusive.toEpochDay(),
        saver = RainfallChartSelectionSaver,
    ) {
        RainfallChartSelection()
    }

@Composable
internal fun RainfallChart(
    model: RainfallChartModel,
    names: Map<FieldId, String>,
    accumulated: Boolean,
    selection: RainfallChartSelection,
    title: String,
) {
    val observed =
        remember(model) {
            model.series
                .flatMap { it.entries.keys }
                .distinct()
                .sorted()
        }
    val active = selection.activePeriod(model, observed)
    val scheme = MaterialTheme.colorScheme
    val ink = AgroTheme.colors.chartSeries
    val ticks = remember(model.maxTenths) { rainfallAxisTicks(model.maxTenths) }
    Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
        Text(stringResource(R.string.rain_chart_scale, model.maxTenths.rainfallMillimeters()))
        Row(horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
            RainfallAxis(ticks, model.maxTenths)
            Canvas(
                Modifier
                    .weight(1f)
                    .height(rainfallPlotHeight)
                    .semantics { contentDescription = title }
                    .pointerInput(model.range, model.granularity) {
                        detectTapGestures { touch ->
                            val touchedPeriod = ((touch.x / size.width) * model.periodCount).toLong()
                            selection.select(model, touchedPeriod.coerceIn(0, model.periodCount - 1))
                        }
                    },
            ) {
                val slotWidth = size.width / model.periodCount
                val baseline = size.height - rainfallPlotBaselineInset.toPx()
                ticks.forEach { tick ->
                    val y = tickY(tick, model.maxTenths, baseline)
                    val color = if (tick == BigInteger.ZERO) scheme.outline else scheme.outlineVariant
                    drawLine(color, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                }
                val selectedX = slotWidth * (active + SLOT_CENTER)
                drawLine(scheme.outlineVariant, Offset(selectedX, 0f), Offset(selectedX, baseline), 1.dp.toPx())
                model.series.forEachIndexed { index, series ->
                    val style = PlotStyle(slotWidth, baseline, model.series.size, index, ink[index])
                    drawRainfallSeries(series, style, accumulated)
                }
            }
        }
        RainfallTimeLabels(model)
        ChartPeriodDetails(model, names, active, observed, accumulated) { period -> selection.select(model, period) }
        Text(stringResource(R.string.rain_chart_source), style = MaterialTheme.typography.bodyMedium)
        if (accumulated) {
            Text(stringResource(R.string.rain_chart_accumulated_note), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Suppress("LongParameterList") // Presentation-only rendering inputs for the selected chart period.
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChartPeriodDetails(
    model: RainfallChartModel,
    names: Map<FieldId, String>,
    selected: Long,
    observed: List<Long>,
    accumulated: Boolean,
    onSelect: (Long) -> Unit,
) {
    val day = model.startOfPeriod(selected)
    val label =
        when (model.granularity) {
            RainfallGranularity.DAY -> {
                day.rainfallLabel()
            }

            RainfallGranularity.WEEK -> {
                stringResource(R.string.rain_chart_week, maxOf(day, model.range.start).rainfallLabel())
            }

            RainfallGranularity.MONTH -> {
                day.format(rainfallMonthFormat)
            }

            RainfallGranularity.YEAR -> {
                day.year.toString()
            }
        }
    Text(
        label,
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.titleMedium,
    )
    val colors = AgroTheme.colors.chartSeries
    model.series.forEachIndexed { index, series ->
        val amount = series.entries[selected]?.tenths
        val value =
            if (amount == null) {
                stringResource(R.string.rain_no_readings)
            } else {
                stringResource(R.string.rain_mm, amount.rainfallMillimeters())
            }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        ) {
            val ink = colors[index % colors.size]
            Canvas(Modifier.size(14.dp)) {
                if (accumulated) {
                    drawSeriesMarker(index, ink, center)
                } else {
                    drawSeriesBar(index, ink, Offset(2.dp.toPx(), 0f), Size(size.width - 4.dp.toPx(), size.height))
                }
            }
            Text(stringResource(R.string.rain_chart_series_value, index + 1, names[series.fieldId].orEmpty(), value))
        }
    }
    val previous = observed.lastOrNull { it < selected }
    val next = observed.firstOrNull { it > selected }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
        AgroTextButton(
            stringResource(R.string.rain_chart_previous),
            { previous?.let(onSelect) },
            enabled = previous != null,
        )
        AgroTextButton(stringResource(R.string.rain_chart_next), { next?.let(onSelect) }, enabled = next != null)
    }
}

private data class PlotStyle(
    val slotWidth: Float,
    val baseline: Float,
    val seriesCount: Int,
    val index: Int,
    val ink: Color,
)

private fun DrawScope.drawRainfallSeries(
    series: RainfallChartSeries,
    style: PlotStyle,
    accumulated: Boolean,
) {
    val stroke = 2.dp.toPx()
    if (accumulated) {
        val dashUnit = (style.index + 1) * stroke
        val pattern = if (style.index == 0) null else PathEffect.dashPathEffect(floatArrayOf(dashUnit, stroke))
        val gapPattern = PathEffect.dashPathEffect(floatArrayOf(stroke * 2, stroke * 2))
        drawCumulativeLine(series, style, stroke, pattern, gapPattern)
    } else {
        drawPeriodBars(series, style, stroke)
    }
}

private fun DrawScope.drawPeriodBars(
    series: RainfallChartSeries,
    style: PlotStyle,
    stroke: Float,
) {
    val barWidth = style.slotWidth * BAR_SHARE / style.seriesCount
    series.entries.forEach { (slot, entry) ->
        val center = style.slotWidth * (slot + SLOT_CENTER)
        val y = style.baseline * (1f - entry.fraction)
        val x = center + barWidth * (style.index - style.seriesCount / 2f)
        if (entry.tenths.signum() == 0) {
            drawLine(style.ink, Offset(x, y), Offset(x + barWidth, y), stroke)
        } else {
            drawSeriesBar(style.index, style.ink, Offset(x, y), Size(barWidth, style.baseline - y))
        }
    }
}

private fun DrawScope.drawCumulativeLine(
    series: RainfallChartSeries,
    style: PlotStyle,
    stroke: Float,
    pattern: PathEffect?,
    gapPattern: PathEffect,
) {
    var previous: Offset? = null
    var previousSlot: Long? = null
    for ((slot, entry) in series.entries) {
        val point = Offset(style.slotWidth * (slot + SLOT_CENTER), style.baseline * (1f - entry.fraction))
        val last = previous
        if (last != null) {
            val connector = if (previousSlot?.plus(1) == slot) pattern else gapPattern
            val turn = Offset(point.x, last.y)
            drawLine(style.ink, last, turn, stroke, pathEffect = connector)
            drawLine(style.ink, turn, point, stroke, pathEffect = connector)
        }
        drawSeriesMarker(style.index, style.ink, point)
        previous = point
        previousSlot = slot
    }
}

private fun DrawScope.drawSeriesBar(
    index: Int,
    ink: Color,
    topLeft: Offset,
    size: Size,
) {
    when (index % MAX_TEMPORAL_SERIES) {
        0 -> {
            drawRect(ink, topLeft, size)
        }

        1 -> {
            drawRect(ink.copy(alpha = 0.55f), topLeft, size)
            drawRect(ink, topLeft, size, style = Stroke(1.5.dp.toPx()))
        }

        2 -> {
            drawRect(ink, topLeft, size, style = Stroke(2.dp.toPx()))
        }

        else -> {
            drawRect(ink.copy(alpha = 0.35f), topLeft, size)
            drawRect(ink, topLeft, size, style = Stroke(1.dp.toPx()))
            val middle = topLeft.y + size.height / 2
            drawLine(ink, Offset(topLeft.x, middle), Offset(topLeft.x + size.width, middle), 1.dp.toPx())
        }
    }
}

private fun DrawScope.drawSeriesMarker(
    index: Int,
    ink: Color,
    center: Offset,
) {
    val radius = 3.dp.toPx()
    val stroke = 1.5.dp.toPx()
    when (index % MAX_TEMPORAL_SERIES) {
        0 -> {
            drawCircle(ink, radius, center)
        }

        1 -> {
            drawCircle(ink, radius, center, style = Stroke(stroke))
        }

        2 -> {
            drawRect(ink, Offset(center.x - radius, center.y - radius), Size(radius * 2, radius * 2))
        }

        else -> {
            drawRect(
                ink,
                Offset(center.x - radius, center.y - radius),
                Size(radius * 2, radius * 2),
                style = Stroke(stroke),
            )
        }
    }
}
