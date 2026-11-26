package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.LocalKatanaColors

@Composable
fun KatanaHeader(
    isCompact: Boolean,
    isDark: Boolean,
    enableGrouping: Boolean,
    unreadNotifications: Int,
    onLogoClick: () -> Unit,
    onToggleGrouping: () -> Unit,
    onToggleTheme: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenHelp: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val katanaColors = LocalKatanaColors.current

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = katanaColors.glassSurface,
        border = BorderStroke(1.dp, katanaColors.borderGlow),
        shadowElevation = 4.dp
    ) {
        Row(
            modifier = Modifier
                .statusBarsPadding()
                .fillMaxWidth()
                .padding(horizontal = if (isCompact) 10.dp else 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Logo Katana Cutter + Sous-titre sur tablettes
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onLogoClick)
                    .padding(end = 6.dp)
                    .testTag("header_logo_button")
            ) {
                Image(
                    painter = painterResource(id = R.drawable.logo_katana),
                    contentDescription = stringResource(R.string.cd_katana_logo),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.height(if (isCompact) 36.dp else 46.dp)
                )
                if (!isCompact) {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.app_subtitle).uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 1.2.sp
                        ),
                        color = katanaColors.neonPurple.copy(alpha = 0.85f)
                    )
                }
            }

            // Capsule d'outils globaux
            Surface(
                shape = RoundedCornerShape(50),
                color = if (isDark) Color(0x73000000) else Color(0xFFF1F5F9),
                border = BorderStroke(1.dp, katanaColors.borderGlow)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = if (isCompact) 6.dp else 12.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isCompact) 2.dp else 8.dp)
                ) {
                    // Pill Regroupement rapide (ACTIF / OFF)
                    Surface(
                        onClick = onToggleGrouping,
                        shape = RoundedCornerShape(50),
                        color = if (enableGrouping) {
                            katanaColors.neonPurple.copy(alpha = 0.2f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (enableGrouping) katanaColors.neonPurple.copy(alpha = 0.6f)
                            else katanaColors.mutedText.copy(alpha = 0.3f)
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("header_grouping_toggle")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Layers,
                                contentDescription = null,
                                tint = if (enableGrouping) katanaColors.neonPurple else katanaColors.mutedText,
                                modifier = Modifier.size(15.dp)
                            )
                            if (!isCompact) {
                                Text(
                                    text = "Regroupement",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Text(
                                text = if (enableGrouping) "ACTIF" else "OFF",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = if (enableGrouping) katanaColors.neonCyan else katanaColors.mutedText
                            )
                        }
                    }

                    // Thème Clair / Sombre
                    if (!isCompact) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.LightMode,
                                contentDescription = null,
                                tint = katanaColors.warning,
                                modifier = Modifier.size(15.dp)
                            )
                            Switch(
                                checked = isDark,
                                onCheckedChange = { onToggleTheme() },
                                modifier = Modifier
                                    .scale(0.8f)
                                    .testTag("header_theme_switch"),
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = katanaColors.neonPurple
                                )
                            )
                            Icon(
                                imageVector = Icons.Filled.DarkMode,
                                contentDescription = null,
                                tint = katanaColors.neonPurple,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    } else {
                        IconButton(
                            onClick = onToggleTheme,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("header_theme_button")
                        ) {
                            Icon(
                                imageVector = if (isDark) Icons.Filled.DarkMode else Icons.Filled.LightMode,
                                contentDescription = stringResource(R.string.cd_theme_toggle),
                                tint = if (isDark) katanaColors.neonPurple else katanaColors.warning,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    // Notifications avec badge rouge vif
                    Box(contentAlignment = Alignment.Center) {
                        IconButton(
                            onClick = onOpenNotifications,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("header_notifications_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Notifications,
                                contentDescription = stringResource(R.string.cd_notifications),
                                tint = katanaColors.neonPurple,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        if (unreadNotifications > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 6.dp, end = 6.dp)
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(katanaColors.danger),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (unreadNotifications > 99) "99" else unreadNotifications.toString(),
                                    color = Color.White,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }

                    // Aide (?)
                    IconButton(
                        onClick = onOpenHelp,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("header_help_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                            contentDescription = stringResource(R.string.cd_help),
                            tint = katanaColors.neonCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    // Paramètres (visible directement sur tablette/desktop dans le header)
                    if (!isCompact) {
                        IconButton(
                            onClick = onOpenSettings,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("header_settings_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Settings,
                                contentDescription = stringResource(R.string.cd_settings),
                                tint = katanaColors.neonPurple,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
