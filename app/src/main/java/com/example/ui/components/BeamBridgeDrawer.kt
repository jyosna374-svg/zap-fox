package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.FolderShared
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.FolderShared
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Badge
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.prefs.AppSettings
import com.example.server.BridgeServerState
import com.example.ui.BeamRoutes
import com.example.ui.theme.ShonenCompanion
import com.example.ui.theme.ThemeMode

@Composable
fun BeamBridgeDrawerContent(
    currentRoute: String,
    settings: AppSettings,
    serverState: BridgeServerState,
    ftpServerRunning: Boolean,
    activeTransferCount: Int,
    onNavigate: (String) -> Unit,
    onSelectCompanion: (ShonenCompanion) -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onOpenTools: () -> Unit,
    onOpenSettings: () -> Unit
) {
    ModalDrawerSheet(
        modifier = Modifier
            .width(312.dp)
            .fillMaxHeight()
            .testTag("zapfox_sidebar_drawer"),
        drawerContainerColor = MaterialTheme.colorScheme.surface,
        drawerShape = RoundedCornerShape(topEnd = 12.dp, bottomEnd = 12.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Minimal ZapFox Identity Header
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(8.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = "ZapFox",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "ZapFox · ${settings.deviceName}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = when {
                                serverState.isPcBridgeActive -> "PC Bridge live · ${serverState.localIp}:${serverState.port}"
                                ftpServerRunning -> "FTP live · ${serverState.localIp}"
                                serverState.isMobileReceiverActive -> "Receiver ready"
                                else -> "Local Wi-Fi · Zero login"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // 2. Core Navigation
            val navItems = listOf(
                Triple(BeamRoutes.ROUTE_LAUNCHPAD, R.string.nav_launchpad, Icons.Rounded.Bolt to Icons.Outlined.Bolt),
                Triple(BeamRoutes.ROUTE_FTP, R.string.ftp_title, Icons.Rounded.FolderShared to Icons.Outlined.FolderShared),
                Triple(BeamRoutes.ROUTE_TRANSFERS, R.string.transfers_title, Icons.Rounded.History to Icons.Outlined.History),
                Triple(BeamRoutes.ROUTE_BRIDGE, R.string.nav_bridge, Icons.Rounded.Computer to Icons.Outlined.Computer),
                Triple(BeamRoutes.ROUTE_CLIPBOARD, R.string.nav_clipboard, Icons.Rounded.ContentPaste to Icons.Outlined.ContentPaste)
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                navItems.forEach { (route, labelRes, icons) ->
                    val selected = currentRoute == route
                    NavigationDrawerItem(
                        label = {
                            Text(
                                text = stringResource(labelRes),
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            )
                        },
                        selected = selected,
                        onClick = { onNavigate(route) },
                        shape = RoundedCornerShape(8.dp),
                        icon = { Icon(if (selected) icons.first else icons.second, contentDescription = null) },
                        badge = {
                            when {
                                route == BeamRoutes.ROUTE_TRANSFERS && activeTransferCount > 0 -> {
                                    Badge { Text(activeTransferCount.toString()) }
                                }
                                route == BeamRoutes.ROUTE_FTP && ftpServerRunning -> {
                                    StatusPill(label = "LIVE", dotColor = MaterialTheme.colorScheme.secondary)
                                }
                                route == BeamRoutes.ROUTE_BRIDGE && serverState.isPcBridgeActive -> {
                                    StatusPill(label = "LIVE", dotColor = MaterialTheme.colorScheme.secondary)
                                }
                            }
                        },
                        colors = NavigationDrawerItemDefaults.colors(
                            selectedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.onSurface,
                            unselectedContainerColor = Color.Transparent
                        ),
                        modifier = Modifier.testTag("drawer_nav_$route")
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 3. Tools & Settings
            DrawerActionRow(
                icon = Icons.Outlined.Build,
                title = "Tools & Add-Ons",
                subtitle = "Vault, Shake-to-Zap, cleanup, invite",
                onClick = onOpenTools,
                testTag = "drawer_open_tools"
            )
            DrawerActionRow(
                icon = Icons.Outlined.Settings,
                title = "Settings",
                subtitle = "Device name, speed lanes, auto-lock",
                onClick = onOpenSettings,
                testTag = "drawer_open_settings"
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 4. Accent Color & Theme Switcher
            Text(
                text = "Accent Color & Theme",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Medium
            )
            ShonenSquadRail(
                activeCompanion = settings.activeCompanion,
                onSelectCompanion = onSelectCompanion
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    ThemeMode.LIGHT to R.string.theme_light,
                    ThemeMode.DARK to R.string.theme_dark,
                    ThemeMode.SYSTEM to R.string.theme_system
                ).forEach { (mode, labelRes) ->
                    FilterChip(
                        selected = settings.themeMode == mode,
                        onClick = { onSelectThemeMode(mode) },
                        shape = RoundedCornerShape(8.dp),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = settings.themeMode == mode,
                            borderColor = MaterialTheme.colorScheme.outlineVariant,
                            selectedBorderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f)
                        ),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            selectedLabelColor = MaterialTheme.colorScheme.onSurface
                        ),
                        label = {
                            Text(
                                text = stringResource(labelRes),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("drawer_theme_${mode.name.lowercase()}")
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun DrawerActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
