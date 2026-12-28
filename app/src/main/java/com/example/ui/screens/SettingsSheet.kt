package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.example.R
import com.example.data.prefs.AppSettings
import com.example.ui.components.ShonenSquadRail
import com.example.ui.theme.ShonenCompanion
import com.example.ui.theme.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsBottomSheet(
    settings: AppSettings,
    onDismiss: () -> Unit,
    onSaveDeviceName: (String) -> Unit,
    onSavePort: (Int) -> Unit,
    onAutoAcceptChange: (Boolean) -> Unit,
    onSoundHapticsChange: (Boolean) -> Unit,
    onPcRotatePortChange: (Boolean) -> Unit,
    onPcIdleTimeoutChange: (Int) -> Unit,
    onChunkSizeMbChange: (Int) -> Unit,
    onParallelStreamsChange: (Int) -> Unit,
    onClipboardValidityChange: (Int) -> Unit,
    onCompanionChange: (ShonenCompanion) -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onFtpIdleTimeoutChange: (Int) -> Unit = {},
    onSaveCustomRelay: (String, String) -> Unit = { _, _ -> },
    onTestCustomRelay: (String, (Boolean, String) -> Unit) -> Unit = { _, _ -> },
    onOpenGuidedRelaySetup: () -> Unit = {},
    onExportBackup: (Uri) -> Unit = {},
    onImportBackup: (Uri) -> Unit = {}
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current
    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) onExportBackup(uri)
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportBackup(uri)
    }
    var nameDraft by remember(settings.deviceName) { mutableStateOf(settings.deviceName) }
    var portDraft by remember(settings.serverPort) { mutableStateOf(settings.serverPort.toString()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding()
                .imePadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold
            )

            OutlinedTextField(
                value = nameDraft,
                onValueChange = { nameDraft = it.take(32) },
                label = { Text(stringResource(R.string.settings_device_name)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_device_name_input")
            )

            OutlinedTextField(
                value = portDraft,
                onValueChange = { portDraft = it.filter { ch -> ch.isDigit() }.take(5) },
                label = { Text(stringResource(R.string.settings_server_port)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_port_input")
            )

            HorizontalDivider()

            SettingsSwitchRow(
                title = "Auto-Rotate PC Bridge Port + PIN",
                subtitle = "Assigns a fresh dynamic port & 6-digit PIN every time you start or disconnect PC Bridge.",
                checked = settings.pcRotatePortOnSession,
                onCheckedChange = onPcRotatePortChange,
                testTag = "settings_pc_rotate_port_switch"
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "PC Bridge Idle Auto-Lock",
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = "Automatically locks and disconnects PC Bridge after inactivity (never interrupts active transfers).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(5 to "5m", 15 to "15m", 30 to "30m", 0 to "Off").forEach { (mins, label) ->
                        FilterChip(
                            selected = settings.pcIdleTimeoutMinutes == mins,
                            onClick = { onPcIdleTimeoutChange(mins) },
                            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("settings_idle_chip_$mins")
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "FTP Server Idle Auto-Stop",
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = "Stops the FTP server after inactivity to save battery (never interrupts active transfers).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(5 to "5m", 15 to "15m", 30 to "30m", 0 to "Off").forEach { (mins, label) ->
                        FilterChip(
                            selected = settings.ftpIdleTimeoutMinutes == mins,
                            onClick = { onFtpIdleTimeoutChange(mins) },
                            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("settings_ftp_idle_chip_$mins")
                        )
                    }
                }
            }

            HorizontalDivider()

            SettingsSwitchRow(
                title = "Haptic Pulses & Sound Chimes",
                subtitle = "Tactile energy pulses and synthesized chimes when transfers start or complete.",
                checked = settings.soundHapticsEnabled,
                onCheckedChange = onSoundHapticsChange,
                testTag = "settings_haptics_switch"
            )

            SettingsSwitchRow(
                title = "Auto-Accept from Trusted Friends",
                subtitle = "Skip the 1-tap Accept popup for friends you have marked as trusted.",
                checked = settings.autoAcceptTrusted,
                onCheckedChange = onAutoAcceptChange,
                testTag = "settings_auto_accept_switch"
            )

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.settings_chunk_size),
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = "Smart Auto balances slice sizes across parallel TCP_NODELAY lanes for maximum finish speed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    0 to "Auto",
                    8 to "8M",
                    16 to "16M",
                    32 to "32M",
                    64 to "64M"
                ).forEach { (sizeMb, label) ->
                    FilterChip(
                        selected = settings.chunkSizeMb == sizeMb,
                        onClick = { onChunkSizeMbChange(sizeMb) },
                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                            .testTag("chunk_size_chip_$sizeMb")
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.settings_parallel_streams),
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = "12 parallel TCP lanes + 4 MB socket buffers + Low-Latency Wi-Fi Lock maximize 5 GHz / Wi-Fi 6 / USB speeds.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    1 to "1",
                    4 to "4",
                    6 to "6",
                    12 to "12 Turbo"
                ).forEach { (lanes, label) ->
                    FilterChip(
                        selected = settings.parallelStreams == lanes,
                        onClick = { onParallelStreamsChange(lanes) },
                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .weight(if (lanes == 12) 1.4f else 0.9f)
                            .heightIn(min = 44.dp)
                            .testTag("parallel_lanes_chip_$lanes")
                    )
                }
            }

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.settings_clipboard_validity),
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = "Unpinned text and image clips auto-clear after this duration. Pinned clips stay saved forever.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    1 to "1h",
                    24 to "24h",
                    168 to "7d",
                    0 to "Forever"
                ).forEach { (hours, label) ->
                    FilterChip(
                        selected = settings.clipboardValidityHours == hours,
                        onClick = { onClipboardValidityChange(hours) },
                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                            .testTag("settings_validity_chip_$hours")
                    )
                }
            }

            HorizontalDivider()

            Text(
                text = "Accent Color",
                style = MaterialTheme.typography.titleSmall
            )
            ShonenSquadRail(
                activeCompanion = settings.activeCompanion,
                onSelectCompanion = onCompanionChange
            )

            HorizontalDivider()

            Text(
                text = stringResource(R.string.settings_theme),
                style = MaterialTheme.typography.titleSmall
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
                        onClick = { onThemeModeChange(mode) },
                        label = { Text(stringResource(labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                            .testTag("theme_chip_${mode.name.lowercase()}")
                    )
                }
            }

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Backup & Restore",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Exports preferences, theme, speed tuning, relay URL, and FTP bookmarks (passwords and upload tokens are excluded for safety).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { exportBackupLauncher.launch("zapfox_backup.json") },
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("settings_export_backup_btn")
                    ) {
                        Text("Export JSON", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FilledTonalButton(
                        onClick = { importBackupLauncher.launch(arrayOf("application/json", "*/*")) },
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("settings_import_backup_btn")
                    ) {
                        Text("Import JSON", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            Button(
                onClick = {
                    onSaveDeviceName(nameDraft)
                    portDraft.toIntOrNull()?.let(onSavePort)
                    onDismiss()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .testTag("settings_save_button"),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text("Save Preferences", fontWeight = FontWeight.Bold)
            }

            Text(
                text = stringResource(R.string.tagline_open_source),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
