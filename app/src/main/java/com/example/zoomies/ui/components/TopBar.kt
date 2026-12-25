package com.example.zoomies.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.obd.AdapterInfo
import com.example.zoomies.data.obd.ConnectionState
import com.example.zoomies.theme.AlertRed
import com.example.zoomies.theme.DarkCardBorder
import com.example.zoomies.theme.DarkSurface
import com.example.zoomies.theme.EcoGreen
import com.example.zoomies.theme.SpeedCyan
import com.example.zoomies.theme.SweetSpotAmber
import com.example.zoomies.theme.TextMuted
import com.example.zoomies.theme.TextPrimary
import com.example.zoomies.theme.TextSecondary

@Composable
fun TopBar(
    connectionState: ConnectionState,
    adapterInfo: AdapterInfo,
    vehicleName: String,
    onReconnectClick: () -> Unit,
    onConnectionBadgeClick: () -> Unit = onReconnectClick,
    modifier: Modifier = Modifier
) {
    val statusColor = when (connectionState) {
        ConnectionState.CONNECTED -> EcoGreen
        ConnectionState.CONNECTED_NO_DATA -> SweetSpotAmber
        ConnectionState.CONNECTING, ConnectionState.INITIALIZING_ELM327 -> SpeedCyan
        ConnectionState.ERROR -> AlertRed
        ConnectionState.DISCONNECTED -> TextMuted
    }

    val statusLabel = when (connectionState) {
        ConnectionState.CONNECTED -> {
            val name = adapterInfo.transportName.replace("Bluetooth", "BT").trim()
            if (name.isNotBlank() && name != "None") "${name.uppercase()} • LIVE" else "LIVE DATA"
        }
        ConnectionState.CONNECTED_NO_DATA -> "NO DATA • ENGINE OFF"
        ConnectionState.CONNECTING -> "CONNECTING..."
        ConnectionState.INITIALIZING_ELM327 -> "INIT..."
        ConnectionState.ERROR -> "CONN ERROR"
        ConnectionState.DISCONNECTED -> "OFFLINE"
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(DarkSurface)
            .statusBarsPadding()
            .border(1.dp, DarkCardBorder)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // App Title & Profile
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(EcoGreen.copy(alpha = 0.15f))
                    .border(1.dp, EcoGreen, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Speed,
                    contentDescription = null,
                    tint = EcoGreen,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column {
                Text(
                    text = "ZOOMIES",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Black,
                    color = TextPrimary,
                    letterSpacing = 1.sp
                )
                Text(
                    text = vehicleName,
                    fontSize = 10.sp,
                    color = SpeedCyan,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // Connection Pill & Telemetry Stats
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(statusColor.copy(alpha = 0.12f))
                    .border(1.dp, statusColor.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
                    .clickable { onConnectionBadgeClick() }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Text(
                        text = statusLabel,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = statusColor
                    )
                }
            }

            if (connectionState == ConnectionState.CONNECTED || connectionState == ConnectionState.CONNECTED_NO_DATA) {
                Text(
                    text = "${adapterInfo.voltage} • ${adapterInfo.pingLatencyMs}ms",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextSecondary
                )
            }

            IconButton(
                onClick = onReconnectClick,
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Sync,
                    contentDescription = "Reconnect",
                    tint = TextSecondary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
