package com.example.zoomies.ui.components

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.location.GpsAvailability
import com.example.zoomies.theme.SwitchbackAlert
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.ui.alive.PillButton
import com.example.zoomies.ui.alive.PillKind
import com.example.zoomies.ui.alive.glass

/**
 * Top banner when trips cannot record a route: Location off, no permission, or no fix while
 * driving. Dismissing hides it until the problem changes.
 *
 * The action and close sit in a right-hand column so the banner is no taller in portrait
 * than the old stacked layout, while both keep a 44 dp touch target.
 */
@Composable
fun GpsWarningBanner(repository: TelemetryRepository, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val availability by repository.gpsTracker.availability.collectAsState()
    val compact = isLandscapeCompact()
    var dismissedFor by remember { mutableStateOf<GpsAvailability?>(null) }

    val content: Triple<String, String, Intent>? = when (availability) {
        GpsAvailability.OK -> null
        GpsAvailability.LOCATION_OFF -> Triple(
            "Location is off",
            "Trips still record fuel and distance, but no route map. Turn Location on before you drive.",
            Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        )
        GpsAvailability.NO_PERMISSION -> Triple(
            "Location not allowed",
            "Zoomies needs location to draw your route. Allow it in the app's permissions.",
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        )
        GpsAvailability.NO_FIX -> Triple(
            "No GPS fix for a minute",
            "If this trip started with the app closed, Android may be blocking location. Set Zoomies' location to \"Allow all the time\".",
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        )
    }

    AnimatedVisibility(
        visible = content != null && dismissedFor != availability,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        val (title, body, intent) = content ?: return@AnimatedVisibility
        Row(
            modifier = Modifier
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .glass(solid = true)
                .padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.LocationOff,
                contentDescription = null,
                tint = SwitchbackAlert,
                modifier = Modifier.size(22.dp).padding(top = 2.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    title,
                    fontSize = 15.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = SwitchbackInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    body,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    color = SwitchbackMuted,
                    maxLines = if (compact) 2 else Int.MAX_VALUE,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                horizontalAlignment = Alignment.End
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable { dismissedFor = availability },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = SwitchbackMuted, modifier = Modifier.size(18.dp))
                }
                PillButton(
                    text = if (availability == GpsAvailability.LOCATION_OFF) "Turn on Location" else "Open settings",
                    onClick = {
                        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    },
                    kind = PillKind.QUIET
                )
            }
        }
    }
}
