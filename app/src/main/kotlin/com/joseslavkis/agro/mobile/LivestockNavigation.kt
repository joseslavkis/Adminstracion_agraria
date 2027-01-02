@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase.

package com.joseslavkis.agro.mobile

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreenHeader
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleOperationId
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockRepository
import com.joseslavkis.agro.mobile.fields.ArchivedSectorsLink
import com.joseslavkis.agro.mobile.livestock.SharedPreferencesLivestockWelcomeStore
import com.joseslavkis.agro.mobile.livestock.archive.ArchivedSectorsScreen
import com.joseslavkis.agro.mobile.livestock.chart.LivestockChartScope
import com.joseslavkis.agro.mobile.livestock.chart.LivestockChartScreen
import com.joseslavkis.agro.mobile.livestock.chart.LivestockChartViewModel
import com.joseslavkis.agro.mobile.livestock.history.LivestockHistoryScope
import com.joseslavkis.agro.mobile.livestock.history.LivestockHistoryScreen
import com.joseslavkis.agro.mobile.livestock.history.LivestockHistoryViewModel
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationMode
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationScreen
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationViewModel
import com.joseslavkis.agro.mobile.livestock.shouldShowLivestockWelcome
import com.joseslavkis.agro.mobile.livestock.summary.LivestockSummaryScope
import com.joseslavkis.agro.mobile.livestock.summary.LivestockSummaryScreen
import com.joseslavkis.agro.mobile.livestock.summary.LivestockSummaryViewModel
import com.joseslavkis.agro.mobile.livestock.welcome.LivestockWelcomeOverlay
import com.joseslavkis.agro.mobile.livestock.welcome.LivestockWelcomeViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.withContext

private const val MODE_ARG = "mode"
private const val TARGET_ARG = "target"
internal const val LIVESTOCK_SCOPE_QUERY = "?$FIELD_ID_ARG={$FIELD_ID_ARG}&$SECTOR_ID_ARG={$SECTOR_ID_ARG}"
internal const val LIVESTOCK_OPERATION_QUERY = "$LIVESTOCK_SCOPE_QUERY&$MODE_ARG={$MODE_ARG}&$TARGET_ARG={$TARGET_ARG}"

internal fun livestockOperationRoute(
    fieldId: FieldId? = null,
    sectorId: SectorId? = null,
    mode: LivestockOperationMode? = null,
    target: CattleOperationId? = null,
): String =
    livestockRoute(
        AgroDestination.LivestockOperation,
        fieldId,
        sectorId,
        MODE_ARG to mode?.name,
        TARGET_ARG to target?.value,
    )

internal fun livestockHistoryRoute(
    fieldId: FieldId? = null,
    sectorId: SectorId? = null,
): String = livestockRoute(AgroDestination.LivestockHistory, fieldId, sectorId)

private fun livestockRoute(
    destination: AgroDestination,
    fieldId: FieldId?,
    sectorId: SectorId?,
    vararg extra: Pair<String, String?>,
): String {
    val args = listOf(FIELD_ID_ARG to fieldId?.value, SECTOR_ID_ARG to sectorId?.value) + extra
    val query = args.mapNotNull { (key, value) -> value?.let { "$key=${android.net.Uri.encode(it)}" } }
    return destination.route.substringBefore('?') + if (query.isEmpty()) "" else query.joinToString("&", "?")
}

private fun livestockArg(
    name: String,
    optional: Boolean,
) = navArgument(name) {
    type = NavType.StringType
    if (optional) {
        nullable = true
        defaultValue = null
    }
}

private fun NavBackStackEntry.fieldId() = arguments?.getString(FIELD_ID_ARG)?.let(FieldId::parse)

private fun NavBackStackEntry.sectorId() = arguments?.getString(SECTOR_ID_ARG)?.let(SectorId::parse)

