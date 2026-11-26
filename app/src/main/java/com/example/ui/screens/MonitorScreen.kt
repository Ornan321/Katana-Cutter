package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.components.LiveConsoleCard
import com.example.ui.components.ProcessingGaugeCard
import com.example.ui.theme.LocalKatanaColors
import com.example.ui.viewmodel.KatanaUiState

@Composable
fun MonitorScreen(
    uiState: KatanaUiState,
    onClearLogs: () -> Unit,
    onShareLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val katanaColors = LocalKatanaColors.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ProcessingGaugeCard(
            progress = uiState.progress,
            hardwareStats = uiState.hardwareStats
        )

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = katanaColors.glassSurface,
            border = BorderStroke(1.dp, katanaColors.borderGlow),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                ) {
                    Text(
                        text = "TÉLÉMÉTRIE SYSTÈME",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = katanaColors.neonPurple
                    )
                    Text(
                        text = "Threads actifs : ${uiState.hardwareStats.activeThreads} • Heap : ${uiState.hardwareStats.jvmHeapUsedMb}/${uiState.hardwareStats.jvmHeapMaxMb} MB",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = katanaColors.mutedText
                    )
                }
                OutlinedButton(
                    onClick = onShareLogs,
                    border = BorderStroke(1.dp, katanaColors.neonCyan),
                    modifier = Modifier.testTag("share_logs_button")
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null, tint = katanaColors.neonCyan)
                    Text(" Logs", color = katanaColors.neonCyan)
                }
            }
        }

        LiveConsoleCard(
            logs = uiState.logs,
            onClearLogs = onClearLogs,
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
        )
    }
}
