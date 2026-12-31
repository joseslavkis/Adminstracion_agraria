@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.fields

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.LocalGlobalNotice
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroDelayedLoading
import com.joseslavkis.agro.mobile.core.designsystem.AgroDetailSkeleton
import com.joseslavkis.agro.mobile.core.designsystem.AgroDivider
import com.joseslavkis.agro.mobile.core.designsystem.AgroEmptyState
import com.joseslavkis.agro.mobile.core.designsystem.AgroErrorState
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreen
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreenHeader
import com.joseslavkis.agro.mobile.core.designsystem.AgroSecondaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTonalButton
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.displayText
import com.joseslavkis.agro.mobile.ui.SavedFieldSnackbarEffect

@Suppress("LongParameterList") // // Explicit screen callbacks plus optional saved-field feedback.
@Composable
fun FieldDetailScreen(
    viewModel: FieldDetailViewModel,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
    savedFieldName: String? = null,
    onSavedFieldShown: () -> Unit = {},
    onEditBoundary: () -> Unit = {},
    onOpenRainfall: (() -> Unit)? = null,
    onOpenMap: () -> Unit = {},
    onAddSector: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val snackbarHost = remember { SnackbarHostState() }
    SavedFieldSnackbarEffect(snackbarHost, savedFieldName, onSavedFieldShown)
    AgroScreen(modifier, snackbarHostState = snackbarHost) {
        AgroScreenHeader(
            title = stringResource(R.string.field_detail_title),
            onBack = onBack,
            backLabel = stringResource(R.string.action_back),
        )
        LocalGlobalNotice.current()
        FieldDetailContent(
            state,
            selection,
            viewModel::onMapTap,
            viewModel::select,
            onOpenMap,
            onAddSector,
            onBack,
            onEdit,
            onEditBoundary,
            onOpenRainfall,
        )
    }
}

@Suppress("LongParameterList", "LongMethod") // Screen state plus navigation callbacks for the loaded detail.
@Composable
private fun FieldDetailContent(
    state: LoadState<FieldListItem>,
    selection: SectorSelection,
    onMapTap: (GeoPoint) -> Unit,
    onSelect: (SectorSelection) -> Unit,
    onOpenMap: () -> Unit,
    onAddSector: () -> Unit,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onEditBoundary: () -> Unit,
    onOpenRainfall: (() -> Unit)?,
) {
    when (val current = state) {
        LoadState.Loading -> {
            AgroDelayedLoading(stringResource(R.string.loading)) { AgroDetailSkeleton() }
        }

        LoadState.Empty -> {
            AgroEmptyState(
                title = stringResource(R.string.field_not_found_error),
                body = stringResource(R.string.field_not_found_body),
                icon = AgroIcons.LandPlot,
                action = {
                    AgroSecondaryButton(
                        stringResource(R.string.action_back),
                        onBack,
                        icon = AgroIcons.Back,
                    )
                },
            )
        }

        LoadState.Error -> {
            AgroErrorState(
                stringResource(R.string.fields_load_error),
                stringResource(R.string.load_error_body),
            )
        }

        is LoadState.Content -> {
            val item = current.value
            Text(
                text = item.name,
                modifier = Modifier.semantics { heading() },
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.headlineLarge,
            )
            AgroCard {
                DetailValue(
                    stringResource(R.string.field_detail_area_label),
                    stringResource(R.string.field_area_value, item.area.displayText()),
                )
                AgroDivider(Modifier.padding(vertical = AgroSpacing.sm))
                DetailValue(
                    stringResource(R.string.field_detail_classification_label),
                    classificationLabel(item.classification),
                )
            }
            FieldSectorMapSection(item, selection, onMapTap, onOpenMap)
            if (item.boundary != null) {
                SectorDistributionSection(item, selection, onSelect)
                AgroTonalButton(
                    text = stringResource(R.string.field_sector_add),
                    onClick = onAddSector,
                    icon = AgroIcons.Add,
                )
            }
            BoundaryDetailCard(item.boundary, onEditBoundary)
            if (onOpenRainfall != null) FieldRainfallLink(onOpenRainfall)
            AgroPrimaryButton(
                stringResource(R.string.action_edit),
                onEdit,
                icon = AgroIcons.Edit,
            )
        }
    }
}

@Composable
private fun FieldRainfallLink(onOpenRainfall: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = AgroSpacing.primaryControlHeight)
            .clickable(role = Role.Button, onClick = onOpenRainfall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
    ) {
        Icon(painterResource(AgroIcons.Rain), contentDescription = null)
        Text(stringResource(R.string.rain_title), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Icon(painterResource(AgroIcons.ChevronRight), contentDescription = null)
    }
}

@Composable
private fun BoundaryDetailCard(
    boundary: FieldBoundary?,
    onEditBoundary: () -> Unit,
) {
    AgroCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        ) {
            Icon(
                painter = painterResource(AgroIcons.LandPlot),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                stringResource(R.string.field_boundary_section_title),
                modifier = Modifier.semantics { heading() },
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.titleMedium,
            )
        }
        if (boundary == null) {
            Text(
                stringResource(R.string.field_boundary_none),
                modifier = Modifier.padding(top = AgroSpacing.xs, bottom = AgroSpacing.xs),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            BoundaryFacts(boundary, Modifier.padding(top = AgroSpacing.xs, bottom = AgroSpacing.xs))
        }
        AgroTonalButton(
            text =
                stringResource(
                    if (boundary == null) R.string.field_boundary_add else R.string.field_boundary_edit,
                ),
            onClick = onEditBoundary,
            icon = AgroIcons.Map,
        )
        Text(
            stringResource(R.string.boundary_disclaimer),
            modifier = Modifier.padding(top = AgroSpacing.xs),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun DetailValue(
    label: String,
    value: String,
) {
    Column(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(value, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleLarge)
    }
}