internal fun NavGraphBuilder.livestockDestinations(
    fields: FieldRepository,
    sectors: SectorRepository,
    livestock: LivestockRepository,
    navigator: AgroNavigator,
) {
    val pages = LivestockPages(fields, sectors, livestock, navigator)
    with(pages) {
        summaryDestination(AgroDestination.Livestock)
        summaryDestination(AgroDestination.FieldLivestock, livestockArg(FIELD_ID_ARG, optional = false))
        summaryDestination(
            AgroDestination.SectorLivestock,
            livestockArg(FIELD_ID_ARG, optional = false),
            livestockArg(SECTOR_ID_ARG, optional = false),
        )
        val scope = listOf(livestockArg(FIELD_ID_ARG, optional = true), livestockArg(SECTOR_ID_ARG, optional = true))
        composable(AgroDestination.LivestockHistory.route, arguments = scope) { History(it) }
        composable(AgroDestination.LivestockChart.route, arguments = scope) { Chart(it) }
        composable(
            AgroDestination.ArchivedLivestockSectors.route,
            arguments = listOf(livestockArg(FIELD_ID_ARG, optional = false)),
        ) { Archived(it) }
        composable(
            AgroDestination.LivestockOperation.route,
            arguments =
                scope + listOf(livestockArg(MODE_ARG, optional = true), livestockArg(TARGET_ARG, optional = true)),
        ) { Operation(it) }
    }
}

