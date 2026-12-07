package io.github.rohantare17.wisp

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStreamReader
import java.net.URLEncoder
import java.util.Calendar
import java.util.Locale

/**
 * Official Dutch parking data from RDW (Nationaal Parkeer Register):
 *  1. Garages near a point: RDW open data (Socrata) geo dataset t5pc-eb34 (within_circle).
 *  2. Link to the SPDP 2.0 feed: dataset mz4f-59fw (area -> uuid), else by name via the SPDP index.
 *  3. Per garage: static file (tariffs, capacity) and dynamic file (live free spaces).
 */
object NlParking {
    private const val GEO = "https://opendata.rdw.nl/resource/t5pc-eb34.json"
    private const val LINK = "https://opendata.rdw.nl/resource/mz4f-59fw.json"
    private const val SPDP = "https://npropendata.rdw.nl/parkingdata/v2/"
    private const val INDEX_MAX_AGE = 7L * 24 * 3600 * 1000

    data class Garage(
        val name: String,
        val lat: Double,
        val lon: Double,
        val distanceM: Double,
        val uuid: String?,
        val capacity: Int?,
        val evSpaces: Int?,
        val vacant: Int?,          // live free spaces, if published
        val full: Boolean?,
        val open: Boolean?,
        val liveUpdated: Long?,    // ms
        val costFor: Map<Double, Double?>,  // hours -> cost (null = unknown)
        val tariffText: String?,
    )

    private class IndexEntry(val uuid: String, val dynamicUrl: String?)

    @Volatile private var index: Map<String, IndexEntry>? = null

    private fun norm(s: String) = s.lowercase(Locale.ROOT).replace(Regex("""\(.*?\)"""), " ")
        .replace(Regex("""[^a-z0-9]+"""), " ").trim()

    /** Garages within [radiusM] of a point, with tariffs and live occupancy where available. */
    fun near(ctx: Context?, lat: Double, lon: Double, radiusM: Double, hoursOptions: List<Double>, start: Calendar? = null): List<Garage> {
        val where = String.format(Locale.US, "within_circle(location,%.6f,%.6f,%.0f)", lat, lon, radiusM)
        val url = "$GEO?\$limit=60&\$where=" + URLEncoder.encode(where, "UTF-8")
        val rows = JSONArray(Http.getCached(ctx, url, Http.DAY))
        loadIndex(ctx)
        val jobs = ArrayList<java.util.concurrent.Callable<Garage?>>()
        val seen = HashSet<String>()
        for (i in 0 until rows.length()) {
            val r = rows.optJSONObject(i) ?: continue
            val end = r.optString("enddataarea")
            if (end.isNotBlank() && end < today()) continue
            val loc = r.optJSONObject("location") ?: continue
            val la = loc.optString("latitude").toDoubleOrNull() ?: continue
            val lo = loc.optString("longitude").toDoubleOrNull() ?: continue
            val name = r.optString("areadesc").ifBlank { "Parking garage" }
            if (!seen.add(norm(name))) continue
            val dist = Geo.distanceM(lat, lon, la, lo)
            jobs.add(java.util.concurrent.Callable { garage(ctx, r, name, la, lo, dist, hoursOptions, start) })
        }
        // Up to 8 garages at once instead of one by one.
        val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
        try {
            return pool.invokeAll(jobs).mapNotNull { f -> try { f.get() } catch (_: Exception) { null } }
        } finally {
            pool.shutdown()
        }
    }

