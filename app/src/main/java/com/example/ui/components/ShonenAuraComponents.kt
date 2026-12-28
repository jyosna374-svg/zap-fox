package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.HeroEnergyState
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.ShonenCompanion
import com.example.util.FormatUtils
import java.util.Locale

/**
 * Clean flat 4-swatch accent color selector (replaces anime companion avatars).
 */
@Composable
fun ShonenSquadRail(
    activeCompanion: ShonenCompanion,
    onSelectCompanion: (ShonenCompanion) -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ShonenCompanion.entries.forEach { option ->
            val selected = option == activeCompanion
            val swatchColor = if (isDark) option.darkPrimary else option.lightPrimary
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onSelectCompanion(option) }
                    .semantics {
                        contentDescription = "${option.heroName} accent color (${option.archetypeTitle})" +
                            if (selected) ", selected" else ""
                    }
                    .testTag("companion_chip_${option.id}"),
                shape = RoundedCornerShape(8.dp),
                color = if (selected) {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                } else {
                    MaterialTheme.colorScheme.surface
                },
                border = BorderStroke(
                    width = if (selected) 1.5.dp else 1.dp,
                    color = if (selected) swatchColor else MaterialTheme.colorScheme.outlineVariant
                )
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(swatchColor)
                            .border(
                                width = 1.dp,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f)
                                } else {
                                    Color.Transparent
                                },
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (selected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = if (isDark) option.darkOnPrimary else option.lightOnPrimary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                    Text(
                        text = option.heroName,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Minimal flat status card used if a compact transfer telemetry summary is shown.
 */
@Composable
fun ShonenHeroStage(
    companion: ShonenCompanion,
    energyState: HeroEnergyState,
    liveMBps: Float,
    activeLanes: Int,
    chunkSizeMb: Int,
    subtitleOverride: String? = null,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val isBursting = energyState == HeroEnergyState.CHARGING || energyState == HeroEnergyState.OVERDRIVE
    val isVictory = energyState == HeroEnergyState.VICTORY

    val powerRatio by animateFloatAsState(
        targetValue = when {
            isVictory -> 1f
            liveMBps > 0.05f -> (liveMBps / 125f).coerceIn(0.08f, 1f)
            energyState == HeroEnergyState.SCANNING -> 0.2f
            else -> 0.06f
        },
        animationSpec = tween(durationMillis = 250),
        label = "power_ratio"
    )

    val badgeLabel = when (energyState) {
        HeroEnergyState.IDLE -> "STANDBY"
        HeroEnergyState.SCANNING -> "READY"
        HeroEnergyState.CHARGING -> "TRANSFERRING"
        HeroEnergyState.OVERDRIVE -> "HIGH SPEED"
        HeroEnergyState.VICTORY -> "VERIFIED"
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("shonen_hero_stage"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = null,
                        tint = primary,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatusPill(
                            label = badgeLabel,
                            dotColor = if (isVictory || isBursting) secondary else primary
                        )
                        Text(
                            text = companion.heroName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = subtitleOverride ?: companion.calloutFor(energyState),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (liveMBps > 0.05f) {
                            String.format(
                                Locale.US,
                                "%.1f MB/s (%s)",
                                liveMBps,
                                FormatUtils.formatGbpsFromMBps(liveMBps)
                            )
                        } else if (chunkSizeMb <= 0) {
                            "Auto zero-copy"
                        } else {
                            "$chunkSizeMb MB chunks"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = if (activeLanes > 0) "$activeLanes active lanes" else "Local Wi-Fi",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                KineticEnergyProgressBar(
                    progress = powerRatio,
                    isActive = isBursting,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                )
            }
        }
    }
}

/**
 * Clean flat single-color progress bar with sharp 4.dp corners.
 */
@Composable
fun KineticEnergyProgressBar(
    progress: Float,
    isActive: Boolean,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    secondaryColor: Color = MaterialTheme.colorScheme.secondary
) {
    val clamped = progress.coerceIn(0f, 1f)
    val fillColor = if (isActive) accentColor else secondaryColor.takeIf { clamped >= 1f } ?: accentColor

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        if (clamped > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(clamped)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(4.dp))
                    .background(fillColor)
            )
        }
    }
}
