@file:Suppress("ktlint:standard:function-naming", "TooManyFunctions")
// Tinta shared components live together as the design-system surface.

package com.joseslavkis.agro.mobile.core.designsystem

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

private const val PROGRESS_ANIMATION_MS = 280
private val progressHeight = 8.dp
private val progressCorner = 4.dp

@Composable
internal fun toneColors(tone: AgroTone): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    val colors = AgroTheme.colors
    return when (tone) {
        AgroTone.Neutral -> scheme.secondaryContainer to scheme.onSecondaryContainer
        AgroTone.Success -> colors.successContainer to colors.onSuccessContainer
        AgroTone.Warning -> colors.warningContainer to colors.onWarningContainer
        AgroTone.Error -> scheme.errorContainer to scheme.onErrorContainer
        AgroTone.Info -> scheme.primaryContainer to scheme.onPrimaryContainer
    }
}

@Composable
fun AgroWordmark(
    label: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
    ) {
        Box(
            modifier =
                Modifier
                    .size(36.dp)
                    .background(MaterialTheme.colorScheme.primary, MaterialTheme.shapes.small)
                    .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label.take(1),
                color = MaterialTheme.colorScheme.onPrimary,
                style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Serif),
            )
        }
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.headlineSmall,
        )
    }
}

@Composable
fun AgroScreenHeader(
    title: String,
    onBack: (() -> Unit)? = null,
    backLabel: String = "",
    modifier: Modifier = Modifier,
    backEnabled: Boolean = true,
) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = AgroSpacing.minTouchTarget),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xxs),
    ) {
        if (onBack != null) {
            IconButton(
                onClick = onBack,
                enabled = backEnabled,
                modifier = Modifier.size(AgroSpacing.minTouchTarget),
            ) {
                Icon(
                    painter = painterResource(AgroIcons.Back),
                    contentDescription = backLabel,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Text(
            text = title,
            modifier = Modifier.weight(1f).semantics { heading() },
            color =
                if (backEnabled) {
                    MaterialTheme.colorScheme.onBackground
                } else {
                    AgroTheme.colors.onDisabled
                },
            style = MaterialTheme.typography.headlineMedium,
        )
    }
}

@Composable
private fun ButtonIcon(
    @DrawableRes icon: Int?,
    size: Int = 20,
) {
    if (icon != null) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(size.dp))
        Spacer(Modifier.width(AgroSpacing.xs))
    }
}

@Suppress("LongParameterList") // Mirrors Material 3 Button options plus loading state.
@Composable
fun AgroPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    @DrawableRes icon: Int? = null,
) {
    val reduceMotion = rememberAgroReduceMotion()
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = AgroSpacing.primaryControlHeight)
                .semantics { if (loading) liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.medium,
        contentPadding = PaddingValues(horizontal = AgroSpacing.xl, vertical = AgroSpacing.sm),
        colors =
            if (loading) {
                ButtonDefaults.buttonColors(
                    disabledContainerColor = MaterialTheme.colorScheme.primary,
                    disabledContentColor = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                ButtonDefaults.buttonColors()
            },
    ) {
        if (loading) {
            if (!reduceMotion) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = LocalContentColor.current,
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(AgroSpacing.xs))
            }
        } else {
            ButtonIcon(icon)
        }
        Text(text = text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun AgroSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    @DrawableRes icon: Int? = null,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = AgroSpacing.primaryControlHeight),
        shape = MaterialTheme.shapes.medium,
        contentPadding = PaddingValues(horizontal = AgroSpacing.xl, vertical = AgroSpacing.sm),
        border =
            BorderStroke(
                1.dp,
                if (enabled) MaterialTheme.colorScheme.outline else AgroTheme.colors.disabledOutline,
            ),
    ) {
        ButtonIcon(icon)
        Text(text = text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun AgroTonalButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    @DrawableRes icon: Int? = null,
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = AgroSpacing.minTouchTarget),
        shape = MaterialTheme.shapes.medium,
        contentPadding = PaddingValues(horizontal = AgroSpacing.md, vertical = AgroSpacing.xs),
    ) {
        ButtonIcon(icon, size = 18)
        Text(text = text, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun AgroTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    @DrawableRes icon: Int? = null,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = AgroSpacing.minTouchTarget),
        shape = MaterialTheme.shapes.medium,
        contentPadding = PaddingValues(horizontal = AgroSpacing.xs, vertical = AgroSpacing.xs),
    ) {
        ButtonIcon(icon, size = 18)
        Text(text = text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun AgroStatusPill(
    text: String,
    tone: AgroTone,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
) {
    val (background, foreground) = toneColors(tone)
    Row(
        modifier =
            modifier
                .background(background, MaterialTheme.shapes.small)
                .padding(horizontal = AgroSpacing.xs, vertical = AgroSpacing.xxs)
                .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
    ) {
        if (icon != null) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = foreground,
            )
        }
        Text(text = text, color = foreground, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun AgroSeal(
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
    tone: AgroTone = AgroTone.Info,
) {
    val (background, foreground) = toneColors(tone)
    Box(
        modifier =
            modifier
                .size(56.dp)
                .background(background, MaterialTheme.shapes.medium)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(28.dp),
            tint = foreground,
        )
    }
}

@Suppress("LongParameterList") // Shared layout for Tinta empty and error states.
@Composable
private fun AgroMessageState(
    @DrawableRes icon: Int,
    tone: AgroTone,
    title: String,
    body: String,
    modifier: Modifier,
    action: (@Composable () -> Unit)?,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm)) {
        AgroSeal(icon, tone = tone)
        Text(
            text = title,
            modifier = Modifier.semantics { heading() },
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            text = body,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyLarge,
        )
        action?.invoke()
    }
}

