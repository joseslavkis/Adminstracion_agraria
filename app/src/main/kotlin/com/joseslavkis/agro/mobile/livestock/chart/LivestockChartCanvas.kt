@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase.

package com.joseslavkis.agro.mobile.livestock.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockChartModel
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockChartPoint
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockGranularity
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal const val CHART_PLOT_HEIGHT_DP = 180
internal const val EXPANDED_CHART_PLOT_HEIGHT_DP = 260
private const val LABEL_GAP_DP = 4
private const val MIN_X_LABEL_WIDTH_DP = 72
private const val MAX_X_LABELS = 6
private const val BAR_SHARE = 0.76f
private const val HALF = 0.5f
private const val DECIMAL_BASE = 10L

@Suppress("MagicNumber") // Human-readable tick steps are multiples of 1, 2, 5 or 10.
private val tickMultipliers = listOf(1L, 2L, 5L, 10L)
private val chartLocale = Locale.forLanguageTag("es-AR")
private val summaryDateFormat = DateTimeFormatter.ofPattern("d/M/yyyy", chartLocale)
private val dayLabelFormat = DateTimeFormatter.ofPattern("d/M", chartLocale)
private val monthLabelFormat = DateTimeFormatter.ofPattern("MM/yy", chartLocale)

internal fun plotHeights(points: List<LivestockChartPoint>): List<Float?> {
    val denominator = maxOf(points.mapNotNull { it.closingHead }.maxOrNull() ?: 0L, 1L).toDouble()
    return points.map { point ->
        point.closingHead?.let { head -> (head.toDouble() / denominator).toFloat().coerceIn(0f, 1f) }
    }
}

internal fun livestockAxisTicks(maxHead: Long?): List<Long> {
    val peak = (maxHead ?: 0L).coerceAtLeast(0L)
    if (peak == 0L) return listOf(0L)
    val estimate = peak / 2 + peak % 2
    var magnitude = 1L
    while (magnitude <= estimate / DECIMAL_BASE) magnitude *= DECIMAL_BASE
    val step = tickMultipliers.asSequence().map { multiplier -> magnitude * multiplier }.first { it >= estimate }
    val lastTick = (peak / step).toInt().coerceAtMost(2)
    return (0..lastTick).map { index -> index * step }
}

internal fun xLabelIndices(
    pointCount: Int,
    labelCount: Int,
): List<Int> {
    if (pointCount <= 0 || labelCount <= 0) return emptyList()
    val count = labelCount.coerceAtMost(pointCount)
    return if (count <= 1) {
        listOf(0)
    } else {
        (0 until count).map { index -> index * (pointCount - 1) / (count - 1) }.distinct()
    }
}

private fun periodLabel(
    granularity: LivestockGranularity,
    day: LocalDate,
): String =
    when (granularity) {
        LivestockGranularity.WEEK -> day.format(dayLabelFormat)
        LivestockGranularity.MONTH -> day.format(monthLabelFormat)
        LivestockGranularity.YEAR -> day.year.toString()
    }

@Suppress("LongMethod", "CyclomaticComplexMethod") // One measured canvas draws axes, bars and labels.
@Composable
internal fun LivestockChart(
    model: LivestockChartModel,
    modifier: Modifier = Modifier,
    expanded: Boolean = false,
) {
    val plotHeight = (if (expanded) EXPANDED_CHART_PLOT_HEIGHT_DP else CHART_PLOT_HEIGHT_DP).dp
    val heights = remember(model) { plotHeights(model.points) }
    val ticks = remember(model.maxHead) { livestockAxisTicks(model.maxHead) }
    val peak = (model.maxHead ?: 0L).coerceAtLeast(0L)
    val known = model.points.mapNotNull { point -> point.closingHead?.let { point to it } }
    val leadingUnknown = model.points.firstOrNull()?.closingHead == null && known.isNotEmpty()
    if (known.isEmpty()) return
    val latest = known.last()
    val gran = stringResource(model.granularity.labelRes)
    val note = if (leadingUnknown) stringResource(R.string.livestock_chart_summary_unknown_note) else ""
    val date = latest.first.closingDay.format(summaryDateFormat)
    val summary =
        stringResource(R.string.livestock_chart_summary, gran, known.size, date, latest.second.toString(), note)
    val textMeasurer = rememberTextMeasurer()
    val textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val scheme = MaterialTheme.colorScheme
    val barInk = AgroTheme.colors.chartSeries.first()
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
        Canvas(Modifier.fillMaxWidth().height(plotHeight).semantics { contentDescription = summary }) {
            val count = heights.size
            if (count == 0) return@Canvas
            val tickLayouts = ticks.map { tick -> textMeasurer.measure(tick.toString(), textStyle) }
            val leftPad = tickLayouts.maxOf { it.size.width }.toFloat()
            val labelHeight = tickLayouts.maxOf { it.size.height }.toFloat()
            val gap = LABEL_GAP_DP.dp.toPx()
            val plotLeft = leftPad + gap
            val baseline = size.height - labelHeight - gap
            val usable = (baseline - labelHeight / 2f).coerceAtLeast(1f)
            val slotWidth = (size.width - plotLeft).coerceAtLeast(1f) / count
            ticks.zip(tickLayouts).forEach { (tick, layout) ->
                val ratio = if (peak <= 0L) 0f else (tick.toDouble() / peak.toDouble()).toFloat().coerceIn(0f, 1f)
                val y = baseline - usable * ratio
                val color = if (tick == 0L) scheme.outline else scheme.outlineVariant
                drawLine(color, Offset(plotLeft, y), Offset(size.width, y), 1.dp.toPx())
                val maxTop = (size.height - layout.size.height).coerceAtLeast(0f)
                val top = (y - layout.size.height / 2f).coerceIn(0f, maxTop)
                drawText(layout, topLeft = Offset(leftPad - layout.size.width, top))
            }
            val barWidth = slotWidth * BAR_SHARE
            heights.forEachIndexed { index, ratio ->
                if (ratio == null) return@forEachIndexed
                val left = plotLeft + slotWidth * index + (slotWidth - barWidth) * HALF
                if (ratio == 0f) {
                    drawLine(barInk, Offset(left, baseline), Offset(left + barWidth, baseline), 2.dp.toPx())
                } else {
                    val top = baseline - usable * ratio
                    drawRect(barInk, Offset(left, top), Size(barWidth, baseline - top))
                }
            }
            val available = ((size.width - plotLeft) / (MIN_X_LABEL_WIDTH_DP.dp.toPx() * fontScale)).toInt()
            val labelCount = available.coerceIn(2, MAX_X_LABELS).coerceAtMost(count)
            xLabelIndices(count, labelCount).forEach { index ->
                val text = periodLabel(model.granularity, model.points[index].periodStart)
                val label = textMeasurer.measure(text, textStyle)
                val center = plotLeft + slotWidth * (index + HALF)
                val maxX = (size.width - label.size.width).coerceAtLeast(plotLeft)
                val x = (center - label.size.width / 2f).coerceIn(plotLeft, maxX)
                drawText(label, topLeft = Offset(x, baseline + gap))
            }
        }
        if (leadingUnknown) {
            Text(stringResource(R.string.livestock_chart_leading_unknown), style = MaterialTheme.typography.bodySmall)
        }
    }
}
