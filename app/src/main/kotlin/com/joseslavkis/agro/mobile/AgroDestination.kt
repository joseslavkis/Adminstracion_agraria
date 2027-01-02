@file:Suppress("ktlint:standard:function-naming", "TooManyFunctions") // Keep route arguments and guards together.

package com.joseslavkis.agro.mobile

import android.net.Uri
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockRepository
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRepository
import com.joseslavkis.agro.mobile.fields.FIELD_FORM_BOUNDARY_KEY
import com.joseslavkis.agro.mobile.fields.FieldBoundaryEditorScreen
import com.joseslavkis.agro.mobile.fields.FieldBoundaryEditorViewModel
import com.joseslavkis.agro.mobile.fields.FieldDetailScreen
import com.joseslavkis.agro.mobile.fields.FieldDetailViewModel
import com.joseslavkis.agro.mobile.fields.FieldFormScreen
import com.joseslavkis.agro.mobile.fields.FieldFormViewModel
import com.joseslavkis.agro.mobile.fields.FieldNoticePreferences
import com.joseslavkis.agro.mobile.fields.FieldsScreen
import com.joseslavkis.agro.mobile.fields.FieldsViewModel
import com.joseslavkis.agro.mobile.fields.MapLivestockActions
import com.joseslavkis.agro.mobile.fields.SectorEditorScreen
import com.joseslavkis.agro.mobile.fields.SectorEditorViewModel
import com.joseslavkis.agro.mobile.fields.SectorMapViewerScreen
import com.joseslavkis.agro.mobile.fields.SectorSplitScreen
import com.joseslavkis.agro.mobile.fields.SectorSplitViewModel
import com.joseslavkis.agro.mobile.fields.SharedBoundaryEditorScreen
import com.joseslavkis.agro.mobile.fields.SharedBoundaryEditorViewModel
import com.joseslavkis.agro.mobile.fields.boundaryFromEncoded
import com.joseslavkis.agro.mobile.fields.encodedVertices
import com.joseslavkis.agro.mobile.home.HomeScreen
import com.joseslavkis.agro.mobile.home.HomeViewModel
import com.joseslavkis.agro.mobile.home.rememberBoundaryDiscovery
import com.joseslavkis.agro.mobile.home.rememberSectorDiscovery
import com.joseslavkis.agro.mobile.home.rememberSectorDiscoveryEligible
import com.joseslavkis.agro.mobile.livestock.SharedPreferencesLivestockNoticeStore
import com.joseslavkis.agro.mobile.updates.NotificationOptInState
import com.joseslavkis.agro.mobile.updates.UpdateNotice
import com.joseslavkis.agro.mobile.updates.UpdateNoticeUi
import com.joseslavkis.agro.mobile.updates.UpdatesScreen
import com.joseslavkis.agro.mobile.updates.UpdatesViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal const val FIELD_ID_ARG = "fieldId"
internal const val SECTOR_ID_ARG = "sectorId"
internal const val RAINFALL_ID_ARG = "rainfallId"
internal const val SELECTION_ARG = "selection"
private const val SAVED_FIELD_KEY = "savedFieldName"
private const val BOUNDARY_RESULT_KEY = "boundaryResult"
private val emptyNotice: StateFlow<UpdateNotice?> = MutableStateFlow(null)

