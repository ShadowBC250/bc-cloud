package com.drdisagree.teledrive.presentation

import com.drdisagree.teledrive.presentation.shell.TransfersPanelList
import androidx.compose.foundation.layout.Column
import com.drdisagree.teledrive.presentation.shell.TransfersPanelHeader
import com.drdisagree.teledrive.presentation.shell.LocalShellActions
import com.drdisagree.teledrive.presentation.shell.ShellActions
import com.drdisagree.teledrive.presentation.shell.SelectionBridge
import com.drdisagree.teledrive.presentation.shell.SpeedHistory
import com.drdisagree.teledrive.presentation.shell.LibraryView
import com.drdisagree.teledrive.presentation.collection.CollectionType
import com.drdisagree.teledrive.presentation.transfers.TransfersScreen
import org.koin.compose.koinInject
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocaleList
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.drdisagree.teledrive.presentation.platform.LocalLibraryDrive
import com.drdisagree.teledrive.presentation.home.LocalFicharioWindow
import com.drdisagree.teledrive.presentation.shell.FicharioShell
import com.drdisagree.teledrive.presentation.shell.ShellPlace
import com.drdisagree.teledrive.presentation.shell.ShellViewModel
import com.drdisagree.teledrive.presentation.transfers.TransfersViewModel
import androidx.window.core.layout.WindowSizeClass
import com.drdisagree.teledrive.core.common.NotificationDestinations
import com.drdisagree.teledrive.core.files.PendingShare
import com.drdisagree.teledrive.domain.model.AppLanguage
import com.drdisagree.teledrive.domain.model.AppTheme
import com.drdisagree.teledrive.presentation.applock.LockScreen
import com.drdisagree.teledrive.presentation.components.LocalCompactLayout
import com.drdisagree.teledrive.presentation.components.SessionBrokenDialog
import com.drdisagree.teledrive.presentation.components.DamagedUploadsDialog
import com.drdisagree.teledrive.presentation.components.UpdateDialog
import com.drdisagree.teledrive.presentation.components.enterFromSideOnly
import com.drdisagree.teledrive.presentation.navigation.AppNavHost
import com.drdisagree.teledrive.presentation.navigation.BottomBarHeight
import com.drdisagree.teledrive.presentation.navigation.LocalBottomBarHeight
import com.drdisagree.teledrive.presentation.navigation.Route
import com.drdisagree.teledrive.presentation.navigation.TopLevelDestination
import com.drdisagree.teledrive.presentation.platform.LocalAppVersion
import com.drdisagree.teledrive.presentation.platform.LocalUrlOpener
import com.drdisagree.teledrive.presentation.theme.TeleDriveTheme
import com.drdisagree.teledrive.presentation.theme.systemDarkTheme
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import com.drdisagree.teledrive.presentation.common.platformConfiguration
import com.drdisagree.teledrive.presentation.navigation.isReadyForNavigation