    private fun garage(ctx: Context?, r: JSONObject, name: String, la: Double, lo: Double, dist: Double, hoursOptions: List<Double>, start: Calendar?): Garage {
        run {
            val entry = try { link(ctx, r.optString("areamanagerid"), r.optString("areaid"), name) } catch (_: Exception) { null }
            var capacity: Int? = null
            var ev: Int? = null
            var costs: Map<Double, Double?> = hoursOptions.associateWith { null }
            var tariffText: String? = null
            var vacant: Int? = null
            var full: Boolean? = null
            var open: Boolean? = null
            var updated: Long? = null

            if (entry != null) {
                try {
                    // Tariffs and capacity change rarely: cache a week.
                    val st = JSONObject(Http.getCached(ctx, SPDP + "static/" + entry.uuid, 7 * Http.DAY))
                        .optJSONObject("parkingFacilityInformation")
                    if (st != null) {
                        val spec = st.optJSONArray("specifications")?.optJSONObject(0)
                        capacity = spec?.optInt("capacity", -1)?.takeIf { it > 0 }
                        ev = spec?.optInt("chargingPointCapacity", -1)?.takeIf { it > 0 }
                        val tariffs = st.optJSONArray("tariffs")
                        if (tariffs != null) {
                            costs = hoursOptions.associateWith { h -> Tariff.cost(tariffs, h, start) }
                            tariffText = Tariff.describe(tariffs, start)
                        }
                    }
                } catch (_: Exception) { }
                val dyn = entry.dynamicUrl ?: (SPDP + "dynamic/" + entry.uuid)
                try {
                    val d = JSONObject(Http.getText(dyn)).optJSONObject("parkingFacilityDynamicInformation")
                        ?.optJSONObject("facilityActualStatus")
                    if (d != null) {
                        vacant = if (d.has("vacantSpaces")) d.optInt("vacantSpaces") else null
                        full = if (d.has("full")) d.optBoolean("full") else null
                        open = if (d.has("open")) d.optBoolean("open") else null
                        updated = d.optLong("lastUpdated", 0L).takeIf { it > 0 }?.let { it * 1000 }
                        if (capacity == null && d.has("parkingCapacity")) capacity = d.optInt("parkingCapacity")
                    }
                } catch (_: Exception) { }
            }
            return Garage(name, la, lo, dist, entry?.uuid, capacity, ev, vacant, full, open, updated, costs, tariffText)
        }
    }

    /** Download the national garage list ahead of time (call in the background). */
    fun warm(ctx: Context?) { loadIndex(ctx) }