enum class AgroDestination(
    val route: String,
) {
    Inicio("inicio"),
    Fields("campos"),
    NewField("nuevo-campo"),
    NewFieldBoundary("nuevo-campo/perimetro"),
    FieldDetail("campos/{$FIELD_ID_ARG}"),
    EditField("campos/{$FIELD_ID_ARG}/editar"),
    EditFieldBoundary("campos/{$FIELD_ID_ARG}/editar/perimetro"),
    FieldBoundary("campos/{$FIELD_ID_ARG}/perimetro"),
    FieldMap("campos/{$FIELD_ID_ARG}/mapa"),
    NewFieldSector("campos/{$FIELD_ID_ARG}/sectores/nuevo"),
    EditFieldSector("campos/{$FIELD_ID_ARG}/sectores/{$SECTOR_ID_ARG}/editar"),
    SplitSector("campos/{$FIELD_ID_ARG}/sectores/{$SECTOR_ID_ARG}/dividir"),
    SplitSurface("campos/{$FIELD_ID_ARG}/superficie/dividir"),
    SharedBoundary("campos/{$FIELD_ID_ARG}/sectores/{$SECTOR_ID_ARG}/frontera"),
    Livestock("ganaderia"),
    FieldLivestock("ganaderia/campos/{$FIELD_ID_ARG}"),
    ArchivedLivestockSectors("ganaderia/campos/{$FIELD_ID_ARG}/archivados"),
    SectorLivestock("ganaderia/campos/{$FIELD_ID_ARG}/sectores/{$SECTOR_ID_ARG}"),
    LivestockOperation("ganaderia/operacion$LIVESTOCK_OPERATION_QUERY"),
    LivestockHistory("ganaderia/historial$LIVESTOCK_SCOPE_QUERY"),
    LivestockChart("ganaderia/grafico$LIVESTOCK_SCOPE_QUERY"),
    Rainfall("lluvias"),
    FieldRainfall("campos/{$FIELD_ID_ARG}/lluvias"),
    RainfallForm("lluvias/nuevo?$FIELD_ID_ARG={$FIELD_ID_ARG}"),
    RainfallEdit("lluvias/editar/{$RAINFALL_ID_ARG}"),
    Settings("configuracion"),
    Updates("actualizaciones"),
    RainfallFormScope("lluvias/nuevo/seleccion/{$SELECTION_ARG}"),
    ;

    fun withFieldId(id: FieldId): String = route.replace("{$FIELD_ID_ARG}", Uri.encode(id.value))

    fun withSectorId(
        fieldId: FieldId,
        sectorId: SectorId,
    ): String =
        route
            .replace("{$FIELD_ID_ARG}", Uri.encode(fieldId.value))
            .replace("{$SECTOR_ID_ARG}", Uri.encode(sectorId.value))
}

internal data class PrimaryDestination(
    val destination: AgroDestination,
    val label: Int,
    val icon: Int,
)

@OptIn(ExperimentalLayoutApi::class)
@Suppress("LongParameterList", "LongMethod") // Explicit repositories and Android update entry points.
@Composable
fun AgroApp(
    repository: FieldRepository,
    sectorRepository: SectorRepository,
    rainfallRepository: RainfallRepository,
    livestockRepository: LivestockRepository,
    createUpdates: () -> UpdatesViewModel,
    noticeUi: UpdateNoticeUi? = null,
    notificationOptIn: NotificationOptInState = NotificationOptInState(),
    openUpdatesRequests: StateFlow<Int>? = null,
) {
    val navController = rememberNavController()
    val navigator = remember(navController) { AgroNavigator(navController) }
    OpenUpdatesEffect(openUpdatesRequests, navigator)
    val entry by navController.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val home = viewModel { HomeViewModel(repository, sectorRepository) }
    val homeState by home.uiState.collectAsStateWithLifecycle()
    val discovery = rememberBoundaryDiscovery()
    val sectorDiscovery = rememberSectorDiscovery(rememberSectorDiscoveryEligible(homeState))
    val showDiscovery = discovery.visible && (homeState as? LoadState.Content)?.value?.containsUndelimitedFields == true
    val noticeState = (noticeUi?.notice ?: emptyNotice).collectAsStateWithLifecycle()
    val showDiscoveryState = rememberUpdatedState(showDiscovery)
    val imeVisibleState = rememberUpdatedState(WindowInsets.isImeVisible)
    val discoveryState = rememberUpdatedState(discovery)
    val sectorDiscoveryState = rememberUpdatedState(sectorDiscovery)
    val sectorDiscoveryVisible = rememberUpdatedState(sectorDiscovery.visible)
    val dismissState = rememberUpdatedState(noticeUi?.onDismiss ?: {})
    val noticeHost =
        remember(navigator) {
            GlobalNoticeHost(
                visibleNotice = { which ->
                    globalNotice(
                        noticeState.value,
                        showDiscoveryState.value,
                        which,
                        imeVisibleState.value,
                        sectorDiscoveryVisible.value,
                    )
                },
                discovery = discoveryState,
                sectorDiscovery = sectorDiscoveryState,
                onOpenUpdates = { navigator.openUpdates() },
                onOpenFields = { navigator.selectPrimary(AgroDestination.Fields) },
                onDismiss = dismissState,
            )
        }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            CompositionLocalProvider(LocalGlobalNoticeHost provides noticeHost) {
                AgroDrawer(route, onSelect = { navigator.selectPrimary(it) }) {
                    AgroNavHost(
                        repository,
                        sectorRepository,
                        rainfallRepository,
                        livestockRepository,
                        home,
                        createUpdates,
                        navController,
                        navigator,
                        notificationOptIn,
                    )
                }
            }
            LivestockWelcomeHost(
                isHomeRoute = route == AgroDestination.Inicio.route,
                priorityNoticeVisible = noticeHost.visibleFor(route) != null,
                startupBlocked = homeState == LoadState.Loading,
                onExploreLivestock = { navigator.selectPrimary(AgroDestination.Livestock) },
            )
        }
    }
}

