@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.fields

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTonalButton
import com.joseslavkis.agro.mobile.core.designsystem.rememberAgroReduceMotion
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint

@Composable
@Suppress("LongMethod", "LongParameterList") // Card wires map lifecycle, activation, notices and attribution.
internal fun FieldSectorMapSection(
    item: FieldListItem,
    selection: SectorSelection,
    mapViewport: SectorMapViewport,
    onSectorTap: (GeoPoint) -> Unit,
    onOpenMap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val boundary = item.boundary ?: return
    val reduceMotion = rememberAgroReduceMotion()
    val online = rememberNetworkAvailable()
    val configuration = LocalConfiguration.current
    val mapHeight = (configuration.screenHeightDp * MAP_HEIGHT_FRACTION).dp.coerceIn(MIN_MAP_HEIGHT, MAX_MAP_HEIGHT)
    var active by rememberSaveable { mutableStateOf(false) }
    var fitRevision by rememberSaveable { mutableIntStateOf(0) }
    var imageryFailed by remember { mutableStateOf(false) }
    LaunchedEffect(online) {
        if (online) imageryFailed = false
    }
    AgroCard(modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        ) {
            Icon(
                painter = painterResource(AgroIcons.Map),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                stringResource(R.string.field_sector_map_title),
                modifier = Modifier.semantics { heading() },
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(mapHeight)
                    .clip(MaterialTheme.shapes.medium)
                    .border(
                        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        MaterialTheme.shapes.medium,
                    ),
        ) {
            ReadOnlySectorMap(
                boundary = boundary,
                sectors = item.sectors,
                distribution = item.distribution,
                selection = selection,
                viewport = mapViewport,
                showSectors = true,
                baseLayer = BoundaryBaseLayer.DEFAULT,
                online = online,
                reduceMotion = reduceMotion,
                fitRevision = fitRevision,
                onSectorTap = onSectorTap,
                onImageryError = { imageryFailed = true },
                modifier = Modifier.matchParentSize(),
            )
            if (!active) {
                Box(
                    modifier =
                        Modifier
                            .matchParentSize()
                            .background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA))
                            .clickable(role = Role.Button) { active = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = AgroSpacing.md, vertical = AgroSpacing.sm),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(AgroSpacing.xxs),
                        ) {
                            Text(
                                stringResource(R.string.field_sector_map_explore),
                                color = MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                stringResource(R.string.field_sector_map_hint),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.align(Alignment.TopEnd).padding(AgroSpacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    ) {
                        IconButton(
                            onClick = { fitRevision++ },
                            modifier = Modifier.size(AgroSpacing.minTouchTarget),
                        ) {
                            Icon(
                                painterResource(AgroIcons.Locate),
                                contentDescription = stringResource(R.string.field_sector_map_center),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    ) {
                        AgroTextButton(
                            text = stringResource(R.string.field_sector_map_done),
                            onClick = { active = false },
                        )
                    }
                }
            }
        }
        AgroTonalButton(
            text = stringResource(R.string.field_sector_map_expand),
            onClick = onOpenMap,
            icon = AgroIcons.MapExpand,
        )
        if (selection is SectorSelection.Ambiguous) {
            Text(
                stringResource(R.string.field_sector_selection_ambiguous),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        when {
            !online && BoundaryBaseLayer.DEFAULT.usesRaster -> {
                Text(
                    stringResource(R.string.boundary_offline_notice),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            online && imageryFailed && BoundaryBaseLayer.DEFAULT.usesRaster -> {
                Text(
                    stringResource(R.string.boundary_imagery_error),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        MapAttribution(layer = BoundaryMapLayers.effectiveLayer(BoundaryBaseLayer.DEFAULT, online))
        Text(
            stringResource(R.string.boundary_disclaimer),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private const val MAP_HEIGHT_FRACTION = 0.3f
private val MIN_MAP_HEIGHT = 220.dp
private val MAX_MAP_HEIGHT = 300.dp
private const val SCRIM_ALPHA = 0.12f