    private fun today(): String {
        val c = Calendar.getInstance()
        return String.format(Locale.US, "%04d%02d%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }

    /** Find the SPDP uuid for an RDW area: official link table first, then by name in the index. */
    private fun link(ctx: Context?, manager: String, area: String, name: String): IndexEntry? {
        val idx = loadIndex(ctx)
        try {
            val q = "$LINK?areamanagerid=" + URLEncoder.encode(manager, "UTF-8") + "&areaid=" + URLEncoder.encode(area, "UTF-8")
            val a = JSONArray(Http.getCached(ctx, q, 30 * Http.DAY))
            for (i in 0 until a.length()) {
                val uuid = a.optJSONObject(i)?.optString("uuid").orEmpty()
                if (uuid.isNotBlank()) {
                    val dyn = idx?.values?.firstOrNull { it.uuid == uuid }?.dynamicUrl
                    return IndexEntry(uuid, dyn)
                }
            }
        } catch (_: Exception) { }
        return idx?.get(norm(name))
    }

    // ---------- SPDP index (name -> uuid), cached for a week ----------

    private fun indexFile(ctx: Context) = File(ctx.applicationContext.filesDir, "spdp_index.tsv")

    @Synchronized
    private fun loadIndex(ctx: Context?): Map<String, IndexEntry>? {
        index?.let { return it }
        if (ctx == null) return null   // live test: no phone storage, use RDW's link table only
        val f = indexFile(ctx)
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > INDEX_MAX_AGE) {
            try { downloadIndex(f) } catch (_: Exception) { }
        }
        if (!f.exists()) return null
        val m = HashMap<String, IndexEntry>()
        f.forEachLine { line ->
            val p = line.split('\t')
            if (p.size >= 3) m.putIfAbsent(p[0], IndexEntry(p[1], p[2].ifBlank { null }))
        }
        index = m
        return m
    }

    private fun downloadIndex(target: File) {
        val tmp = File(target.parentFile, "spdp_index.tmp")
        val conn = Http.open(SPDP)
        try {
            JsonReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { r ->
                tmp.bufferedWriter().use { w ->
                    r.beginObject()
                    while (r.hasNext()) {
                        if (r.nextName() != "ParkingFacilities" || r.peek() != JsonToken.BEGIN_ARRAY) { r.skipValue(); continue }
                        r.beginArray()
                        while (r.hasNext()) {
                            var name = ""; var id = ""; var dyn = ""
                            r.beginObject()
                            while (r.hasNext()) {
                                val k = r.nextName()
                                if (r.peek() == JsonToken.NULL) { r.nextNull(); continue }
                                when (k) {
                                    "name" -> name = r.nextString()
                                    "identifier" -> id = r.nextString()
                                    "dynamicDataUrl" -> dyn = r.nextString()
                                    else -> r.skipValue()
                                }
                            }
                            r.endObject()
                            if (name.isNotBlank() && id.isNotBlank()) w.write("${norm(name)}\t$id\t$dyn\n")
                        }
                        r.endArray()
                    }
                    r.endObject()
                }
            }
            tmp.renameTo(target)
        } finally {
            conn.disconnect()
            tmp.delete()
        }
    }

    // ---------- SPDP tariffs ----------

    object Tariff {
        private val DAYS = arrayOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

        private fun minutes(o: JSONObject?, def: Int): Int =
            if (o == null) def else o.optInt("h") * 60 + o.optInt("m")

        private fun validNow(start: Long, end: Long, now: Long) =
            (start <= 0 || start <= now) && (end <= 0 || end >= now)

        /** Interval rates valid today, from the most recently started tariff that applies right now. */
        private fun currentRates(tariffs: JSONArray, at: Calendar? = null): List<JSONObject> {
            val cal = at ?: Calendar.getInstance()
            val now = cal.timeInMillis / 1000
            val day = DAYS[cal.get(Calendar.DAY_OF_WEEK) - 1]
            val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
            var best: JSONObject? = null
            var bestStart = Long.MIN_VALUE
            for (i in 0 until tariffs.length()) {
                val t = tariffs.optJSONObject(i) ?: continue
                val days = t.optJSONArray("validityDays")
                if (days != null && days.length() > 0 && (0 until days.length()).none { days.optString(it) == day }) continue
                if (!validNow(t.optLong("startOfPeriod", 0), t.optLong("endOfPeriod", 0), now)) continue
                val from = minutes(t.optJSONObject("validityFromTime"), 0)
                val until = minutes(t.optJSONObject("validityUntilTime"), 24 * 60)
                if (nowMin < from || nowMin > until) continue
                val start = t.optLong("startOfPeriod", 0)
                if (start >= bestStart) { best = t; bestStart = start }
            }
            val rates = best?.optJSONArray("intervalRates") ?: return emptyList()
            return (0 until rates.length()).mapNotNull { rates.optJSONObject(it) }
                .filter { validNow(it.optLong("validityStartOfPeriod", 0), it.optLong("validityEndOfPeriod", 0), now) }
        }

        private fun toMin(v: Double, type: String) = if (type.startsWith("Hour", true)) v * 60 else v

        /** Cost of parking [hours] from now, or null if no current tariff is published. */
        fun cost(tariffs: JSONArray, hours: Double, at: Calendar? = null): Double? {
            val rates = currentRates(tariffs, at)
            if (rates.isEmpty()) return null
            // Every rate €0.00 is almost always a placeholder (De Bijenkorf, Amsterdam), not a free garage:
            // say "unknown" rather than "Free".
            if (rates.all { it.optDouble("charge", 0.0) == 0.0 }) return null
            val total = hours * 60
            var cost = 0.0
            var covered = 0.0
            for (r in rates.sortedBy { it.optDouble("durationFrom", 0.0) }) {
                val type = r.optString("durationType", "Minutes")
                val from = toMin(r.optDouble("durationFrom", 0.0), type)
                val untilRaw = r.optDouble("durationUntil", -1.0)
                val until = if (untilRaw < 0) Double.MAX_VALUE else toMin(untilRaw, type)
                val period = toMin(r.optDouble("chargePeriod", 60.0), type).coerceAtLeast(1.0)
                val charge = r.optDouble("charge", 0.0)
                val segStart = maxOf(from, 0.0)
                val segEnd = minOf(until, total)
                if (segEnd <= segStart) continue
                cost += Math.ceil((segEnd - segStart) / period) * charge
                covered = maxOf(covered, segEnd)
            }
            return if (covered + 1 >= total) cost else null
        }

        /** Short human description, e.g. "€1.00 per 22 min". */
        fun describe(tariffs: JSONArray, at: Calendar? = null): String? {
            val all = currentRates(tariffs, at)
            if (all.isNotEmpty() && all.all { it.optDouble("charge", 0.0) == 0.0 }) return "listed as €0.00 (placeholder): price unknown"
            val r = all.lastOrNull() ?: return null
            val type = r.optString("durationType", "Minutes")
            val p = r.optDouble("chargePeriod", 60.0)
            val unit = if (type.startsWith("Hour", true)) "h" else "min"
            val minutes = if (unit == "h") (p * 60).toInt() else p.toInt()
            return String.format(Locale.US, "€%.2f per %s", r.optDouble("charge", 0.0), NlZones.dur(minutes))
        }
    }
}
