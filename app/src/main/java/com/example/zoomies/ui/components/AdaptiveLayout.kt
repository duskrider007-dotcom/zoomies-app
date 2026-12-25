package com.example.zoomies.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.ui.alive.GlassIconButton
import com.example.zoomies.ui.alive.focusIn

/**
 * True on a phone held sideways: wider than tall and short on the height axis.
 *
 * Pure overload so the threshold can be unit-tested; the composable one reads
 * [LocalConfiguration], which Compose updates on rotation even when the activity
 * handles the config change itself.
 */
fun isLandscapeCompact(widthDp: Int, heightDp: Int): Boolean =
    widthDp > heightDp && heightDp < 600

/** True on a phone held sideways (see the pure overload). */
@Composable
fun isLandscapeCompact(): Boolean {
    val configuration = LocalConfiguration.current
    return isLandscapeCompact(configuration.screenWidthDp, configuration.screenHeightDp)
}

/**
 * Left/right safe-area padding. In landscape the navigation bar and the camera cutout sit
 * on the sides, so screen content must not run underneath them. In portrait these insets
 * are normally zero, so the look is unchanged.
 */
@Composable
fun Modifier.horizontalSafeArea(): Modifier =
    windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))

/** Full safe-area padding for modal surfaces (status bar, cutout, side nav bar, gesture bar). */
@Composable
fun Modifier.allSafeArea(): Modifier =
    windowInsetsPadding(WindowInsets.safeDrawing)

/**
 * The top of every page: one big title that comes into focus, an optional line under it, and
 * glass buttons for the few things that belong to the whole page.
 */
@Composable
fun SwitchbackHeader(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    compact: Boolean = isLandscapeCompact(),
    titleSize: TextUnit = 34.sp,
    subtitle: String? = null,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = if (onBack != null) 10.dp else 18.dp,
                end = 14.dp,
                top = if (compact) 4.dp else 10.dp,
                bottom = if (compact) 4.dp else 8.dp
            ),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) RoundBackButton(onClick = onBack)
        Column(Modifier.weight(1f).focusIn(title)) {
            Text(
                text = title,
                fontSize = if (compact) 24.sp else titleSize,
                lineHeight = if (compact) 28.sp else titleSize * 1.12f,
                fontWeight = FontWeight.Bold,
                color = SwitchbackInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    color = SwitchbackMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        trailing()
    }
}

/** Glass back button. [size] is kept for old call sites and ignored. */
@Composable
fun RoundBackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 48.dp
) {
    GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick, modifier)
}

/** Glass header action. Without an [onClick] it is just an icon. */
@Composable
fun RoundHeaderIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    compact: Boolean = isLandscapeCompact(),
    onClick: (() -> Unit)? = null
) {
    if (onClick != null) {
        GlassIconButton(icon, contentDescription, onClick, modifier)
    } else {
        Box(modifier = modifier.size(48.dp), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription, tint = SwitchbackInk, modifier = Modifier.size(22.dp))
        }
    }
}