// Shared state and platform callbacks without a navigation owner; destination registration stays together.
@Suppress("LongParameterList", "LongMethod")
@Composable
private fun ColumnScope.AgroNavHost(
    repository: FieldRepository,
    sectorRepository: SectorRepository,
    rainfallRepository: RainfallRepository,
    livestockRepository: LivestockRepository,
    home: HomeViewModel,
    createUpdates: () -> UpdatesViewModel,
    navController: NavHostController,
    navigator: AgroNavigator,
    notificationOptIn: NotificationOptInState,
) {
    NavHost(
        navController = navController,
        startDestination = AgroDestination.Inicio.route,
        modifier = Modifier.weight(1f).fillMaxWidth(),
        enterTransition = { EnterTransition.None },
        exitTransition = { ExitTransition.None },
        popEnterTransition = { EnterTransition.None },
        popExitTransition = { ExitTransition.None },
        predictivePopEnterTransition = { EnterTransition.None },
        predictivePopExitTransition = { ExitTransition.None },
    ) {
        composable(AgroDestination.Inicio.route) { entry ->
            AgroDestinationPage(AgroDestination.Inicio) {
                val savedFieldName by
                    entry.savedStateHandle.getStateFlow<String?>(SAVED_FIELD_KEY, null).collectAsStateWithLifecycle()
                HomeScreen(
                    home,
                    onAddField = { navigator.navigate(AgroDestination.Inicio, AgroDestination.NewField) },
                    onOpenFields = { navigator.navigate(AgroDestination.Inicio, AgroDestination.Fields) },
                    savedFieldName = savedFieldName,
                    onSavedFieldShown = { entry.savedStateHandle[SAVED_FIELD_KEY] = null },
                )
            }
        }
        composable(AgroDestination.Settings.route) {
            AgroDestinationPage(AgroDestination.Settings) {
                SettingsScreen { navigator.navigate(AgroDestination.Settings, AgroDestination.Updates) }
            }
        }
        composable(AgroDestination.Updates.route) {
            AgroDestinationPage(AgroDestination.Updates) {
                UpdatesScreen(
                    viewModel { createUpdates() },
                    onBack = { navigator.back(AgroDestination.Updates) },
                    notificationOptIn = notificationOptIn,
                )
            }
        }
        composable(AgroDestination.Fields.route) { entry ->
            AgroDestinationPage(AgroDestination.Fields) {
                val savedFieldName by
                    entry.savedStateHandle.getStateFlow<String?>(SAVED_FIELD_KEY, null).collectAsStateWithLifecycle()
                FieldsScreen(
                    viewModel { FieldsViewModel(repository) },
                    onBack = { navigator.back(AgroDestination.Fields) },
                    onAddField = { navigator.navigate(AgroDestination.Fields, AgroDestination.NewField) },
                    onOpenField = { id ->
                        navigator.navigate(AgroDestination.Fields, AgroDestination.FieldDetail.withFieldId(id))
                    },
                    savedFieldName = savedFieldName,
                    onSavedFieldShown = { entry.savedStateHandle[SAVED_FIELD_KEY] = null },
                    showHeader = false,
                )
            }
        }
        newFieldDestination(repository, navigator)
        formBoundaryDestination(repository, navigator, navController)
        fieldDestinations(repository, sectorRepository, livestockRepository, navigator)
        rainfallDestinations(repository, rainfallRepository, navigator)
        livestockDestinations(repository, sectorRepository, livestockRepository, navigator)
    }
}

