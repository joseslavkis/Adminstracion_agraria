@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase.

package com.joseslavkis.agro.mobile.rainfall

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallGranularity
import java.math.BigDecimal
import java.math.BigInteger
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val MAX_TEMPORAL_SERIES = 4
private const val BAR_SHARE = 0.76f
private const val SLOT_CENTER = 0.5f
private val rainfallLocale = Locale.forLanguageTag("es-AR")
private val rainfallDateFormat = DateTimeFormatter.ofPattern("d/M/yyyy", rainfallLocale)
private val monthFormat = DateTimeFormatter.ofPattern("MMM yyyy", rainfallLocale)

internal fun LocalDate.rainfallLabel(): String = format(rainfallDateFormat)

internal fun BigInteger.rainfallMillimeters(): String {
    val number = BigDecimal(this, 1).stripTrailingZeros().toPlainString()
    return number.replace('.', ',')
}

@Composable
internal fun RainfallChart(
    model: RainfallChartModel,
    names: Map<FieldId, String>,
    accumulated: Boolean,
) {
    val observed =
        remember(model) {
            model.series
                .flatMap { it.entries.keys }
                .distinct()
                .sorted()
        }
    when {
        observed.isEmpty() -> {
            Text(stringResource(R.string.rain_chart_no_records))
        }

        model.series.size > MAX_TEMPORAL_SERIES -> {
            Text(stringResource(R.string.rain_chart_limit, MAX_TEMPORAL_SERIES))
        }

        else -> {
            RainfallChartWithData(model, names, accumulated, observed)
        }
    }
}

@Composable
private fun RainfallChartWithData(
    model: RainfallChartModel,
    names: Map<FieldId, String>,
    accumulated: Boolean,
    observed: List<Long>,
) {
    var selected by remember(model.range, model.granularity) { mutableLongStateOf(observed.last()) }
    val active = selected.coerceIn(0, model.periodCount - 1)
    val title = stringResource(if (accumulated) R.string.rain_chart_cumulative else R.string.rain_chart_period)
    val scheme = MaterialTheme.colorScheme
    val ink = AgroTheme.colors.chartSeries
    Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.rain_chart_scale, model.maxTenths.rainfallMillimeters()))
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(180.dp)
                .semantics { contentDescription = title }
                .pointerInput(model.periodCount) {
                    detectTapGestures { touch ->
                        val touchedPeriod = ((touch.x / size.width) * model.periodCount).toLong()
                        selected = touchedPeriod.coerceIn(0, model.periodCount - 1)
                    }
                },
        ) {
            val slotWidth = size.width / model.periodCount
            val baseline = size.height - 2.dp.toPx()
            drawLine(scheme.outline, Offset(0f, baseline), Offset(size.width, baseline), 1.dp.toPx())
            val selectedX = slotWidth * (active + SLOT_CENTER)
            drawLine(scheme.outlineVariant, Offset(selectedX, 0f), Offset(selectedX, baseline), 1.dp.toPx())
            model.series.forEachIndexed { index, series ->
                val style = PlotStyle(slotWidth, baseline, model.series.size, index, ink[index])
                drawRainfallSeries(series, style, accumulated)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(model.range.start.rainfallLabel(), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            if (model.periodCount > 1) {
                Text(
                    model.range.endInclusive.rainfallLabel(),
                    Modifier.weight(1f),
                    textAlign = TextAlign.End,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        ChartPeriodDetails(model, names, active, observed, accumulated) { selected = it }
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
                day.format(monthFormat)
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
