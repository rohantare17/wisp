package io.github.rohantare17.wisp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager

/**
 * Live monitoring of the chargers in Store.watch(): checks every minute until stopped.
 * Foreground service (small ongoing notification) + partial wake lock so it keeps
 * running with the screen off. Alerts are sent by Updater/Notifier.
 */
class MonitorService : Service() {

    companion object {
        const val INTERVAL_MS = 60_000L
        private const val ACTION_STOP = "io.github.rohantare17.wisp.STOP"
        private const val ACTION_START_MAIN = "io.github.rohantare17.wisp.START_MAIN"
        private const val CHANNEL = "monitor"
        private const val ONGOING_ID = 2

        /** Start (or poke) monitoring of whatever is in the watch list. Call from a user action. */
        fun start(c: Context) {
            c.startForegroundService(Intent(c, MonitorService::class.java))
            Updater.pushUi(c)
        }

        /** Watch just the main charger and start. */
        fun startMain(c: Context) {
            val main = Store.mainFav(c) ?: return
            Store.setWatch(c, listOf(WatchItem.of(main)), null)
            start(c)
        }

        fun stop(c: Context) {
            Store.setWatch(c, emptyList(), null)
            c.stopService(Intent(c, MonitorService::class.java))
            Notifier.cancel(c)
            Updater.pushUi(c)
        }

        fun stopIntent(c: Context): PendingIntent = PendingIntent.getService(
            c, 11, Intent(c, MonitorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        /** For the widget: start watching the main charger (or check now if already watching). */
        fun startMainIntent(c: Context): PendingIntent = PendingIntent.getForegroundService(
            c, 10, Intent(c, MonitorService::class.java).setAction(ACTION_START_MAIN),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var firstCheck = true

    private val tick = object : Runnable {
        override fun run() {
            if (!Store.isMonitoring(applicationContext)) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }
            Updater.refreshTracked(applicationContext, firstCheck)
            firstCheck = false
            showOngoing()
            handler.removeCallbacks(this)
            handler.postDelayed(this, INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("charger-monitor").also { it.start() }
        handler = Handler(thread.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground() // required promptly after startForegroundService

        if (intent?.action == ACTION_STOP) {
            Store.setWatch(this, emptyList(), null)
            Notifier.cancel(this)
        }
        if (intent?.action == ACTION_START_MAIN && !Store.isMonitoring(this)) {
            Store.mainFav(this)?.let { Store.setWatch(this, listOf(WatchItem.of(it)), null) }
        }
        if (!Store.isMonitoring(this)) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            Updater.pushUi(this)
            return START_NOT_STICKY
        }

        if (wakeLock == null) acquireWakeLock()
        firstCheck = true          // alert straight away if something you just asked for is free
        handler.removeCallbacks(tick)
        handler.post(tick)
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        thread.quitSafely()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        Updater.pushUi(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun acquireWakeLock() {
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Wisp:monitor").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun goForeground() {
        val n = buildOngoing()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(ONGOING_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(ONGOING_ID, n)
        }
    }

    private fun showOngoing() {
        if (!Store.isMonitoring(this)) return
        getSystemService(NotificationManager::class.java).notify(ONGOING_ID, buildOngoing())
    }

    private fun buildOngoing(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Monitoring (ongoing)", NotificationManager.IMPORTANCE_LOW)
        )
        val watch = Store.watch(this)
        val free = watch.count { (Store.status(this, it.id)?.available ?: 0) > 0 }
        val title = if (watch.size == 1) "Watching ${watch[0].name}" else "Watching ${watch.size} chargers"
        val text = buildString {
            append(if (watch.size == 1) UiText.short(Store.status(this@MonitorService, watch[0].id)) else "$free free")
            append(" · last refreshed ${UiText.time(Store.lastRefresh(this@MonitorService))}")
            if (Store.error(this@MonitorService) != null) append(" · offline, retrying")
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_ev)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_ev), "Stop", stopIntent(this)).build())
            .build()
    }
}

/** Resume monitoring after a restart if it was on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && Store.isMonitoring(context)) {
            try { MonitorService.start(context) } catch (_: Exception) { }
        }
    }
}