@Composable
internal fun SettingsScreen(onOpenUpdates: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.md),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = AgroSpacing.primaryControlHeight)
                    .clickable(role = Role.Button, onClick = onOpenUpdates)
                    .padding(vertical = AgroSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(AgroIcons.Refresh), contentDescription = null)
            Column(Modifier.weight(1f).padding(horizontal = AgroSpacing.md)) {
                Text(stringResource(R.string.updates_title), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.settings_updates_summary), style = MaterialTheme.typography.bodyMedium)
            }
            Icon(painterResource(AgroIcons.ChevronRight), contentDescription = null)
        }
    }
}

@Composable
private fun ApplyBoundaryResult(
    entry: NavBackStackEntry,
    viewModel: FieldFormViewModel,
) {
    val boundaryResult by
        entry.savedStateHandle
            .getStateFlow<DoubleArray?>(BOUNDARY_RESULT_KEY, null)
            .collectAsStateWithLifecycle()
    LaunchedEffect(boundaryResult) {
        boundaryResult?.let { encoded ->
            viewModel.applyDraftBoundary(boundaryFromEncoded(encoded))
            entry.savedStateHandle.remove<DoubleArray>(BOUNDARY_RESULT_KEY)
        }
    }
}

private fun NavGraphBuilder.newFieldDestination(
    repository: FieldRepository,
    navigator: AgroNavigator,
) {
    composable(AgroDestination.NewField.route) { entry ->
        AgroDestinationPage(AgroDestination.NewField) {
            val viewModel = viewModel { FieldFormViewModel(repository, createSavedStateHandle()) }
            ApplyBoundaryResult(entry, viewModel)
            FieldFormScreen(
                stringResource(R.string.new_field_title),
                viewModel,
                onExit = { navigator.back(AgroDestination.NewField) },
                onSaved = { name -> navigator.backWithResult(AgroDestination.NewField, name) },
                onEditBoundary = {
                    entry.savedStateHandle[FIELD_FORM_BOUNDARY_KEY] =
                        viewModel.uiState.value.boundary
                            .encodedVertices()
                    navigator.navigate(AgroDestination.NewField, AgroDestination.NewFieldBoundary)
                },
            )
        }
    }
}

private fun NavGraphBuilder.formBoundaryDestination(
    repository: FieldRepository,
    navigator: AgroNavigator,
    navController: NavHostController,
) {
    composable(AgroDestination.NewFieldBoundary.route) {
        AgroDestinationPage(AgroDestination.NewFieldBoundary) {
            FormBoundaryEditor(repository, navigator, navController, AgroDestination.NewFieldBoundary)
        }
    }
    composable(
        AgroDestination.EditFieldBoundary.route,
        arguments = listOf(navArgument(FIELD_ID_ARG) { type = NavType.StringType }),
    ) { entry ->
        val fieldId = entry.arguments?.getString(FIELD_ID_ARG)?.let(FieldId::parse)
        if (fieldId == null) {
            LaunchedEffect(Unit) { navigator.back(AgroDestination.EditFieldBoundary) }
        } else {
            AgroDestinationPage(AgroDestination.EditFieldBoundary) {
                FormBoundaryEditor(repository, navigator, navController, AgroDestination.EditFieldBoundary)
            }
        }
    }
}

@Composable
private fun FormBoundaryEditor(
    repository: FieldRepository,
    navigator: AgroNavigator,
    navController: NavHostController,
    destination: AgroDestination,
) {
    val initialBoundary =
        remember(navController.previousBackStackEntry) {
            boundaryFromEncoded(
                navController.previousBackStackEntry
                    ?.savedStateHandle
                    ?.get<DoubleArray>(FIELD_FORM_BOUNDARY_KEY),
            )
        }
    FieldBoundaryEditorScreen(
        viewModel {
            FieldBoundaryEditorViewModel(
                repository = repository,
                savedStateHandle = createSavedStateHandle(),
                initialBoundary = initialBoundary,
            )
        },
        onExit = { navigator.back(destination) },
        onBoundaryConfirmed = { boundary ->
            navigator.backWithBoundary(destination, boundary)
        },
    )
}

@Composable
private fun OpenUpdatesEffect(
    openUpdatesRequests: StateFlow<Int>?,
    navigator: AgroNavigator,
) {
    if (openUpdatesRequests == null) return
    val request by openUpdatesRequests.collectAsStateWithLifecycle()
    LaunchedEffect(request) {
        if (request > 0) navigator.openUpdates()
    }
}

