@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.livestock.welcome

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroBanner
import com.joseslavkis.agro.mobile.core.designsystem.AgroCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroSeal
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTone

private val capabilityIconTileSize = 36.dp
private val capabilityIconSize = 20.dp

@Composable
fun LivestockWelcomeOverlay(
    viewModel: LivestockWelcomeViewModel,
    onExploreLivestock: () -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(state.completedAction) {
        when (state.completedAction) {
            LivestockWelcomeAction.ExploreLivestock -> {
                onExploreLivestock()
                viewModel.consumeCompletedAction()
            }

            LivestockWelcomeAction.Continue -> {
                onContinue()
                viewModel.consumeCompletedAction()
            }

            null -> {
                Unit
            }
        }
    }
    BackHandler { viewModel.continueToApp() }
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .safeDrawingPadding(),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.xl),
        ) {
            WelcomeHeader()
            CapabilitiesCard()
            if (state.acknowledgeError) {
                AgroBanner(
                    text = stringResource(R.string.livestock_welcome_error),
                    tone = AgroTone.Error,
                    icon = AgroIcons.Error,
                )
            }
            WelcomeActions(
                acknowledging = state.acknowledging,
                onExploreLivestock = viewModel::exploreLivestock,
                onContinue = viewModel::continueToApp,
            )
        }
    }
}

@Composable
private fun WelcomeHeader() {
    Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm)) {
        AgroSeal(AgroIcons.Sprout)
        Text(
            text = stringResource(R.string.livestock_welcome_title),
            modifier = Modifier.semantics { heading() },
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.headlineLarge,
        )
        Text(
            text = stringResource(R.string.livestock_welcome_body),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun CapabilitiesCard() {
    AgroCard(contentPadding = PaddingValues(horizontal = AgroSpacing.md, vertical = AgroSpacing.xs)) {
        CapabilityRow(AgroIcons.LandPlot, stringResource(R.string.livestock_welcome_capability_stock))
        CapabilityRow(AgroIcons.ArrowRight, stringResource(R.string.livestock_welcome_capability_transfers))
        CapabilityRow(AgroIcons.Edit, stringResource(R.string.livestock_welcome_capability_categories))
        CapabilityRow(AgroIcons.Clock, stringResource(R.string.livestock_welcome_capability_history))
    }
}

@Composable
private fun CapabilityRow(
    @DrawableRes icon: Int,
    text: String,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {}
                .padding(vertical = AgroSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
    ) {
        Box(
            modifier =
                Modifier
                    .size(capabilityIconTileSize)
                    .background(scheme.surfaceContainerHigh, MaterialTheme.shapes.small),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(capabilityIconSize),
                tint = scheme.primary,
            )
        }
        Text(
            text = text,
            modifier = Modifier.weight(1f),
            color = scheme.onSurface,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun WelcomeActions(
    acknowledging: Boolean,
    onExploreLivestock: () -> Unit,
    onContinue: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
        AgroPrimaryButton(
            text = stringResource(R.string.livestock_welcome_primary),
            onClick = onExploreLivestock,
            loading = acknowledging,
            icon = AgroIcons.ArrowRight,
        )
        AgroTextButton(
            text = stringResource(R.string.livestock_welcome_secondary),
            onClick = onContinue,
            modifier = Modifier.fillMaxWidth(),
            enabled = !acknowledging,
        )
    }
}