@Composable
fun TeleDriveApp(
    pendingShare: PendingShare,
    notificationDestination: String? = null,
    onDestinationHandled: () -> Unit = {},
    viewModel: AppViewModel = koinViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> viewModel.onAppStopped()
                Lifecycle.Event.ON_START -> viewModel.onAppStarted()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val darkTheme = when (state.theme) {
        AppTheme.LIGHT -> false
        AppTheme.DARK -> true
        AppTheme.SYSTEM -> systemDarkTheme()
    }

    val pendingUpdate by viewModel.pendingUpdate.collectAsStateWithLifecycle()
    val sessionBroken by viewModel.sessionBroken.collectAsStateWithLifecycle()
    val sessionRevoked by viewModel.sessionRevoked.collectAsStateWithLifecycle()
    val damagedUploadNames by viewModel.damagedUploadNames.collectAsStateWithLifecycle()
    val urlOpener = LocalUrlOpener.current

    val systemLocaleList = LocalLocaleList.current
    val targetLocaleList = remember(state.language, systemLocaleList) {
        when (state.language) {
            AppLanguage.SYSTEM -> systemLocaleList
            AppLanguage.ENGLISH -> LocaleList(Locale("en"))
            AppLanguage.RUSSIAN -> LocaleList(Locale("ru"))
            AppLanguage.PORTUGUESE_BR -> LocaleList(Locale("pt-BR"))
            AppLanguage.CHINESE_SIMPLIFIED -> LocaleList(Locale("zh-CN"))
            AppLanguage.SPANISH -> LocaleList(Locale("es"))
            AppLanguage.INDONESIAN -> LocaleList(Locale("id"))
            AppLanguage.ITALIAN -> LocaleList(Locale("it"))
        }
    }

    val systemDefault = remember { java.util.Locale.getDefault() }
    val configuration = platformConfiguration()
    remember(state.language, configuration) {
        java.util.Locale.setDefault(
            when (state.language) {
                AppLanguage.SYSTEM -> systemDefault
                AppLanguage.ENGLISH -> java.util.Locale.forLanguageTag("en")
                AppLanguage.RUSSIAN -> java.util.Locale.forLanguageTag("ru")
                AppLanguage.PORTUGUESE_BR -> java.util.Locale.forLanguageTag("pt-BR")
                AppLanguage.CHINESE_SIMPLIFIED -> java.util.Locale.forLanguageTag("zh-CN")
                AppLanguage.SPANISH -> java.util.Locale.forLanguageTag("es")
                AppLanguage.INDONESIAN -> java.util.Locale.forLanguageTag("id")
                AppLanguage.ITALIAN -> java.util.Locale.forLanguageTag("it")
            }
        )
        true
    }

    TeleDriveTheme(darkTheme = darkTheme, dynamicColor = state.dynamicColor) {
        CompositionLocalProvider(
            (LocalLocaleList as ProvidableCompositionLocal<LocaleList>) provides targetLocaleList,
            LocalCompactLayout provides state.compactLayout
        ) {
            when {
                state.loading -> Box(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                )
                state.locked -> LockScreen(onUnlocked = viewModel::unlock)
                else -> MainScaffold(
                    pendingShare = pendingShare,
                    onboardingComplete = state.onboardingComplete,
                    notificationDestination = notificationDestination,
                    onDestinationHandled = onDestinationHandled,
                    onUpdateRequested = { viewModel.checkForUpdate(force = true) },
                    driveMissing = viewModel.driveMissing
                )
            }
            if (sessionBroken || sessionRevoked) {
                SessionBrokenDialog(
                    revoked = sessionRevoked && !sessionBroken,
                    onSignInAgain = viewModel::resetSession
                )
            }
            if (damagedUploadNames.isNotEmpty() && !state.loading && !state.locked) {
                DamagedUploadsDialog(
                    fileNames = damagedUploadNames,
                    onDismiss = viewModel::dismissDamagedUploads
                )
            }
            pendingUpdate?.takeIf { !state.loading && !state.locked }?.let { release ->
                UpdateDialog(
                    currentVersion = LocalAppVersion.current,
                    onOpenUrl = urlOpener::open,
                    release = release,
                    onDownload = {
                        viewModel.dismissUpdate()
                        urlOpener.open(release.pageUrl)
                    },
                    onDismiss = viewModel::dismissUpdate
                )
            }
        }
    }
}

