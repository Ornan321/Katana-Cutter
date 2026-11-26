package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.models.HistoryRecord
import com.example.core.models.SavedProject
import com.example.ui.theme.LocalKatanaColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ProjectsHistoryScreen(
    hasActiveItems: Boolean,
    activeItemCount: Int,
    savedProjects: List<SavedProject>,
    history: List<HistoryRecord>,
    onSaveCurrentProject: () -> Unit,
    onLoadProject: (SavedProject) -> Unit,
    onDeleteProject: (Long) -> Unit,
    onDeleteHistoryEntry: (Long) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    val katanaColors = LocalKatanaColors.current
    val dateFmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Bannière sauvegarde projet courant
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = katanaColors.glassSurface,
                border = BorderStroke(1.dp, katanaColors.borderGlow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "PROJETS SAUVEGARDÉS",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = katanaColors.neonPurple
                        )
                        Text(
                            text = if (hasActiveItems) {
                                "$activeItemCount fichier(s) actif(s) prêt(s) à être enregistré(s)"
                            } else {
                                "Importez des fichiers dans l'Atelier pour créer un projet"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = katanaColors.mutedText
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = onSaveCurrentProject,
                        enabled = hasActiveItems,
                        colors = ButtonDefaults.buttonColors(containerColor = katanaColors.neonPurple),
                        modifier = Modifier.testTag("projects_save_current_button")
                    ) {
                        Icon(Icons.Filled.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sauver")
                    }
                }
            }
        }

        if (savedProjects.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = katanaColors.glassSurface,
                    border = BorderStroke(1.dp, katanaColors.borderGlow.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Filled.FolderSpecial, contentDescription = null, tint = katanaColors.mutedText, modifier = Modifier.size(32.dp))
                        Text(
                            text = "Aucun projet sauvegardé",
                            style = MaterialTheme.typography.bodyMedium,
                            color = katanaColors.mutedText
                        )
                    }
                }
            }
        } else {
            items(savedProjects, key = { "proj_${it.id}" }) { project ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = katanaColors.glassSurface,
                    border = BorderStroke(1.dp, katanaColors.borderGlow),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = project.name,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${project.items.size} fichier(s) • ${project.totalSlicesGenerated} tranches • ${dateFmt.format(Date(project.updatedAtMillis))}",
                                style = MaterialTheme.typography.bodySmall,
                                color = katanaColors.mutedText
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(
                                onClick = { onLoadProject(project) },
                                border = BorderStroke(1.dp, katanaColors.neonCyan),
                                modifier = Modifier.testTag("load_project_${project.id}")
                            ) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = katanaColors.neonCyan, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Charger", color = katanaColors.neonCyan, style = MaterialTheme.typography.labelMedium)
                            }
                            IconButton(onClick = { onDeleteProject(project.id) }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Supprimer projet", tint = katanaColors.danger)
                            }
                        }
                    }
                }
            }
        }

        // En-tête Historique des opérations
        item {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Filled.History, contentDescription = null, tint = katanaColors.neonCyan)
                    Text(
                        text = "HISTORIQUE DES OPÉRATIONS (${history.size})",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = katanaColors.neonCyan
                    )
                }
                if (history.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onClearHistory,
                        border = BorderStroke(1.dp, katanaColors.danger.copy(alpha = 0.5f)),
                        modifier = Modifier.testTag("clear_history_button")
                    ) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null, tint = katanaColors.danger, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Effacer", color = katanaColors.danger, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        if (history.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = katanaColors.glassSurface,
                    border = BorderStroke(1.dp, katanaColors.borderGlow.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Aucune opération enregistrée pour le moment.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = katanaColors.mutedText,
                        modifier = Modifier.padding(24.dp)
                    )
                }
            }
        } else {
            items(history, key = { "hist_${it.id}" }) { entry ->
                val isSuccess = entry.status.equals("Succès", ignoreCase = true)
                val statusColor = if (isSuccess) katanaColors.success else katanaColors.danger

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = katanaColors.glassSurface,
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (isSuccess) Icons.Filled.CheckCircle else Icons.Filled.Error,
                                    contentDescription = null,
                                    tint = statusColor,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = entry.projectName,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = statusColor.copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = entry.status.uppercase(),
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = statusColor,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteHistoryEntry(entry.id) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Delete,
                                        contentDescription = "Supprimer l'entrée",
                                        tint = katanaColors.mutedText,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = "${entry.sourceSummary} → ${entry.destinationDisplay}",
                            style = MaterialTheme.typography.bodySmall,
                            color = katanaColors.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${entry.pagesProcessed} pages • ${entry.slicesCreated} tranches • ${entry.executionTimeSeconds}s",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = katanaColors.neonCyan
                            )
                            Text(
                                text = entry.timestampLabel,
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