internal class AgroNavigator(
    private val navController: NavController,
) {
    fun selectPrimary(to: AgroDestination): Boolean {
        val activeRoute = navController.currentDestination?.route
        val routes = primaryDestinations.map { it.destination.route }
        if (activeRoute !in routes || to.route !in routes || activeRoute == to.route) return false
        navController.navigate(to.route) {
            // Returning to Inicio replaces the root entry so NavHost treats it as a forward
            // transition: with launchSingleTop after a pop it keeps the outgoing destination above
            // the new root for the transition frames.
            popUpTo(AgroDestination.Inicio.route) { inclusive = to == AgroDestination.Inicio }
            launchSingleTop = true
        }
        return true
    }

    fun navigate(
        from: AgroDestination,
        to: AgroDestination,
    ): Boolean = navigate(from, to.route)

    fun navigate(
        from: AgroDestination,
        toRoute: String,
    ): Boolean {
        if (!isActive(from)) return false
        navController.navigate(toRoute) { launchSingleTop = true }
        return true
    }

    fun replace(
        from: AgroDestination,
        toRoute: String,
    ): Boolean {
        if (!isActive(from)) return false
        navController.navigate(toRoute) {
            popUpTo(from.route) { inclusive = true }
            launchSingleTop = true
        }
        return true
    }

    fun openUpdates(): Boolean {
        if (navController.currentDestination?.route == AgroDestination.Updates.route) return false
        navController.navigate(AgroDestination.Updates.route) { launchSingleTop = true }
        return true
    }

    fun back(from: AgroDestination): Boolean {
        if (!isActive(from) || navController.previousBackStackEntry == null) return false
        return navController.popBackStack()
    }

    fun fieldDetailForMap(id: FieldId): NavBackStackEntry? =
        navController.previousBackStackEntry?.takeIf { entry ->
            entry.destination.route == AgroDestination.FieldDetail.route &&
                entry.arguments?.getString(FIELD_ID_ARG) == id.value
        }

    fun backWithRainfallSaved(from: AgroDestination): Boolean {
        val previous = navController.previousBackStackEntry
        if (!isActive(from) || previous == null) return false
        previous.savedStateHandle[RAINFALL_SAVED_KEY] = true
        return navController.popBackStack()
    }

    fun backWithResult(
        from: AgroDestination,
        fieldName: String,
    ): Boolean {
        val previous = navController.previousBackStackEntry
        if (!isActive(from) || previous == null) return false
        previous.savedStateHandle[SAVED_FIELD_KEY] = fieldName
        return navController.popBackStack()
    }

    fun backWithBoundary(
        from: AgroDestination,
        boundary: FieldBoundary?,
    ): Boolean {
        val previous = navController.previousBackStackEntry
        if (!isActive(from) || previous == null) return false
        previous.savedStateHandle[BOUNDARY_RESULT_KEY] = boundary.encodedVertices()
        return navController.popBackStack()
    }

    private fun isActive(from: AgroDestination): Boolean = navController.currentDestination?.route == from.route
}

