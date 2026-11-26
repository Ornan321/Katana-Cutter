package com.example.ui.components

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.ViewCarousel
import androidx.compose.material.icons.filled.ViewStream
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.core.engine.KatanaCutterEngine
import com.example.core.models.CutMode
import com.example.core.models.ExtractedPage
import com.example.core.models.ProjectChapterItem
import com.example.core.models.SliceItem
import com.example.core.models.SourceKind
import com.example.ui.theme.LocalKatanaColors
import com.example.ui.viewmodel.GlobalSliceEntry
import com.example.ui.viewmodel.StageLayoutMode
import com.example.ui.viewmodel.ViewerMode
import java.io.File

@Composable
fun FocusDepthStage(
    items: List<ProjectChapterItem>,
    activeItemIndex: Int,
    activePage: ExtractedPage? = null,
    activePageIndex: Int = 0,
    totalPagesInChapter: Int = 1,
    isExtractingPages: Boolean = false,
    activeCutMode: CutMode = CutMode.INTELLIGENT,
    manualCutsForPage: List<Int> = emptyList(),
    isPreviewingPage: Boolean = false,
    activeSlice: SliceItem?,
    chapterSlices: List<SliceItem> = emptyList(),
    allResultSlices: List<GlobalSliceEntry> = emptyList(),
    globalResultPosition: Int = 0,
    hasPrevResultSlice: Boolean = false,
    hasNextResultSlice: Boolean = false,
    activeSliceIndex: Int = 0,
    totalSlicesInChapter: Int = 0,
    viewMode: ViewerMode,
    stageLayoutMode: StageLayoutMode = StageLayoutMode.FOCUS,
    zoomScale: Float,
    isDark: Boolean,
    isCompact: Boolean,
    onNavigateChapter: (Int) -> Unit,
    onNavigatePage: (Int) -> Unit = onNavigateChapter,
    onNavigateSlice: (Int) -> Unit,
    onSwitchToSource: () -> Unit,
    onToggleStageLayout: () -> Unit = {},
    onSelectCutMode: (CutMode) -> Unit = {},
    onOpenManualEditor: () -> Unit = {},
    onPreviewSinglePage: () -> Unit = {},
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onSetZoom: (Float) -> Unit,
    onResetZoom: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onOpenDetails: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val katanaColors = LocalKatanaColors.current
    val activeItem = items.getOrNull(activeItemIndex)
    val prevItem = items.getOrNull(activeItemIndex - 1)
    val nextItem = items.getOrNull(activeItemIndex + 1)
    var panOffset by remember(activeItemIndex, activePageIndex, activeSlice?.index, viewMode, stageLayoutMode) {
        mutableStateOf(Offset.Zero)
    }
    val currentZoomScale by rememberUpdatedState(zoomScale)

    val effectiveAllResultSlices = remember(allResultSlices, chapterSlices, activeItemIndex, activeItem?.displayName) {
        if (allResultSlices.isNotEmpty()) {
            allResultSlices
        } else {
            chapterSlices.mapIndexed { idx, s ->
                GlobalSliceEntry(
                    chapterIndex = activeItemIndex,
                    sliceIndexInChapter = idx,
                    chapterTitle = activeItem?.displayName ?: "Chapitre ${activeItemIndex + 1}",
                    slice = s
                )
            }
        }
    }
    val effectiveTotalResults = effectiveAllResultSlices.size
    val effectiveGlobalPos = if (globalResultPosition > 0) {
        globalResultPosition
    } else if (activeSlice != null) {
        activeSliceIndex + 1
    } else {
        0
    }
    val effectiveHasPrevResult = if (allResultSlices.isNotEmpty()) hasPrevResultSlice else activeSliceIndex > 0
    val effectiveHasNextResult = if (allResultSlices.isNotEmpty()) hasNextResultSlice else activeSliceIndex < totalSlicesInChapter - 1

    val isContinuousReaderActive =
        stageLayoutMode == StageLayoutMode.CONTINUOUS && viewMode == ViewerMode.RESULT && effectiveAllResultSlices.isNotEmpty()

    val displayTitle = when {
        isContinuousReaderActive -> if (effectiveTotalResults > chapterSlices.size) {
            "Lecteur continu ($effectiveTotalResults tranches)"
        } else {
            "${activeItem?.displayName ?: "Chapitre"} (${chapterSlices.size} tranches)"
        }
        viewMode == ViewerMode.RESULT && activeSlice != null ->
            if (effectiveTotalResults > chapterSlices.size && effectiveGlobalPos > 0) {
                "Tranche ${activeSlice.index.toString().padStart(3, '0')} • $effectiveGlobalPos/$effectiveTotalResults (${activeItem?.displayName ?: ""})"
            } else {
                "Tranche ${activeSlice.index.toString().padStart(3, '0')} (${activeSlice.name})"
            }
        activeItem != null && activePage != null && totalPagesInChapter > 1 ->
            "${activeItem.displayName} • P${activePageIndex + 1}/$totalPagesInChapter"
        activeItem != null -> activeItem.displayName
        else -> if (isDark) "preview_sample_dark.jpg" else "preview_sample_light.jpg"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(18.dp))
            .background(katanaColors.glassSurface)
            .border(1.dp, katanaColors.borderGlow, RoundedCornerShape(18.dp))
            .padding(10.dp)
    ) {
        // En-tête de la zone d'aperçu
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    onClick = onSwitchToSource,
                    shape = RoundedCornerShape(8.dp),
                    color = if (viewMode == ViewerMode.SOURCE) {
                        katanaColors.neonCyan.copy(alpha = 0.16f)
                    } else {
                        katanaColors.neonPurple.copy(alpha = 0.2f)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (viewMode == ViewerMode.SOURCE) katanaColors.neonCyan.copy(alpha = 0.45f)
                        else katanaColors.neonPurple.copy(alpha = 0.55f)
                    ),
                    modifier = Modifier.testTag("viewer_mode_badge")
                ) {
                    Text(
                        text = if (viewMode == ViewerMode.SOURCE) "SOURCE" else "RÉSULTAT",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (viewMode == ViewerMode.SOURCE) katanaColors.neonCyan else katanaColors.neonPurple,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                if (effectiveAllResultSlices.isNotEmpty()) {
                    Surface(
                        onClick = onToggleStageLayout,
                        shape = RoundedCornerShape(8.dp),
                        color = if (isContinuousReaderActive) {
                            katanaColors.neonCyan.copy(alpha = 0.2f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isContinuousReaderActive) katanaColors.neonCyan else katanaColors.borderGlow
                        ),
                        modifier = Modifier.testTag("stage_layout_toggle")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (isContinuousReaderActive) Icons.Filled.ViewCarousel else Icons.Filled.ViewStream,
                                contentDescription = "Basculer mode lecteur continu",
                                tint = if (isContinuousReaderActive) katanaColors.neonCyan else katanaColors.mutedText,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (isContinuousReaderActive) "FOCUS" else "WEBTOON",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = if (isContinuousReaderActive) katanaColors.neonCyan else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Boutons Zoom + Détail + Plein écran
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onOpenDetails != null) {
                    IconButton(
                        onClick = onOpenDetails,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("stage_detail_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Info,
                            contentDescription = "Détails du fichier",
                            tint = katanaColors.neonPurple,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                if (!isContinuousReaderActive) {
                    IconButton(
                        onClick = onZoomOut,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("stage_zoom_out_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ZoomOut,
                            contentDescription = stringResource(R.string.cd_zoom_out),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = onZoomIn,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("stage_zoom_in_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ZoomIn,
                            contentDescription = stringResource(R.string.cd_zoom_in),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    if (zoomScale > 1.05f || zoomScale < 0.95f) {
                        IconButton(
                            onClick = {
                                onResetZoom()
                                panOffset = Offset.Zero
                            },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = "Réinitialiser le zoom",
                                tint = katanaColors.neonCyan,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                IconButton(
                    onClick = onToggleFullscreen,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("stage_fullscreen_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Fullscreen,
                        contentDescription = stringResource(R.string.cd_fullscreen),
                        tint = katanaColors.neonPurple,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }

        // Barre rapide Modes de découpe + Éditeur Manuel + Aperçu page
        if (activeItem != null && viewMode == ViewerMode.SOURCE) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                contentPadding = PaddingValues(horizontal = 2.dp)
            ) {
                itemsIndexed(CutMode.entries, key = { _, m -> m.name }) { _, mode ->
                    val selected = activeCutMode == mode
                    val accent = when (mode) {
                        CutMode.AUTO -> katanaColors.neonPurple
                        CutMode.INTELLIGENT -> katanaColors.neonCyan
                        CutMode.MANUAL -> Color(0xFFFFB74D)
                    }
                    Surface(
                        onClick = { onSelectCutMode(mode) },
                        shape = RoundedCornerShape(8.dp),
                        color = if (selected) accent.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                        border = BorderStroke(
                            1.dp,
                            if (selected) accent else katanaColors.borderGlow.copy(alpha = 0.5f)
                        ),
                        modifier = Modifier.testTag("cut_mode_chip_${mode.name}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = when (mode) {
                                    CutMode.AUTO -> Icons.Filled.ContentCut
                                    CutMode.INTELLIGENT -> Icons.Filled.AutoAwesome
                                    CutMode.MANUAL -> Icons.Filled.Edit
                                },
                                contentDescription = null,
                                tint = if (selected) accent else katanaColors.mutedText,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = when (mode) {
                                    CutMode.AUTO -> "Auto"
                                    CutMode.INTELLIGENT -> "Smart"
                                    CutMode.MANUAL -> if (manualCutsForPage.isNotEmpty()) {
                                        "Manuel (${manualCutsForPage.size})"
                                    } else {
                                        "Manuel"
                                    }
                                },
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = if (selected) accent else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                item(key = "open_manual_editor") {
                    Surface(
                        onClick = onOpenManualEditor,
                        enabled = activePage != null,
                        shape = RoundedCornerShape(8.dp),
                        color = katanaColors.neonCyan.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, katanaColors.neonCyan.copy(alpha = 0.55f)),
                        modifier = Modifier.testTag("open_manual_cut_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = "Ouvrir l'éditeur de découpe manuel",
                                tint = katanaColors.neonCyan,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Tracer lignes",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = katanaColors.neonCyan
                            )
                        }
                    }
                }

                item(key = "preview_single_page") {
                    Surface(
                        onClick = onPreviewSinglePage,
                        enabled = activePage != null && !isPreviewingPage,
                        shape = RoundedCornerShape(8.dp),
                        color = katanaColors.neonPurple.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, katanaColors.neonPurple.copy(alpha = 0.55f)),
                        modifier = Modifier.testTag("preview_page_cut_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (isPreviewingPage) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    strokeWidth = 1.5.dp,
                                    color = katanaColors.neonPurple
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.Visibility,
                                    contentDescription = "Aperçu découpe de cette page",
                                    tint = katanaColors.neonPurple,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                            Text(
                                text = "Aperçu",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = katanaColors.neonPurple
                            )
                        }
                    }
                }
            }
        }

        if (isContinuousReaderActive) {
            // Mode Lecteur Webtoon continu sur toutes les tranches générées
            val listState = rememberLazyListState(
                initialFirstVisibleItemIndex = (effectiveGlobalPos - 1).coerceIn(0, (effectiveAllResultSlices.size - 1).coerceAtLeast(0))
            )
            val currentVisibleIndex by remember {
                derivedStateOf { listState.firstVisibleItemIndex + 1 }
            }
            val hasMultipleResultChapters = remember(effectiveAllResultSlices) {
                effectiveAllResultSlices.map { it.chapterIndex }.distinct().size > 1
            }
            val context = LocalContext.current

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (isDark) Color(0x99000000) else Color(0xFFE2E8F0).copy(alpha = 0.65f))
                    .border(1.dp, katanaColors.neonCyan.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                    .testTag("continuous_webtoon_reader")
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    itemsIndexed(
                        effectiveAllResultSlices,
                        key = { idx, entry -> "cont_${entry.chapterIndex}_${entry.sliceIndexInChapter}_${entry.slice.index}_$idx" }
                    ) { idx, entry ->
                        val isChapterBoundary = hasMultipleResultChapters &&
                            (idx == 0 || effectiveAllResultSlices[idx - 1].chapterIndex != entry.chapterIndex)
                        if (isChapterBoundary) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = katanaColors.neonPurple.copy(alpha = 0.22f),
                                border = BorderStroke(1.dp, katanaColors.neonPurple.copy(alpha = 0.55f)),
                                modifier = Modifier.padding(vertical = 8.dp, horizontal = 12.dp)
                            ) {
                                Text(
                                    text = "${entry.chapterTitle} • ${entry.slice.name}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = katanaColors.neonCyan,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(File(entry.slice.localCachePath))
                                .crossfade(false)
                                .build(),
                            contentDescription = entry.slice.name,
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier.fillMaxWidth(if (isCompact) 1f else 0.78f)
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color.Black.copy(alpha = 0.76f),
                    border = BorderStroke(1.dp, katanaColors.neonCyan.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                ) {
                    Text(
                        text = "Webtoon • $currentVisibleIndex / ${effectiveAllResultSlices.size}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        ),
                        color = katanaColors.neonCyan,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        } else {
            // Scène centrale 3D Focus Depth
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (isDark) Color(0x66000000) else Color(0xFFE2E8F0).copy(alpha = 0.65f))
                    .border(1.dp, katanaColors.borderGlow.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val nextScale = (currentZoomScale * zoom).coerceIn(0.5f, 3.5f)
                            onSetZoom(nextScale)
                            if (nextScale > 1.05f) {
                                panOffset = Offset(
                                    x = (panOffset.x + pan.x).coerceIn(-600f, 600f),
                                    y = (panOffset.y + pan.y).coerceIn(-600f, 600f)
                                )
                            } else {
                                panOffset = Offset.Zero
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                val sideOffsetPx = constraints.maxWidth * (if (isCompact) 0.30f else 0.34f)

                // Carte voisine gauche (profondeur 3D)
                if (viewMode == ViewerMode.SOURCE && prevItem != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight(0.78f)
                            .fillMaxWidth(0.55f)
                            .graphicsLayer {
                                translationX = -sideOffsetPx
                                scaleX = 0.78f
                                scaleY = 0.78f
                                rotationY = 14f
                                cameraDistance = 16f * density
                                alpha = 0.45f
                            }
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onNavigateChapter(-1) },
                        contentAlignment = Alignment.Center
                    ) {
                        StageItemImage(item = prevItem, activePage = prevItem.pages.firstOrNull(), isDark = isDark)
                    }
                }

                // Carte voisine droite (profondeur 3D)
                if (viewMode == ViewerMode.SOURCE && nextItem != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight(0.78f)
                            .fillMaxWidth(0.55f)
                            .graphicsLayer {
                                translationX = sideOffsetPx
                                scaleX = 0.78f
                                scaleY = 0.78f
                                rotationY = -14f
                                cameraDistance = 16f * density
                                alpha = 0.45f
                            }
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onNavigateChapter(1) },
                        contentAlignment = Alignment.Center
                    ) {
                        StageItemImage(item = nextItem, activePage = nextItem.pages.firstOrNull(), isDark = isDark)
                    }
                }

                // Élément central actif (page réelle extraite ou tranche résultat)
                Box(
                    modifier = Modifier
                        .fillMaxHeight(0.92f)
                        .fillMaxWidth(if (isCompact) 0.84f else 0.72f)
                        .graphicsLayer {
                            scaleX = zoomScale
                            scaleY = zoomScale
                            translationX = panOffset.x
                            translationY = panOffset.y
                        }
                        .clip(RoundedCornerShape(12.dp))
                        .border(2.dp, katanaColors.neonPurple.copy(alpha = 0.9f), RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (viewMode == ViewerMode.RESULT && activeSlice != null) {
                        AsyncImage(
                            model = ImageRequest.Builder(LocalContext.current)
                                .data(File(activeSlice.localCachePath))
                                .crossfade(true)
                                .build(),
                            contentDescription = stringResource(R.string.cd_preview_image),
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        StageItemImage(item = activeItem, activePage = activePage, isDark = isDark)
                        if (activePage != null && activePage.width > 0 && activePage.height > 0 && activeCutMode == CutMode.MANUAL && manualCutsForPage.isNotEmpty()) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val imgW = activePage.width.toFloat().coerceAtLeast(1f)
                                val imgH = activePage.height.toFloat().coerceAtLeast(1f)
                                val fitScale = kotlin.math.min(size.width / imgW, size.height / imgH)
                                val drawnW = imgW * fitScale
                                val drawnH = imgH * fitScale
                                val offsetX = (size.width - drawnW) / 2f
                                val offsetY = (size.height - drawnH) / 2f

                                val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                                manualCutsForPage.forEach { cutY ->
                                    val yPx = KatanaCutterEngine.imageYToDisplayY(cutY, drawnH, activePage.height)
                                    drawLine(
                                        color = katanaColors.neonCyan,
                                        start = Offset(offsetX, offsetY + yPx),
                                        end = Offset(offsetX + drawnW, offsetY + yPx),
                                        strokeWidth = 3f,
                                        pathEffect = dash
                                    )
                                }
                            }
                        }
                    }
                }

                // Flèche gauche flottante (navigation pages en SOURCE, tranches enchaînées inter-chapitres en RÉSULTAT)
                val canGoPrev = if (viewMode == ViewerMode.RESULT) {
                    effectiveHasPrevResult
                } else {
                    activePageIndex > 0 || activeItemIndex > 0
                }
                if (items.isNotEmpty() && canGoPrev) {
                    Surface(
                        onClick = {
                            if (viewMode == ViewerMode.RESULT) onNavigateSlice(-1) else onNavigatePage(-1)
                        },
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.6f),
                        border = BorderStroke(1.dp, katanaColors.neonPurple.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 8.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("stage_prev_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = stringResource(R.string.cd_prev_item),
                            tint = Color.White,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }

                // Flèche droite flottante
                val canGoNext = if (viewMode == ViewerMode.RESULT) {
                    effectiveHasNextResult
                } else {
                    activePageIndex < (totalPagesInChapter - 1) || activeItemIndex < items.lastIndex
                }
                if (items.isNotEmpty() && canGoNext) {
                    Surface(
                        onClick = {
                            if (viewMode == ViewerMode.RESULT) onNavigateSlice(1) else onNavigatePage(1)
                        },
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.6f),
                        border = BorderStroke(1.dp, katanaColors.neonPurple.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 8.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("stage_next_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = stringResource(R.string.cd_next_item),
                            tint = Color.White,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }

                // Badge page / dimensions / archive en bas à gauche
                if (viewMode == ViewerMode.SOURCE && activeItem != null) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color.Black.copy(alpha = 0.74f),
                        border = BorderStroke(1.dp, katanaColors.neonCyan.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (isExtractingPages) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    strokeWidth = 1.5.dp,
                                    color = katanaColors.neonCyan
                                )
                            } else if (activeItem.sourceKind == SourceKind.PDF) {
                                Icon(
                                    imageVector = Icons.Filled.PictureAsPdf,
                                    contentDescription = null,
                                    tint = katanaColors.neonCyan,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            val dimsLabel = if (activePage != null && activePage.width > 0 && activePage.height > 0) {
                                " • ${activePage.width}×${activePage.height}"
                            } else {
                                ""
                            }
                            val kindPrefix = when (activeItem.sourceKind) {
                                SourceKind.CBZ -> "CBZ • "
                                SourceKind.PDF -> "PDF • "
                                SourceKind.IMAGE -> ""
                            }
                            Text(
                                text = "${kindPrefix}Page ${activePageIndex + 1}/$totalPagesInChapter$dimsLabel",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = Color.White
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun StageItemImage(
    item: ProjectChapterItem?,
    activePage: ExtractedPage? = null,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    if (item == null) {
        Image(
            painter = painterResource(
                id = if (isDark) R.drawable.preview_sample_dark else R.drawable.preview_sample_light
            ),
            contentDescription = stringResource(R.string.cd_preview_image),
            contentScale = ContentScale.Fit,
            modifier = modifier.fillMaxSize()
        )
    } else {
        val pageFile = activePage?.filePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        val fallbackPageFile = item.pages.firstOrNull()?.filePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        val thumbFile = item.thumbnailPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        val modelData: Any = when {
            pageFile != null -> pageFile
            fallbackPageFile != null -> fallbackPageFile
            thumbFile != null -> thumbFile
            item.sourceKind == SourceKind.IMAGE -> Uri.parse(item.uriString)
            else -> if (isDark) R.drawable.preview_sample_dark else R.drawable.preview_sample_light
        }
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(modelData)
                .crossfade(true)
                .build(),
            contentDescription = activePage?.name ?: item.displayName,
            contentScale = ContentScale.Fit,
            modifier = modifier.fillMaxSize()
        )
    }
}

@Composable
fun FullscreenPreviewDialog(
    activeItem: ProjectChapterItem?,
    activePage: ExtractedPage? = null,
    activeSlice: SliceItem?,
    viewMode: ViewerMode,
    isDark: Boolean,
    canGoPrev: Boolean = false,
    canGoNext: Boolean = false,
    counterLabel: String? = null,
    onNavigatePrev: () -> Unit = {},
    onNavigateNext: () -> Unit = {},
    onDismiss: () -> Unit
) {
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val katanaColors = LocalKatanaColors.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val next = (scale * zoom).coerceIn(0.75f, 4f)
                        scale = next
                        offset = if (next > 1.05f) {
                            Offset(
                                x = (offset.x + pan.x).coerceIn(-900f, 900f),
                                y = (offset.y + pan.y).coerceIn(-900f, 900f)
                            )
                        } else {
                            Offset.Zero
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
                contentAlignment = Alignment.Center
            ) {
                if (viewMode == ViewerMode.RESULT && activeSlice != null) {
                    AsyncImage(
                        model = File(activeSlice.localCachePath),
                        contentDescription = activeSlice.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    StageItemImage(item = activeItem, activePage = activePage, isDark = isDark)
                }
            }

            if (canGoPrev) {
                Surface(
                    onClick = {
                        scale = 1f
                        offset = Offset.Zero
                        onNavigatePrev()
                    },
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, katanaColors.neonCyan),
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(16.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("fullscreen_prev_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.cd_prev_item),
                        tint = Color.White,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            if (canGoNext) {
                Surface(
                    onClick = {
                        scale = 1f
                        offset = Offset.Zero
                        onNavigateNext()
                    },
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, katanaColors.neonCyan),
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(16.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("fullscreen_next_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = stringResource(R.string.cd_next_item),
                        tint = Color.White,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            if (!counterLabel.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color.Black.copy(alpha = 0.76f),
                    border = BorderStroke(1.dp, katanaColors.neonPurple.copy(alpha = 0.75f)),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 24.dp)
                ) {
                    Text(
                        text = counterLabel,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        ),
                        color = katanaColors.neonCyan,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
            }

            Surface(
                onClick = onDismiss,
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.7f),
                border = BorderStroke(1.dp, katanaColors.neonPurple),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(20.dp)
                    .minimumInteractiveComponentSize()
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.action_close),
                    tint = Color.White,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }
    }
}
