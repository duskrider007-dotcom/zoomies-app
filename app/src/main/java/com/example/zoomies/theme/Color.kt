package com.example.zoomies.theme

import androidx.compose.ui.graphics.Color

// =========================================================================
// Night dash palette (Mazda 3 theme)
// =========================================================================

// Backgrounds & Surfaces
val SwitchbackBg = Color(0xFF111315)         // charcoal canvas
val SwitchbackBg2 = Color(0xFF25292D)        // recessed: inputs, tracks, search bars
val SwitchbackChip = Color(0xFF1B1E21)       // card / sheet surface
val SwitchbackLine = Color(0xFF2E3236)       // hairline border/divider (now opaque)

// Brand
val SwitchbackPine = Color(0xFFD0202E)       // PRIMARY, now Mazda red; name kept to avoid churn. Fills: buttons, selected tab, switches, progress, needles
val SwitchbackPineDark = Color(0xFFA3141F)   // pressed / darker red
val SwitchbackOnPine = Color(0xFFF5F6F7)     // text/icons on red fills

// Mountain Ridges
val SwitchbackRidge1 = Color(0xFF2A2E33)     // foreground ridge shade on dark
val SwitchbackRidge2 = Color(0xFF202327)     // background ridge shade on dark

// Accents & Signals
val SwitchbackAccent = Color(0xFFEBC166)     // caution / soft amber (unchanged)
val SwitchbackAccentDark = Color(0xFFCFA43E) // deeper amber pressed
val SwitchbackIce = Color(0xFF7CC4EA)        // sky blue accent
val SwitchbackGun = Color(0xFF8B939C)        // gunmetal, lightened for dark
val SwitchbackSage = Color(0xFF56645C)       // muted sage (no UI usages; darkened for night)
val SwitchbackOk = Color(0xFF4CC38A)         // eco / OK green
val SwitchbackAlert = Color(0xFFF5A623)      // WARNING amber (was red), like a car's amber warning lights
val SwitchbackWarning = Color(0xFFEBC166)    // gold = moderate / heads-up (same as Accent); SwitchbackAlert amber = severe

// Typography & Content
val SwitchbackInk = Color(0xFFF2F3F5)        // primary text
val SwitchbackMuted = Color(0xFF9BA1A7)      // secondary text
val SwitchbackLightText = Color(0xFF80878E)  // tertiary text

// Extra accents
val SpeedCyan = Color(0xFF4FC3F7)            // bright cyan for traces on dark
val EcoGreenGlow = Color(0x334CC38A)         // translucent eco-green tint

// New
val SwitchbackRedBright = Color(0xFFFF4F58)  // red for SMALL text and thin strokes on dark (#D0202E is only ~3.5:1 on charcoal)
val SwitchbackOnAccent = Color(0xFF111315)   // text/icons on amber, yellow, green, blue or gunmetal fills

// =========================================================================
// Backward-Compatibility Aliases
// =========================================================================
val DarkBg = SwitchbackBg
val DarkSurface = SwitchbackChip
val DarkSurfaceVariant = SwitchbackBg2
val DarkCardBorder = SwitchbackLine
val TextPrimary = SwitchbackInk
val TextSecondary = SwitchbackMuted
val TextMuted = SwitchbackLightText
val EcoGreen = SwitchbackOk
val SweetSpotAmber = SwitchbackAccent
val AlertRed = SwitchbackAlert
val DividerColor = SwitchbackLine
val WarningOrange = SwitchbackWarning

// The coach's four signals, on the car screen and on the horizon while driving (DriveSignal).
val SignalUp = Color(0xFF2ECC71)             // take a taller gear
val SignalGood = Color(0xFFF2F3F5)           // good as it is
val SignalDown = Color(0xFFFF8A1F)           // take a lower gear
val SignalDanger = Color(0xFFE5262B)         // hurting the engine, or about to stall
