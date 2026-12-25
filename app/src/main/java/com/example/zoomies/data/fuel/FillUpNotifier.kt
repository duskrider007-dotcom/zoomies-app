package com.example.zoomies.data.fuel

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.example.zoomies.MainActivity

/**
 * Low-importance "looks like you filled up" notification. Tapping it opens the app on the Trips
 * screen with the pre-filled fill-up sheet, so the owner still confirms grade/brand/price.
 */
object FillUpNotifier {

    const val CHANNEL_ID = "zoomies_fillup_channel"
    const val NOTIFICATION_ID = 4102

    fun notify(context: Context, suggestion: FillUpSuggestion) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Fill-up suggestions",
            NotificationManager.IMPORTANCE_LOW
        ).apply { description = "Suggests logging a fill-up detected from the fuel gauge." }
        manager.createNotificationChannel(channel)

        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_FILLUP_SUGGESTION, true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val litres = suggestion.estimatedLitres.toInt()
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_agenda)
            .setContentTitle("Looks like you filled up ~$litres L")
            .setContentText("Tap to log it — grade, brand and price still need your confirmation.")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }

    fun cancel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { manager.cancel(NOTIFICATION_ID) }
    }
}
