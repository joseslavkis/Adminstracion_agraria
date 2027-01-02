@file:Suppress("ktlint:standard:function-naming", "TooManyFunctions") // Distribution UI pieces share one section.

package com.joseslavkis.agro.mobile.fields

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroDivider
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution
import com.joseslavkis.agro.mobile.core.domain.fields.SectorCategoryTotal
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.UnclassifiedSurface
import com.joseslavkis.agro.mobile.core.domain.livestock.SectorLivestockStock
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@Suppress("LongParameterList", "LongMethod") // Summary exposes selection and sector actions together.
@Composable
internal fun SectorDistributionSection(
    item: FieldListItem,
    selection: SectorSelection,
    onSelect: (SectorSelection) -> Unit,
    modifier: Modifier = Modifier,
    onEditSector: (FieldSector) -> Unit = {},
    onSplitSector: (FieldSector) -> Unit = {},
    onSplitSurface: () -> Unit = {},
    onEditSharedBoundary: (FieldSector) -> Unit = {},
    onArchiveSector: ((FieldSector) -> Unit)? = null,
    stockBySector: Map<SectorId, SectorLivestockStock> = emptyMap(),
    livestockActions: MapLivestockActions? = null,
) {
    val selectedSector =
        (selection as? SectorSelection.Sector)?.let { selected ->
            item.sectors.firstOrNull { it.id == selected.id }
        }
    AgroCard(modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        ) {
            Icon(
                painter = painterResource(AgroIcons.Ruler),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                stringResource(R.string.sector_distribution_title),
                modifier = Modifier.semantics { heading() },
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.titleMedium,
            )
        }
        when (val distribution = item.distribution) {
            null, FieldSectorDistribution.Unmeasured -> {
                Text(
                    stringResource(R.string.sector_distribution_unmeasured),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            is FieldSectorDistribution.Invalid -> {
                Text(
                    stringResource(R.string.sector_distribution_invalid),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
                SectorAccessibleList(
                    sectors = item.sectors,
                    denominatorSquareMeters =
                        item.boundary
                            ?.area
                            ?.squareMeters
                            ?.toDouble(),
                    selection = selection,
                    onSelect = onSelect,
                )
            }

            is FieldSectorDistribution.Measured -> {
                MeasuredDistribution(
                    item = item,
                    measured = distribution,
                    selection = selection,
                    onSelect = onSelect,
                    onEdit = selectedSector?.let { sector -> { onEditSector(sector) } },
                    onSplitSector = selectedSector?.let { sector -> { onSplitSector(sector) } },
                    onSplitSurface = onSplitSurface,
                    onEditSharedBoundary = selectedSector?.let { sector -> { onEditSharedBoundary(sector) } },
                    onArchive =
                        onArchiveSector?.let { archive ->
                            selectedSector?.let { sector -> { archive(sector) } }
                        },
                    stockBySector = stockBySector,
                    livestockActions = livestockActions,
                )
            }
        }
    }
}

@Suppress("LongParameterList") // Summary forwards selection and selected-sector actions.
@Composable
private fun MeasuredDistribution(
    item: FieldListItem,
    measured: FieldSectorDistribution.Measured,
    selection: SectorSelection,
    onSelect: (SectorSelection) -> Unit,
    onEdit: (() -> Unit)?,
    onSplitSector: (() -> Unit)?,
    onSplitSurface: () -> Unit,
    onEditSharedBoundary: (() -> Unit)?,
    onArchive: (() -> Unit)?,
    stockBySector: Map<SectorId, SectorLivestockStock>,
    livestockActions: MapLivestockActions?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
        SectorSelectionPanel(
            item = item,
            measured = measured,
            selection = selection,
            onSelect = onSelect,
            onEditSector = onEdit,
            onSplitSector = onSplitSector,
            onSplitSurface = onSplitSurface.takeIf { measured.unclassified is UnclassifiedSurface.Remaining },
            onEditSharedBoundary = onEditSharedBoundary,
            onArchiveSector = onArchive,
            stockBySector = stockBySector,
            livestockActions = livestockActions,
        )
        DistributionBar(measured)
        measured.categories.forEach { category ->
            SelectableSectorRow(
                classification = category.classification,
                title = stringResource(categoryLabelRes(category.classification)),
                values =
                    stringResource(
                        R.string.sector_row_values,
                        formatSectorArea(category.areaSquareMeters),
                        formatSectorPercent(category.percentOfCartographicArea),
                    ),
                selected = (selection as? SectorSelection.Category)?.classification == category.classification,
                enabled = true,
                onSelect = { onSelect(SectorSelection.Category(category.classification)) },
            )
        }
        val unclassified = measured.unclassified
        val (unclassifiedText, unclassifiedEnabled) = unclassifiedValues(unclassified)
        SelectableSectorRow(
            classification = null,
            title = stringResource(R.string.sector_unclassified),
            values = unclassifiedText,
            selected = selection == SectorSelection.Unclassified && unclassifiedEnabled,
            enabled = unclassifiedEnabled,
            onSelect = { onSelect(SectorSelection.Unclassified) },
        )
        if (item.sectors.isNotEmpty()) {
            AgroDivider()
            SectorAccessibleList(
                sectors = item.sectors,
                denominatorSquareMeters = measured.cartographicAreaSquareMeters,
                selection = selection,
                onSelect = onSelect,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Suppress("LongParameterList", "LongMethod") // Selection panel groups selected-sector and surface actions.
@Composable
internal fun SectorSelectionPanel(
    item: FieldListItem,
    measured: FieldSectorDistribution.Measured,
    selection: SectorSelection,
    onEditSector: (() -> Unit)? = null,
    onSplitSector: (() -> Unit)? = null,
    onSplitSurface: (() -> Unit)? = null,
    onEditSharedBoundary: (() -> Unit)? = null,
    onArchiveSector: (() -> Unit)? = null,
    stockBySector: Map<SectorId, SectorLivestockStock> = emptyMap(),
    livestockActions: MapLivestockActions? = null,
    onSelect: (SectorSelection) -> Unit = {},
) {
    val context = selectionContext(item, measured, selection) ?: return
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                context.first,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                context.second,
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        SectorMapLivestockSection(item, selection, stockBySector, livestockActions, onSelect)
        if (selection is SectorSelection.Sector) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
            ) {
                onEditSector?.let { onEdit ->
                    AgroTextButton(
                        text = stringResource(R.string.sector_edit_button),
                        onClick = onEdit,
                        icon = AgroIcons.Edit,
                    )
                }
                onArchiveSector?.let { onArchive ->
                    AgroTextButton(
                        text = stringResource(R.string.sector_archive_button),
                        onClick = onArchive,
                        icon = AgroIcons.Clock,
                    )
                }
                onSplitSector?.let { onSplit ->
                    AgroTextButton(
                        text = stringResource(R.string.sector_split_sector_action),
                        onClick = onSplit,
                        icon = AgroIcons.Split,
                    )
                }
                onEditSharedBoundary?.let { onShared ->
                    AgroTextButton(
                        text = stringResource(R.string.shared_boundary_action),
                        onClick = onShared,
                        icon = AgroIcons.Split,
                    )
                }
            }
        }
        if (selection is SectorSelection.Unclassified) {
            onSplitSurface?.let { onSplit ->
                AgroTextButton(
                    text = stringResource(R.string.sector_split_surface_action),
                    onClick = onSplit,
                    icon = AgroIcons.Split,
                )
            }
        }
    }
}

@Composable
private fun selectionContext(
    item: FieldListItem,
    measured: FieldSectorDistribution.Measured,
    selection: SectorSelection,
): Pair<String, String>? {
    val denominator = measured.cartographicAreaSquareMeters
    return when (selection) {
        is SectorSelection.Sector -> {
            item.sectors.firstOrNull { it.id == selection.id }?.let { sector ->
                stringResource(R.string.sector_selected_title) to
                    stringResource(
                        R.string.sector_selection_values,
                        sectorTitle(sector),
                        formatSectorArea(sector.areaSquareMeters),
                        formatSectorPercent(percentOf(sector.areaSquareMeters, denominator)),
                    )
            }
        }

        is SectorSelection.Category -> {
            measured.categories.firstOrNull { it.classification == selection.classification }?.let { category ->
                stringResource(R.string.sector_category_selected) to
                    stringResource(
                        R.string.sector_selection_values,
                        stringResource(categoryLabelRes(category.classification)),
                        formatSectorArea(category.areaSquareMeters),
                        formatSectorPercent(category.percentOfCartographicArea),
                    )
            }
        }

        SectorSelection.Unclassified -> {
            val value =
                when (val unclassified = measured.unclassified) {
                    UnclassifiedSurface.None -> {
                        stringResource(
                            R.string.sector_selection_values,
                            stringResource(R.string.sector_unclassified),
                            formatSectorArea(0.0),
                            formatSectorPercent(0.0),
                        )
                    }

                    UnclassifiedSurface.Unavailable -> {
                        stringResource(R.string.sector_unclassified_unavailable)
                    }

                    is UnclassifiedSurface.Remaining -> {
                        stringResource(
                            R.string.sector_selection_values,
                            stringResource(R.string.sector_unclassified),
                            formatSectorArea(unclassified.areaSquareMeters),
                            formatSectorPercent(unclassified.percentOfCartographicArea),
                        )
                    }
                }
            stringResource(R.string.sector_selection_unclassified) to value
        }

        SectorSelection.Field -> {
            fieldSelectionContext(item, measured)
        }

        SectorSelection.Ambiguous -> {
            null
        }
    }
}

@Composable
private fun fieldSelectionContext(
    item: FieldListItem,
    measured: FieldSectorDistribution.Measured,
): Pair<String, String> =
    stringResource(R.string.sector_field_selected_title) to
        stringResource(
            R.string.sector_selection_values,
            item.name,
            formatSectorArea(measured.cartographicAreaSquareMeters),
            formatSectorPercent(PERCENT_FACTOR),
        )

@Composable
private fun DistributionBar(measured: FieldSectorDistribution.Measured) {
    val categories = measured.categories.filter { it.percentOfCartographicArea > 0.0 }
    val remaining =
        (measured.unclassified as? UnclassifiedSurface.Remaining)?.takeIf { it.percentOfCartographicArea > 0.0 }
    val labels =
        buildList {
            categories.forEach { category ->
                add(
                    "${stringResource(categoryLabelRes(category.classification))} " +
                        "${formatSectorPercent(category.percentOfCartographicArea)} %",
                )
            }
            if (remaining != null) {
                add(
                    "${stringResource(R.string.sector_unclassified)} " +
                        "${formatSectorPercent(remaining.percentOfCartographicArea)} %",
                )
            }
        }
    val description =
        stringResource(R.string.sector_distribution_bar_description, labels.joinToString(", "))
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(BAR_HEIGHT)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clearAndSetSemantics { contentDescription = description },
    ) {
        categories.forEach { category ->
            Box(
                Modifier
                    .weight(category.percentOfCartographicArea.toFloat())
                    .fillMaxHeight()
                    .background(sectorFillColor(category.classification)),
            )
        }
        if (remaining != null) {
            Box(
                Modifier
                    .weight(remaining.percentOfCartographicArea.toFloat())
                    .fillMaxHeight()
                    .background(sectorFillColor(null)),
            )
        }
    }
}

@Composable
private fun unclassifiedValues(unclassified: UnclassifiedSurface): Pair<String, Boolean> =
    when (unclassified) {
        UnclassifiedSurface.None -> {
            stringResource(
                R.string.sector_row_values,
                formatSectorArea(0.0),
                formatSectorPercent(0.0),
            ) to false
        }

        UnclassifiedSurface.Unavailable -> {
            stringResource(R.string.sector_unclassified_unavailable) to false
        }

        is UnclassifiedSurface.Remaining -> {
            stringResource(
                R.string.sector_row_values,
                formatSectorArea(unclassified.areaSquareMeters),
                formatSectorPercent(unclassified.percentOfCartographicArea),
            ) to true
        }
    }

@Composable
private fun SectorAccessibleList(
    sectors: List<FieldSector>,
    denominatorSquareMeters: Double?,
    selection: SectorSelection,
    onSelect: (SectorSelection) -> Unit,
) {
    if (sectors.isEmpty()) return
    Text(
        stringResource(R.string.sector_list_title),
        modifier = Modifier.semantics { heading() },
        color = MaterialTheme.colorScheme.onBackground,
        style = MaterialTheme.typography.titleSmall,
    )
    sectors.forEach { sector ->
        SelectableSectorRow(
            classification = sector.classification,
            title = sectorTitle(sector),
            values =
                stringResource(
                    R.string.sector_selection_values,
                    stringResource(categoryLabelRes(sector.classification)),
                    formatSectorArea(sector.areaSquareMeters),
                    formatSectorPercent(
                        denominatorSquareMeters?.let { percentOf(sector.areaSquareMeters, it) } ?: 0.0,
                    ),
                ),
            selected = (selection as? SectorSelection.Sector)?.id == sector.id,
            enabled = true,
            onSelect = { onSelect(SectorSelection.Sector(sector.id)) },
        )
    }
}

@Composable
@Suppress("LongParameterList") // One accessible row with swatch, title, values and selection state.
private fun SelectableSectorRow(
    classification: SectorClassification?,
    title: String,
    values: String,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = AgroSpacing.minTouchTarget)
                .clip(MaterialTheme.shapes.small)
                .background(
                    if (selected) AgroTheme.colors.selectedContainer else Color.Transparent,
                ).selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
                .padding(horizontal = AgroSpacing.xs, vertical = AgroSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
    ) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(sectorFillColor(classification)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                color =
                    if (enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                values,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun sectorTitle(sector: FieldSector): String = sector.name?.value ?: stringResource(R.string.sector_unnamed)

internal fun categoryLabelRes(classification: SectorClassification): Int =
    when (classification) {
        SectorClassification.AGRICULTURAL -> R.string.sector_category_agricultural
        SectorClassification.LIVESTOCK -> R.string.sector_category_livestock
        SectorClassification.NON_PRODUCTIVE -> R.string.sector_category_non_productive
    }

internal fun sectorFillColor(classification: SectorClassification?): Color =
    Color(
        android.graphics.Color.parseColor(
            when (classification) {
                SectorClassification.AGRICULTURAL -> AGRICULTURAL_FILL
                SectorClassification.LIVESTOCK -> LIVESTOCK_FILL
                SectorClassification.NON_PRODUCTIVE -> NON_PRODUCTIVE_FILL
                null -> UNCLASSIFIED_COLOR
            },
        ),
    )

private fun percentOf(
    areaSquareMeters: Double,
    denominatorSquareMeters: Double,
): Double = areaSquareMeters * PERCENT_FACTOR / denominatorSquareMeters

/** Rounds the presentation to whole square metres, matching `Hectares` precision, without forcing totals. */
internal fun formatSectorArea(squareMeters: Double): String {
    val meters = squareMeters.takeIf { it.isFinite() && it > 0.0 }?.roundToLong() ?: 0L
    val whole = meters / SQUARE_METERS_PER_HECTARE
    val fraction =
        (meters % SQUARE_METERS_PER_HECTARE)
            .toString()
            .padStart(AREA_FRACTION_DIGITS, '0')
            .trimEnd('0')
    return if (fraction.isEmpty()) whole.toString() else "$whole,$fraction"
}

/** Rounds to one presentation decimal without clamping or adjusting the sum. */
internal fun formatSectorPercent(percent: Double): String {
    val tenths = percent.takeIf { it.isFinite() && it > 0.0 }?.let { (it * PERCENT_SCALE).roundToInt() } ?: 0
    return if (tenths % DECIMAL_BASE == 0) {
        (tenths / DECIMAL_BASE).toString()
    } else {
        "${tenths / DECIMAL_BASE},${abs(tenths % DECIMAL_BASE)}"
    }
}

private val BAR_HEIGHT = 14.dp
private const val PERCENT_FACTOR = 100.0
private const val PERCENT_SCALE = 10.0
private const val DECIMAL_BASE = 10
private const val AREA_FRACTION_DIGITS = 4
private const val SQUARE_METERS_PER_HECTARE = 10_000L
