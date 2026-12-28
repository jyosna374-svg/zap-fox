package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoDelete
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.prefs.AppSettings
import com.example.util.FormatUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsSheet(
    settings: AppSettings,
    cacheReclaimableBytes: Long = 0L,
    sharedLinksCount: Int = 0,
    onDismiss: () -> Unit,
    onOpenSharedLinks: () -> Unit = {},
    onToggleAutoCleanup: (Boolean) -> Unit = {},
    onCleanCacheNow: () -> Unit = {},
    onToggleSoundHaptics: (Boolean) -> Unit,
    onInviteFriendApk: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp)
                .navigationBarsPadding()
                .imePadding()
                .testTag("zapfox_tools_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "ZapFox Tools",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Privacy controls, cleanup tools, and offline sharing utilities.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            ToolActionCard(
                icon = Icons.Outlined.Link,
                title = "My Shared Links ($sharedLinksCount)",
                subtitle = "View live expiry countdowns, show QR codes, or remotely delete hosted links",
                onClick = {
                    onDismiss()
                    onOpenSharedLinks()
                },
                testTag = "tools_open_shared_links"
            )

            ToolActionCard(
                icon = Icons.Outlined.Share,
                title = "Invite Friend Offline (APK)",
                subtitle = "Share ZapFox.apk directly to a friend's phone with zero internet",
                onClick = {
                    onDismiss()
                    onInviteFriendApk()
                },
                testTag = "tools_invite_friend_apk"
            )

            HorizontalDivider()

            ToolToggleCard(
                icon = Icons.Outlined.AutoDelete,
                title = "Auto-Cleanup Temp Cache",
                subtitle = "Silently removes old staged ZIPs, cached APKs, orphaned partials, and expired clips",
                checked = settings.autoCleanupEnabled,
                onCheckedChange = onToggleAutoCleanup,
                testTag = "tools_toggle_auto_cleanup"
            )

            val cleanSubtitle = if (cacheReclaimableBytes > 0L) {
                "${FormatUtils.formatBytes(cacheReclaimableBytes)} of temporary files ready to free"
            } else {
                "Temp cache is clean — paused transfers stay protected"
            }
            ToolActionCard(
                icon = Icons.Outlined.CleaningServices,
                title = "Clean Temp Cache Now",
                subtitle = cleanSubtitle,
                onClick = onCleanCacheNow,
                testTag = "tools_clean_cache_now"
            )

            HorizontalDivider()

            ToolToggleCard(
                icon = Icons.Outlined.GraphicEq,
                title = "Haptics & Sound Chimes",
                subtitle = "Tactile pulses and chimes when zaps start or complete",
                checked = settings.soundHapticsEnabled,
                onCheckedChange = onToggleSoundHaptics,
                testTag = "tools_toggle_haptics"
            )

            HorizontalDivider()

            ToolActionCard(
                icon = Icons.Outlined.Settings,
                title = "Advanced Settings & Ultra-Turbo",
                subtitle = "Device name, port, 12-lane speed, and PC Auto-Lock",
                onClick = {
                    onDismiss()
                    onOpenSettings()
                },
                testTag = "tools_open_settings"
            )

            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun ToolActionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = MaterialTheme.shapes.medium,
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
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ToolToggleCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = Modifier.testTag(testTag)
            )
        }
    }
}
