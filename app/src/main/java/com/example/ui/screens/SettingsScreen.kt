package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesomeMotion
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.FontDownload
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.Height
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.core.models.AppFontStyle
import com.example.core.models.CutMode
import com.example.core.models.CutterSettings
import com.example.core.models.CuttingProfile
import com.example.core.models.DoublePageSplitMode
import com.example.core.models.NumberingStyle
import com.example.core.models.OutputFormat
import com.example.ui.theme.LocalKatanaColors
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    currentSettings: CutterSettings,
    profiles: List<CuttingProfile>,
    updateStatusMessage: String?,
    isCheckingUpdates: Boolean,
    onSaveSettings: (CutterSettings) -> Unit,
    onResetSettings: () -> Unit,
    onApplyProfile: (CuttingProfile) -> Unit,
    onSaveCustomProfileClick: () -> Unit,
    onDeleteCustomProfile: (String) -> Unit,
    onPickDefaultExportFolder: () -> Unit,
    onClearDefaultExportFolder: () -> Unit,
    onCheckForUpdates: () -> Unit,
    onDismissUpdateMessage: () -> Unit,
    modifier: Modifier = Modifier
) {
    val katanaColors = LocalKatanaColors.current

    var draft by remember(currentSettings) { mutableStateOf(currentSettings) }
    var heightText by remember(currentSettings.maxCutHeight) {
        mutableStateOf(currentSettings.maxCutHeight.toString())
    }
    var qualityFloat by remember(currentSettings.imageQuality) {
        mutableFloatStateOf(currentSettings.imageQuality.toFloat())
    }
    var sensitivityFloat by remember(currentSettings.sensitivity) {
        mutableFloatStateOf(currentSettings.sensitivity.toFloat())
    }
    var showResetConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(currentSettings) {
        draft = currentSettings
        heightText = currentSettings.maxCutHeight.toString()
        qualityFloat = currentSettings.imageQuality.toFloat()
        sensitivityFloat = currentSettings.sensitivity.toFloat()
    }

    val heightPresets = listOf(1000, 1600, 1800, 2000, 2200, 2500, 3000, 4000)

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("settings_list"),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 0. Profils Prédéfinis & Personnalisés
        item {
            SettingBoxCard(
                icon = Icons.Filled.Tune,
                title = "Profils de découpe",
                badge = "PRESETS"
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    profiles.forEach { profile ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FilterChip(
                                selected = false,
                                onClick = { onApplyProfile(profile) },
                                label = { Text(profile.displayName, style = MaterialTheme.typography.labelSmall) }
                            )
                            if (!profile.isBuiltIn) {
                                IconButton(
                                    onClick = { onDeleteCustomProfile(profile.name) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Filled.Close, contentDescription = "Supprimer profil", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = onSaveCustomProfileClick,
                        border = BorderStroke(1.dp, katanaColors.neonCyan)
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp), tint = katanaColors.neonCyan)
                        Spacer(Modifier.width(4.dp))
                        Text("Nouveau profil", color = katanaColors.neonCyan, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        // 1. Police de l'interface
        item {
            SettingBoxCard(
                icon = Icons.Filled.FontDownload,
                title = "Police de l'interface",
                badge = "Manga / Manhwa"
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AppFontStyle.entries.forEach { font ->
                        val selected = draft.fontFamily == font
                        FilterChip(
                            selected = selected,
                            onClick = {
                                val updated = draft.copy(fontFamily = font)
                                draft = updated
                                onSaveSettings(updated)
                            },
                            label = { Text(font.displayName, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("setting_font_${font.name}")
                        )
                    }
                }
                Text(
                    text = "Style typographique inspiré des mangas, webtoons et manhwas français.",
                    style = MaterialTheme.typography.bodySmall,
                    color = katanaColors.mutedText
                )
            }
        }

        // 2. Hauteur maximale de découpe
        item {
            SettingBoxCard(
                icon = Icons.Filled.Height,
                title = "Hauteur maximale de découpe",
                badge = "PIXELS"
            ) {
                Text(
                    text = "Préréglages rapides :",
                    style = MaterialTheme.typography.labelSmall,
                    color = katanaColors.mutedText
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    heightPresets.forEach { preset ->
                        val isSelected = draft.maxCutHeight == preset
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                heightText = preset.toString()
                                draft = draft.copy(maxCutHeight = preset)
                            },
                            label = {
                                Text(
                                    text = if (preset == 2200) "2200 (défaut)" else preset.toString(),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
                                )
                            },
                            modifier = Modifier.testTag("setting_height_preset_$preset")
                        )
                    }
                }
                OutlinedTextField(
                    value = heightText,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }
                        heightText = digits
                        digits.toIntOrNull()?.let { v ->
                            if (v in 100..10000) {
                                draft = draft.copy(maxCutHeight = v)
                            }
                        }
                    },
                    label = { Text("Valeur personnalisée (100 - 10000 px)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("setting_height_input")
                )
            }
        }

        // 3. Qualité d'exportation
        item {
            SettingBoxCard(
                icon = Icons.Filled.Tune,
                title = "Qualité d'exportation",
                badge = "${qualityFloat.roundToInt()} %"
            ) {
                Slider(
                    value = qualityFloat,
                    onValueChange = { qualityFloat = it },
                    onValueChangeFinished = {
                        draft = draft.copy(imageQuality = qualityFloat.roundToInt())
                    },
                    valueRange = 50f..100f,
                    colors = SliderDefaults.colors(
                        thumbColor = katanaColors.neonPurple,
                        activeTrackColor = katanaColors.neonPurple
                    ),
                    modifier = Modifier.testTag("setting_quality_slider")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("50% (Léger)", style = MaterialTheme.typography.labelSmall, color = katanaColors.mutedText)
                    Text("90% (Recommandé)", style = MaterialTheme.typography.labelSmall, color = katanaColors.neonPurple)
                    Text("100% (Max)", style = MaterialTheme.typography.labelSmall, color = katanaColors.mutedText)
                }
            }
        }

        // 4. Style de numérotation
        item {
            SettingBoxCard(
                icon = Icons.Filled.FormatListNumbered,
                title = "Numérotation des fichiers",
                badge = "Ex: ${draft.numberingStyle.example}"
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    NumberingStyle.entries.forEach { style ->
                        FilterChip(
                            selected = draft.numberingStyle == style,
                            onClick = { draft = draft.copy(numberingStyle = style) },
                            label = {
                                Text(
                                    text = style.id,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
                                )
                            },
                            modifier = Modifier.testTag("setting_numbering_${style.id}")
                        )
                    }
                }
                Text(
                    text = draft.numberingStyle.displayLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = katanaColors.mutedText
                )
            }
        }

        // 5. Format d'encodage & Organisation d'export (Sous-dossiers / CBZ)
        item {
            SettingBoxCard(
                icon = Icons.Filled.Image,
                title = "Format & Exportation CBZ",
                badge = if (draft.exportAsCbz) "${draft.outputFormat.label} • CBZ" else "${draft.outputFormat.label} • DOSSIER"
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val subLabels = mapOf(
                        OutputFormat.JPG to "Standard",
                        OutputFormat.PNG to "Sans perte",
                        OutputFormat.WEBP to "Moderne"
                    )
                    OutputFormat.entries.forEach { fmt ->
                        val selected = draft.outputFormat == fmt
                        Surface(
                            onClick = { draft = draft.copy(outputFormat = fmt) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) katanaColors.neonPurple.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.14f),
                            border = BorderStroke(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) katanaColors.neonPurple else katanaColors.borderGlow
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("setting_format_${fmt.label}")
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = fmt.label,
                                    style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = if (selected) katanaColors.neonCyan else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = subLabels[fmt].orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = katanaColors.mutedText
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = katanaColors.borderGlow.copy(alpha = 0.35f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.FolderZip, contentDescription = null, tint = katanaColors.neonCyan, modifier = Modifier.size(18.dp))
                        Column {
                            Text("Exporter chaque chapitre en .cbz", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Empaquette directement les tranches en archive CBZ rapide pour vos liseuses.",
                                style = MaterialTheme.typography.bodySmall,
                                color = katanaColors.mutedText
                            )
                        }
                    }
                    Switch(
                        checked = draft.exportAsCbz,
                        onCheckedChange = { draft = draft.copy(exportAsCbz = it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = katanaColors.neonCyan),
                        modifier = Modifier.testTag("setting_export_cbz_switch")
                    )
                }

                if (draft.exportAsCbz) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 24.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Placer le CBZ dans son sous-dossier", style = MaterialTheme.typography.labelLarge)
                            Text(
                                "Crée <Chapitre>/<Chapitre>.cbz au lieu de placer le .cbz à la racine.",
                                style = MaterialTheme.typography.bodySmall,
                                color = katanaColors.mutedText
                            )
                        }
                        Switch(
                            checked = draft.cbzInChapterSubfolder,
                            onCheckedChange = { draft = draft.copy(cbzInChapterSubfolder = it) },
                            colors = SwitchDefaults.colors(checkedTrackColor = katanaColors.neonPurple),
                            modifier = Modifier.testTag("setting_cbz_subfolder_switch")
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 24.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Exporter tout le projet dans un dossier global", style = MaterialTheme.typography.labelLarge)
                            Text(
                                "Regroupe tous les chapitres dans un dossier unique avec numérotation continue (001, 002, ...).",
                                style = MaterialTheme.typography.bodySmall,
                                color = katanaColors.mutedText
                            )
                        }
                        Switch(
                            checked = draft.exportInGlobalFolder,
                            onCheckedChange = { draft = draft.copy(exportInGlobalFolder = it) },
                            colors = SwitchDefaults.colors(checkedTrackColor = katanaColors.neonPurple),
                            modifier = Modifier.testTag("setting_export_global_folder_switch")
                        )
                    }
                }
            }
        }

        // 6. Mode de découpage (Automatique / Intelligent / Manuel), Sensibilité & Doubles pages
        item {
            val activeMode = draft.resolvedCutMode()
            SettingBoxCard(
                icon = Icons.Filled.Psychology,
                title = "Mode de découpage",
                badge = activeMode.displayLabel.uppercase()
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CutMode.entries.forEach { mode ->
                        FilterChip(
                            selected = activeMode == mode,
                            onClick = {
                                draft = draft.copy(
                                    cutMode = mode,
                                    intelligentSplit = (mode == CutMode.INTELLIGENT)
                                )
                            },
                            label = { Text(mode.displayLabel, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("setting_cut_mode_${mode.name}")
                        )
                    }
                }
                Text(
                    text = when (activeMode) {
                        CutMode.AUTO -> "Découpe uniforme selon la hauteur maximale (avec rééquilibrage des dernières tranches)."
                        CutMode.INTELLIGENT -> "Détecte les gouttières et bandes uniformes pour éviter de couper les bulles."
                        CutMode.MANUAL -> "Utilise les lignes horizontales tracées dans l'éditeur manuel de l'Atelier."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = katanaColors.mutedText
                )
                if (activeMode == CutMode.INTELLIGENT) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Sensibilité de détection", style = MaterialTheme.typography.labelMedium)
                        Text(
                            text = "${sensitivityFloat.roundToInt()}",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = katanaColors.neonCyan
                        )
                    }
                    Slider(
                        value = sensitivityFloat,
                        onValueChange = { sensitivityFloat = it },
                        onValueChangeFinished = {
                            draft = draft.copy(sensitivity = sensitivityFloat.roundToInt())
                        },
                        valueRange = 10f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = katanaColors.neonCyan,
                            activeTrackColor = katanaColors.neonCyan
                        )
                    )
                }

                HorizontalDivider(color = katanaColors.borderGlow.copy(alpha = 0.35f))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Filled.AutoAwesomeMotion, contentDescription = null, tint = katanaColors.neonCyan, modifier = Modifier.size(18.dp))
                    Text("Séparer les doubles pages horizontales", style = MaterialTheme.typography.titleSmall)
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DoublePageSplitMode.entries.forEach { mode ->
                        FilterChip(
                            selected = draft.doublePageSplitMode == mode,
                            onClick = { draft = draft.copy(doublePageSplitMode = mode) },
                            label = { Text(mode.displayLabel, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("setting_double_page_${mode.id}")
                        )
                    }
                }
            }
        }

        // 7. Regroupement, Parallélisme & Options avancées
        item {
            SettingBoxCard(
                icon = Icons.Filled.Layers,
                title = "Performance & Options avancées",
                badge = "${draft.maxThreads.coerceIn(1, 4)}x • ${if (draft.enableGrouping) "CONTINU" else "PAGE/PAGE"}"
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Regroupement avant découpe", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Assemble les pages d'un CBZ/PDF en bande continue avant la découpe.",
                            style = MaterialTheme.typography.bodySmall,
                            color = katanaColors.mutedText
                        )
                    }
                    Switch(
                        checked = draft.enableGrouping,
                        onCheckedChange = { draft = draft.copy(enableGrouping = it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = katanaColors.neonPurple),
                        modifier = Modifier.testTag("setting_grouping_switch")
                    )
                }

                HorizontalDivider(color = katanaColors.borderGlow.copy(alpha = 0.35f))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Filled.Memory, contentDescription = null, tint = katanaColors.neonCyan, modifier = Modifier.size(18.dp))
                    Column {
                        Text("Traitement parallèle (Threads CPU)", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Accélère l'encodage des tranches et pages sur plusieurs cœurs tout en bornant la RAM.",
                            style = MaterialTheme.typography.bodySmall,
                            color = katanaColors.mutedText
                        )
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    (1..4).forEach { threadCount ->
                        val selected = draft.maxThreads.coerceIn(1, 4) == threadCount
                        FilterChip(
                            selected = selected,
                            onClick = { draft = draft.copy(maxThreads = threadCount) },
                            label = {
                                Text(
                                    text = if (threadCount == 1) "1 (Séquentiel)" else "$threadCount threads",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
                                )
                            },
                            modifier = Modifier.testTag("setting_threads_$threadCount")
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.Crop, contentDescription = null, tint = katanaColors.neonCyan, modifier = Modifier.size(18.dp))
                        Column {
                            Text("Rogner les marges uniformes", style = MaterialTheme.typography.titleSmall)
                            Text("Supprime les bordures blanches/noires inutiles.", style = MaterialTheme.typography.bodySmall, color = katanaColors.mutedText)
                        }
                    }
                    Switch(
                        checked = draft.marginCrop,
                        onCheckedChange = { draft = draft.copy(marginCrop = it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = katanaColors.neonPurple),
                        modifier = Modifier.testTag("setting_margin_crop_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.CleaningServices, contentDescription = null, tint = katanaColors.neonPurple, modifier = Modifier.size(18.dp))
                        Column {
                            Text("Nettoyage auto des fichiers temp", style = MaterialTheme.typography.titleSmall)
                            Text("Libère le cache après chaque exportation.", style = MaterialTheme.typography.bodySmall, color = katanaColors.mutedText)
                        }
                    }
                    Switch(
                        checked = draft.autoCleanTemp,
                        onCheckedChange = { draft = draft.copy(autoCleanTemp = it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = katanaColors.neonPurple)
                    )
                }
            }
        }

        // 8. Dossier d'exportation par défaut (SAF) & Mises à jour
        item {
            SettingBoxCard(
                icon = Icons.Filled.FolderOpen,
                title = "Exportation SAF & Mises à jour",
                badge = "ANDROID"
            ) {
                Text(
                    text = if (currentSettings.defaultExportDisplayName != null) {
                        "Dossier par défaut : ${currentSettings.defaultExportDisplayName}"
                    } else {
                        "Aucun dossier par défaut (demandé à chaque découpe)"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = katanaColors.neonCyan
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onPickDefaultExportFolder,
                        border = BorderStroke(1.dp, katanaColors.neonCyan),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Choisir dossier", color = katanaColors.neonCyan)
                    }
                    if (currentSettings.defaultExportTreeUri != null) {
                        OutlinedButton(
                            onClick = onClearDefaultExportFolder,
                            border = BorderStroke(1.dp, katanaColors.mutedText)
                        ) {
                            Text("Effacer")
                        }
                    }
                }

                OutlinedButton(
                    onClick = onCheckForUpdates,
                    enabled = !isCheckingUpdates,
                    border = BorderStroke(1.dp, katanaColors.neonPurple),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isCheckingUpdates) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Filled.SystemUpdate, contentDescription = null, tint = katanaColors.neonPurple, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("Vérifier les mises à jour (v2.8.0)", color = katanaColors.neonPurple)
                }

                if (updateStatusMessage != null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = katanaColors.neonCyan.copy(alpha = 0.12f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(updateStatusMessage, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            IconButton(
                                onClick = onDismissUpdateMessage,
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Filled.Close, contentDescription = "Fermer le message", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }

        // 9. Boutons Enregistrer & Réinitialiser
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        val parsedHeight = heightText.toIntOrNull()?.coerceIn(100, 10000) ?: draft.maxCutHeight
                        val finalSettings = draft.copy(
                            maxCutHeight = parsedHeight,
                            imageQuality = qualityFloat.roundToInt(),
                            sensitivity = sensitivityFloat.roundToInt()
                        )
                        onSaveSettings(finalSettings)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = katanaColors.neonPurple),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("settings_save_button")
                ) {
                    Icon(Icons.Filled.Save, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Enregistrer les paramètres", fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = { showResetConfirm = true },
                    border = BorderStroke(1.dp, katanaColors.danger.copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("settings_reset_button")
                ) {
                    Icon(Icons.Filled.RestartAlt, contentDescription = null, tint = katanaColors.danger)
                    Spacer(Modifier.width(8.dp))
                    Text("Réinitialiser aux valeurs par défaut", color = katanaColors.danger)
                }
            }
        }
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("Réinitialiser les paramètres ?") },
            text = { Text("Toutes les préférences seront restaurées aux valeurs d'usine (2200 px, 90%, JPG, découpe intelligente).") },
            confirmButton = {
                Button(
                    onClick = {
                        showResetConfirm = false
                        onResetSettings()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = katanaColors.danger)
                ) {
                    Text("Réinitialiser")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showResetConfirm = false }) {
                    Text("Annuler")
                }
            }
        )
    }
}

@Composable
private fun SettingBoxCard(
    icon: ImageVector,
    title: String,
    badge: String,
    content: @Composable () -> Unit
) {
    val katanaColors = LocalKatanaColors.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = katanaColors.glassSurface,
        border = BorderStroke(1.dp, katanaColors.borderGlow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(icon, contentDescription = null, tint = katanaColors.neonPurple, modifier = Modifier.size(18.dp))
                    Text(
                        text = title.uppercase(),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = katanaColors.neonPurple
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = katanaColors.neonCyan.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = katanaColors.neonCyan,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                    )
                }
            }
            content()
        }
    }
}