@Composable
private fun MainScaffold(
    pendingShare: PendingShare,
    onboardingComplete: Boolean,
    notificationDestination: String?,
    onDestinationHandled: () -> Unit,
    onUpdateRequested: () -> Unit,
    driveMissing: Flow<Unit>
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    val windowSizeClass = currentWindowAdaptiveInfoV2().windowSizeClass
    val useRail = windowSizeClass.isWidthAtLeastBreakpoint(
        WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND
    )
    val isTopLevel = TopLevelDestination.entries.any { destination ->
        currentDestination.belongsTo(destination, useRail)
    }

    val startDestination: Route = if (onboardingComplete) Route.Home else Route.Onboarding

    LaunchedEffect(Unit) {
        driveMissing.collect {
            val graphReady = withTimeoutOrNull(NAV_READY_TIMEOUT_MS.milliseconds) {
                while (navController.currentBackStackEntry == null) delay(NAV_READY_POLL_MS.milliseconds)
                true
            } == true
            if (graphReady) navController.navigate(Route.Channels)
        }
    }

    LaunchedEffect(onboardingComplete) {
        if (onboardingComplete) return@LaunchedEffect
        val graphReady = withTimeoutOrNull(NAV_READY_TIMEOUT_MS.milliseconds) {
            while (navController.currentBackStackEntry == null) delay(NAV_READY_POLL_MS.milliseconds)
            true
        } == true
        if (!graphReady) return@LaunchedEffect
        if (navController.currentDestination?.hasRoute(Route.Onboarding::class) == true) {
            return@LaunchedEffect
        }
        navController.navigate(Route.Onboarding) { popUpTo(0) { inclusive = true } }
    }

    LaunchedEffect(notificationDestination, onboardingComplete) {
        val target = notificationDestination ?: return@LaunchedEffect
        if (!onboardingComplete) return@LaunchedEffect

        val graphReady = withTimeoutOrNull(NAV_READY_TIMEOUT_MS.milliseconds) {
            while (navController.currentBackStackEntry == null) delay(NAV_READY_POLL_MS.milliseconds)
            true
        } == true
        if (!graphReady) return@LaunchedEffect

        when (target) {
            NotificationDestinations.TRANSFERS -> navController.navigate(Route.Transfers)
            NotificationDestinations.FILES -> navController.navigate(Route.Files())
            NotificationDestinations.NOTE -> navController.navigate(
                Route.NoteEditor(sharedText = pendingShare.text.value)
            )

            NotificationDestinations.UPDATE -> onUpdateRequested()

            else -> Unit
        }
        onDestinationHandled()
    }

    val inShell = useRail && (
        currentDestination?.let { destination ->
            !destination.hasRoute(Route.Onboarding::class) && !destination.hasRoute(Route.Preview::class)
        } ?: onboardingComplete
    )
    if (inShell) {
        FicharioFrame(navController, currentDestination) {
            CompositionLocalProvider(LocalFicharioWindow provides true) {
            AppNavHost(
                navController = navController,
                startDestination = startDestination,
                modifier = Modifier
                    .fillMaxSize()
                    .consumeWindowInsets(WindowInsets.systemBars.only(WindowInsetsSides.Start)),
                verticalTabMotion = true
            )
            }
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            CompositionLocalProvider(
                LocalBottomBarHeight provides BottomBarHeight
            ) {
                AppNavHost(
                    navController = navController,
                    startDestination = startDestination,
                    modifier = Modifier.fillMaxSize()
                )
            }
            var navSlots by remember { mutableStateOf(emptyMap<Int, DpRect>()) }
            val topLevelIndex = TopLevelDestination.entries.indexOfFirst { destination ->
                currentDestination.belongsTo(destination, useRail)
            }
            var selectedNavIndex by remember { mutableIntStateOf(0) }
            LaunchedEffect(topLevelIndex) {
                if (topLevelIndex >= 0) selectedNavIndex = topLevelIndex
            }
            AnimatedVisibility(
                visible = isTopLevel,
                enter = slideInVertically(barSlideSpec()) { height -> height } +
                        fadeIn(tween(BAR_SLIDE_MS)),
                exit = slideOutVertically(barSlideSpec()) { height -> height } +
                        fadeOut(tween(BAR_SLIDE_MS)),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                FloatingNavigationBar(
                    selectedIndex = selectedNavIndex,
                    onNavigate = { navigateTopLevel(navController, it) },
                    slots = navSlots,
                    onSlotMeasured = { index, slot ->
                        if (navSlots[index] != slot) navSlots = navSlots + (index to slot)
                    }
                )
            }
        }
    }
}

