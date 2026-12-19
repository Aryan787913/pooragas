package com.pooragas.datacollector

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** Fires when the scheduled time comes, even if the app is closed. */
class RefillAlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        RefillAlert.show(context, intent.getStringExtra("text") ?: "Gas may run out soon. Book your refill now.")
    }
}

/**
 * Refill alert: planned on the PESSIMISTIC estimate (kg minus its uncertainty),
 * so the family books early enough for the refill to arrive in time.
 */
object RefillAlert {
    private const val CHANNEL = "refill"
    private const val REQ = 501
    private const val NOTIF_ID = 1

    private fun ensureChannel(c: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = c.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Refill alerts", NotificationManager.IMPORTANCE_HIGH)
            )
        }
    }

    fun show(c: Context, text: String) {
        ensureChannel(c)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val open = PendingIntent.getActivity(
            c, 0, Intent(c, GasActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("PooraGas: book your refill")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            NotificationManagerCompat.from(c).notify(NOTIF_ID, n)
        } catch (_: SecurityException) {
        }
    }

    fun schedule(c: Context, atMs: Long, text: String) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        am.set(AlarmManager.RTC_WAKEUP, atMs, pending(c, text))   // inexact is fine: a few minutes late is OK
    }

    fun cancel(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        am.cancel(pending(c, ""))
    }

    private fun pending(c: Context, text: String): PendingIntent {
        val i = Intent(c, RefillAlertReceiver::class.java).putExtra("text", text)
        return PendingIntent.getBroadcast(c, REQ, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
