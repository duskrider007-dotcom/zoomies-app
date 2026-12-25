package com.example.zoomies.ui.components

import androidx.compose.ui.graphics.Color
import com.example.zoomies.data.obd.ConnectionState
import com.example.zoomies.theme.SwitchbackAccentDark
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.theme.SwitchbackIce
import com.example.zoomies.theme.SwitchbackOk

/** How the connection is shown everywhere (home pill, settings, pairing sheet). */
data class ConnectionLook(val label: String, val detail: String, val color: Color, val isLive: Boolean)

fun connectionLook(state: ConnectionState, hasSavedAdapter: Boolean): ConnectionLook = when (state) {
    ConnectionState.CONNECTED ->
        ConnectionLook("Live", "Receiving data from the car", SwitchbackOk, true)
    ConnectionState.CONNECTED_NO_DATA ->
        ConnectionLook("No car data", "Adapter connected, car is off", SwitchbackIce, false)
    ConnectionState.CONNECTING, ConnectionState.INITIALIZING_ELM327 ->
        ConnectionLook("Connecting", "Connecting to the adapter…", SwitchbackAccentDark, false)
    ConnectionState.DISCONNECTED, ConnectionState.ERROR ->
        if (hasSavedAdapter) ConnectionLook("Not connected", "Adapter not connected", SwitchbackMuted, false)
        else ConnectionLook("Pair OBD", "No adapter set up", SwitchbackMuted, false)
}