/** The wide window: command strip, system tree, screen and transfers strip (BC Cloud "Fichário"). */
@Composable
private fun FicharioFrame(
    navController: NavHostController,
    currentDestination: NavDestination?,
    content: @Composable () -> Unit
) {
    val shell: ShellViewModel = koinViewModel()
    val transfersViewModel: TransfersViewModel = koinViewModel()
    val library by shell.library.collectAsStateWithLifecycle()
    val romsFolderId by shell.romsFolderId.collectAsStateWithLifecycle()
    val transfers by shell.transfers.collectAsStateWithLifecycle()
    val views by shell.views.collectAsStateWithLifecycle()
    val offlineSince by shell.offlineSince.collectAsStateWithLifecycle()
    val selectionBridge = koinInject<SelectionBridge>()
    val selection by selectionBridge.commands.collectAsStateWithLifecycle()
    val speedHistory = koinInject<SpeedHistory>()
    val currentSpeed by rememberUpdatedState(transfers.bytesPerSecond)
    LaunchedEffect(speedHistory) {
        while (true) {
            speedHistory.add(currentSpeed)
            delay(SpeedHistory.STEP_MS)
        }
    }
    var transfersOpen by rememberSaveable { mutableStateOf(false) }
    // any move to another screen closes the panel, so it never hides where the click went
    val openEntryId = navController.currentBackStackEntry?.id
    androidx.compose.runtime.LaunchedEffect(openEntryId) { transfersOpen = false }
    val drive = LocalLibraryDrive.current
    val filesFolderId = if (currentDestination?.hasRoute(Route.Files::class) == true) {
        navController.currentBackStackEntry?.let { entry ->
            runCatching { entry.toRoute<Route.Files>().folderId }.getOrNull()
        }
    } else {
        null
    }
    val isSystem = filesFolderId != null && library.systems.any { it.folderId == filesFolderId }
    val entry = navController.currentBackStackEntry
    val selectedView = if (currentDestination?.hasRoute(Route.LibraryList::class) == true) {
        entry?.let { runCatching { LibraryView.valueOf(it.toRoute<Route.LibraryList>().view) }.getOrNull() }
    } else {
        null
    }
    val collection = if (currentDestination?.hasRoute(Route.Collection::class) == true) {
        entry?.let { runCatching { it.toRoute<Route.Collection>().type }.getOrNull() }
    } else {
        null
    }
    val place = when {
        currentDestination == null -> ShellPlace.OTHER
        currentDestination.hasRoute(Route.Home::class) -> ShellPlace.LIBRARY
        selectedView != null -> ShellPlace.VIEW
        collection == CollectionType.FAVORITES.name -> ShellPlace.FAVORITES
        collection == CollectionType.AVAILABLE_OFFLINE.name -> ShellPlace.ON_PC
        isSystem -> ShellPlace.SYSTEM
        currentDestination.hasRoute(Route.Files::class) && filesFolderId == null -> ShellPlace.FILES
        currentDestination.belongsTo(TopLevelDestination.GALLERY, rail = true) -> ShellPlace.GALLERY
        currentDestination.hasRoute(Route.Trash::class) -> ShellPlace.TRASH
        currentDestination.hasRoute(Route.Transfers::class) -> ShellPlace.TRANSFERS
        currentDestination.belongsTo(TopLevelDestination.SETTINGS, rail = true) -> ShellPlace.SETTINGS
        else -> ShellPlace.OTHER
    }
    val actions = remember(navController, romsFolderId) {
        ShellActions(
            // without a known destination nothing is sent: never to the root, never loose into roms
            sendGames = { folderId ->
                when {
                    folderId != null -> navigateFromShell(navController, Route.Files(folderId, pickUpload = true))
                    romsFolderId != null -> navigateFromShell(navController, Route.Files(romsFolderId, pickFolder = true))
                }
            },
            chooseSystemToSend = {
                romsFolderId?.let { navigateFromShell(navController, Route.Files(it, pickFolder = true)) }
            },
            openView = { view -> navigateFromShell(navController, Route.LibraryList(view.name)) },
            openSystem = { folderId -> navigateFromShell(navController, Route.Files(folderId)) },
            sendFolder = { path ->
                romsFolderId?.let { navigateFromShell(navController, Route.Files(it, uploadPath = path)) }
            }
        )
    }
    FicharioShell(
        library = library,
        transfers = transfers,
        place = place,
        selectedFolderId = filesFolderId,
        driveLabel = drive?.label,
        onLibrary = { transfersOpen = false; navigateShellHome(navController) },
        onSystem = { folderId -> navigateFromShell(navController, Route.Files(folderId)) },
        onFiles = { navigateFromShell(navController, TopLevelDestination.FILES.route) },
        onGallery = { navigateFromShell(navController, TopLevelDestination.GALLERY.route) },
        onTrash = { navigateFromShell(navController, Route.Trash) },
        onSettings = { navigateFromShell(navController, TopLevelDestination.SETTINGS.route) },
        onTransfers = { transfersOpen = !transfersOpen },
        onSendGames = {
            // inside a system: pick its games; anywhere else: pick whole system folders for roms
            if (isSystem) actions.sendGames(filesFolderId) else actions.chooseSystemToSend()
        },
        onOpenDrive = { drive?.open() },
        onSearch = { navigateFromShell(navController, Route.Search) },
        selection = selection,
        views = views,
        selectedView = selectedView,
        onView = { view -> navigateFromShell(navController, Route.LibraryList(view.name)) },
        onFavorites = { navigateFromShell(navController, Route.Collection(CollectionType.FAVORITES.name)) },
        onOnPc = { navigateFromShell(navController, Route.Collection(CollectionType.AVAILABLE_OFFLINE.name)) },
        transfersPanel = if (transfersOpen) {
            {
                val speed by speedHistory.samples.collectAsStateWithLifecycle()
                Column {
                    TransfersPanelHeader(
                        transfers = transfers,
                        speed = speed,
                        onPauseAll = transfersViewModel::pauseAll,
                        onResumeAll = transfersViewModel::resumeAll,
                        onCollapse = { transfersOpen = false }
                    )
                    TransfersPanelList()
                }
            }
        } else {
            null
        },
        offlineSince = offlineSince,
        onRetryConnection = shell::retryConnection,
        content = { CompositionLocalProvider(LocalShellActions provides actions) { content() } }
    )
}

