package com.example.zoomies.data.power

import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

/**
 * Detects active Android Auto projection using Android's `CarConnection` content provider
 * (`content://androidx.car.app.connection`) and `UiModeManager` car mode.
 *
 * This avoids requiring the full AndroidX Car App Library while using the exact same
 * `ProjectionStateProvider` authority and `CarConnectionState` column that Android Auto publishes.
 */
object AndroidAutoMonitor {

    const val CAR_CONNECTION_AUTHORITY = "androidx.car.app.connection"
    const val CAR_CONNECTION_STATE_COLUMN = "CarConnectionState"
    const val ACTION_CAR_CONNECTION_UPDATED = "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED"

    const val CONNECTION_TYPE_NOT_CONNECTED = 0
    const val CONNECTION_TYPE_NATIVE = 1
    const val CONNECTION_TYPE_PROJECTION = 2

    val CONNECTION_URI: Uri = Uri.Builder()
        .scheme("content")
        .authority(CAR_CONNECTION_AUTHORITY)
        .build()

    /** True when Android Auto projection (or system car mode) is currently active. */
    fun isConnected(context: Context): Boolean {
        if (isCarUiMode(context)) return true
        return queryConnectionType(context) == CONNECTION_TYPE_PROJECTION
    }

    fun isCarUiMode(context: Context): Boolean = runCatching {
        val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        uiMode?.currentModeType == Configuration.UI_MODE_TYPE_CAR
    }.getOrDefault(false)

    fun queryConnectionType(context: Context): Int = runCatching {
        context.contentResolver.query(
            CONNECTION_URI,
            arrayOf(CAR_CONNECTION_STATE_COLUMN),
            null,
            null,
            null
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use CONNECTION_TYPE_NOT_CONNECTED
            val idx = cursor.getColumnIndex(CAR_CONNECTION_STATE_COLUMN)
            if (idx >= 0) cursor.getInt(idx) else CONNECTION_TYPE_NOT_CONNECTED
        } ?: CONNECTION_TYPE_NOT_CONNECTED
    }.getOrDefault(CONNECTION_TYPE_NOT_CONNECTED)

    /**
     * Registers live listeners for Android Auto projection becoming active while the process
     * is running. Returns an [AutoCloseable] to unregister them.
     */
    fun observeConnection(context: Context, onConnected: () -> Unit): AutoCloseable {
        val appContext = context.applicationContext
        val handler = Handler(Looper.getMainLooper())
        var lastConnected = isConnected(appContext)

        fun evaluate() {
            val nowConnected = isConnected(appContext)
            if (nowConnected && !lastConnected) {
                lastConnected = true
                onConnected()
            } else {
                lastConnected = nowConnected
            }
        }

        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                evaluate()
            }
        }
        runCatching {
            appContext.contentResolver.registerContentObserver(CONNECTION_URI, true, observer)
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                evaluate()
            }
        }
        val filter = IntentFilter().apply {
            addAction(ACTION_CAR_CONNECTION_UPDATED)
            addAction(UiModeManager.ACTION_ENTER_CAR_MODE)
            addAction(UiModeManager.ACTION_EXIT_CAR_MODE)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                appContext.registerReceiver(receiver, filter)
            }
        }

        return AutoCloseable {
            runCatching { appContext.contentResolver.unregisterContentObserver(observer) }
            runCatching { appContext.unregisterReceiver(receiver) }
        }
    }
}
