package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.filled.FolderOpen
import com.example.core.models.CutMode
import com.example.ui.components.ChapterAndSliceBar
import com.example.ui.components.DetailedPreviewCard
import com.example.ui.components.FocusDepthStage
import com.example.ui.components.LiveConsoleCard
import com.example.ui.components.ProcessingGaugeCard
import com.example.ui.components.StudioActionBar
import com.example.ui.theme.LocalKatanaColors
import com.example.ui.viewmodel.KatanaUiState

@Composable
fun StudioScreen(
    uiState: KatanaUiState,
    isExpanded: Boolean,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
    onStartCut: () -> Unit,
    onCancelCut: () -> Unit,
    onSelectChapter: (Int) -> Unit,
    onNavigateChapter: (Int) -> Unit,
    onSelectPage: (Int) -> Unit = {},
    onNavigatePage: (Int) -> Unit = onNavigateChapter,
    onSelectSlice: (Int) -> Unit,
    onNavigateSlice: (Int) -> Unit,
    onJumpToFirstResult: () -> Unit = {},
    onSwitchToSource: () -> Unit,
    onToggleStageLayout: () -> Unit = {},
    onSelectCutMode: (CutMode) -> Unit = {},
    onOpenManualEditor: () -> Unit = {},
    onPreviewSinglePage: () -> Unit = {},
    onToggleExportCbz: () -> Unit = {},
    onPickExportFolder: () -> Unit = {},
    onRemoveActiveItem: () -> Unit,
    onRemoveItemAt: (Int) -> Unit = { onRemoveActiveItem() },
    onMoveChapter: (Int, Int) -> Unit = { _, _ -> },
    onClearAllItems: () -> Unit = {},
    onSaveProjectClick: () -> Unit,
    onOpenDetailSheet: () -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onSetZoom: (Float) -> Unit,
    onResetZoom: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val katanaColors = LocalKatanaColors.current
    val isDark = uiState.settings.darkTheme
    val threadsCount = uiState.settings.maxThreads.coerceIn(1, 4)
    val totalPagesInChapter = (uiState.activeItem?.pages?.size ?: uiState.activeItem?.pageCount ?: 1).coerceAtLeast(1)

    if (isExpanded) {
        // Disposition Desktop / Tablette à 3 colonnes
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Colonne Gauche : Sauvegarde Projet + Statut/Jauge + Console Logs
                Column(
                    modifier = Modifier
                        .width(264.dp)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (uiState.items.isNotEmpty()) {
                        Surface(
                            onClick = onSaveProjectClick,
                            shape = RoundedCornerShape(14.dp),
                            color = katanaColors.neonPurple.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, katanaColors.neonPurple.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("save_project_quick_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.BookmarkAdd,
                                    contentDescription = null,
                                    tint = katanaColors.neonCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Sauvegarder le projet",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    ProcessingGaugeCard(
                        progress = uiState.progress,
                        hardwareStats = uiState.hardwareStats
                    )

                    LiveConsoleCard(
                        logs = uiState.logs,
                        onClearLogs = onClearLogs,
                        modifier = Modifier.weight(1f)
                    )
                }

                // Zone Centrale : Scène 3D / Webtoon + Carrousel Chapitres/Pages/Tranches + Boutons d'action
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FocusDepthStage(
                        items = uiState.items,
                        activeItemIndex = uiState.activeItemIndex,
                        activePage = uiState.activePage,
                        activePageIndex = uiState.activePageIndex,
                        totalPagesInChapter = totalPagesInChapter,
                        isExtractingPages = uiState.isExtractingActiveItem,
                        activeCutMode = uiState.activeCutMode,
                        manualCutsForPage = uiState.activePageManualCuts,
                        isPreviewingPage = uiState.isPreviewingPage,
                        activeSlice = uiState.activeSlice,
                        chapterSlices = uiState.activeChapterSlices,
                        allResultSlices = uiState.allResultSlices,
                        globalResultPosition = uiState.globalResultPosition,
                        hasPrevResultSlice = uiState.hasPrevResultSlice,
                        hasNextResultSlice = uiState.hasNextResultSlice,
                        activeSliceIndex = uiState.activeSliceIndex,
                        totalSlicesInChapter = uiState.activeChapterSlices.size,
                        viewMode = uiState.viewMode,
                        stageLayoutMode = uiState.stageLayoutMode,
                        zoomScale = uiState.zoomScale,
                        isDark = isDark,
                        isCompact = false,
                        onNavigateChapter = onNavigateChapter,
                        onNavigatePage = onNavigatePage,
                        onNavigateSlice = onNavigateSlice,
                        onSwitchToSource = onSwitchToSource,
                        onToggleStageLayout = onToggleStageLayout,
                        onSelectCutMode = onSelectCutMode,
                        onOpenManualEditor = onOpenManualEditor,
                        onPreviewSinglePage = onPreviewSinglePage,
                        onZoomIn = onZoomIn,
                        onZoomOut = onZoomOut,
                        onSetZoom = onSetZoom,
                        onResetZoom = onResetZoom,
                        onToggleFullscreen = onToggleFullscreen,
                        modifier = Modifier.weight(1f)
                    )

                    ChapterAndSliceBar(
                        items = uiState.items,
                        activeItemIndex = uiState.activeItemIndex,
                        pages = uiState.activePages,
                        activePageIndex = uiState.activePageIndex,
                        slices = uiState.activeChapterSlices,
                        activeSliceIndex = uiState.activeSliceIndex,
                        totalResultSlicesCount = uiState.totalResultSlicesCount,
                        hasPrevResultSlice = uiState.hasPrevResultSlice,
                        hasNextResultSlice = uiState.hasNextResultSlice,
                        isDark = isDark,
                        isProcessing = uiState.progress.isRunning,
                        onSelectChapter = onSelectChapter,
                        onSelectPage = onSelectPage,
                        onSelectSlice = onSelectSlice,
                        onNavigateSlice = onNavigateSlice,
                        onJumpToFirstResult = onJumpToFirstResult,
                        onMoveChapter = onMoveChapter,
                        onRemoveChapter = onRemoveItemAt,
                        onClearAllChapters = onClearAllItems
                    )

                    StudioActionBar(
                        isCompact = false,
                        isProcessing = uiState.progress.isRunning,
                        onImportFiles = onImportFiles,
                        onImportFolder = onImportFolder,
                        onStartCut = onStartCut,
                        onCancelCut = onCancelCut
                    )
                }

                // Colonne Droite : Aperçu Détaillé & Personnage Katana
                DetailedPreviewCard(
                    activeItem = uiState.activeItem,
                    activePage = uiState.activePage,
                    activeSlice = uiState.activeSlice,
                    viewMode = uiState.viewMode,
                    settings = uiState.settings,
                    isDark = isDark,
                    modifier = Modifier
                        .width(256.dp)
                        .fillMaxHeight()
                )
            }

            // Footer barre d'état compacte tablette + bascule rapide CBZ/Dossier
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = katanaColors.glassSurface,
                border = BorderStroke(1.dp, katanaColors.borderGlow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "● Système prêt",
                        style = MaterialTheme.typography.labelSmall,
                        color = katanaColors.success
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ExportFolderPill(
                            folderName = uiState.settings.defaultExportDisplayName,
                            enabled = !uiState.progress.isRunning,
                            isCompact = false,
                            onClick = onPickExportFolder
                        )
                        ExportCbzTogglePill(
                            exportAsCbz = uiState.settings.exportAsCbz,
                            enabled = !uiState.progress.isRunning,
                            onClick = onToggleExportCbz
                        )
                    }
                    Text(
                        text = "${uiState.activeCutMode.displayLabel} • ${uiState.settings.outputFormat.label} ${uiState.settings.imageQuality}% • ${uiState.settings.maxCutHeight}px • ${threadsCount}x",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = katanaColors.mutedText
                    )
                }
            }
        }
    } else {
        // Disposition Mobile / Compact optimisée tactile
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = katanaColors.glassSurface,
                border = BorderStroke(1.dp, katanaColors.borderGlow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (uiState.progress.isRunning) {
                                "${uiState.progress.statusText} (${uiState.progress.progressPercent}%)"
                            } else if (uiState.items.isNotEmpty()) {
                                "${uiState.items.size} chap. • P${uiState.activePageIndex + 1}/$totalPagesInChapter • ${uiState.activeCutMode.displayLabel}"
                            } else {
                                "${uiState.settings.outputFormat.label} ${uiState.settings.maxCutHeight}px • ${threadsCount}x CPU"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = if (uiState.progress.isRunning) katanaColors.neonCyan else katanaColors.neonPurple,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            ExportFolderPill(
                                folderName = uiState.settings.defaultExportDisplayName,
                                enabled = !uiState.progress.isRunning,
                                isCompact = true,
                                onClick = onPickExportFolder
                            )
                            ExportCbzTogglePill(
                                exportAsCbz = uiState.settings.exportAsCbz,
                                enabled = !uiState.progress.isRunning,
                                onClick = onToggleExportCbz
                            )
                            if (uiState.items.isNotEmpty() && !uiState.progress.isRunning) {
                                IconButton(
                                    onClick = onSaveProjectClick,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("mobile_save_project_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.BookmarkAdd,
                                        contentDescription = "Sauvegarder le projet",
                                        tint = katanaColors.neonCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { onRemoveItemAt(uiState.activeItemIndex) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("mobile_remove_item_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.DeleteOutline,
                                        contentDescription = "Retirer ce fichier",
                                        tint = katanaColors.mutedText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                    if (uiState.progress.isRunning) {
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { uiState.progress.progressPercent / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp),
                            color = katanaColors.neonCyan,
                            trackColor = katanaColors.neonPurple.copy(alpha = 0.2f)
                        )
                    }
                }
            }

            FocusDepthStage(
                items = uiState.items,
                activeItemIndex = uiState.activeItemIndex,
                activePage = uiState.activePage,
                activePageIndex = uiState.activePageIndex,
                totalPagesInChapter = totalPagesInChapter,
                isExtractingPages = uiState.isExtractingActiveItem,
                activeCutMode = uiState.activeCutMode,
                manualCutsForPage = uiState.activePageManualCuts,
                isPreviewingPage = uiState.isPreviewingPage,
                activeSlice = uiState.activeSlice,
                chapterSlices = uiState.activeChapterSlices,
                allResultSlices = uiState.allResultSlices,
                globalResultPosition = uiState.globalResultPosition,
                hasPrevResultSlice = uiState.hasPrevResultSlice,
                hasNextResultSlice = uiState.hasNextResultSlice,
                activeSliceIndex = uiState.activeSliceIndex,
                totalSlicesInChapter = uiState.activeChapterSlices.size,
                viewMode = uiState.viewMode,
                stageLayoutMode = uiState.stageLayoutMode,
                zoomScale = uiState.zoomScale,
                isDark = isDark,
                isCompact = true,
                onNavigateChapter = onNavigateChapter,
                onNavigatePage = onNavigatePage,
                onNavigateSlice = onNavigateSlice,
                onSwitchToSource = onSwitchToSource,
                onToggleStageLayout = onToggleStageLayout,
                onSelectCutMode = onSelectCutMode,
                onOpenManualEditor = onOpenManualEditor,
                onPreviewSinglePage = onPreviewSinglePage,
                onZoomIn = onZoomIn,
                onZoomOut = onZoomOut,
                onSetZoom = onSetZoom,
                onResetZoom = onResetZoom,
                onToggleFullscreen = onToggleFullscreen,
                onOpenDetails = onOpenDetailSheet,
                modifier = Modifier.weight(1f)
            )

            ChapterAndSliceBar(
                items = uiState.items,
                activeItemIndex = uiState.activeItemIndex,
                pages = uiState.activePages,
                activePageIndex = uiState.activePageIndex,
                slices = uiState.activeChapterSlices,
                activeSliceIndex = uiState.activeSliceIndex,
                totalResultSlicesCount = uiState.totalResultSlicesCount,
                hasPrevResultSlice = uiState.hasPrevResultSlice,
                hasNextResultSlice = uiState.hasNextResultSlice,
                isDark = isDark,
                isProcessing = uiState.progress.isRunning,
                onSelectChapter = onSelectChapter,
                onSelectPage = onSelectPage,
                onSelectSlice = onSelectSlice,
                onNavigateSlice = onNavigateSlice,
                onJumpToFirstResult = onJumpToFirstResult,
                onMoveChapter = onMoveChapter,
                onRemoveChapter = onRemoveItemAt,
                onClearAllChapters = onClearAllItems
            )

            StudioActionBar(
                isCompact = true,
                isProcessing = uiState.progress.isRunning,
                onImportFiles = onImportFiles,
                onImportFolder = onImportFolder,
                onStartCut = onStartCut,
                onCancelCut = onCancelCut
            )
        }
    }
}

@Composable
private fun ExportFolderPill(
    folderName: String?,
    enabled: Boolean,
    isCompact: Boolean,
    onClick: () -> Unit
) {
    val katanaColors = LocalKatanaColors.current
    val hasFolder = !folderName.isNullOrBlank()
    val tint = if (hasFolder) katanaColors.neonCyan else katanaColors.mutedText
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(8.dp),
        color = tint.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.45f)),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .then(if (isCompact) Modifier.widthIn(max = 128.dp) else Modifier)
            .testTag("studio_export_folder_pill")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.FolderOpen,
                contentDescription = "Dossier d'enregistrement",
                tint = tint,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = if (!folderName.isNullOrBlank()) folderName else "Sortie",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ExportCbzTogglePill(
    exportAsCbz: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val katanaColors = LocalKatanaColors.current
    val tint = if (exportAsCbz) katanaColors.neonCyan else katanaColors.neonPurple
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(8.dp),
        color = tint.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.5f)),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("studio_export_cbz_toggle")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = if (exportAsCbz) Icons.Filled.FolderZip else Icons.Filled.Folder,
                contentDescription = "Mode d'export",
                tint = tint,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = if (exportAsCbz) "CBZ" else "DOSSIER",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = tint
            )
        }
    }
}
