@file:Suppress("ktlint:standard:function-naming")

package com.joseslavkis.agro.mobile.fields

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTonalButton
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockDensity
import com.joseslavkis.agro.mobile.core.domain.livestock.SectorLivestockStock
import com.joseslavkis.agro.mobile.livestock.summary.formatDensityNumber

/** Compact read-only livestock context for a selected sector or for the whole field. */
@Composable
internal fun SectorMapLivestockSection(
    item: FieldListItem,
    selection: SectorSelection,
    stockBySector: Map<SectorId, SectorLivestockStock>,
    actions: MapLivestockActions?,
    onSelect: (SectorSelection) -> Unit,
) {
    if (actions == null) return
    when (selection) {
        is SectorSelection.Sector -> SectorMapLivestockSelection(item, selection.id, stockBySector, actions)
        SectorSelection.Field -> WholeFieldLivestockSelection(item, stockBySector, actions, onSelect)
        else -> Unit
    }
}

@Composable
private fun SectorMapLivestockSelection(
    item: FieldListItem,
    sectorId: SectorId,
    stockBySector: Map<SectorId, SectorLivestockStock>,
    actions: MapLivestockActions,
) {
    val sector = item.sectors.firstOrNull { it.id == sectorId }?.takeIf(item::isMapLivestockSector) ?: return
    val facts = mapSectorFacts(sector, stockBySector)
    LivestockFactsBlock(facts)
    LivestockCompactActions(
        hasRecorded = facts.hasRecorded,
        register = actions.registerSector?.let { callback -> { callback(sector) } },
        history = actions.openSectorHistory?.let { callback -> { callback(sector) } },
        summary = actions.openSectorSummary?.let { callback -> { callback(sector) } },
    )
}

@Composable
private fun WholeFieldLivestockSelection(
    item: FieldListItem,
    stockBySector: Map<SectorId, SectorLivestockStock>,
    actions: MapLivestockActions,
    onSelect: (SectorSelection) -> Unit,
) {
    if (item.classification == FieldClassification.AGRICULTURAL) return
    val eligible = item.livestockMapSectors()
    when {
        eligible.size == 1 -> {
            SingleEligibleSector(eligible.single(), stockBySector, actions)
        }

        eligible.size > 1 -> {
            MultipleEligibleSectors(eligible, stockBySector, actions, onSelect)
        }

        item.canStartWholeFieldLivestock() -> {
            WholeFieldStart(actions)
        }

        else -> {
            LivestockCompactActions(
                hasRecorded = false,
                register = null,
                history = null,
                summary = actions.openFieldSummary,
            )
        }
    }
}

@Composable
private fun SingleEligibleSector(
    sector: FieldSector,
    stockBySector: Map<SectorId, SectorLivestockStock>,
    actions: MapLivestockActions,
) {
    val facts = mapSectorFacts(sector, stockBySector)
    Text(
        stringResource(
            R.string.livestock_map_sector_context,
            sectorName(sector),
            formatSectorArea(sector.areaSquareMeters),
        ),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
    LivestockFactsBlock(facts)
    LivestockCompactActions(
        hasRecorded = facts.hasRecorded,
        register = actions.registerSector?.let { callback -> { callback(sector) } },
        history = actions.openSectorHistory?.let { callback -> { callback(sector) } },
        summary = actions.openSectorSummary?.let { callback -> { callback(sector) } },
    )
}

@Composable
private fun MultipleEligibleSectors(
    eligible: List<FieldSector>,
    stockBySector: Map<SectorId, SectorLivestockStock>,
    actions: MapLivestockActions,
    onSelect: (SectorSelection) -> Unit,
) {
    val facts = mapFieldFacts(eligible, stockBySector)
    LivestockFactsBlock(facts)
    Text(
        stringResource(R.string.livestock_map_choose_sector),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
    eligible.forEach { sector ->
        AgroCard(
            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
            onClick = { onSelect(SectorSelection.Sector(sector.id)) },
        ) {
            Text(
                sectorName(sector),
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                stringResource(R.string.field_area_value, formatSectorArea(sector.areaSquareMeters)),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    LivestockCompactActions(
        hasRecorded = facts.hasRecorded,
        register = null,
        history = actions.openFieldHistory,
        summary = actions.openFieldSummary,
    )
}

@Composable
private fun WholeFieldStart(actions: MapLivestockActions) {
    Text(
        stringResource(R.string.livestock_map_whole_field_hint),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
    LivestockFactsBlock(
        MapLivestockFacts(
            hasRecorded = false,
            head = 0L,
            density = LivestockDensity.Unavailable,
            partial = false,
        ),
    )
    LivestockCompactActions(
        hasRecorded = false,
        register = actions.registerField,
        history = null,
        summary = actions.openFieldSummary,
    )
}

@Composable
private fun LivestockFactsBlock(facts: MapLivestockFacts) {
    val noRecords = stringResource(R.string.livestock_summary_no_records)
    val stock = if (facts.hasRecorded) facts.head.toString() else noRecords
    val density =
        if (!facts.hasRecorded) {
            noRecords
        } else {
            formatDensityNumber(facts.density) ?: stringResource(R.string.livestock_summary_density_unavailable)
        }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            stringResource(R.string.livestock_map_stock, stock),
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            stringResource(R.string.livestock_map_density, density),
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.bodyLarge,
        )
        if (facts.partial) {
            Text(
                stringResource(R.string.livestock_summary_partial_notice),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LivestockCompactActions(
    hasRecorded: Boolean,
    register: (() -> Unit)?,
    history: (() -> Unit)?,
    summary: (() -> Unit)?,
) {
    if (register == null && history == null && summary == null) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
    ) {
        register?.let { onClick ->
            AgroTonalButton(text = registerLabel(hasRecorded), onClick = onClick)
        }
        history?.let { onClick ->
            AgroTextButton(
                text = stringResource(R.string.livestock_summary_view_history),
                onClick = onClick,
                icon = AgroIcons.Clock,
            )
        }
        summary?.let { onClick ->
            AgroTextButton(
                text = stringResource(R.string.livestock_map_summary_action),
                onClick = onClick,
                icon = AgroIcons.Sprout,
            )
        }
    }
}

@Composable
private fun registerLabel(hasRecorded: Boolean): String =
    stringResource(if (hasRecorded) R.string.livestock_summary_register_movement else R.string.livestock_notice_primary)

@Composable
private fun sectorName(sector: FieldSector): String = sector.name?.value ?: stringResource(R.string.sector_unnamed)