private class LivestockPages(
    private val fields: FieldRepository,
    private val sectors: SectorRepository,
    private val livestock: LivestockRepository,
    private val navigator: AgroNavigator,
) {
    fun NavGraphBuilder.summaryDestination(
        destination: AgroDestination,
        vararg args: NamedNavArgument,
    ) {
        composable(destination.route, arguments = args.toList()) { entry ->
            val field = entry.fieldId()
            val sector = entry.sectorId()
            val missingField = destination != AgroDestination.Livestock && field == null
            val missingSector = destination == AgroDestination.SectorLivestock && sector == null
            if (missingField || missingSector) {
                LaunchedEffect(Unit) { navigator.back(destination) }
            } else {
                AgroDestinationPage(destination) { Summary(destination, field, sector) }
            }
        }
    }

    @Composable
    private fun Summary(
        destination: AgroDestination,
        field: FieldId?,
        sector: SectorId?,
    ) {
        val scope =
            when {
                sector != null -> LivestockSummaryScope.Sector(sector)
                field != null -> LivestockSummaryScope.Field(field)
                else -> LivestockSummaryScope.Global
            }
        val model = viewModel { LivestockSummaryViewModel(scope, livestock, fields, sectors) }
        val state by model.uiState.collectAsStateWithLifecycle()
        LivestockSummaryScreen(
            model,
            onRegisterMovement = { navigator.navigate(destination, livestockOperationRoute(field, sector, it)) },
            onOpenHistory = {
                navigator.navigate(destination, livestockRoute(AgroDestination.LivestockHistory, field, sector))
            },
            onOpenChart = {
                navigator.navigate(destination, livestockRoute(AgroDestination.LivestockChart, field, sector))
            },
            onAddSector = { id -> openDelimitation(destination, id, state.field?.boundary != null) },
            onOpenSector =
                field?.let { id ->
                    { selected ->
                        navigator.navigate(destination, AgroDestination.SectorLivestock.withSectorId(id, selected))
                    }
                },
            onOpenField = { navigator.navigate(destination, AgroDestination.FieldLivestock.withFieldId(it)) },
            onBack = if (field != null) ({ navigator.back(destination) }) else null,
            onOpenFields = if (field == null) ({ navigator.selectPrimary(AgroDestination.Fields) }) else null,
            showHeader = destination != AgroDestination.Livestock,
            archivedEntry = {
                if (destination == AgroDestination.FieldLivestock && field != null) {
                    val archived by archivedSectors(field)
                    ArchivedSectorsLink(archived, onClick = {
                        navigator.navigate(destination, AgroDestination.ArchivedLivestockSectors.withFieldId(field))
                    })
                }
            },
        )
    }

    @Composable
    fun Archived(entry: NavBackStackEntry) {
        val destination = AgroDestination.ArchivedLivestockSectors
        val field = entry.fieldId()
        if (field == null) {
            LaunchedEffect(Unit) { navigator.back(destination) }
        } else {
            val archived by archivedSectors(field)
            AgroDestinationPage(destination) {
                ArchivedSectorsScreen(
                    archived,
                    onBack = { navigator.back(destination) },
                    historyViewModelFactory = {
                        LivestockHistoryViewModel(livestock, fields, sectors, LivestockHistoryScope.SectorScope(it))
                    },
                    onDeleteArchived = { sectors.deleteArchived(field, it) },
                )
            }
        }
    }

    @Composable
    private fun archivedSectors(field: FieldId) =
        remember(field) { sectors.archivedSectors(field).catch { emit(emptyList()) } }
            .collectAsStateWithLifecycle(emptyList())

    @Composable
    fun Operation(entry: NavBackStackEntry) {
        val destination = AgroDestination.LivestockOperation
        val mode = entry.arguments?.getString(MODE_ARG)
        val model =
            viewModel {
                LivestockOperationViewModel(
                    livestock,
                    fields,
                    sectors,
                    savedStateHandle = createSavedStateHandle(),
                    initialFieldId = entry.fieldId(),
                    initialSectorId = entry.sectorId(),
                    initialMode = LivestockOperationMode.entries.firstOrNull { it.name == mode },
                    targetOperationId = entry.arguments?.getString(TARGET_ARG)?.let(CattleOperationId::parse),
                )
            }
        val state by model.uiState.collectAsStateWithLifecycle()
        AgroDestinationPage(destination) {
            LivestockOperationScreen(
                model,
                onCancel = { navigator.back(destination) },
                onSaved = { navigator.back(destination) },
                onAddSector = { id ->
                    openDelimitation(destination, id, state.fields.any { it.id == id && it.boundary != null })
                },
            )
        }
    }

    @Composable
    fun History(entry: NavBackStackEntry) {
        val destination = AgroDestination.LivestockHistory
        val scope =
            entry.sectorId()?.let { LivestockHistoryScope.SectorScope(it) }
                ?: entry.fieldId()?.let { LivestockHistoryScope.FieldScope(it) }
                ?: LivestockHistoryScope.Global
        AgroDestinationPage(destination) {
            LivestockHistoryScreen(
                viewModel { LivestockHistoryViewModel(livestock, fields, sectors, scope) },
                onBack = { navigator.back(destination) },
                onCorrectOperation = { navigator.navigate(destination, livestockOperationRoute(target = it)) },
            )
        }
    }

    @Composable
    fun Chart(entry: NavBackStackEntry) {
        val destination = AgroDestination.LivestockChart
        val field = entry.fieldId()
        val sector = entry.sectorId()
        val scope =
            sector?.let { LivestockChartScope.SectorScope(it) }
                ?: field?.let { LivestockChartScope.FieldScope(it) }
                ?: LivestockChartScope.Global
        val label =
            when {
                field != null && sector != null -> {
                    val selected by
                        remember(field, sector) { sectors.sector(field, sector) }.collectAsStateWithLifecycle(null)
                    selected?.name?.value ?: stringResource(R.string.sector_unnamed)
                }

                field != null -> {
                    val selected by remember(field) { fields.field(field) }.collectAsStateWithLifecycle(null)
                    selected?.name?.value.orEmpty()
                }

                else -> {
                    stringResource(R.string.field_activity_livestock)
                }
            }
        AgroDestinationPage(destination) {
            Column {
                AgroScreenHeader(
                    label,
                    onBack = { navigator.back(destination) },
                    backLabel = stringResource(R.string.action_back),
                    modifier = Modifier.padding(horizontal = AgroSpacing.sm),
                )
                LocalGlobalNotice.current()
                LivestockChartScreen(viewModel { LivestockChartViewModel(livestock, scope) }, scopeLabel = label)
            }
        }
    }

    private fun openDelimitation(
        from: AgroDestination,
        field: FieldId,
        hasBoundary: Boolean,
    ) {
        val target = if (hasBoundary) AgroDestination.NewFieldSector else AgroDestination.FieldBoundary
        navigator.navigate(from, target.withFieldId(field))
    }
}

@Composable
internal fun LivestockWelcomeHost(
    isHomeRoute: Boolean,
    priorityNoticeVisible: Boolean,
    startupBlocked: Boolean,
    onExploreLivestock: () -> Unit,
) {
    val context = LocalContext.current
    val store = remember(context) { SharedPreferencesLivestockWelcomeStore(context) }
    var acknowledged by remember(store) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(store) { acknowledged = withContext(Dispatchers.IO) { store.isAcknowledged() } }
    if (shouldShowLivestockWelcome(acknowledged, isHomeRoute, priorityNoticeVisible, startupBlocked)) {
        val model = viewModel { LivestockWelcomeViewModel(store) }
        Dialog(
            onDismissRequest = model::continueToApp,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            LivestockWelcomeOverlay(
                model,
                onExploreLivestock = {
                    acknowledged = true
                    onExploreLivestock()
                },
                onContinue = { acknowledged = true },
            )
        }
    }
}
