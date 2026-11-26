package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.models.AppNotification
import com.example.core.models.CutterSettings
import com.example.core.models.NotificationLevel
import com.example.core.models.ProjectChapterItem
import com.example.core.models.SliceItem
import com.example.ui.theme.LocalKatanaColors
import com.example.ui.viewmodel.ViewerMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsSheet(
    notifications: List<AppNotification>,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit
) {
    val katanaColors = LocalKatanaColors.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "NOTIFICATIONS (${notifications.size})",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = katanaColors.neonCyan
                )
                Row {
                    TextButton(
                        onClick = onClearAll,
                        modifier = Modifier.testTag("notifications_clear_button")
                    ) {
                        Text("Tout effacer", color = katanaColors.neonPurple)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Fermer")
                    }
                }
            }
            HorizontalDivider(color = katanaColors.borderGlow)
            Spacer(Modifier.height(10.dp))

            if (notifications.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.NotificationsOff,
                        contentDescription = null,
                        tint = katanaColors.mutedText,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = "Aucune notification pour le moment.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = katanaColors.mutedText
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(notifications, key = { it.id }) { n ->
                        val (icon, tint) = when (n.level) {
                            NotificationLevel.SUCCESS -> Icons.Filled.CheckCircle to katanaColors.success
                            NotificationLevel.WARNING -> Icons.Filled.Warning to katanaColors.warning
                            NotificationLevel.ERROR -> Icons.Filled.Error to katanaColors.danger
                            NotificationLevel.INFO -> Icons.Filled.Info to katanaColors.neonCyan
                        }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = tint.copy(alpha = 0.08f),
                            border = BorderStroke(1.dp, tint.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                                        Text(
                                            text = n.title,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    Text(
                                        text = n.timestamp,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                        color = katanaColors.mutedText
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = n.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
fun HelpModalDialog(
    onDismiss: () -> Unit
) {
    val katanaColors = LocalKatanaColors.current
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Toutes", "Guide", "Gestes", "Paramètres")

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .heightIn(max = 620.dp),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, katanaColors.borderGlow)
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = null, tint = katanaColors.neonCyan)
                        Text(
                            text = "GUIDE & AIDE UTILISATEUR",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = katanaColors.neonPurple
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Fermer")
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    tabs.forEachIndexed { idx, title ->
                        FilterChip(
                            selected = selectedTab == idx,
                            onClick = { selectedTab = idx },
                            label = { Text(title, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (selectedTab == 0 || selectedTab == 1) {
                        HelpSectionCard(
                            icon = Icons.Filled.AutoStories,
                            title = "1. Guide de Découpage & Utilisation"
                        ) {
                            Text(
                                text = "• Importer : Touchez « Fichiers » pour charger des archives CBZ/ZIP, documents PDF ou images (en ajout à la file ou en remplacement). « Dossier » importe tous les chapitres d'un répertoire.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                text = "• File d'attente : Réordonnez les chapitres avec les flèches, retirez un élément ou videz toute la file depuis la barre du bas.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                text = "• Découper & Exporter : Chaque chapitre est enregistré dans son propre sous-dossier ou directement en archive .cbz prête pour votre liseuse (bascule rapide DOSSIER / CBZ dans l'atelier).",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    if (selectedTab == 0 || selectedTab == 2) {
                        HelpSectionCard(
                            icon = Icons.Filled.TouchApp,
                            title = "2. Gestes Tactiles & Lecteur Webtoon"
                        ) {
                            Text("• Pincer avec 2 doigts : Zoom avant / arrière fluide sur l'aperçu.", style = MaterialTheme.typography.bodySmall)
                            Text("• Glisser (si zoomé) : Déplacer la vue dans l'image.", style = MaterialTheme.typography.bodySmall)
                            Text("• Bouton WEBTOON / FOCUS : Passez instantanément d'une vue tranche par tranche au lecteur vertical continu.", style = MaterialTheme.typography.bodySmall)
                            Text("• Badge SOURCE / RÉSULTAT : Touchez pour comparer l'image originale et le résultat découpé.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (selectedTab == 0 || selectedTab == 3) {
                        HelpSectionCard(
                            icon = Icons.Filled.Tune,
                            title = "3. Paramètres & Performance"
                        ) {
                            Text("• Mode Automatique : Découpe selon la hauteur maximale définie (avec rééquilibrage).", style = MaterialTheme.typography.bodySmall)
                            Text("• Mode Intelligent : Détecte les gouttières uniformes (écart-type minimal) pour ne jamais couper une bulle.", style = MaterialTheme.typography.bodySmall)
                            Text("• Mode Manuel : Touchez « Tracer lignes » dans l'atelier pour placer et déplacer vos coupes horizontales au pixel près.", style = MaterialTheme.typography.bodySmall)
                            Text("• Parallélisme (1 à 4 threads) : Accélère l'encodage et le découpage multi-cœurs tout en maîtrisant la mémoire.", style = MaterialTheme.typography.bodySmall)
                            Text("• Doubles pages : Scinde automatiquement les planches doubles horizontales (sens Manga Droite→Gauche ou Comic Gauche→Droite).", style = MaterialTheme.typography.bodySmall)
                            Text("• Export CBZ : Génère directement des archives .cbz par chapitre (à la racine ou dans leur sous-dossier).", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(onClick = onDismiss) {
                        Text("Fermer")
                    }
                }
            }
        }
    }
}

@Composable
private fun HelpSectionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    content: @Composable () -> Unit
) {
    val katanaColors = LocalKatanaColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = katanaColors.neonPurple.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, katanaColors.borderGlow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(icon, contentDescription = null, tint = katanaColors.neonCyan, modifier = Modifier.size(18.dp))
                Text(title, style = MaterialTheme.typography.titleSmall, color = katanaColors.neonCyan)
            }
            content()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportChoiceSheet(
    hasExistingItems: Boolean = false,
    onPickDocuments: (append: Boolean) -> Unit,
    onPickGalleryImages: (append: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val katanaColors = LocalKatanaColors.current
    var appendMode by remember(hasExistingItems) { mutableStateOf(hasExistingItems) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Importer des fichiers",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = katanaColors.neonPurple
            )

            if (hasExistingItems) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = appendMode,
                        onClick = { appendMode = true },
                        label = { Text("Ajouter à la file") },
                        modifier = Modifier.testTag("import_mode_append")
                    )
                    FilterChip(
                        selected = !appendMode,
                        onClick = { appendMode = false },
                        label = { Text("Remplacer la file") },
                        modifier = Modifier.testTag("import_mode_replace")
                    )
                }
            }

            Surface(
                onClick = {
                    val append = appendMode
                    onDismiss()
                    onPickDocuments(append)
                },
                shape = RoundedCornerShape(14.dp),
                color = katanaColors.neonCyan.copy(alpha = 0.1f),
                border = BorderStroke(1.dp, katanaColors.neonCyan.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("import_documents_option")
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.FolderOpen, contentDescription = null, tint = katanaColors.neonCyan)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("CBZ, PDF ou Images (Explorateur)", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Sélection multiple via Storage Access Framework",
                            style = MaterialTheme.typography.bodySmall,
                            color = katanaColors.mutedText
                        )
                    }
                }
            }

            Surface(
                onClick = {
                    val append = appendMode
                    onDismiss()
                    onPickGalleryImages(append)
                },
                shape = RoundedCornerShape(14.dp),
                color = katanaColors.neonPurple.copy(alpha = 0.1f),
                border = BorderStroke(1.dp, katanaColors.neonPurple.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("import_gallery_option")
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.PhotoLibrary, contentDescription = null, tint = katanaColors.neonPurple)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("Images de la Galerie (Photo Picker)", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Sélection rapide sans permission de stockage",
                            style = MaterialTheme.typography.bodySmall,
                            color = katanaColors.mutedText
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailPreviewSheet(
    activeItem: ProjectChapterItem?,
    activePage: com.example.core.models.ExtractedPage? = null,
    activeSlice: SliceItem?,
    viewMode: ViewerMode,
    settings: CutterSettings,
    isDark: Boolean,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(460.dp)
                .padding(16.dp)
        ) {
            DetailedPreviewCard(
                activeItem = activeItem,
                activePage = activePage,
                activeSlice = activeSlice,
                viewMode = viewMode,
                settings = settings,
                isDark = isDark,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
fun NameInputDialog(
    title: String,
    label: String,
    initialValue: String,
    confirmText: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text.trim()) },
                enabled = text.isNotBlank()
            ) {
                Text(confirmText)
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) {
                Text("Annuler")
            }
        }
    )
}
