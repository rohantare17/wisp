package io.github.rohantare17.wisp

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.TileService
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Refreshes favourites + monitored chargers, stores status, sends alerts. Call off the main thread. */
object Updater {

    @Synchronized
    fun refreshTracked(ctx: Context, firstCheck: Boolean = false): Boolean {
        val c = ctx.applicationContext
        val favs = Store.favs(c)
        val watch = Store.watch(c)
        val points = (favs.map { Triple(it.id, it.lat, it.lon) } + watch.map { Triple(it.id, it.lat, it.lon) })
            .distinctBy { it.first }
        if (points.isEmpty()) { pushUi(c); return true }

        val prev = points.associate { it.first to Store.status(c, it.first) }
        return try {
            val stations = NdwApi.forPoints(points.map { it.second to it.third }).associateBy { it.id }
            val now = System.currentTimeMillis()
            val upd = HashMap<String, Status>()
            for (p in points) {
                stations[p.first]?.let { s -> upd[p.first] = Status(s.available, s.total, now, s.sourceUpdated) }
            }
            Store.putStatuses(c, upd)
            Store.updateFavDetails(c, stations)
            alerts(c, watch, prev, upd, stations, firstCheck)
            true
        } catch (e: Exception) {
            Store.setError(c, e.message ?: e.javaClass.simpleName)
            false
        } finally {
            pushUi(c)
        }
    }

    private fun alerts(
        c: Context,
        watch: List<WatchItem>,
        prev: Map<String, Status?>,
        upd: Map<String, Status>,
        stations: Map<String, Station>,
        firstCheck: Boolean,
    ) {
        if (watch.isNotEmpty()) {
            val nowFree = watch.filter { (upd[it.id]?.available ?: 0) > 0 }
            val newlyFree = nowFree.filter { firstCheck || (prev[it.id]?.available ?: 0) <= 0 }
            if (newlyFree.isNotEmpty()) {
                // Of the chargers that just became free, point to the cheapest.
                val best = newlyFree.mapNotNull { w ->
                    stations[w.id]?.let { s -> Triple(w, s, Tariffs.lookup(c, s.tariffIds, s.powerKw)) }
                }.minByOrNull { it.third?.effective(it.second.powerKw) ?: Double.MAX_VALUE }
                if (best != null) Notifier.notifyFree(c, best.first.name, best.second, best.third, watch.size > 1)
            }
            if (nowFree.isEmpty()) Notifier.cancel(c)
        } else if (Store.alwaysNotify(c)) {
            val main = Store.mainFav(c) ?: return
            val now = upd[main.id] ?: return
            val before = prev[main.id]?.available ?: -1
            if (before == 0 && now.available > 0) {
                stations[main.id]?.let { s ->
                    Notifier.notifyFree(c, main.name, s, Tariffs.lookup(c, s.tariffIds, s.powerKw), false)
                }
            }
            if (now.available == 0) Notifier.cancel(c)
        }
    }

    fun pushUi(c: Context) {
        ChargerWidget.updateAll(c)
        try {
            TileService.requestListeningState(c, ComponentName(c, ChargerTileService::class.java))
        } catch (_: Exception) { }
    }
}

object UiText {
    private const val STALE_MS = 45 * 60 * 1000L

    fun time(ms: Long): String =
        if (ms == 0L) "never" else DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms))

    fun ago(ms: Long): String {
        if (ms == 0L) return ""
        val min = (System.currentTimeMillis() - ms) / 60_000L
        return when {
            min < 1 -> "just now"
            min < 60 -> "$min min ago"
            min < 24 * 60 -> "${min / 60} h ${min % 60} min ago"
            else -> "${min / (24 * 60)} days ago"
        }
    }

    fun short(s: Status?): String =
        if (s == null || s.available < 0) "No data" else "${s.available}/${s.total} free"

    fun headline(s: Status?): String = when {
        s == null || s.available < 0 -> "No data yet"
        s.available == 1 -> "1 socket free"
        s.available > 1 -> "${s.available} sockets free"
        s.total == 2 -> "Both in use"
        else -> "All in use"
    }

    fun isStale(s: Status?) = s == null || System.currentTimeMillis() - s.fetchedAt > STALE_MS

    fun heroColor(s: Status?): Int = when {
        s == null || s.available < 0 || isStale(s) -> 0xFF2C2E50.toInt()
        s.available > 0 -> 0xFF2CF58C.toInt()
        else -> 0xFF7B4DFF.toInt()
    }

    /** Text colour that reads well on heroColor (dark on lime, white otherwise). */
    fun heroText(s: Status?): Int =
        if (s != null && s.available > 0 && !isStale(s)) 0xFF0E1E14.toInt() else 0xFFFFFFFF.toInt()

    fun money(v: Double): String = String.format(Locale.US, "€%.2f", v)

    fun price(t: Tariff?): String = if (t == null) "Price n/a" else String.format(Locale.US, "€%.2f/kWh", t.perKwh) +
        when { t.yours -> " (your price)"; t.estimate -> " (estimate)"; t.base -> "* base tariff"; else -> "" }

    fun priceShort(t: Tariff?): String = if (t == null) "–" else (if (t.estimate) "≈" else "") + money(t.perKwh) + if (t.base && !t.estimate) "*" else ""

    /** "+ €0.35 start · + €1.00/h" when a tariff has extra fees. */
    fun extras(t: Tariff?): String {
        if (t == null) return ""
        val parts = ArrayList<String>()
        if (t.startFee > 0.005) parts.add("+ ${money(t.startFee)} start")
        if (t.perHour > 0.005) parts.add("+ ${money(t.perHour)}/h")
        return parts.joinToString(" · ")
    }

    fun power(kw: Double): String = if (kw <= 0) "" else "${kw.roundToInt()} kW"

    fun duration(hours: Double): String {
        val mins = (hours * 60).roundToInt()
        return if (mins < 60) "$mins min" else if (mins % 60 == 0) "${mins / 60} h" else "${mins / 60} h ${mins % 60} min"
    }
}