/**
 * Tree and strip jumps start over from Início so Back never walks through old tree clicks. Nothing
 * is saved or restored: "Arquivos" must open Arquivos, not the system that was open before.
 */
internal fun navigateFromShell(navController: NavHostController, route: Route) {
    if (!navController.isReadyForNavigation) return
    navController.navigate(route) {
        popUpTo(Route.Home)
        launchSingleTop = true
    }
}

/** "Toda a biblioteca": back to Início itself, whatever was open. */
internal fun navigateShellHome(navController: NavHostController) {
    if (!navController.isReadyForNavigation) return
    if (!navController.popBackStack(Route.Home, inclusive = false)) {
        navController.navigate(Route.Home) { launchSingleTop = true }
    }
}

/** A single pill slides between items instead of each item drawing its own indicator. */
@Composable
private fun FloatingNavigationBar(
    selectedIndex: Int,
    onNavigate: (TopLevelDestination) -> Unit,
    slots: Map<Int, DpRect>,
    onSlotMeasured: (Int, DpRect) -> Unit
) {
    val entries = TopLevelDestination.entries

    val density = LocalDensity.current
    val selectedSlot = slots[selectedIndex]

    val pillX by animateDpAsState(
        targetValue = selectedSlot?.left ?: 0.dp,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow),
        label = "pillX"
    )
    val pillWidth by animateDpAsState(
        targetValue = selectedSlot?.width ?: 0.dp,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow),
        label = "pillWidth"
    )

    Surface(
        shape = RoundedCornerShape(BAR_CORNER),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
        modifier = Modifier
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = BAR_MARGIN, vertical = BAR_MARGIN)
    ) {
        Box(
            modifier = Modifier
                .height(BAR_HEIGHT)
                .padding(horizontal = BAR_PADDING),
            contentAlignment = Alignment.CenterStart
        ) {
            if (selectedSlot != null) {
                Box(
                    modifier = Modifier
                        .offset(x = pillX)
                        .width(pillWidth)
                        .height(PILL_HEIGHT)
                        .background(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = CircleShape
                        )
                )
            }
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                entries.forEachIndexed { index, destination ->
                    NavigationPillItem(
                        destination = destination,
                        selected = index == selectedIndex,
                        onClick = { if (index != selectedIndex) onNavigate(destination) },
                        modifier = Modifier.onGloballyPositioned { coordinates ->
                            val left = with(density) {
                                coordinates.positionInParent().x.toDp()
                            }
                            val width = with(density) { coordinates.size.width.toDp() }
                            onSlotMeasured(index, DpRect(left, width))
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun NavigationPillItem(
    destination: TopLevelDestination,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "navItemColor"
    )
    Row(
        modifier = modifier
            .clip(CircleShape)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = ITEM_PADDING, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AnimatedVisibility(
            visible = selected,
            enter = expandHorizontally(spring(stiffness = Spring.StiffnessMediumLow)) +
                    fadeIn(spring(stiffness = Spring.StiffnessMediumLow)),
            exit = shrinkHorizontally(spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = destination.selectedIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(6.dp))
            }
        }
        Text(
            text = stringResource(destination.labelRes),
            style = MaterialTheme.typography.labelLarge,
            color = contentColor,
            maxLines = 1
        )
    }
}

/** One spec for both directions so the bar leaves exactly the way it arrives. */
private fun barSlideSpec() = tween<IntOffset>(
    durationMillis = BAR_SLIDE_MS,
    easing = FastOutSlowInEasing
)

private val BAR_CORNER = 32.dp
private val BAR_MARGIN = 12.dp
private val BAR_HEIGHT = 64.dp
private val PILL_HEIGHT = 44.dp
private val BAR_PADDING = (BAR_HEIGHT - PILL_HEIGHT) / 2
private val ITEM_PADDING = 12.dp

private fun NavDestination?.belongsTo(destination: TopLevelDestination, rail: Boolean): Boolean {
    if (this == null) return false
    if (hasRoute(destination.route::class)) return true
    return when (destination) {
        TopLevelDestination.GALLERY -> hasRoute(Route.GalleryAlbum::class)
        TopLevelDestination.SETTINGS -> rail && (
                hasRoute(Route.SettingsSection::class) ||
                        hasRoute(Route.Channels::class) ||
                        hasRoute(Route.Exclusions::class) ||
                        hasRoute(Route.Proxy::class)
                )

        else -> false
    }
}

private fun navigateTopLevel(
    navController: NavHostController,
    destination: TopLevelDestination
) {
    if (!navController.isReadyForNavigation) return
    while (navController.previousBackStackEntry?.destination?.hasRoute(Route.Home::class) == false) {
        if (!navController.popBackStack()) break
    }
    navController.navigate(destination.route) {
        popUpTo(Route.Home) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

private const val BAR_SLIDE_MS = 450

private const val NAV_READY_TIMEOUT_MS = 5_000L
private const val NAV_READY_POLL_MS = 50L