@Suppress("LongMethod") // Destination registration stays together with its route arguments and guards.
private fun NavGraphBuilder.fieldDestinations(
    repository: FieldRepository,
    sectorRepository: SectorRepository,
    livestockRepository: LivestockRepository,
    navigator: AgroNavigator,
) {
    composable(
        AgroDestination.FieldDetail.route,
        arguments = listOf(navArgument(FIELD_ID_ARG) { type = NavType.StringType }),
    ) { entry ->
        val fieldId = entry.arguments?.getString(FIELD_ID_ARG)?.let(FieldId::parse)
        if (fieldId == null) {
            LaunchedEffect(Unit) { navigator.back(AgroDestination.FieldDetail) }
        } else {
            val context = LocalContext.current
            val noticePreferences = remember(context) { FieldNoticePreferences(context.applicationContext) }
            val livestockNotices = remember(context) { SharedPreferencesLivestockNoticeStore(context) }
            AgroDestinationPage(AgroDestination.FieldDetail) {
                val savedFieldName by
                    entry.savedStateHandle.getStateFlow<String?>(SAVED_FIELD_KEY, null).collectAsStateWithLifecycle()
                FieldDetailScreen(
                    viewModel {
                        FieldDetailViewModel(
                            repository,
                            fieldId,
                            sectorRepository,
                            noticeDismissal = noticePreferences,
                            livestockRepository = livestockRepository,
                            livestockNoticeDismissal = livestockNotices,
                        )
                    },
                    onBack = { navigator.back(AgroDestination.FieldDetail) },
                    onEdit = {
                        navigator.navigate(AgroDestination.FieldDetail, AgroDestination.EditField.withFieldId(fieldId))
                    },
                    savedFieldName = savedFieldName,
                    onSavedFieldShown = { entry.savedStateHandle[SAVED_FIELD_KEY] = null },
                    onEditBoundary = {
                        navigator.navigate(
                            AgroDestination.FieldDetail,
                            AgroDestination.FieldBoundary.withFieldId(fieldId),
                        )
                    },
                    onOpenRainfall = { openFieldRainfall(navigator, fieldId) },
                    onRegisterLivestock = {
                        navigator.navigate(AgroDestination.FieldDetail, livestockOperationRoute(fieldId))
                    },
                    onOpenLivestock = {
                        navigator.navigate(
                            AgroDestination.FieldDetail,
                            AgroDestination.FieldLivestock.withFieldId(fieldId),
                        )
                    },
                    livestockActions =
                        MapLivestockActions(
                            registerSector = { sector ->
                                navigator.navigate(
                                    AgroDestination.FieldDetail,
                                    livestockOperationRoute(fieldId, sector.id),
                                )
                            },
                            openSectorHistory = { sector ->
                                navigator.navigate(
                                    AgroDestination.FieldDetail,
                                    livestockHistoryRoute(fieldId, sector.id),
                                )
                            },
                            openSectorSummary = { sector ->
                                navigator.navigate(
                                    AgroDestination.FieldDetail,
                                    AgroDestination.SectorLivestock.withSectorId(fieldId, sector.id),
                                )
                            },
                            registerField = {
                                navigator.navigate(AgroDestination.FieldDetail, livestockOperationRoute(fieldId))
                            },
                            openFieldHistory = {
                                navigator.navigate(AgroDestination.FieldDetail, livestockHistoryRoute(fieldId))
                            },
                            openFieldSummary = {
                                navigator.navigate(
                                    AgroDestination.FieldDetail,
                                    AgroDestination.FieldLivestock.withFieldId(fieldId),
                                )
                            },
                        ),
                    onOpenMap = {
                        navigator.navigate(AgroDestination.FieldDetail, AgroDestination.FieldMap.withFieldId(fieldId))
                    },
                    onAddSector = {
                        navigator.navigate(
                            AgroDestination.FieldDetail,
                            AgroDestination.NewFieldSector.withFieldId(fieldId),
                        )
                    },
                    onEditSectorMap = { sector ->
                        navigator.navigate(
                            AgroDestination.FieldDetail,
                            AgroDestination.EditFieldSector.withSectorId(fieldId, sector.id),
                        )
                    },
                    onSplitSector = { sector ->
                        navigator.navigate(
                            AgroDestination.FieldDetail,
                            AgroDestination.SplitSector.withSectorId(fieldId, sector.id),
                        )
                    },
                    onSplitSurface = {
                        navigator.navigate(
                            AgroDestination.FieldDetail,
                            AgroDestination.SplitSurface.withFieldId(fieldId),
                        )
                    },
                    onEditSharedBoundary = { sector ->
                        navigator.navigate(
                            AgroDestination.FieldDetail,
                            AgroDestination.SharedBoundary.withSectorId(fieldId, sector.id),
                        )
                    },
                )
            }
        }
    }
    composable(
        AgroDestination.FieldMap.route,
        arguments = listOf(navArgument(FIELD_ID_ARG) { type = NavType.StringType }),
    ) { entry ->
        val fieldId = entry.arguments?.getString(FIELD_ID_ARG)?.let(FieldId::parse)
        if (fieldId == null) {
            LaunchedEffect(Unit) { navigator.back(AgroDestination.FieldMap) }
        } else {
            AgroDestinationPage(AgroDestination.FieldMap) {
                val owner = remember(entry) { navigator.fieldDetailForMap(fieldId) ?: entry }
                SectorMapViewerScreen(
                    viewModel(viewModelStoreOwner = owner) {
                        FieldDetailViewModel(
                            repository,
                            fieldId,
                            sectorRepository,
                            livestockRepository = livestockRepository,
                        )
                    },
                    onBack = { navigator.back(AgroDestination.FieldMap) },
                    onEditBoundary = {
                        navigator.navigate(
                            AgroDestination.FieldMap,
                            AgroDestination.FieldBoundary.withFieldId(fieldId),
                        )
                    },
                    onAddSector = {
                        navigator.navigate(
                            AgroDestination.FieldMap,
                            AgroDestination.NewFieldSector.withFieldId(fieldId),
                        )
                    },
                    onEditSector = { sector ->
                        navigator.navigate(
                            AgroDestination.FieldMap,
                            AgroDestination.EditFieldSector.withSectorId(fieldId, sector.id),
                        )
                    },
                    livestockActions =
                        MapLivestockActions(
                            registerSector = { sector ->
                                navigator.navigate(
                                    AgroDestination.FieldMap,
                                    livestockOperationRoute(fieldId, sector.id),
                                )
                            },
                            openSectorHistory = { sector ->
                                navigator.navigate(
                                    AgroDestination.FieldMap,
                                    livestockHistoryRoute(fieldId, sector.id),
                                )
                            },
                            openSectorSummary = { sector ->
                                navigator.navigate(
                                    AgroDestination.FieldMap,
                                    AgroDestination.SectorLivestock.withSectorId(fieldId, sector.id),
                                )
                            },
                            registerField = {
                                navigator.navigate(AgroDestination.FieldMap, livestockOperationRoute(fieldId))
                            },
                            openFieldHistory = {
                                navigator.navigate(AgroDestination.FieldMap, livestockHistoryRoute(fieldId))
                            },
                            openFieldSummary = {
                                navigator.navigate(
                                    AgroDestination.FieldMap,
                                    AgroDestination.FieldLivestock.withFieldId(fieldId),
                                )
                            },
                        ),
                )
            }
        }
    }
    sectorEditorDestination(AgroDestination.NewFieldSector, navigator, repository, sectorRepository)
    sectorEditorDestination(AgroDestination.EditFieldSector, navigator, repository, sectorRepository)
    composable(
        AgroDestination.SplitSector.route,
        arguments =
            listOf(
                navArgument(FIELD_ID_ARG) { type = NavType.StringType },
                navArgument(SECTOR_ID_ARG) { type = NavType.StringType },
            ),
    ) { entry ->
        val fieldId = entry.arguments?.getString(FIELD_ID_ARG)?.let(FieldId::parse)
        val sectorId = entry.arguments?.getString(SECTOR_ID_ARG)?.let(SectorId::parse)
        if (fieldId == null || sectorId == null) {
            LaunchedEffect(Unit) { navigator.back(AgroDestination.SplitSector) }
        } else {
            AgroDestinationPage(AgroDestination.SplitSector) {
                SectorSplitScreen(
                    viewModel {
                        SectorSplitViewModel(
                            repository,
                            sectorRepository,
                            fieldId,
                            sectorId,
                            savedStateHandle = createSavedStateHandle(),
                        )
                    },
                    splitsSector = true,
                    onExit = { navigator.back(AgroDestination.SplitSector) },
                    onSaved = { navigator.back(AgroDestination.SplitSector) },
                )
            }
        }
    }
    composable(
        AgroDestination.SplitSurface.route,
        arguments = listOf(navArgument(FIELD_ID_ARG) { type = NavType.StringType }),
    ) { entry ->
        val fieldId = entry.arguments?.getString(FIELD_ID_ARG)?.let(FieldId::parse)
        if (fieldId == null) {
            LaunchedEffect(Unit) { navigator.back(AgroDestination.SplitSurface) }
        } else {
            AgroDestinationPage(AgroDestination.SplitSurface) {
                SectorSplitScreen(
                    viewModel {
                        SectorSplitViewModel(
                            repository,
                            sectorRepository,
                            fieldId,
                            savedStateHandle = createSavedStateHandle(),
                        )
                    },
                    splitsSector = false,
                    onExit = { navigator.back(AgroDestination.SplitSurface) },
                    onSaved = { navigator.back(AgroDestination.SplitSurface) },
                )
            }
        }
    }
    composable(
        AgroDestination.SharedBoundary.route,
        arguments =
            listOf(
                navArgument(FIELD_ID_ARG) { type = NavType.StringType },
                navArgument(SECTOR_ID_ARG) { type = NavType.StringType },
            ),
    ) { entry ->
        val fieldId = entry.arguments?.getString(FIELD_ID_ARG)?.let(FieldId::parse)
        val sectorId = entry.arguments?.getString(SECTOR_ID_ARG)?.let(SectorId::parse)
        if (fieldId == null || sectorId == null) {
            LaunchedEffect(Unit) { navigator.back(AgroDestination.SharedBoundary) }
        } else {
            AgroDestinationPage(AgroDestination.SharedBoundary) {
                SharedBoundaryEditorScreen(
                    viewModel { SharedBoundaryEditorViewModel(repository, sectorRepository, fieldId, sectorId) },
                    onExit = { navigator.back(AgroDestination.SharedBoundary) },
                    onSaved = { navigator.back(AgroDestination.SharedBoundary) },
                )
            }
        }
    }
    composable(
        AgroDestination.EditField.route,
        arguments = listOf(navArgument(FIELD_ID_ARG) { type = NavType.StringType }),
    ) { entry ->
        val fieldId = entry.arguments?.getString(FIELD_ID_ARG)?.let(FieldId::parse)
        if (fieldId == null) {
            LaunchedEffect(Unit) { navigator.back(AgroDestination.EditField) }
        } else {
            AgroDestinationPage(AgroDestination.EditField) {
                val viewModel =
                    viewModel {
                        FieldFormViewModel(
                            repository,
                            createSavedStateHandle(),
                            fieldId,
                            sectorRepository,
                        )
                    }
                ApplyBoundaryResult(entry, viewModel)
                FieldFormScreen(
                    stringResource(R.string.edit_field_title),
                    viewModel,
                    onExit = { navigator.back(AgroDestination.EditField) },
                    onSaved = { name -> navigator.backWithResult(AgroDestination.EditField, name) },
                    onEditBoundary = {
                        entry.savedStateHandle[FIELD_FORM_BOUNDARY_KEY] =
                            viewModel.uiState.value.boundary
                                .encodedVertices()
                        navigator.navigate(
                            AgroDestination.EditField,
                            AgroDestination.EditFieldBoundary.withFieldId(fieldId),
                        )
                    },
                )
            }
        }
    }
    fieldBoundaryDestination(repository, sectorRepository, navigator)
}

