@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.fields

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTonalButton
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.displayText

@Composable
internal fun BoundaryFacts(
    boundary: FieldBoundary,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = stringResource(R.string.field_boundary_measured_area, boundary.area.displayText()),
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            text =
                stringResource(
                    R.string.boundary_perimeter_and_points,
                    formatMeters(boundary.perimeterMeters),
                    boundary.vertices.size,
                ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Suppress("LongParameterList") // Boundary section mirrors form draft values and actions.
@Composable
internal fun FieldBoundarySection(
    boundary: FieldBoundary?,
    declaredArea: Hectares?,
    isNew: Boolean,
    enabled: Boolean,
    onEditBoundary: () -> Unit,
    onUseMeasuredArea: () -> Unit,
    onRemoveDraft: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
    ) {
        BoundarySectionHeader()
        if (boundary == null) {
            Text(
                stringResource(R.string.field_boundary_none),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            BoundaryFacts(boundary)
            if (declaredArea != boundary.area) {
                BoundaryDeclaredArea(boundary, declaredArea, enabled, onUseMeasuredArea)
            }
        }
        BoundarySectionActions(boundary, isNew, enabled, onEditBoundary, onRemoveDraft)
        Text(
            stringResource(R.string.boundary_disclaimer),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun BoundarySectionHeader() {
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
}

@Composable
private fun BoundaryDeclaredArea(
    boundary: FieldBoundary,
    declaredArea: Hectares?,
    enabled: Boolean,
    onUseMeasuredArea: () -> Unit,
) {
    Text(
        if (declaredArea == null) {
            stringResource(R.string.field_boundary_declared_missing)
        } else {
            stringResource(
                R.string.field_boundary_declared_diff,
                declaredArea.displayText(),
                boundary.area.displayText(),
            )
        },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
    AgroTextButton(
        text = stringResource(R.string.field_boundary_use_measured),
        onClick = onUseMeasuredArea,
        enabled = enabled,
        icon = AgroIcons.Ruler,
    )
}

@Composable
private fun BoundarySectionActions(
    boundary: FieldBoundary?,
    isNew: Boolean,
    enabled: Boolean,
    onEditBoundary: () -> Unit,
    onRemoveDraft: () -> Unit,
) {
    AgroTonalButton(
        text =
            stringResource(
                if (boundary == null) R.string.field_boundary_add else R.string.field_boundary_edit,
            ),
        onClick = onEditBoundary,
        enabled = enabled,
        icon = AgroIcons.Map,
    )
    if (isNew && boundary != null) {
        AgroTextButton(
            text = stringResource(R.string.field_boundary_remove_draft),
            onClick = onRemoveDraft,
            enabled = enabled,
            icon = AgroIcons.Trash,
        )
    }
}
