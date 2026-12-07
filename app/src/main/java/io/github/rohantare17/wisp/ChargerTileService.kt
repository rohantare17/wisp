package io.github.rohantare17.wisp

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile for your main charger. Lit = free. Tap = start / stop monitoring. */
class ChargerTileService : TileService() {

    @Volatile private var listening = false
    private val main = Handler(Looper.getMainLooper())

    override fun onStartListening() {
        listening = true
        render()
        if (!Store.isMonitoring(this) && System.currentTimeMillis() - Store.lastRefresh(this) > 60_000L) {
            val app = applicationContext
            Thread {
                Updater.refreshTracked(app)
                main.post { if (listening) render() }
            }.start()
        }
    }

    override fun onStopListening() {
        listening = false
    }

    override fun onClick() {
        if (Store.isMonitoring(this)) {
            MonitorService.stop(this)
        } else {
            try {
                MonitorService.startMain(this)
            } catch (e: Exception) {
                Store.setWatch(this, emptyList(), null)
                openAppToStart()
            }
        }
        render()
    }

    private fun openAppToStart() {
        val i = Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_START_MONITOR, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 3, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }

    private fun render() {
        val t = qsTile ?: return
        val fav = Store.mainFav(this)
        val s = fav?.let { Store.status(this, it.id) }
        val live = Store.isMonitoring(this)
        val base = when {
            fav == null -> "Open app"
            s == null || s.available < 0 -> if (Store.error(this) != null) "Offline" else "Loading…"
            else -> UiText.short(s)
        }
        val sub = if (live) "$base · live" else base
        val name = fav?.name ?: getString(R.string.charger_name)
        t.icon = Icon.createWithResource(this, R.drawable.ic_ev)
        if (Build.VERSION.SDK_INT >= 29) {
            t.label = name
            t.subtitle = sub
        } else {
            t.label = "$name: $sub"
        }
        t.state = if (s != null && s.available > 0) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.contentDescription = "$name, $sub"
        t.updateTile()
    }
}
