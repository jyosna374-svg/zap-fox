package com.example.ui.theme

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color
import com.example.R

enum class HeroEnergyState {
    IDLE,
    SCANNING,
    CHARGING,
    OVERDRIVE,
    VICTORY
}

/**
 * Accent color palette options. Enum entry names and IDs are preserved for
 * backward compatibility with stored DataStore preferences.
 */
enum class ShonenCompanion(
    val id: String,
    val heroName: String,
    val archetypeTitle: String,
    val auraStyleName: String,
    @DrawableRes val drawableRes: Int,
    val darkPrimary: Color,
    val darkOnPrimary: Color,
    val darkPrimaryContainer: Color,
    val darkOnPrimaryContainer: Color,
    val darkSecondary: Color,
    val darkTertiary: Color,
    val lightPrimary: Color,
    val lightOnPrimary: Color,
    val lightPrimaryContainer: Color,
    val lightOnPrimaryContainer: Color,
    val lightSecondary: Color,
    val lightTertiary: Color,
    val primaryHex: String,
    val secondaryHex: String,
    val idleCallout: String,
    val scanningCallout: String,
    val chargingCallout: String,
    val overdriveCallout: String,
    val victoryCallout: String
) {
    SHINOBI(
        id = "shinobi",
        heroName = "Slate",
        archetypeTitle = "Cool Slate",
        auraStyleName = "Slate",
        drawableRes = R.drawable.img_hero_shinobi_1797064679105,
        darkPrimary = Color(0xFFCBD5E1),
        darkOnPrimary = Color(0xFF0F172A),
        darkPrimaryContainer = Color(0xFF1E293B),
        darkOnPrimaryContainer = Color(0xFFE2E8F0),
        darkSecondary = Color(0xFF10B981),
        darkTertiary = Color(0xFF94A3B8),
        lightPrimary = Color(0xFF334155),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFF1F5F9),
        lightOnPrimaryContainer = Color(0xFF0F172A),
        lightSecondary = Color(0xFF059669),
        lightTertiary = Color(0xFF64748B),
        primaryHex = "#334155",
        secondaryHex = "#059669",
        idleCallout = "Ready for local Wi-Fi transfer.",
        scanningCallout = "Scanning nearby devices…",
        chargingCallout = "Transferring files over LAN…",
        overdriveCallout = "Streaming at peak local speed.",
        victoryCallout = "Transfer complete and verified."
    ),
    SOUL_BLADE(
        id = "soul_blade",
        heroName = "Indigo",
        archetypeTitle = "Muted Indigo",
        auraStyleName = "Indigo",
        drawableRes = R.drawable.img_hero_soulblade_1797064681723,
        darkPrimary = Color(0xFFA5B4FC),
        darkOnPrimary = Color(0xFF1E1B4B),
        darkPrimaryContainer = Color(0xFF1E1B36),
        darkOnPrimaryContainer = Color(0xFFE0E7FF),
        darkSecondary = Color(0xFF10B981),
        darkTertiary = Color(0xFF94A3B8),
        lightPrimary = Color(0xFF4338CA),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFEEF2FF),
        lightOnPrimaryContainer = Color(0xFF312E81),
        lightSecondary = Color(0xFF059669),
        lightTertiary = Color(0xFF64748B),
        primaryHex = "#4338CA",
        secondaryHex = "#059669",
        idleCallout = "Ready for local Wi-Fi transfer.",
        scanningCallout = "Scanning nearby devices…",
        chargingCallout = "Transferring files over LAN…",
        overdriveCallout = "Streaming at peak local speed.",
        victoryCallout = "Transfer complete and verified."
    ),
    CAPTAIN(
        id = "captain",
        heroName = "Mono",
        archetypeTitle = "Matte Graphite",
        auraStyleName = "Mono",
        drawableRes = R.drawable.img_hero_captain_1797064683493,
        darkPrimary = Color(0xFFFAFAFA),
        darkOnPrimary = Color(0xFF18181B),
        darkPrimaryContainer = Color(0xFF27272A),
        darkOnPrimaryContainer = Color(0xFFFAFAFA),
        darkSecondary = Color(0xFF10B981),
        darkTertiary = Color(0xFFA1A1AA),
        lightPrimary = Color(0xFF18181B),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFF4F4F5),
        lightOnPrimaryContainer = Color(0xFF18181B),
        lightSecondary = Color(0xFF059669),
        lightTertiary = Color(0xFF71717A),
        primaryHex = "#18181B",
        secondaryHex = "#059669",
        idleCallout = "Ready for local Wi-Fi transfer.",
        scanningCallout = "Scanning nearby devices…",
        chargingCallout = "Transferring files over LAN…",
        overdriveCallout = "Streaming at peak local speed.",
        victoryCallout = "Transfer complete and verified."
    ),
    KI_FIGHTER(
        id = "ki_fighter",
        heroName = "Stone",
        archetypeTitle = "Warm Stone",
        auraStyleName = "Stone",
        drawableRes = R.drawable.img_hero_fighter_1797064681455,
        darkPrimary = Color(0xFFD6D3D1),
        darkOnPrimary = Color(0xFF1C1917),
        darkPrimaryContainer = Color(0xFF292524),
        darkOnPrimaryContainer = Color(0xFFF5F5F4),
        darkSecondary = Color(0xFF10B981),
        darkTertiary = Color(0xFFA8A29E),
        lightPrimary = Color(0xFF44403C),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFF5F5F4),
        lightOnPrimaryContainer = Color(0xFF1C1917),
        lightSecondary = Color(0xFF059669),
        lightTertiary = Color(0xFF78716C),
        primaryHex = "#44403C",
        secondaryHex = "#059669",
        idleCallout = "Ready for local Wi-Fi transfer.",
        scanningCallout = "Scanning nearby devices…",
        chargingCallout = "Transferring files over LAN…",
        overdriveCallout = "Streaming at peak local speed.",
        victoryCallout = "Transfer complete and verified."
    );

    fun calloutFor(state: HeroEnergyState): String = when (state) {
        HeroEnergyState.IDLE -> idleCallout
        HeroEnergyState.SCANNING -> scanningCallout
        HeroEnergyState.CHARGING -> chargingCallout
        HeroEnergyState.OVERDRIVE -> overdriveCallout
        HeroEnergyState.VICTORY -> victoryCallout
    }

    companion object {
        fun fromId(id: String?): ShonenCompanion =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) || it.name.equals(id, ignoreCase = true) }
                ?: SHINOBI
    }
}