@Composable
fun AgroEmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    action: (@Composable () -> Unit)? = null,
) {
    if (icon == null) {
        Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm)) {
            Text(
                text = title,
                modifier = Modifier.semantics { heading() },
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
            )
            action?.invoke()
        }
    } else {
        AgroMessageState(icon, AgroTone.Info, title, body, modifier, action)
    }
}

@Composable
fun AgroErrorState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    AgroMessageState(AgroIcons.Error, AgroTone.Error, title, body, modifier, action)
}

@Composable
fun AgroCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(AgroSpacing.md),
    content: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val border = BorderStroke(1.dp, if (onClick != null) scheme.outline else scheme.outlineVariant)
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = scheme.surfaceContainerLow,
            border = border,
            contentColor = scheme.onSurface,
        ) {
            Column(Modifier.padding(contentPadding), content = content)
        }
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = scheme.surfaceContainerLow,
            border = border,
            contentColor = scheme.onSurface,
        ) {
            Column(Modifier.padding(contentPadding), content = content)
        }
    }
}

@Composable
fun AgroFieldRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    AgroCard(
        onClick = onClick,
        modifier = modifier.semantics(mergeDescendants = true) {},
        contentPadding = PaddingValues(horizontal = AgroSpacing.md, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(40.dp)
                        .background(scheme.surfaceContainerHigh, MaterialTheme.shapes.small),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(AgroIcons.LandPlot),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = scheme.primary,
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = scheme.onBackground, style = MaterialTheme.typography.titleLarge)
                Text(subtitle, color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            Icon(
                painter = painterResource(AgroIcons.ChevronRight),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = scheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun AgroNoticeCard(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    actions: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = scheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, scheme.outlineVariant),
        contentColor = scheme.onSurface,
    ) {
        Column(
            modifier = Modifier.padding(AgroSpacing.md),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
        ) {
            if (icon == null) {
                NoticeText(title, body)
            } else {
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(36.dp)
                                .background(scheme.surface, MaterialTheme.shapes.small),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(icon),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = scheme.primary,
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        NoticeText(title, body)
                    }
                }
            }
            actions()
        }
    }
}

@Composable
private fun NoticeText(
    title: String,
    body: String,
) {
    Text(
        text = title,
        modifier = Modifier.semantics { heading() },
        color = MaterialTheme.colorScheme.onBackground,
        style = MaterialTheme.typography.titleMedium,
    )
    Text(
        text = body,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
fun AgroBanner(
    text: String,
    tone: AgroTone,
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
) {
    val (background, foreground) = toneColors(tone)
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .background(background, MaterialTheme.shapes.medium)
                .padding(AgroSpacing.md)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = foreground)
        Text(
            text = text,
            modifier = Modifier.weight(1f),
            color = foreground,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
fun AgroInlineLoading(
    text: String,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberAgroReduceMotion()
    Row(
        modifier = modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
    ) {
        if (reduceMotion) {
            Icon(
                painter = painterResource(AgroIcons.Clock),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        } else {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 2.dp,
            )
        }
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
fun AgroLinearProgress(
    progress: Float?,
    modifier: Modifier = Modifier,
) {
    val barModifier = modifier.fillMaxWidth().height(progressHeight).clip(RoundedCornerShape(progressCorner))
    if (progress == null) {
        LinearProgressIndicator(
            modifier = barModifier,
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            gapSize = 0.dp,
        )
        return
    }
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec =
            if (rememberAgroReduceMotion()) {
                snap()
            } else {
                tween(PROGRESS_ANIMATION_MS, easing = FastOutSlowInEasing)
            },
        label = "agro-progress",
    )
    LinearProgressIndicator(
        progress = { animated },
        modifier = barModifier,
        color = MaterialTheme.colorScheme.primary,
        trackColor = MaterialTheme.colorScheme.surfaceVariant,
        gapSize = 0.dp,
        drawStopIndicator = {},
    )
}

@Composable
fun AgroSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    SnackbarHost(hostState, modifier) { data ->
        Snackbar(snackbarData = data, shape = MaterialTheme.shapes.medium)
    }
}

@Composable
fun AgroDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier = modifier, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
}

@Composable
fun AgroScreen(
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.md),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.md),
            content = content,
        )
        if (snackbarHostState != null) {
            AgroSnackbarHost(snackbarHostState, Modifier.align(Alignment.BottomCenter))
        }
    }
}
