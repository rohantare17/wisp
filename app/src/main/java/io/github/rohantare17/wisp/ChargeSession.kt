package io.github.rohantare17.wisp

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.util.Locale
import kotlin.math.min

/**
 * A live charging session: you plugged in at a charger with X% battery and want Y%.
 * The app estimates progress and the finish time from the charger's power and your car,
 * shows it on Home and in a notification, and alerts you when it should be done.
 */
object ChargeSession {
    data class Session(
        val name: String,
        val lat: Double,
        val lon: Double,
        val powerKw: Double,
        val fast: Boolean,
        val perKwh: Double,
        val startFee: Double,
        val perHour: Double,
        val start: Long,
        val startPct: Double,
        val targetPct: Double,
        val usableKwh: Double,
        val acKw: Double,
        val dcKw: Double,
        val whPerKm: Double,
    ) {
        /** Battery percentage points added per hour (rough: AC flat; DC fast to 80% then slower). */
        private fun ratePctPerHour(pct: Double): Double {
            val kw = if (fast) {
                val base = min(powerKw, dcKw) * 0.65
                if (pct < 80) base else base * 0.35
            } else min(if (powerKw > 0) powerKw else 11.0, acKw)
            return kw * 0.90 / usableKwh * 100.0    // ~10% charging losses
        }

        /** Hours needed to go from [from]% to [to]%. */
        fun hoursBetween(from: Double, to: Double): Double {
            var p = from; var h = 0.0
            while (p < to) {
                val step = min(1.0, to - p)
                h += step / ratePctPerHour(p)
                p += step
            }
            return h
        }

        val eta: Long get() = start + (hoursBetween(startPct, targetPct) * 3_600_000).toLong()

        fun pctAt(t: Long): Double {
            var p = startPct
            var remaining = (t - start) / 3_600_000.0
            while (p < targetPct && remaining > 0) {
                val step = min(1.0, targetPct - p)
                val need = step / ratePctPerHour(p)
                if (need > remaining) { p += step * remaining / need; remaining = 0.0 } else { p += step; remaining -= need }
            }
            return p
        }

        /** kWh drawn from the charger so far (incl. losses). */
        fun kwhAt(t: Long): Double = (pctAt(t) - startPct) / 100.0 * usableKwh / 0.90

        fun costAt(t: Long): Double {
            val h = (min(t, eta) - start) / 3_600_000.0
            return kwhAt(t) * perKwh + startFee + perHour * h
        }

        fun toJson(): JSONObject = JSONObject().put("name", name).put("lat", lat).put("lon", lon)
            .put("power", powerKw).put("fast", fast).put("perKwh", perKwh).put("start_fee", startFee)
            .put("perHour", perHour).put("start", start).put("startPct", startPct).put("targetPct", targetPct)
            .put("usable", usableKwh).put("ac", acKw).put("dc", dcKw).put("wh", whPerKm)

        companion object {
            fun from(o: JSONObject) = Session(
                o.optString("name"), o.optDouble("lat"), o.optDouble("lon"), o.optDouble("power", 11.0),
                o.optBoolean("fast"), o.optDouble("perKwh", 0.0), o.optDouble("start_fee", 0.0),
                o.optDouble("perHour", 0.0), o.optLong("start"), o.optDouble("startPct"), o.optDouble("targetPct"),
                o.optDouble("usable", 78.0), o.optDouble("ac", 11.0), o.optDouble("dc", 150.0), o.optDouble("wh", 180.0)
            )
        }
    }

    /** Charging time estimate for a car at a charger (used in Find / Home / Cost). */
    fun estimateHours(car: Car, powerKw: Double, fast: Boolean, from: Double, to: Double): Double =
        Session("", 0.0, 0.0, powerKw, fast, 0.0, 0.0, 0.0, 0L, from, to, car.usableKwh, car.acKw, car.dcKw, car.whPerKm)
            .hoursBetween(from, to)

    private const val CH = "session"
    private const val ONGOING_ID = 3
    private const val DONE_ID = 4

    fun get(c: Context): Session? =
        Store.prefs(c).getString("session", null)?.let { try { Session.from(JSONObject(it)) } catch (_: Exception) { null } }

    fun start(c: Context, s: Session) {
        Store.prefs(c).edit().putString("session", s.toJson().toString()).apply()
        showOngoing(c, s)
        scheduleDone(c, s)
    }

    /** Ends the session; returns it so the caller can log the charge. */
    fun stop(c: Context): Session? {
        val s = get(c)
        Store.prefs(c).edit().remove("session").apply()
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.cancel(ONGOING_ID)
        c.getSystemService(AlarmManager::class.java).cancel(donePending(c))
        return s
    }

    private fun channel(c: Context) {
        c.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CH, "Charging session", NotificationManager.IMPORTANCE_LOW)
        )
    }

    fun showOngoing(c: Context, s: Session) {
        channel(c)
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val now = System.currentTimeMillis()
        val pct = s.pctAt(now)
        val n = Notification.Builder(c, CH)
            .setSmallIcon(R.drawable.ic_ev)
            .setContentTitle(String.format(Locale.US, "⚡ Charging at %s · %.0f%% → %.0f%%", s.name, pct, s.targetPct))
            .setContentText("Done around ${UiText.time(s.eta)}")
            .setSubText("estimate")
            .setProgress(100, pct.toInt(), false)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setWhen(s.eta)
            .setShowWhen(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
        c.getSystemService(NotificationManager::class.java).notify(ONGOING_ID, n)
    }

    private fun donePending(c: Context) = PendingIntent.getBroadcast(
        c, 21, Intent(c, SessionDoneReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun scheduleDone(c: Context, s: Session) {
        c.getSystemService(AlarmManager::class.java)
            .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, s.eta, donePending(c))
    }

    fun notifyDone(c: Context) {
        val s = get(c) ?: return
        Notifier.ensureChannel(c)
        c.getSystemService(NotificationManager::class.java).cancel(ONGOING_ID)
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(c, "availability_v2")
            .setSmallIcon(R.drawable.ic_ev)
            .setContentTitle(String.format(Locale.US, "✅ Charging should be done: about %.0f%%", s.targetPct))
            .setContentText("At ${s.name}. Move your car to avoid idle fees, then tap Stop & log in the app.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        c.getSystemService(NotificationManager::class.java).notify(DONE_ID, n)
    }
}

class SessionDoneReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ChargeSession.notifyDone(context)
    }
}
