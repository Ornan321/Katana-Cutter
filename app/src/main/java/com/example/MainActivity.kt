package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.components.DetailPreviewSheet
import com.example.ui.components.FullscreenPreviewDialog
import com.example.ui.components.HelpModalDialog
import com.example.ui.components.ImportChoiceSheet
import com.example.ui.components.KatanaHeader
import com.example.ui.components.KatanaSplashOverlay
import com.example.ui.components.ManualCutEditor
import com.example.ui.components.NameInputDialog
import com.example.ui.components.NotificationsSheet
import com.example.ui.navigation.MonitorRoute
import com.example.ui.navigation.ProjectsRoute
import com.example.ui.navigation.SettingsRoute
import com.example.ui.navigation.StudioRoute
import com.example.ui.screens.MonitorScreen
import com.example.ui.screens.ProjectsHistoryScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.theme.KatanaCutterTheme
import com.example.ui.theme.LocalKatanaColors
import com.example.ui.viewmodel.KatanaSplashViewModel
import com.example.ui.viewmodel.KatanaViewModel
import com.example.ui.viewmodel.SplashStage
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: KatanaViewModel by viewModels {
        KatanaViewModel.factory(application)
    }

    private val splashViewModel: KatanaSplashViewModel by viewModels()

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)

        // Transition immédiate et sans scintillement vers l'animation de démarrage (x2 icône + vidéo officielle)
        splashScreen.setOnExitAnimationListener { splashScreenViewProvider ->
            splashScreenViewProvider.remove()
        }

        enableEdgeToEdge()
        setContent {
            val windowSizeClass = calculateWindowSizeClass(this)
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val splashState by splashViewModel.uiState.collectAsStateWithLifecycle()

            KatanaCutterTheme(
                darkTheme = uiState.settings.darkTheme,
                fontStyle = uiState.settings.fontFamily
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    KatanaCutterRoot(
                        viewModel = viewModel,
                        widthSizeClass = windowSizeClass.widthSizeClass
                    )

                    if (splashState.stage != SplashStage.COMPLETED) {
                        KatanaSplashOverlay(
                            state = splashState,
                            onIconZoomFinished = { splashViewModel.onIconZoomFinished() },
                            onAttachTextureView = { splashViewModel.attachTextureView(it) },
                            onDetachTextureView = { splashViewModel.detachTextureView(it) },
                            onHostPaused = { splashViewModel.onHostPaused() },
                            onHostResumed = { splashViewModel.onHostResumed() },
                            onExitAnimationFinished = { splashViewModel.onExitAnimationFinished() }
                        )
                    }
                }
            }
        }
    }
}

