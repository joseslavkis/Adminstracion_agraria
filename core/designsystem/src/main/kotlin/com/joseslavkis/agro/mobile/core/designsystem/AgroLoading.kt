@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.core.designsystem

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private const val SHIMMER_DURATION_MS = 900
private const val SKELETON_ROWS = 3
private const val SKELETON_TITLE_FRACTION = 0.55f
private const val SKELETON_SUBTITLE_FRACTION = 0.75f
private val skeletonTitleHeight = 18.dp
private val skeletonSubtitleHeight = 14.dp
private val skeletonTileSize = 40.dp
private val homeSummaryHeight = 96.dp
private val detailTitleHeight = 34.dp
private val detailCardHeight = 160.dp
private val formSectionLabelHeight = 20.dp
private const val SKELETON_SHORT_FRACTION = 0.6f
private const val SKELETON_LABEL_FRACTION = 0.45f

/**
 * Muestra el placeholder solo si la carga supera un umbral breve, para evitar
 * parpadeos cuando la consulta local de Room termina casi de inmediato.
 */
@Composable
fun AgroDelayedLoading(
    label: String,
    modifier: Modifier = Modifier,
    delayMillis: Long = 250,
    content: @Composable () -> Unit,
) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(delayMillis)
        visible = true
    }
    if (visible) {
        Box(
            modifier =
                modifier.semantics(mergeDescendants = true) {
                    contentDescription = label
                    liveRegion = LiveRegionMode.Polite
                },
        ) {
            content()
        }
    }
}

@Composable
private fun ShimmerBlock(
    modifier: Modifier,
    shape: Shape,
) {
    val transition = rememberInfiniteTransition(label = "agro-skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec =
            infiniteRepeatable(
                tween(SHIMMER_DURATION_MS, easing = FastOutSlowInEasing),
                RepeatMode.Reverse,
            ),
        label = "agro-skeleton-alpha",
    )
    Box(
        modifier =
            modifier
                .graphicsLayer { this.alpha = alpha }
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, shape),
    )
}

@Composable
private fun SkeletonBlock(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.small,
) {
    if (rememberAgroReduceMotion()) {
        Box(modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh))
    } else {
        ShimmerBlock(modifier, shape)
    }
}

@Composable
private fun SkeletonRow() {
    AgroCard(contentPadding = PaddingValues(horizontal = AgroSpacing.md, vertical = 14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
        ) {
            SkeletonBlock(Modifier.size(skeletonTileSize))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
                SkeletonBlock(Modifier.fillMaxWidth(SKELETON_TITLE_FRACTION).height(skeletonTitleHeight))
                SkeletonBlock(Modifier.fillMaxWidth(SKELETON_SUBTITLE_FRACTION).height(skeletonSubtitleHeight))
            }
        }
    }
}

@Composable
fun AgroListSkeleton(modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm)) {
        repeat(SKELETON_ROWS) { SkeletonRow() }
    }
}

@Composable
fun AgroHomeSkeleton(modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AgroSpacing.md)) {
        SkeletonBlock(Modifier.fillMaxWidth().height(homeSummaryHeight), MaterialTheme.shapes.medium)
        SkeletonBlock(Modifier.fillMaxWidth().height(AgroSpacing.primaryControlHeight), MaterialTheme.shapes.medium)
        SkeletonBlock(Modifier.fillMaxWidth().height(AgroSpacing.primaryControlHeight), MaterialTheme.shapes.medium)
    }
}

@Composable
fun AgroDetailSkeleton(modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AgroSpacing.md)) {
        SkeletonBlock(Modifier.fillMaxWidth(SKELETON_SHORT_FRACTION).height(detailTitleHeight))
        SkeletonBlock(Modifier.fillMaxWidth().height(detailCardHeight), MaterialTheme.shapes.medium)
        SkeletonBlock(Modifier.fillMaxWidth().height(AgroSpacing.primaryControlHeight), MaterialTheme.shapes.medium)
    }
}

@Composable
fun AgroFormSkeleton(modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AgroSpacing.md)) {
        SkeletonBlock(Modifier.fillMaxWidth().height(AgroSpacing.primaryControlHeight))
        SkeletonBlock(Modifier.fillMaxWidth().height(AgroSpacing.primaryControlHeight))
        SkeletonBlock(Modifier.fillMaxWidth(SKELETON_LABEL_FRACTION).height(formSectionLabelHeight))
        SkeletonBlock(Modifier.fillMaxWidth().height(AgroSpacing.primaryControlHeight))
        SkeletonBlock(Modifier.fillMaxWidth().height(AgroSpacing.primaryControlHeight))
        SkeletonBlock(Modifier.fillMaxWidth().height(AgroSpacing.primaryControlHeight), MaterialTheme.shapes.medium)
    }
}
