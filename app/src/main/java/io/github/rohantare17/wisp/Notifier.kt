package io.github.rohantare17.wisp

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build

object Notifier {
    private const val CHANNEL = "availability_v2"
    private const val ID = 1

    fun ensureChannel(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.deleteNotificationChannel("availability") // replaced by v2 with a stronger buzz
        val ch = NotificationChannel(CHANNEL, "Charger available", NotificationManager.IMPORTANCE_HIGH)
        ch.description = "Alerts when a charger you're watching becomes free"
        ch.enableVibration(true)
        ch.vibrationPattern = longArrayOf(0, 180, 90, 180, 90, 450)
        ch.enableLights(true)
        ch.lightColor = 0xFFC6FF3D.toInt()
        nm.createNotificationChannel(ch)
    }

    /**
     * Directions to the exact coordinates. No place name is sent: Google Maps sometimes searched the
     * name ("Garage Grote Kerk") instead and picked a different place with the same name.
     */
    fun navigateIntent(lat: Double, lon: Double, @Suppress("UNUSED_PARAMETER") name: String): Intent {
        val ll = String.format(java.util.Locale.US, "%.6f,%.6f", lat, lon)
        return Intent(Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$ll&travelmode=driving"))
    }

    fun notifyFree(c: Context, name: String, s: Station, t: Tariff?, cheapestOfMany: Boolean) {
        if (Build.VERSION.SDK_INT >= 33 &&
            c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ensureChannel(c)
        val open = PendingIntent.getActivity(
            c, 0, Intent(c, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val nav = PendingIntent.getActivity(
            c, 5, navigateIntent(s.lat, s.lon, name),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val title = if (cheapestOfMany) "⚡ Cheapest free: $name" else "⚡ $name is free"
        val text = "${s.available} of ${s.total} free · ${UiText.price(t)}"
        val icon = Icon.createWithResource(c, R.drawable.ic_ev)
        val n = Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_ev)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(icon, "Navigate", nav).build())
            .addAction(Notification.Action.Builder(icon, "Stop watching", MonitorService.stopIntent(c)).build())
            .setAutoCancel(true)
            .setTimeoutAfter(30 * 60 * 1000L)
            .build()
        c.getSystemService(NotificationManager::class.java).notify(ID, n)
    }

    fun cancel(c: Context) {
        c.getSystemService(NotificationManager::class.java).cancel(ID)
    }
}
