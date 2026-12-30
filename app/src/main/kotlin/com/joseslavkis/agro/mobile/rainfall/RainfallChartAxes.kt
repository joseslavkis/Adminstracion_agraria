@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase.

package com.joseslavkis.agro.mobile.rainfall

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallGranularity
import java.math.BigInteger
import kotlin.math.roundToInt

internal val rainfallPlotHeight = 180.dp
internal val rainfallPlotBaselineInset = 2.dp
private val minThreeLabelWidth = 300.dp
private const val MIN_PERIODS_FOR_MIDDLE_LABEL = 3

internal fun tickY(
    tick: BigInteger,
    peak: BigInteger,
    baseline: Float,
): Float = baseline * (1f - (tick.toDouble() / peak.toDouble().coerceAtLeast(1.0)).toFloat())

@Composable
internal fun RainfallAxis(
    ticks: List<BigInteger>,
    peak: BigInteger,
) {
    Layout(
        modifier = Modifier.height(rainfallPlotHeight).widthIn(max = 88.dp),
        content = {
            ticks.forEach { tick ->
                Text(
                    tick.rainfallMillimeters(),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    ) { measurables, constraints ->
        val labels = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val width = labels.maxOf { it.width }
        val height = constraints.maxHeight
        val baseline = height - rainfallPlotBaselineInset.toPx()
        layout(width, height) {
            labels.forEachIndexed { index, label ->
                val y = tickY(ticks[index], peak, baseline).roundToInt() - label.height / 2
                label.placeRelative(width - label.width, y.coerceIn(0, height - label.height))
            }
        }
    }
}

@Composable
internal fun RainfallTimeLabels(model: RainfallChartModel) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val style = MaterialTheme.typography.bodyMedium
        val enoughWidth = maxWidth >= minThreeLabelWidth * LocalDensity.current.fontScale
        Row(horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
            Text(axisLabel(model, 0), Modifier.weight(1f), style = style)
            if (model.periodCount >= MIN_PERIODS_FOR_MIDDLE_LABEL && enoughWidth) {
                Text(
                    axisLabel(model, model.periodCount / 2),
                    Modifier.weight(1f),
                    style = style,
                    textAlign = TextAlign.Center,
                )
            }
            if (model.periodCount > 1) {
                Text(
                    axisLabel(model, model.periodCount - 1),
                    Modifier.weight(1f),
                    style = style,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

private fun axisLabel(
    model: RainfallChartModel,
    index: Long,
): String {
    val day = maxOf(model.startOfPeriod(index), model.range.start)
    return when (model.granularity) {
        RainfallGranularity.DAY, RainfallGranularity.WEEK -> day.rainfallLabel()
        RainfallGranularity.MONTH -> day.format(rainfallMonthFormat)
        RainfallGranularity.YEAR -> day.year.toString()
    }
}
