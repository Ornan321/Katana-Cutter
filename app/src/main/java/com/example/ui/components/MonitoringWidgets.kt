package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.models.CutterSettings
import com.example.core.models.HardwareStats
import com.example.core.models.LogEntry
import com.example.core.models.ProcessingProgress
import com.example.core.models.ProjectChapterItem
import com.example.core.models.SliceItem
import com.example.core.models.SourceKind
import com.example.ui.theme.LocalKatanaColors
import com.example.ui.viewmodel.ViewerMode

@Composable
fun ProcessingGaugeCard(
    progress: ProcessingProgress,
    hardwareStats: HardwareStats,
    modifier: Modifier = Modifier
) {
    val katanaColors = LocalKatanaColors.current
    val animatedSweep by animateFloatAsState(
        targetValue = (progress.progressPercent.coerceIn(0, 100) / 100f) * 360f,
        label = "gaugeSweep"
    )

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = katanaColors.glassSurface,
        border = BorderStroke(1.dp, katanaColors.borderGlow)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "STATUT DU TRAITEMENT",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = katanaColors.neonPurple
            )
            Text(
                text = progress.statusText,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                ),
                color = katanaColors.neonCyan,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            // Jauge circulaire
            Box(
                modifier = Modifier.size(92.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokeW = 7.dp.toPx()
                    drawArc(
                        color = katanaColors.mutedText.copy(alpha = 0.25f),
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = Stroke(width = strokeW, cap = StrokeCap.Round)
                    )
                    drawArc(
                        brush = Brush.sweepGradient(
                            listOf(katanaColors.neonPurple, katanaColors.neonCyan, katanaColors.neonPurple)
                        ),
                        startAngle = -90f,
                        sweepAngle = animatedSweep,
                        useCenter = false,
                        style = Stroke(width = strokeW, cap = StrokeCap.Round)
                    )
                }
                Text(
                    text = "${progress.progressPercent}%",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                StatLineRow("Images totales :", "${progress.totalImages}", MaterialTheme.colorScheme.onSurface)
                StatLineRow("Images traitées :", "${progress.processedImages}", katanaColors.neonPurple)
                StatLineRow("Tranches créées :", "${progress.slicesGenerated}", katanaColors.success)
                StatLineRow("Vitesse :", "${progress.speedImagesPerSec} img/s", katanaColors.neonCyan)
            }

            HorizontalDivider(color = katanaColors.borderGlow.copy(alpha = 0.4f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                TelemetryMetric("CPU", "${hardwareStats.cpuLoadPercent}%", katanaColors.neonCyan)
                TelemetryMetric("HEAP", "${hardwareStats.jvmHeapUsedMb}MB", katanaColors.neonPurple)
                TelemetryMetric("RAM", "${hardwareStats.ramUsedGb}/${hardwareStats.ramTotalGb}G", katanaColors.success)
            }
        }
    }
}

@Composable
private fun StatLineRow(label: String, value: String, valueColor: Color) {
    val katanaColors = LocalKatanaColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = katanaColors.mutedText
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            ),
            color = valueColor
        )
    }
}

@Composable
private fun TelemetryMetric(title: String, value: String, color: Color) {
    val katanaColors = LocalKatanaColors.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = katanaColors.mutedText
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            ),
            color = color
        )
    }
}

@Composable
fun LiveConsoleCard(
    logs: List<LogEntry>,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val katanaColors = LocalKatanaColors.current
    val listState = rememberLazyListState()

    LaunchedEffect(logs.lastOrNull()?.id) {
        if (logs.isNotEmpty()) {
            listState.animateScrollToItem(logs.lastIndex)
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = katanaColors.logConsoleBg,
        border = BorderStroke(1.dp, katanaColors.borderGlow)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "CONSOLE LOGS",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = katanaColors.neonCyan
                )
                IconButton(
                    onClick = onClearLogs,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("clear_logs_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.DeleteSweep,
                        contentDescription = "Vider la console",
                        tint = katanaColors.mutedText,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                items(logs, key = { it.id }) { entry ->
                    val lineColor = when {
                        entry.level == "ERREUR" || entry.message.contains("[ERREUR]") -> katanaColors.danger
                        entry.level == "ATTENTION" || entry.message.contains("[ANNULÉ]") -> katanaColors.warning
                        entry.level == "TRAITEMENT" || entry.level == "CONFIG" -> katanaColors.neonPurple
                        entry.level == "IMPORT" || entry.level == "DOSSIER" -> katanaColors.neonCyan
                        entry.message.contains("TERMINÉ") || entry.level == "SYSTEM" -> katanaColors.success
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    Text(
                        text = "${entry.timestamp} ${entry.message}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp
                        ),
                        color = lineColor
                    )
                }
            }
        }
    }
}

@Composable
fun DetailedPreviewCard(
    activeItem: ProjectChapterItem?,
    activePage: com.example.core.models.ExtractedPage? = null,
    activeSlice: SliceItem?,
    viewMode: ViewerMode,
    settings: CutterSettings,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val katanaColors = LocalKatanaColors.current
    val displayName = when {
        viewMode == ViewerMode.RESULT && activeSlice != null -> activeSlice.name
        activePage != null -> activePage.name
        activeItem != null -> activeItem.displayName
        else -> "-"
    }
    val resolutionText = when {
        viewMode == ViewerMode.RESULT && activeSlice != null && activeSlice.width > 0 ->
            "${activeSlice.width} x ${activeSlice.height}"
        activePage != null && activePage.width > 0 ->
            "${activePage.width} x ${activePage.height}"
        activeItem != null && activeItem.sourceKind == SourceKind.IMAGE && activeItem.width > 0 ->
            "${activeItem.width} x ${activeItem.height}"
        activeItem != null && activeItem.sourceKind == SourceKind.PDF ->
            "PDF (${activeItem.pageCount} p.)"
        activeItem != null && activeItem.sourceKind == SourceKind.CBZ ->
            "CBZ (${activeItem.pageCount} p.)"
        else -> "-"
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = katanaColors.glassSurface,
        border = BorderStroke(1.dp, katanaColors.borderGlow)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (activeItem != null) activeItem.displayName else "APERÇU DÉTAILLÉ",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = katanaColors.neonPurple,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                if (activeItem == null && activeSlice == null) {
                    Image(
                        painter = painterResource(
                            id = if (isDark) R.drawable.char_dark else R.drawable.char_light
                        ),
                        contentDescription = stringResource(R.string.cd_detail_character),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (viewMode == ViewerMode.RESULT && activeSlice != null) {
                    coil.compose.AsyncImage(
                        model = java.io.File(activeSlice.localCachePath),
                        contentDescription = activeSlice.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    StageItemImage(item = activeItem, activePage = activePage, isDark = isDark)
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = katanaColors.neonPurple.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, katanaColors.borderGlow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StatLineRow("Fichier :", displayName, MaterialTheme.colorScheme.onSurface)
                    StatLineRow("Résolution :", resolutionText, katanaColors.neonCyan)
                    StatLineRow("Hauteur coupe :", "${settings.maxCutHeight} px", katanaColors.neonPurple)
                    StatLineRow("Format / Qualité :", "${settings.outputFormat.label} • ${settings.imageQuality}%", katanaColors.success)
                }
            }
        }
    }
}