private fun NavGraphBuilder.sectorEditorDestination(
    destination: AgroDestination,
    navigator: AgroNavigator,
    repository: FieldRepository,
    sectorRepository: SectorRepository,
) {
    val editing = destination == AgroDestination.EditFieldSector
    val arguments = listOf(navArgument(FIELD_ID_ARG) { type = NavType.StringType })
    composable(
        destination.route,
        arguments = if (editing) arguments + navArgument(SECTOR_ID_ARG) { type = NavType.StringType } else arguments,
    ) { entry ->
        val fieldId = entry.arguments?.getString(FIELD_ID_ARG)?.let(FieldId::parse)
        val sectorId = entry.arguments?.getString(SECTOR_ID_ARG)?.let(SectorId::parse)
        if (fieldId == null || (editing && sectorId == null)) {
            LaunchedEffect(Unit) { navigator.back(destination) }
        } else {
            AgroDestinationPage(destination) {
                SectorEditorScreen(
                    viewModel {
                        SectorEditorViewModel(
                            repository,
                            sectorRepository,
                            fieldId,
                            savedStateHandle = createSavedStateHandle(),
                            sectorId = sectorId,
                        )
                    },
                    onExit = { navigator.back(destination) },
                    onSaved = { navigator.back(destination) },
                )
            }
        }
    }
}

private fun NavGraphBuilder.fieldBoundaryDestination(
    repository: FieldRepository,
    sectorRepository: SectorRepository,
    navigator: AgroNavigator,
) {
    composable(
        AgroDestination.FieldBoundary.route,
        arguments = listOf(navArgument(FIELD_ID_ARG) { type = NavType.StringType }),
    ) { entry ->
        val fieldId = entry.arguments?.getString(FIELD_ID_ARG)?.let(FieldId::parse)
        if (fieldId == null) {
            LaunchedEffect(Unit) { navigator.back(AgroDestination.FieldBoundary) }
        } else {
            AgroDestinationPage(AgroDestination.FieldBoundary) {
                FieldBoundaryEditorScreen(
                    viewModel {
                        FieldBoundaryEditorViewModel(
                            repository,
                            createSavedStateHandle(),
                            fieldId,
                            sectorRepository = sectorRepository,
                        )
                    },
                    onExit = { navigator.back(AgroDestination.FieldBoundary) },
                    onSaved = { navigator.back(AgroDestination.FieldBoundary) },
                )
            }
        }
    }
}
