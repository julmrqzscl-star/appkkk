package com.bitsaje.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Paleta Purgatorium Chiaroscuro: Obsidiana abisal, concreto ahumado y placas alabastro retroiluminadas
val ObsidianVoid = Color(0xFF030304)
val ObsidianMarble = Color(0xFF0B0C0E)
val ObsidianSurface = Color(0xFF111317)
val ObsidianElevated = Color(0xFF191C22)

val AlabasterPrimary = Color(0xFFF5F4F0)
val AlabasterBright = Color(0xFFFFFFFF)
val PlatinumSilver = Color(0xFFD4D4D8)
val SilverHairline = Color(0x26FFFFFF)
val SilverStrongHairline = Color(0x66FFFFFF)

val SpotlightGlow = Color(0xFFE4E4E7)
val SpotlightSoft = Color(0x1FFFFFFF)

val IvoryText = Color(0xFFF5F4F0)
val AshMuted = Color(0xFF9498A1)

val EmeraldSuccess = Color(0xFF22C55E)
val EmeraldSoft = Color(0x2622C55E)
val CrimsonError = Color(0xFFEF4444)
val CrimsonSoft = Color(0x26EF4444)
val AmberPending = Color(0xFFE4E4E7)
val AmberSoft = Color(0x1FE4E4E7)

private val BitsajeDarkColorScheme = darkColorScheme(
    primary = AlabasterPrimary,
    onPrimary = ObsidianVoid,
    primaryContainer = ObsidianElevated,
    onPrimaryContainer = AlabasterBright,
    secondary = PlatinumSilver,
    onSecondary = ObsidianVoid,
    background = ObsidianVoid,
    onBackground = IvoryText,
    surface = ObsidianMarble,
    onSurface = IvoryText,
    surfaceVariant = ObsidianSurface,
    onSurfaceVariant = AshMuted,
    outline = SilverHairline,
    error = CrimsonError,
    onError = AlabasterBright
)

@Composable
fun BitsajeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = BitsajeDarkColorScheme,
        content = content
    )
}