private data class NavItem(
    val route: Any,
    val labelRes: Int,
    val icon: ImageVector,
    val tag: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KatanaCutterRoot(
    viewModel: KatanaViewModel,
    widthSizeClass: WindowWidthSizeClass
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val isCompact = widthSizeClass == WindowWidthSizeClass.Compact
    val isExpanded = widthSizeClass == WindowWidthSizeClass.Expanded
    val isDark = uiState.settings.darkTheme

    var showNotifications by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }
    var showImportChoice by remember { mutableStateOf(false) }
    var showDetailSheet by remember { mutableStateOf(false) }
    var showSaveProjectDialog by remember { mutableStateOf(false) }
    var showSaveProfileDialog by remember { mutableStateOf(false) }
    var importAppendPending by remember { mutableStateOf(false) }

    // Lanceurs Storage Access Framework & Photo Picker (zéro permission large stockage)
    val openDocumentsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importSelectedUris(uris, append = importAppendPending)
        }
    }

    val pickGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 50)
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importSelectedUris(uris, append = importAppendPending)
        }
    }

    val importFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.importFolderTree(treeUri, append = uiState.items.isNotEmpty())
        }
    }

    val exportCutTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.onExportFolderSelectedForPendingAction(treeUri)
        } else {
            viewModel.onExportFolderPickerCancelled()
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.exportFolderPickerRequests.collect {
            exportCutTreeLauncher.launch(null)
        }
    }

    val defaultExportFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.setDefaultExportFolder(treeUri)
        }
    }

    fun launchCutFlowAfterPermissionCheck() {
        viewModel.requestStartFullCut()
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        // Poursuivre le découpage même si la permission de notification est refusée (le worker gère le fallback)
        launchCutFlowAfterPermissionCheck()
    }

    fun triggerStartCut() {
        if (uiState.items.isEmpty()) {
            coroutineScope.launch {
                snackbarHostState.showSnackbar("Importez d'abord des fichiers (CBZ, PDF ou images).")
            }
            return
        }
        if (uiState.progress.isRunning) {
            coroutineScope.launch {
                snackbarHostState.showSnackbar("Un découpage est déjà en cours.")
            }
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        launchCutFlowAfterPermissionCheck()
    }

    fun shareLogFile() {
        val app = context.applicationContext as KatanaCutterApp
        val logFile = app.container.logger.getLogFile()
        if (!logFile.exists()) {
            coroutineScope.launch {
                snackbarHostState.showSnackbar("Aucun fichier de log disponible pour le moment.")
            }
            return
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            logFile
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Katana Cutter — Journaux techniques")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, "Partager les journaux Katana Cutter"))
    }

    fun navigateTo(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    val navItems = remember {
        listOf(
            NavItem(StudioRoute, R.string.nav_studio, Icons.Filled.ContentCut, "nav_studio"),
            NavItem(ProjectsRoute, R.string.nav_projects, Icons.Filled.FolderSpecial, "nav_projects"),
            NavItem(MonitorRoute, R.string.nav_monitor, Icons.Filled.Memory, "nav_monitor"),
            NavItem(SettingsRoute, R.string.nav_settings, Icons.Filled.Settings, "nav_settings")
        )
    }

    val katanaColors = LocalKatanaColors.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Arrière-plan atmosphérique Katana Cutter (identique à main_bg_dark / main_bg_light)
        Image(
            painter = painterResource(
                id = if (isDark) R.drawable.main_bg_dark else R.drawable.main_bg_light
            ),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .alpha(if (isDark) 0.18f else 0.14f)
        )

        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                KatanaHeader(
                    isCompact = isCompact,
                    isDark = isDark,
                    enableGrouping = uiState.settings.enableGrouping,
                    unreadNotifications = uiState.unreadNotifications,
                    onLogoClick = { navigateTo(StudioRoute) },
                    onToggleGrouping = { viewModel.toggleGroupingFromHeader() },
                    onToggleTheme = { viewModel.toggleTheme() },
                    onOpenNotifications = {
                        viewModel.markNotificationsRead()
                        showNotifications = true
                    },
                    onOpenHelp = { showHelp = true },
                    onOpenSettings = { navigateTo(SettingsRoute) }
                )
            },
            bottomBar = {
                if (!isExpanded) {
                    Surface(
                        color = katanaColors.glassSurface,
                        border = BorderStroke(1.dp, katanaColors.borderGlow)
                    ) {
                        NavigationBar(
                            containerColor = Color.Transparent,
                            modifier = Modifier.navigationBarsPadding()
                        ) {
                            navItems.forEach { item ->
                                val selected = when (item.route) {
                                    is StudioRoute -> currentDestination?.hasRoute<StudioRoute>() == true
                                    is ProjectsRoute -> currentDestination?.hasRoute<ProjectsRoute>() == true
                                    is MonitorRoute -> currentDestination?.hasRoute<MonitorRoute>() == true
                                    is SettingsRoute -> currentDestination?.hasRoute<SettingsRoute>() == true
                                    else -> false
                                }
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTo(item.route) },
                                    icon = { Icon(item.icon, contentDescription = stringResource(item.labelRes)) },
                                    label = { Text(stringResource(item.labelRes)) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = katanaColors.neonCyan,
                                        selectedTextColor = katanaColors.neonCyan,
                                        indicatorColor = katanaColors.neonPurple.copy(alpha = 0.22f),
                                        unselectedIconColor = katanaColors.mutedText,
                                        unselectedTextColor = katanaColors.mutedText
                                    ),
                                    modifier = Modifier.testTag(item.tag)
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (isExpanded) {
                    Surface(
                        color = katanaColors.glassSurface,
                        border = BorderStroke(1.dp, katanaColors.borderGlow),
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        NavigationRail(
                            containerColor = Color.Transparent,
                            modifier = Modifier.padding(top = 8.dp)
                        ) {
                            navItems.forEach { item ->
                                val selected = when (item.route) {
                                    is StudioRoute -> currentDestination?.hasRoute<StudioRoute>() == true
                                    is ProjectsRoute -> currentDestination?.hasRoute<ProjectsRoute>() == true
                                    is MonitorRoute -> currentDestination?.hasRoute<MonitorRoute>() == true
                                    is SettingsRoute -> currentDestination?.hasRoute<SettingsRoute>() == true
                                    else -> false
                                }
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateTo(item.route) },
                                    icon = { Icon(item.icon, contentDescription = stringResource(item.labelRes)) },
                                    label = { Text(stringResource(item.labelRes)) },
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = katanaColors.neonCyan,
                                        selectedTextColor = katanaColors.neonCyan,
                                        indicatorColor = katanaColors.neonPurple.copy(alpha = 0.22f),
                                        unselectedIconColor = katanaColors.mutedText,
                                        unselectedTextColor = katanaColors.mutedText
                                    ),
                                    modifier = Modifier.testTag("${item.tag}_rail")
                                )
                            }
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = StudioRoute,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    composable<StudioRoute> {
                        StudioScreen(
                            uiState = uiState,
                            isExpanded = isExpanded,
                            onImportFiles = { showImportChoice = true },
                            onImportFolder = { importFolderLauncher.launch(null) },
                            onStartCut = { triggerStartCut() },
                            onCancelCut = { viewModel.cancelCutting() },
                            onSelectChapter = { viewModel.selectChapter(it) },
                            onNavigateChapter = { viewModel.navigateChapter(it) },
                            onSelectPage = { viewModel.selectPage(it) },
                            onNavigatePage = { viewModel.navigatePage(it) },
                            onSelectSlice = { viewModel.selectSlice(it) },
                            onNavigateSlice = { viewModel.navigateSlice(it) },
                            onJumpToFirstResult = { viewModel.jumpToFirstAvailableResultSlice() },
                            onSwitchToSource = { viewModel.switchToSourceView() },
                            onToggleStageLayout = { viewModel.toggleStageLayoutMode() },
                            onSelectCutMode = { viewModel.setCutMode(it) },
                            onOpenManualEditor = { viewModel.openManualCutEditor() },
                            onPreviewSinglePage = { viewModel.previewCutForActivePage() },
                            onToggleExportCbz = { viewModel.toggleExportCbz() },
                            onPickExportFolder = { defaultExportFolderLauncher.launch(null) },
                            onRemoveActiveItem = { viewModel.removeItemAt(uiState.activeItemIndex) },
                            onRemoveItemAt = { viewModel.removeItemAt(it) },
                            onMoveChapter = { from, to -> viewModel.moveItem(from, to) },
                            onClearAllItems = { viewModel.clearAllItems() },
                            onSaveProjectClick = { showSaveProjectDialog = true },
                            onOpenDetailSheet = { showDetailSheet = true },
                            onZoomIn = { viewModel.zoomIn() },
                            onZoomOut = { viewModel.zoomOut() },
                            onSetZoom = { viewModel.setZoom(it) },
                            onResetZoom = { viewModel.resetZoom() },
                            onToggleFullscreen = { viewModel.toggleFullscreen() },
                            onClearLogs = { viewModel.clearLogs() }
                        )
                    }

                    composable<ProjectsRoute> {
                        ProjectsHistoryScreen(
                            hasActiveItems = uiState.items.isNotEmpty(),
                            activeItemCount = uiState.items.size,
                            savedProjects = uiState.savedProjects,
                            history = uiState.history,
                            onSaveCurrentProject = { showSaveProjectDialog = true },
                            onLoadProject = { project ->
                                viewModel.loadSavedProject(project)
                                navigateTo(StudioRoute)
                            },
                            onDeleteProject = { viewModel.deleteSavedProject(it) },
                            onDeleteHistoryEntry = { viewModel.deleteHistoryEntry(it) },
                            onClearHistory = { viewModel.clearHistory() }
                        )
                    }

                    composable<MonitorRoute> {
                        MonitorScreen(
                            uiState = uiState,
                            onClearLogs = { viewModel.clearLogs() },
                            onShareLogs = { shareLogFile() }
                        )
                    }

                    composable<SettingsRoute> {
                        SettingsScreen(
                            currentSettings = uiState.settings,
                            profiles = uiState.profiles,
                            updateStatusMessage = uiState.updateStatusMessage,
                            isCheckingUpdates = uiState.isCheckingUpdates,
                            onSaveSettings = { viewModel.saveSettings(it) },
                            onResetSettings = { viewModel.resetSettings() },
                            onApplyProfile = { viewModel.applyProfile(it) },
                            onSaveCustomProfileClick = { showSaveProfileDialog = true },
                            onDeleteCustomProfile = { viewModel.deleteCustomProfile(it) },
                            onPickDefaultExportFolder = { defaultExportFolderLauncher.launch(null) },
                            onClearDefaultExportFolder = { viewModel.clearDefaultExportFolder() },
                            onCheckForUpdates = { viewModel.checkForUpdates() },
                            onDismissUpdateMessage = { viewModel.dismissUpdateMessage() }
                        )
                    }
                }
            }
        }
    }

    // Dialogues & Sheets modaux
    if (uiState.isFullscreen) {
        val isResultMode = uiState.viewMode == com.example.ui.viewmodel.ViewerMode.RESULT
        val activePagesCount = (uiState.activeItem?.pages?.size ?: 1).coerceAtLeast(1)
        val fullCanPrev = if (isResultMode) {
            uiState.hasPrevResultSlice
        } else {
            uiState.activePageIndex > 0 || uiState.activeItemIndex > 0
        }
        val fullCanNext = if (isResultMode) {
            uiState.hasNextResultSlice
        } else {
            uiState.activePageIndex < activePagesCount - 1 || uiState.activeItemIndex < uiState.items.lastIndex
        }
        val fullCounter = if (isResultMode && uiState.totalResultSlicesCount > 0) {
            "${uiState.globalResultPosition} / ${uiState.totalResultSlicesCount} • ${uiState.activeItem?.displayName ?: ""}"
        } else if (uiState.activeItem != null) {
            "${uiState.activeItem?.displayName} • P${uiState.activePageIndex + 1}/$activePagesCount"
        } else {
            null
        }
        FullscreenPreviewDialog(
            activeItem = uiState.activeItem,
            activePage = uiState.activePage,
            activeSlice = uiState.activeSlice,
            viewMode = uiState.viewMode,
            isDark = isDark,
            canGoPrev = fullCanPrev,
            canGoNext = fullCanNext,
            counterLabel = fullCounter,
            onNavigatePrev = {
                if (isResultMode) viewModel.navigateSlice(-1) else viewModel.navigatePage(-1)
            },
            onNavigateNext = {
                if (isResultMode) viewModel.navigateSlice(1) else viewModel.navigatePage(1)
            },
            onDismiss = { viewModel.toggleFullscreen() }
        )
    }

    val manualEditorPage = uiState.activePage
    if (uiState.isManualEditorOpen && manualEditorPage != null) {
        val pageLabel = "${uiState.activeItem?.displayName ?: "Page"} • P${uiState.activePageIndex + 1}"
        ManualCutEditor(
            page = manualEditorPage,
            pageLabel = pageLabel,
            initialCutsY = uiState.activePageManualCuts,
            onDismiss = { viewModel.closeManualCutEditor() },
            onValidateCuts = { cutsY -> viewModel.saveManualCutsForActivePage(cutsY, autoPreview = true) }
        )
    }

    if (showNotifications) {
        NotificationsSheet(
            notifications = uiState.notifications,
            onClearAll = { viewModel.clearNotifications() },
            onDismiss = { showNotifications = false }
        )
    }

    if (showHelp) {
        HelpModalDialog(onDismiss = { showHelp = false })
    }

    if (showImportChoice) {
        ImportChoiceSheet(
            hasExistingItems = uiState.items.isNotEmpty(),
            onPickDocuments = { append ->
                importAppendPending = append
                openDocumentsLauncher.launch(
                    arrayOf(
                        "application/pdf",
                        "application/zip",
                        "application/x-cbz",
                        "application/vnd.comicbook+zip",
                        "application/octet-stream",
                        "image/*"
                    )
                )
            },
            onPickGalleryImages = { append ->
                importAppendPending = append
                pickGalleryLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onDismiss = { showImportChoice = false }
        )
    }

    if (showDetailSheet) {
        DetailPreviewSheet(
            activeItem = uiState.activeItem,
            activePage = uiState.activePage,
            activeSlice = uiState.activeSlice,
            viewMode = uiState.viewMode,
            settings = uiState.settings,
            isDark = isDark,
            onDismiss = { showDetailSheet = false }
        )
    }

    if (showSaveProjectDialog) {
        val suggested = uiState.activeItem?.displayName?.substringBeforeLast('.') ?: "Projet Katana"
        NameInputDialog(
            title = "Sauvegarder le projet",
            label = "Nom du projet",
            initialValue = suggested,
            confirmText = "Enregistrer",
            onConfirm = { name ->
                showSaveProjectDialog = false
                viewModel.saveCurrentProject(name)
            },
            onDismiss = { showSaveProjectDialog = false }
        )
    }

    if (showSaveProfileDialog) {
        NameInputDialog(
            title = "Nouveau profil de découpe",
            label = "Nom du profil",
            initialValue = "Mon Profil",
            confirmText = "Créer",
            onConfirm = { name ->
                showSaveProfileDialog = false
                viewModel.saveCustomProfile(name)
            },
            onDismiss = { showSaveProfileDialog = false }
        )
    }
}
