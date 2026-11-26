package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.core.models.ProjectChapterItem
import com.example.core.models.SliceItem
import com.example.ui.theme.LocalKatanaColors
import java.io.File
import kotlin.math.abs

@Composable
fun ChapterAndSliceBar(
    items: List<ProjectChapterItem>,
    activeItemIndex: Int,
    pages: List<com.example.core.models.ExtractedPage> = emptyList(),
    activePageIndex: Int = 0,
    slices: List<SliceItem>,
    activeSliceIndex: Int,
    totalResultSlicesCount: Int = slices.size,
    hasPrevResultSlice: Boolean = activeSliceIndex > 0,
    hasNextResultSlice: Boolean = activeSliceIndex < slices.lastIndex,
    isDark: Boolean,
    isProcessing: Boolean = false,
    onSelectChapter: (Int) -> Unit,
    onSelectPage: (Int) -> Unit = {},
    onSelectSlice: (Int) -> Unit,
    onNavigateSlice: (Int) -> Unit = { delta ->
        val next = activeSliceIndex + delta
        if (next in slices.indices) onSelectSlice(next)
    },
    onJumpToFirstResult: () -> Unit = {},
    onMoveChapter: (fromIndex: Int, toIndex: Int) -> Unit = { _, _ -> },
    onRemoveChapter: (Int) -> Unit = {},
    onClearAllChapters: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val katanaColors = LocalKatanaColors.current
    val chapterListState = rememberLazyListState()
    val pageListState = rememberLazyListState()
    val sliceListState = rememberLazyListState()

    LaunchedEffect(activeItemIndex) {
        if (items.isNotEmpty() && activeItemIndex in items.indices) {
            chapterListState.animateScrollToItem(activeItemIndex)
        }
    }

    LaunchedEffect(activePageIndex, pages.size) {
        if (pages.isNotEmpty() && activePageIndex in pages.indices) {
            pageListState.animateScrollToItem(activePageIndex)
        }
    }

    LaunchedEffect(activeSliceIndex, slices.size) {
        if (slices.isNotEmpty() && activeSliceIndex in slices.indices) {
            sliceListState.animateScrollToItem(activeSliceIndex)
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = katanaColors.glassSurface,
        border = BorderStroke(1.dp, katanaColors.borderGlow)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // Rangée 1 : Numérotation des chapitres / fichiers + Actions file d'attente
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { if (activeItemIndex > 0) onSelectChapter(activeItemIndex - 1) },
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.cd_prev_item),
                        tint = katanaColors.mutedText,
                        modifier = Modifier.size(18.dp)
                    )
                }

                if (items.isEmpty()) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = katanaColors.neonPurple
                        ) {
                            Text(
                                text = "01",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                        }
                        Text("...", color = katanaColors.mutedText, fontWeight = FontWeight.Bold)
                        Text("∞", color = katanaColors.neonPurple, fontWeight = FontWeight.Bold)
                    }
                } else {
                    LazyRow(
                        state = chapterListState,
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        itemsIndexed(items, key = { idx, item -> "${item.id}_$idx" }) { idx, _ ->
                            val dist = abs(idx - activeItemIndex)
                            val isActive = dist == 0
                            val pillAlpha = when (dist) {
                                0 -> 1f
                                1 -> 0.85f
                                2 -> 0.65f
                                else -> 0.45f
                            }
                            Surface(
                                onClick = { onSelectChapter(idx) },
                                shape = RoundedCornerShape(8.dp),
                                color = if (isActive) katanaColors.neonPurple else katanaColors.neonPurple.copy(alpha = 0.14f),
                                border = BorderStroke(
                                    1.dp,
                                    if (isActive) katanaColors.neonCyan.copy(alpha = 0.7f) else katanaColors.borderGlow
                                ),
                                modifier = Modifier
                                    .alpha(pillAlpha)
                                    .testTag("chapter_pill_$idx")
                            ) {
                                Text(
                                    text = (idx + 1).toString().padStart(2, '0'),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (isActive) Color.White else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }

                IconButton(
                    onClick = { if (activeItemIndex < items.lastIndex) onSelectChapter(activeItemIndex + 1) },
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = stringResource(R.string.cd_next_item),
                        tint = katanaColors.mutedText,
                        modifier = Modifier.size(18.dp)
                    )
                }

                if (items.isNotEmpty() && !isProcessing) {
                    if (items.size > 1) {
                        IconButton(
                            onClick = { if (activeItemIndex > 0) onMoveChapter(activeItemIndex, activeItemIndex - 1) },
                            enabled = activeItemIndex > 0,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("chapter_move_left_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Déplacer chapitre avant",
                                tint = if (activeItemIndex > 0) katanaColors.neonCyan else katanaColors.mutedText.copy(alpha = 0.35f),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        IconButton(
                            onClick = { if (activeItemIndex < items.lastIndex) onMoveChapter(activeItemIndex, activeItemIndex + 1) },
                            enabled = activeItemIndex < items.lastIndex,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("chapter_move_right_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = "Déplacer chapitre après",
                                tint = if (activeItemIndex < items.lastIndex) katanaColors.neonCyan else katanaColors.mutedText.copy(alpha = 0.35f),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = { onRemoveChapter(activeItemIndex) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("chapter_remove_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteOutline,
                            contentDescription = "Retirer ce chapitre",
                            tint = katanaColors.mutedText,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    if (items.size > 1) {
                        IconButton(
                            onClick = onClearAllChapters,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("chapter_clear_all_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteSweep,
                                contentDescription = "Vider toute la file",
                                tint = katanaColors.danger,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }

            // Rangée 1b : Sélecteur individuel de page (CBZ / PDF / Chapitres multi-pages)
            if (pages.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { if (activePageIndex > 0) onSelectPage(activePageIndex - 1) },
                        enabled = activePageIndex > 0,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = "Page précédente",
                            tint = if (activePageIndex > 0) katanaColors.neonCyan else katanaColors.mutedText.copy(alpha = 0.4f),
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    Text(
                        text = "PAGES",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = katanaColors.neonCyan,
                        modifier = Modifier.padding(end = 6.dp)
                    )

                    LazyRow(
                        state = pageListState,
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        contentPadding = PaddingValues(horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        itemsIndexed(pages, key = { idx, p -> "page_${p.pageIndex}_${p.filePath}_$idx" }) { idx, _ ->
                            val isActivePage = idx == activePageIndex
                            Surface(
                                onClick = { onSelectPage(idx) },
                                shape = RoundedCornerShape(7.dp),
                                color = if (isActivePage) katanaColors.neonCyan.copy(alpha = 0.24f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                                border = BorderStroke(
                                    1.dp,
                                    if (isActivePage) katanaColors.neonCyan else katanaColors.borderGlow.copy(alpha = 0.45f)
                                ),
                                modifier = Modifier.testTag("page_pill_$idx")
                            ) {
                                Text(
                                    text = "P${(idx + 1).toString().padStart(2, '0')}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (isActivePage) katanaColors.neonCyan else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = { if (activePageIndex < pages.lastIndex) onSelectPage(activePageIndex + 1) },
                        enabled = activePageIndex < pages.lastIndex,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Page suivante",
                            tint = if (activePageIndex < pages.lastIndex) katanaColors.neonCyan else katanaColors.mutedText.copy(alpha = 0.4f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            // Rangée 2 : Carrousel des tranches découpées (avec enchaînement inter-chapitres)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { onNavigateSlice(-1) },
                    enabled = hasPrevResultSlice,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("slice_prev_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.cd_prev_item),
                        tint = if (hasPrevResultSlice) katanaColors.neonCyan else katanaColors.mutedText.copy(alpha = 0.4f),
                        modifier = Modifier.size(18.dp)
                    )
                }

                if (slices.isEmpty()) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(64.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        if (items.isEmpty()) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Image(
                                    painter = painterResource(
                                        id = if (isDark) R.drawable.preview_sample_dark else R.drawable.preview_sample_light
                                    ),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(width = 44.dp, height = 46.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .border(1.5.dp, katanaColors.neonPurple, RoundedCornerShape(8.dp))
                                )
                                Text(
                                    text = "001",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = katanaColors.neonCyan
                                )
                            }
                        } else if (totalResultSlicesCount > 0) {
                            Surface(
                                onClick = onJumpToFirstResult,
                                shape = RoundedCornerShape(10.dp),
                                color = katanaColors.neonCyan.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, katanaColors.neonCyan.copy(alpha = 0.55f)),
                                modifier = Modifier.testTag("jump_to_all_slices_button")
                            ) {
                                Text(
                                    text = "Voir les $totalResultSlicesCount tranches générées",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = katanaColors.neonCyan,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        } else {
                            Text(
                                text = "Aucune tranche découpée pour ce fichier",
                                style = MaterialTheme.typography.bodySmall,
                                color = katanaColors.mutedText
                            )
                        }
                    }
                } else {
                    LazyRow(
                        state = sliceListState,
                        modifier = Modifier
                            .weight(1f)
                            .height(74.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        itemsIndexed(slices, key = { idx, slice -> "${slice.index}_$idx" }) { idx, slice ->
                            val dist = abs(idx - activeSliceIndex)
                            val scale = when (dist) {
                                0 -> 1.08f
                                1 -> 0.94f
                                2 -> 0.86f
                                else -> 0.78f
                            }
                            val alphaVal = when (dist) {
                                0 -> 1f
                                1 -> 0.78f
                                2 -> 0.55f
                                else -> 0.35f
                            }
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        alpha = alphaVal
                                    }
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onSelectSlice(idx) }
                                    .testTag("slice_thumb_$idx")
                            ) {
                                AsyncImage(
                                    model = ImageRequest.Builder(LocalContext.current)
                                        .data(File(slice.localCachePath))
                                        .crossfade(true)
                                        .build(),
                                    contentDescription = slice.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(width = 48.dp, height = 52.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .border(
                                            width = if (dist == 0) 2.dp else 1.dp,
                                            color = if (dist == 0) katanaColors.neonPurple else katanaColors.borderGlow,
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                )
                                Text(
                                    text = (idx + 1).toString().padStart(3, '0'),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (dist == 0) katanaColors.neonCyan else katanaColors.neonPurple
                                )
                            }
                        }
                    }
                }

                IconButton(
                    onClick = { onNavigateSlice(1) },
                    enabled = hasNextResultSlice,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("slice_next_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = stringResource(R.string.cd_next_item),
                        tint = if (hasNextResultSlice) katanaColors.neonCyan else katanaColors.mutedText.copy(alpha = 0.4f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun StudioActionBar(
    isCompact: Boolean,
    isProcessing: Boolean,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
    onStartCut: () -> Unit,
    onCancelCut: () -> Unit,
    modifier: Modifier = Modifier
) {
    val katanaColors = LocalKatanaColors.current

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 1. Ajouter des fichiers (CBZ, PDF, Images)
        Surface(
            onClick = onImportFiles,
            enabled = !isProcessing,
            shape = RoundedCornerShape(14.dp),
            color = katanaColors.glassSurface,
            border = BorderStroke(1.dp, katanaColors.neonCyan.copy(alpha = 0.45f)),
            modifier = Modifier
                .weight(1f)
                .minimumInteractiveComponentSize()
                .testTag("action_add_files_button")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.CreateNewFolder,
                    contentDescription = null,
                    tint = katanaColors.neonCyan,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(6.dp))
                Column {
                    Text(
                        text = if (isCompact) "FICHIERS" else "AJOUTER FICHIERS",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = katanaColors.neonCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!isCompact) {
                        Text(
                            text = "CBZ, PDF ou images",
                            style = MaterialTheme.typography.bodySmall,
                            color = katanaColors.mutedText,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // 2. Extraire dossier (Dossier de CBZ/PDF)
        Surface(
            onClick = onImportFolder,
            enabled = !isProcessing,
            shape = RoundedCornerShape(14.dp),
            color = katanaColors.glassSurface,
            border = BorderStroke(1.dp, katanaColors.neonPurple.copy(alpha = 0.45f)),
            modifier = Modifier
                .weight(1f)
                .minimumInteractiveComponentSize()
                .testTag("action_extract_folder_button")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.FolderZip,
                    contentDescription = null,
                    tint = katanaColors.neonPurple,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(6.dp))
                Column {
                    Text(
                        text = if (isCompact) "DOSSIER" else "EXTRAIRE DOSSIER",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = katanaColors.neonPurple,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!isCompact) {
                        Text(
                            text = "Dossier de CBZ ou PDF",
                            style = MaterialTheme.typography.bodySmall,
                            color = katanaColors.mutedText,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // 3. Découper / Annuler
        Surface(
            onClick = { if (isProcessing) onCancelCut() else onStartCut() },
            shape = RoundedCornerShape(14.dp),
            color = Color.Transparent,
            border = BorderStroke(
                1.dp,
                if (isProcessing) katanaColors.danger else katanaColors.neonPurple.copy(alpha = 0.8f)
            ),
            modifier = Modifier
                .weight(1.1f)
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(14.dp))
                .background(
                    if (isProcessing) {
                        Brush.horizontalGradient(
                            listOf(katanaColors.danger.copy(alpha = 0.85f), katanaColors.danger.copy(alpha = 0.65f))
                        )
                    } else {
                        Brush.horizontalGradient(
                            listOf(katanaColors.neonPurple, katanaColors.indigoAccent)
                        )
                    }
                )
                .testTag("action_cut_button")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (isProcessing) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "ANNULER",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.ExtraBold),
                        color = Color.White,
                        maxLines = 1
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.ContentCut,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Column {
                        Text(
                            text = "DÉCOUPER",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.ExtraBold),
                            color = Color.White,
                            maxLines = 1
                        )
                        if (!isCompact) {
                            Text(
                                text = "Lancer la découpe",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.85f),
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}
