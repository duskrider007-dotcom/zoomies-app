package com.example.zoomies.data.fuel.receipts

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.example.zoomies.MainActivity
import com.example.zoomies.data.fuel.FuelFillUp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Low-importance notifications for the Shell receipt import.
 *
 * Only receipts from the last seven days are announced: the first sync imports the whole
 * history, and the owner does not need a burst of notifications about fill-ups from months ago.
 * Two independent ids so a "logged" result and a "needs a look" result are both visible.
 */
object ShellReceiptNotifier {

    const val CHANNEL_ID = "zoomies_receipts_channel"
    const val NOTIFICATION_ID_SAVED = 4201
    const val NOTIFICATION_ID_REVIEW = 4202

    private const val RECENT_MS = 7 * 24 * 3_600_000L

    /** Auto-saved or merged fill-ups; receipts older than a week stay silent. */
    fun notifySaved(context: Context, fillUps: List<FuelFillUp>, nowMs: Long = System.currentTimeMillis()) {
        val recent = fillUps
            .filter { nowMs - it.timestampMs <= RECENT_MS }
            .sortedByDescending { it.timestampMs }
        if (recent.isEmpty()) return

        val title = if (recent.size == 1) {
            "Logged Shell fill-up"
        } else {
            "Logged ${recent.size} Shell fill-ups"
        }
        val text = summary(recent.first()) +
            if (recent.size > 1) " (+${recent.size - 1} more)" else ""

        post(
            context = context,
            notificationId = NOTIFICATION_ID_SAVED,
            title = title,
            text = text,
            extra = MainActivity.EXTRA_OPEN_TRIPS
        )
    }

    /** New review items; receipts older than a week stay silent. */
    fun notifyReview(
        context: Context,
        pending: List<PendingShellReceipt>,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val recent = pending
            .filter { nowMs - it.receipt.pumpTimeMs <= RECENT_MS }
            .sortedByDescending { it.receipt.pumpTimeMs }
        if (recent.isEmpty()) return

        val title = if (recent.size == 1) {
            "Shell receipt needs a look"
        } else {
            "${recent.size} Shell receipts need a look"
        }
        val text = if (recent.size == 1) {
            val receipt = recent.first().receipt
            "${litresText(receipt.litres)} on ${dateText(receipt.pumpTimeMs)} — " +
                "the fuel gauge didn't confirm it"
        } else {
            "Tap to check litres and grade."
        }

        post(
            context = context,
            notificationId = NOTIFICATION_ID_REVIEW,
            title = title,
            text = text,
            extra = MainActivity.EXTRA_OPEN_SHELL_RECEIPTS
        )
    }

    private fun post(context: Context, notificationId: Int, title: String, text: String, extra: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Shell receipts",
            NotificationManager.IMPORTANCE_LOW
        ).apply { description = "Fill-ups imported from your Shell EasyPay receipt emails." }
        manager.createNotificationChannel(channel)

        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(extra, true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_agenda)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        runCatching { manager.notify(notificationId, notification) }
    }

    /** e.g. "30.15 L Regular 87 at $1.779/L · $53.64", with unknown parts left out. */
    private fun summary(fillUp: FuelFillUp): String = buildString {
        append(litresText(fillUp.litres))
        append(' ').append(fillUp.gradeLabel)
        fillUp.pricePerLitre?.let { append(" at $").append(priceText(it)).append("/L") }
        fillUp.totalCostCad?.let { append(" · $").append(decimal(it, 2)) }
    }

    /** "1.779", "1.60": up to three decimals, never fewer than two. */
    private fun priceText(value: Double): String {
        val text = decimal(value, 3).trimEnd('0')
        if (text.endsWith('.')) return text + "00"
        val decimals = text.substringAfter('.').length
        return if (decimals < 2) text + "0" else text
    }

    private fun litresText(litres: Double?): String =
        litres?.let { "${decimal(it, 2)} L" } ?: "Fuel"

    private fun dateText(ms: Long): String =
        SimpleDateFormat("MMM d", Locale.US).format(Date(ms))

    private fun decimal(value: Double, places: Int): String =
        String.format(Locale.US, "%.${places}f", value)
}
