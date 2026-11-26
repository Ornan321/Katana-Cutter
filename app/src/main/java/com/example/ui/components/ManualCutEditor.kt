package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.engine.KatanaCutterEngine
import com.example.core.models.ExtractedPage
import com.example.ui.theme.LocalKatanaColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

private data class DecodedPageState(
    val width: Int,
    val height: Int,
    val tiles: List<KatanaCutterEngine.ImageTile>
)

private data class ManualCutLine(
    val id: Long,
    val y: Int
)

@Composable
fun ManualCutEditor(
    page: ExtractedPage,
    pageLabel: String,
    initialCutsY: List<Int>,
    onDismiss: () -> Unit,
    onValidateCuts: (List<Int>) -> Unit
) {
    val katanaColors = LocalKatanaColors.current
    val density = LocalDensity.current

    var isLoading by remember(page.filePath) { mutableStateOf(true) }
    var decodedState by remember(page.filePath) { mutableStateOf<DecodedPageState?>(null) }
    var zoom by remember(page.filePath) { mutableFloatStateOf(1f) }
    var nextLineId by remember(page.filePath) { mutableLongStateOf(1L) }
    val initialCutsSnapshot = remember(initialCutsY) { initialCutsY.distinct().sorted() }
    val cutLines = remember(page.filePath, initialCutsSnapshot) {
        mutableStateListOf<ManualCutLine>().apply {
            initialCutsSnapshot.forEach { y ->
                add(ManualCutLine(id = nextLineId++, y = y))
            }
        }
    }

    LaunchedEffect(page.filePath) {
        isLoading = true
        val decoded = withContext(Dispatchers.IO) {
            KatanaCutterEngine.decodeImageTiles(File(page.filePath))
        }
        decodedState = decoded?.let { (w, h, tiles) ->
            DecodedPageState(w, h, tiles)
        }
        val realH = decoded?.second ?: page.height
        if (realH > 1) {
            val filtered = cutLines
                .filter { it.y in 1 until realH }
                .distinctBy { it.y }
                .sortedBy { it.y }
            cutLines.clear()
            cutLines.addAll(filtered)
        }
        isLoading = false
    }

    DisposableEffect(decodedState) {
        val snapshot = decodedState
        onDispose {
            snapshot?.tiles?.forEach { tile ->
                if (!tile.bitmap.isRecycled) {
                    tile.bitmap.recycle()
                }
            }
        }
    }

    val realWidth = decodedState?.width ?: page.width.coerceAtLeast(1)
    val realHeight = decodedState?.height ?: page.height.coerceAtLeast(1)
    val sortedCutYs = cutLines.map { it.y }.distinct().sorted()
    val sectionRanges = remember(realHeight, sortedCutYs) {
        KatanaCutterEngine.computeManualSliceRanges(realHeight, sortedCutYs)
    }

    val vScrollState = rememberScrollState()
    val hScrollState = rememberScrollState()
    var lastDisplayHeightPx by remember { mutableFloatStateOf(0f) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Barre supérieure de l'éditeur manuel
                Surface(
                    color = katanaColors.glassSurface,
                    border = BorderStroke(1.dp, katanaColors.borderGlow),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                IconButton(
                                    onClick = onDismiss,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("manual_editor_close_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Fermer l'éditeur manuel",
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Column {
                                    Text(
                                        text = "DÉCOUPAGE MANUEL • $pageLabel",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = katanaColors.neonCyan,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "$realWidth × $realHeight px • ${cutLines.size} ligne(s) • ${sectionRanges.size} section(s)",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                        color = katanaColors.mutedText
                                    )
                                }
                            }

                            Button(
                                onClick = {
                                    onValidateCuts(cutLines.map { it.y }.filter { it in 1 until realHeight }.distinct().sorted())
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = katanaColors.neonPurple),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("manual_editor_validate_button")
                            ) {
                                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "Valider (${sectionRanges.size})",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                                )
                            }
                        }

                        // Outils Zoom & Ajout rapide de coupe
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Surface(
                                    onClick = { zoom = (zoom - 0.25f).coerceAtLeast(0.75f) },
                                    shape = RoundedCornerShape(8.dp),
                                    color = katanaColors.neonPurple.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, katanaColors.borderGlow),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("manual_editor_zoom_out")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.ZoomOut,
                                        contentDescription = "Zoom arrière",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(10.dp).size(18.dp)
                                    )
                                }
                                Text(
                                    text = "${(zoom * 100).roundToInt()}%",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = katanaColors.neonCyan,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                                Surface(
                                    onClick = { zoom = (zoom + 0.25f).coerceAtMost(3.0f) },
                                    shape = RoundedCornerShape(8.dp),
                                    color = katanaColors.neonPurple.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, katanaColors.borderGlow),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("manual_editor_zoom_in")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.ZoomIn,
                                        contentDescription = "Zoom avant",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(10.dp).size(18.dp)
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    onClick = {
                                        if (realHeight > 2) {
                                            val centerY = if (lastDisplayHeightPx > 0f && vScrollState.viewportSize > 0) {
                                                val centerPx = vScrollState.value.toFloat() + (vScrollState.viewportSize.toFloat() / 2f)
                                                KatanaCutterEngine.displayYToImageY(centerPx, lastDisplayHeightPx, realHeight)
                                            } else {
                                                realHeight / 2
                                            }
                                            var candidate = centerY.coerceIn(1, realHeight - 1)
                                            while (cutLines.any { abs(it.y - candidate) < 24 } && candidate < realHeight - 40) {
                                                candidate += 60
                                            }
                                            if (candidate in 1 until realHeight && cutLines.none { it.y == candidate }) {
                                                cutLines.add(ManualCutLine(id = nextLineId++, y = candidate))
                                                cutLines.sortBy { it.y }
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                    color = katanaColors.neonCyan.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, katanaColors.neonCyan.copy(alpha = 0.6f)),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("manual_editor_add_line_button")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(Icons.Filled.Add, contentDescription = null, tint = katanaColors.neonCyan, modifier = Modifier.size(16.dp))
                                        Text(
                                            text = "Ligne",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = katanaColors.neonCyan
                                        )
                                    }
                                }

                                if (cutLines.isNotEmpty()) {
                                    Surface(
                                        onClick = { cutLines.clear() },
                                        shape = RoundedCornerShape(8.dp),
                                        color = katanaColors.danger.copy(alpha = 0.14f),
                                        border = BorderStroke(1.dp, katanaColors.danger.copy(alpha = 0.55f)),
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("manual_editor_clear_button")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(Icons.Filled.DeleteSweep, contentDescription = null, tint = katanaColors.danger, modifier = Modifier.size(16.dp))
                                            Text(
                                                text = "Effacer",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                color = katanaColors.danger
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Text(
                            text = "Touchez l'image pour ajouter une ligne horizontale, faites glisser la poignée pour l'ajuster.",
                            style = MaterialTheme.typography.labelSmall,
                            color = katanaColors.mutedText
                        )
                    }
                }

                // Zone centrale : image pleine résolution tuilée + lignes de découpe interactives
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color(0xFF0A0A12))
                ) {
                    val viewportW = maxWidth
                    val state = decodedState
                    if (isLoading) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(color = katanaColors.neonCyan)
                                Text(
                                    text = "Chargement haute résolution...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White
                                )
                            }
                        }
                    } else if (state == null || state.tiles.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "Impossible de décoder cette page.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = katanaColors.danger
                            )
                        }
                    } else {
                        val displayW = viewportW * zoom
                        val displayH = displayW * (state.height.toFloat() / state.width.toFloat())
                        val displayHPx = with(density) { displayH.toPx() }
                        lastDisplayHeightPx = displayHPx
                        val currentDisplayHPx by rememberUpdatedState(displayHPx)

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(vScrollState)
                                .horizontalScroll(hScrollState),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            val nearLineThresholdPx = with(density) { 24.dp.toPx() }
                            Box(
                                modifier = Modifier
                                    .width(displayW)
                                    .height(displayH)
                                    .pointerInput(state.height) {
                                        detectTapGestures { tapOffset ->
                                            val tapsExistingBar = cutLines.any { line ->
                                                val linePx = KatanaCutterEngine.imageYToDisplayY(
                                                    line.y,
                                                    currentDisplayHPx,
                                                    state.height
                                                )
                                                abs(tapOffset.y - linePx) <= nearLineThresholdPx
                                            }
                                            if (tapsExistingBar) return@detectTapGestures

                                            val imgY = KatanaCutterEngine.displayYToImageY(
                                                displayY = tapOffset.y,
                                                displayHeight = currentDisplayHPx,
                                                imageHeight = state.height
                                            )
                                            if (imgY in 1 until state.height && cutLines.none { it.y == imgY }) {
                                                cutLines.add(ManualCutLine(id = nextLineId++, y = imgY))
                                                cutLines.sortBy { it.y }
                                            }
                                        }
                                    }
                                    .testTag("manual_editor_canvas")
                            ) {
                                // Tuiles image pleine résolution empilées sans couture
                                Column(modifier = Modifier.fillMaxSize()) {
                                    state.tiles.forEach { tile ->
                                        val tileHeightDp = displayH * (tile.height.toFloat() / state.height.toFloat())
                                        Image(
                                            bitmap = tile.bitmap.asImageBitmap(),
                                            contentDescription = "${page.name} (${tile.startY})",
                                            contentScale = ContentScale.FillBounds,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(tileHeightDp)
                                        )
                                    }
                                }

                                // Calque de surbrillance des sections & lignes de coupe
                                val orderedLines = cutLines.sortedBy { it.y }
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val dash = PathEffect.dashPathEffect(floatArrayOf(18f, 10f), 0f)
                                    sectionRanges.forEachIndexed { idx, range ->
                                        val topPx = KatanaCutterEngine.imageYToDisplayY(range.startY, size.height, state.height)
                                        val bottomPx = KatanaCutterEngine.imageYToDisplayY(range.startY + range.height, size.height, state.height)
                                        val bandColor = if (idx % 2 == 0) {
                                            katanaColors.neonCyan.copy(alpha = 0.06f)
                                        } else {
                                            katanaColors.neonPurple.copy(alpha = 0.08f)
                                        }
                                        drawRect(
                                            color = bandColor,
                                            topLeft = Offset(0f, topPx),
                                            size = Size(size.width, (bottomPx - topPx).coerceAtLeast(1f))
                                        )
                                    }

                                    orderedLines.forEach { line ->
                                        val yPx = KatanaCutterEngine.imageYToDisplayY(line.y, size.height, state.height)
                                        drawLine(
                                            color = Color.Black.copy(alpha = 0.65f),
                                            start = Offset(0f, yPx),
                                            end = Offset(size.width, yPx),
                                            strokeWidth = 6f
                                        )
                                        drawLine(
                                            color = katanaColors.neonCyan,
                                            start = Offset(0f, yPx),
                                            end = Offset(size.width, yPx),
                                            strokeWidth = 3f,
                                            pathEffect = dash
                                        )
                                    }
                                }

                                // Barres horizontales pleine largeur déplaçables + poignée + suppression
                                orderedLines.forEachIndexed { lineIdx, lineItem ->
                                    key(lineItem.id) {
                                        val lineYPx = KatanaCutterEngine.imageYToDisplayY(lineItem.y, displayHPx, state.height)
                                        val handleHeightPx = with(density) { 48.dp.roundToPx() }
                                        Box(
                                            contentAlignment = Alignment.CenterStart,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .offset {
                                                    IntOffset(
                                                        x = 0,
                                                        y = (lineYPx.roundToInt() - handleHeightPx / 2).coerceIn(
                                                            0,
                                                            (currentDisplayHPx.roundToInt() - handleHeightPx).coerceAtLeast(0)
                                                        )
                                                    )
                                                }
                                                .height(48.dp)
                                                .pointerInput(lineItem.id, state.height) {
                                                    detectVerticalDragGestures(
                                                        onDragEnd = {
                                                            cutLines.sortBy { it.y }
                                                        }
                                                    ) { change, dragAmount ->
                                                        change.consume()
                                                        val idxInList = cutLines.indexOfFirst { it.id == lineItem.id }
                                                        if (idxInList >= 0) {
                                                            val currentImgY = cutLines[idxInList].y
                                                            val curPx = KatanaCutterEngine.imageYToDisplayY(
                                                                currentImgY,
                                                                currentDisplayHPx,
                                                                state.height
                                                            )
                                                            val nextPx = (curPx + dragAmount).coerceIn(0f, currentDisplayHPx)
                                                            val nextImgY = KatanaCutterEngine.displayYToImageY(
                                                                nextPx,
                                                                currentDisplayHPx,
                                                                state.height
                                                            )
                                                            cutLines[idxInList] = cutLines[idxInList].copy(y = nextImgY)
                                                        }
                                                    }
                                                }
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                modifier = Modifier
                                                    .padding(start = 8.dp)
                                                    .testTag("manual_cut_handle_$lineIdx")
                                            ) {
                                                Surface(
                                                    shape = RoundedCornerShape(50),
                                                    color = Color.Black.copy(alpha = 0.85f),
                                                    border = BorderStroke(1.5.dp, katanaColors.neonCyan)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Filled.DragIndicator,
                                                            contentDescription = "Déplacer ligne ${lineIdx + 1}",
                                                            tint = katanaColors.neonCyan,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                        Text(
                                                            text = "#${lineIdx + 1} • ${lineItem.y}px",
                                                            style = MaterialTheme.typography.labelSmall.copy(
                                                                fontFamily = FontFamily.Monospace,
                                                                fontWeight = FontWeight.Bold
                                                            ),
                                                            color = Color.White
                                                        )
                                                    }
                                                }

                                                Surface(
                                                    onClick = {
                                                        cutLines.removeAll { it.id == lineItem.id }
                                                    },
                                                    shape = CircleShape,
                                                    color = katanaColors.danger.copy(alpha = 0.9f),
                                                    modifier = Modifier
                                                        .minimumInteractiveComponentSize()
                                                        .testTag("manual_cut_delete_$lineIdx")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Filled.Close,
                                                        contentDescription = "Supprimer ligne ${lineIdx + 1}",
                                                        tint = Color.White,
                                                        modifier = Modifier.padding(6.dp).size(14.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Aperçu des sections résultantes en bas de l'éditeur
                Surface(
                    color = katanaColors.glassSurface,
                    border = BorderStroke(1.dp, katanaColors.borderGlow),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ContentCut,
                                contentDescription = null,
                                tint = katanaColors.neonPurple,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "APERÇU DES SECTIONS (${sectionRanges.size})",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = katanaColors.neonPurple
                            )
                        }

                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(vertical = 2.dp)
                        ) {
                            itemsIndexed(sectionRanges, key = { idx, r -> "sec_${idx}_${r.startY}_${r.height}" }) { idx, range ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (idx % 2 == 0) {
                                        katanaColors.neonCyan.copy(alpha = 0.14f)
                                    } else {
                                        katanaColors.neonPurple.copy(alpha = 0.14f)
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (idx % 2 == 0) katanaColors.neonCyan.copy(alpha = 0.55f)
                                        else katanaColors.neonPurple.copy(alpha = 0.55f)
                                    ),
                                    modifier = Modifier.testTag("manual_section_preview_$idx")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = "Section #${idx + 1}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "${realWidth}×${range.height} px",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                            color = katanaColors.neonCyan
                                        )
                                        Text(
                                            text = "Y: ${range.startY} → ${range.startY + range.height}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                            color = katanaColors.mutedText
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
