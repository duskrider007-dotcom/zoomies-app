package com.example.zoomies.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.example.zoomies.R

/** Barlow: drawn after road signs and number plates. Licence in assets/licenses. */
val Barlow = FontFamily(
    Font(R.font.barlow_medium, FontWeight.Normal),
    Font(R.font.barlow_medium, FontWeight.Medium),
    Font(R.font.barlow_semibold, FontWeight.SemiBold),
    Font(R.font.barlow_bold, FontWeight.Bold),
    Font(R.font.barlow_bold, FontWeight.ExtraBold),
    Font(R.font.barlow_bold, FontWeight.Black)
)

/**
 * Same-width digits everywhere, so live numbers do not jitter. Line height follows the size,
 * because most texts only set a size.
 */
private fun TextStyle.night() = copy(fontFamily = Barlow, fontFeatureSettings = "tnum", letterSpacing = 0.sp, lineHeight = 1.26.em)

val Typography = Typography().run {
    Typography(
        displayLarge.night(), displayMedium.night(), displaySmall.night(),
        headlineLarge.night(), headlineMedium.night(), headlineSmall.night(),
        titleLarge.night(), titleMedium.night(), titleSmall.night(),
        bodyLarge.night(), bodyMedium.night(), bodySmall.night(),
        labelLarge.night(), labelMedium.night(), labelSmall.night()
    )
}
