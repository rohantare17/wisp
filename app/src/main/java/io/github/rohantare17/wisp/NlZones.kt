package io.github.rohantare17.wisp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Calendar
import java.util.Locale

private typealias Part = ZoneMath.Part

/**
 * Municipal paid-parking zones (street parking and parking lots, e.g. Winkelcentrum Woensel)
 * from RDW's National Parking Register open data:
 *   municipality (PDOK reverse geocode) -> zone outlines (nsk3-v9n7) -> zone regulation (qtex-qwd8)
 *   -> paid days/hours + tariff code (ixf8-gtwq) -> tariff parts (534e-5vdg).
 * Everything except "is it paid right now" is cached on the phone.
 */
object NlZones {
    private const val RDW = "https://opendata.rdw.nl/resource/"
    private const val GEOM = RDW + "nsk3-v9n7.json"
    private const val AREA_REG = RDW + "qtex-qwd8.json"
    private const val TIMEFRAME = RDW + "ixf8-gtwq.json"
    private const val FAREPART = RDW + "534e-5vdg.json"

    data class Zone(
        val areaId: String,
        val usage: String,
        val lat: Double,          // centre of the zone
        val lon: Double,
        val distanceM: Double,    // 0 when the destination is inside the zone
        val costFor: Map<Double, Double?>,
        val tariffText: String?,
        val paidNow: Boolean?,
        val paidHoursToday: String?,
        val outline: List<Pair<Double, Double>>,
        val kind: String = "paid",   // paid | disc (blue zone, free with parking disc) | free
        val limitMin: Int = 0,       // blue zone: max minutes with a disc (0 = not published)
        val rules: String? = null,   // e.g. "Parking disc Mon–Sat 09:00–18:00, max 2 h"
        /** The council published overlapping paid hours with different tariffs: the price may be wrong. */
        val conflict: Boolean = false,
        /** The real shape: separate parts and holes (a MULTIPOLYGON). [outline] is all points, for distances. */
        val rings: List<List<Pair<Double, Double>>> = listOf(outline),
        /** One zone can be stored as several separate records in the register; each has its own rings. */
        val records: List<List<List<Pair<Double, Double>>>> = listOf(rings),
        /** The one price to show on a tile: "€1.50/h", "€16.00 per 4 h" (not a €0.20 transaction fee). */
        val headline: String? = null,
    ) {
        fun inside(lat: Double, lon: Double) = records.any { containsAny(it, lat, lon) }
        fun covers(lat: Double, lon: Double) =
            inside(lat, lon) || outline.any { Geo.distanceM(lat, lon, it.first, it.second) < 75 }
    }

    private val PAID_USAGE = setOf("BETAALDP", "PARKEREN", "GARAGEP", "PARKRIDE")
    private val DISC_USAGE = setOf("BLAUWEZ", "BLAUWEZN", "BLAUWZONE", "BLZONE", "BLAUWEZONE")
    private val FREE_USAGE = setOf("TERREINP", "GRATIS", "GRATISP")
    private val PUBLIC_USAGE = PAID_USAGE + DISC_USAGE + FREE_USAGE

    private class Window(val day: Int, val startMin: Int, val endMin: Int, val fareCode: String, val maxMin: Int = 0)

    private val DAYS = mapOf(
        "maandag" to Calendar.MONDAY, "dinsdag" to Calendar.TUESDAY, "woensdag" to Calendar.WEDNESDAY,
        "donderdag" to Calendar.THURSDAY, "vrijdag" to Calendar.FRIDAY, "zaterdag" to Calendar.SATURDAY,
        "zondag" to Calendar.SUNDAY,
        "mon" to Calendar.MONDAY, "tue" to Calendar.TUESDAY, "wed" to Calendar.WEDNESDAY, "thu" to Calendar.THURSDAY,
        "fri" to Calendar.FRIDAY, "sat" to Calendar.SATURDAY, "sun" to Calendar.SUNDAY,
    )

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun now14(): String {
        val c = Calendar.getInstance()
        return String.format(Locale.US, "%04d%02d%02d%02d%02d%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1,
            c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), 0)
    }

    class City(val regs: JSONArray, val tfs: JSONArray, val fps: JSONArray, val stale: Boolean)
    /** True when the last lookup used yesterday's saved copy because the register didn't answer. */
    @Volatile var lastStale = false

    /** One municipality's rules, paid hours and tariffs: three requests, cached a day, last good copy kept. */
    private val memo = java.util.concurrent.ConcurrentHashMap<String, City>()

    /** Cities packed into the app at build time (the build machine downloads them): used when RDW can't be reached. */
    val BUNDLED = linkedMapOf(   // code to rough box (lat0, lat1, lon0, lon1); Amstelveen before Amsterdam
        "362" to doubleArrayOf(52.26, 52.325, 4.80, 4.905), "363" to doubleArrayOf(52.27, 52.43, 4.72, 5.08),
        "772" to doubleArrayOf(51.38, 51.50, 5.36, 5.57), "344" to doubleArrayOf(52.02, 52.15, 4.97, 5.20))

    /** The four RDW downloads for one municipality (geo = zone outlines). */
    fun cityUrls(gm: String): Map<String, String> {
        val day = now14().substring(0, 8)
        fun q(base: String, where: String) = "$base?\$limit=50000&\$where=" + enc(where)
        return mapOf(
            "geo" to "$GEOM?areamanagerid=$gm&\$limit=5000&\$select=areaid,areageometryastext,enddatearea",
            "reg" to q(AREA_REG, "areamanagerid='$gm' AND enddatearearegulation > '${day}000000'"),
            "tf" to q(TIMEFRAME, "areamanagerid='$gm' AND enddatetimeframe > '${day}000000'"),
            "fp" to q(FAREPART, "areamanagerid='$gm' AND enddatefarepart > '$day'"),
        )
    }

    private fun bundled(ctx: Context?, gm: String, kind: String): String? = try {
        ctx?.assets?.open("cities/$gm.$kind.json")?.bufferedReader()?.use { it.readText() }
    } catch (_: Exception) { null }

    /** When the packed copy was made (shown when it's used). */
    fun bundledDate(ctx: Context?): String? = try { ctx?.assets?.open("cities/built.txt")?.bufferedReader()?.use { it.readText().trim() } } catch (_: Exception) { null }
    fun cityTables(ctx: Context?, gm: String): City {
        val day = now14().substring(0, 8)
        memo["$gm:$day"]?.let { return it }
        val u = cityUrls(gm)
        fun get(kind: String): Pair<JSONArray, Boolean> {
            val before = Http.staleCount
            val body = try { Http.getCached(ctx, u.getValue(kind), Http.DAY, "rdw:$kind:$gm", 20_000, staleOkMs = 14 * Http.DAY) } catch (e: Exception) {
                bundled(ctx, gm, kind)?.also { Http.staleCount++ } ?: throw e
            }
            return JSONArray(body) to (Http.staleCount != before)
        }
        val (r, s1) = get("reg")
        val (t, s2) = get("tf")
        val (f, s3) = get("fp")
        if (r.length() >= 50000 || t.length() >= 50000) lastDebug += " · city table truncated"
        return City(r, t, f, s1 || s2 || s3).also { if (!it.stale) memo["$gm:$day"] = it }
    }

    /** Background: have a city ready before you search there (outlines + tables). Best effort. */
    /**
     * Settings → Offline cities: download one municipality now. Returns the number of zones; throws when RDW
     * couldn't be reached (an older saved copy doesn't count as a download).
     */
    fun download(ctx: Context, gm: String, force: Boolean): Int {
        val before = Http.staleCount
        val u = cityUrls(gm)
        val geo = Http.getCached(ctx, u.getValue("geo"), if (force) 60_000L else 7 * Http.DAY)
        for (k in listOf("reg", "tf", "fp")) Http.getCached(ctx, u.getValue(k), if (force) 60_000L else Http.DAY, "rdw:$k:$gm")
        if (Http.staleCount != before) throw java.io.IOException("RDW couldn't be reached")
        memo.keys.removeIf { it.startsWith("$gm:") }
        return JSONArray(geo).length()
    }

    fun hasBundled(ctx: Context?, gm: String) = bundled(ctx, gm, "reg") != null

    fun prefetch(ctx: Context, lat: Double, lon: Double) {
        try {
            val gm = municipality(ctx, lat, lon) ?: return
            Http.getCached(ctx, cityUrls(gm).getValue("geo"), 7 * Http.DAY)
            cityTables(ctx, gm)
        } catch (_: Exception) { }
    }

    /**
     * Every regulated area near a point, as outlines: paid, blue zone, residents' permit, and other special uses.
     * Free-spot finding uses this to rule spots OUT (anything regulated is not "probably free"). Throws when the
     * register can't be read, so callers never call a spot free on missing data.
     */
    fun regulatedRings(ctx: Context?, lat: Double, lon: Double, radiusM: Double): List<Pair<String, List<List<Pair<Double, Double>>>>> {
        val gm = municipality(ctx, lat, lon) ?: throw java.io.IOException("municipality unknown")
        val geoUrl = cityUrls(gm).getValue("geo")
        val geo = JSONArray(try { Http.getCached(ctx, geoUrl, 7 * Http.DAY, geoUrl, 20_000, staleOkMs = 60 * Http.DAY) } catch (e: Exception) { bundled(ctx, gm, "geo") ?: throw e })
        val city = cityTables(ctx, gm)
        val nowS = now14(); val today = nowS.substring(0, 8)
        val usages = HashMap<String, MutableSet<String>>()
        for (i in 0 until city.regs.length()) {
            val r = city.regs.optJSONObject(i) ?: continue
            if (r.optString("enddatearearegulation") <= nowS || r.optString("startdatearearegulation") > nowS) continue
            usages.getOrPut(r.optString("areaid")) { HashSet() }.add(r.optString("usageid"))
        }
        val out = ArrayList<Pair<String, List<List<Pair<Double, Double>>>>>()
        for (i in 0 until geo.length()) {
            val o = geo.optJSONObject(i) ?: continue
            val end = o.optString("enddatearea").replace("-", "").take(8)
            if (end.isNotBlank() && end < today) continue
            val u = usages[o.optString("areaid")] ?: continue
            if (u.all { it in FREE_USAGE }) continue
            val rings = parseRings(o.optString("areageometryastext"))
            if (rings.flatten().size < 3) continue
            if (!containsAny(rings, lat, lon) && edgeDistanceM(rings, lat, lon) > radiusM) continue
            val kind = when {
                u.any { it in PAID_USAGE } -> "paid"
                u.any { it in DISC_USAGE } -> "disc"
                u.any { it.startsWith("VERGUN") } -> "permit"
                else -> "special"
            }
            out.add(kind to rings)
        }
        return out
    }

    /** CBS municipality code for a point, e.g. Eindhoven -> "772" (RDW's area manager id). */
    fun municipality(ctx: Context?, lat: Double, lon: Double): String? {
        val url = String.format(Locale.US,
            "https://api.pdok.nl/bzk/locatieserver/search/v3_1/reverse?lat=%.5f&lon=%.5f&rows=1&fl=gemeentecode", lat, lon)
        val key = String.format(Locale.US, "gm:%.3f,%.3f", lat, lon)
        val body = try { Http.getCached(ctx, url, 30 * Http.DAY, key, 8_000) } catch (e: Exception) {
            // No network to the address service: a packed city whose box holds the point will do.
            return BUNDLED.entries.firstOrNull { (_, b) -> lat in b[0]..b[1] && lon in b[2]..b[3] }?.key ?: throw e
        }
        val docs = JSONObject(body).optJSONObject("response")?.optJSONArray("docs")
        val code = docs?.optJSONObject(0)?.optString("gemeentecode").orEmpty()
        return code.trimStart('0').ifBlank { null }
    }

    /** What the last lookup saw (for the live test report). */
    @Volatile var lastDebug = ""
    /** Tests only: make the official register "not answer", to check that failures are reported honestly. */
    @Volatile var failForTest = false

    /** Why the last official lookup failed (null = it answered). */
    @Volatile var lastError: String? = null
    /** Paid zones near the last lookup that had no usable tariff (left out). */
    @Volatile var lastNoTariff = 0

    /** Where to drive to: the destination itself if it's inside the zone, else the zone's nearest corner. */
    private fun entry(rings: List<List<Pair<Double, Double>>>, lat: Double, lon: Double, inside: Boolean): Pair<Double, Double> =
        if (inside) lat to lon else edgePoint(rings, lat, lon)

    /** Official zones plus your own tips ("customers park free for 2 h"), which are labelled as such. */
    /** Zones plus how the lookup went, as values instead of the shared lastError/lastStale/lastDebug fields. */
    class Result(val zones: List<Zone>, val error: String?, val stale: Boolean, val reached: Boolean)
    private val resultLock = Any()

    /** Like [near], but returns its error, staleness and reachability with the zones (one lookup at a time). */
    fun nearResult(ctx: Context?, lat: Double, lon: Double, radiusM: Double, hours: List<Double>, start: Calendar? = null): Result =
        synchronized(resultLock) {
            lastStale = false
            val z = near(ctx, lat, lon, radiusM, hours, start)
            Result(z, lastError, lastStale, lastDebug.startsWith("municipality"))
        }

    fun near(ctx: Context?, lat: Double, lon: Double, radiusM: Double, hours: List<Double>, start: Calendar? = null): List<Zone> {
        // The register sometimes times out: try twice, and if it still fails SAY so (lastError) instead of
        // pretending there are no paid zones (6 Dec: De Burger at 21:00 came out "no paid zone · free").
        lastError = null
        val official = try { if (failForTest) throw java.io.IOException("simulated outage"); nearOfficial(ctx, lat, lon, radiusM, hours, start) } catch (e: Exception) {
            if (ctx == null) throw e
            try { Thread.sleep(800); if (failForTest) throw java.io.IOException("simulated outage"); nearOfficial(ctx, lat, lon, radiusM, hours, start) } catch (e2: Exception) {
                lastError = e2.message?.take(80) ?: e2.javaClass.simpleName; emptyList()
            }
        }
        val tips = Tips.near(ctx, lat, lon, radiusM).map { Tips.asZone(it, lat, lon, hours, start) }
        return official + tips
    }

    private fun nearOfficial(ctx: Context?, lat: Double, lon: Double, radiusM: Double, hours: List<Double>, start: Calendar? = null): List<Zone> {
        lastDebug = ""
        val gm = municipality(ctx, lat, lon) ?: return emptyList()
        lastDebug = "municipality $gm"

        // 1. Zone outlines for the whole municipality (cached a week), keep those near the destination.
        val geoUrl = cityUrls(gm).getValue("geo")
        val geo = JSONArray(try { Http.getCached(ctx, geoUrl, 7 * Http.DAY, geoUrl, 20_000, staleOkMs = 60 * Http.DAY) } catch (e: Exception) { bundled(ctx, gm, "geo") ?: throw e })
        val today = now14().substring(0, 8)
        class Near(val id: String, val lat: Double, val lon: Double, val dist: Double, val pts: List<Pair<Double, Double>>, val rings: List<List<Pair<Double, Double>>>,
                   val records: List<List<List<Pair<Double, Double>>>> = listOf(rings))
        val near = ArrayList<Near>()
        for (i in 0 until geo.length()) {
            val o = geo.optJSONObject(i) ?: continue
            val end = o.optString("enddatearea").replace("-", "").take(8)
            if (end.isNotBlank() && end < today) continue
            val rings = parseRings(o.optString("areageometryastext"))
            val pts = rings.flatten()
            if (pts.size < 3) continue
            val inside = containsAny(rings, lat, lon)
            val d = if (inside) 0.0 else edgeDistanceM(rings, lat, lon)
            // Navigate to the nearest street of the zone, not its middle (that was a 9 min walk instead of 6).
            val (eLat, eLon) = entry(rings, lat, lon, inside)
            if (d <= radiusM) near.add(Near(o.optString("areaid"), eLat, eLon, d, pts, rings))
        }
        lastDebug = "municipality $gm · ${geo.length()} zone outlines · ${near.size} within ${radiusM.toInt()} m"
        if (near.isEmpty()) return emptyList()
        // Closest first, and enough of them: city centres have dozens of permit-only zones that would
        // otherwise crowd out the public ones (Stratumseind found nothing with the first 40).
        val ids = near.sortedBy { it.dist }.map { it.id }.distinct().take(150)

        // 2. Which regulation applies to each zone (paid parking only; skip permit-only zones).
        // The whole city's tables, cached a day under a stable key (before 6 Dec the key held the current minute,
        // so nothing was ever reused and one failed request meant no data at all).
        val city = cityTables(ctx, gm)
        lastStale = city.stale
        val idSet = ids.toHashSet(); val nowS = now14()
        val regs = JSONArray().apply {
            for (i in 0 until city.regs.length()) {
                val r = city.regs.optJSONObject(i) ?: continue
                if (r.optString("areaid") in idSet && r.optString("enddatearearegulation") > nowS) put(r)
            }
        }
        val regOf = HashMap<String, MutableList<Pair<String, String>>>() // areaid -> [(regulationid, usage)]
        for (i in 0 until regs.length()) {
            val r = regs.optJSONObject(i) ?: continue
            // Only public parking. Skip permit (VERGUNP), shared-car (DEELAUTOP), disabled (GPK/GVVG),
            // carpool, environmental-zone and other special-purpose areas.
            val usage = r.optString("usageid")
            if (usage !in PUBLIC_USAGE) continue
            if (r.optString("startdatearearegulation") > now14()) continue
            regOf.getOrPut(r.optString("areaid")) { mutableListOf() }.add(r.optString("regulationid") to usage)
        }
        val usageCounts = (0 until regs.length()).mapNotNull { regs.optJSONObject(it)?.optString("usageid") }.groupingBy { it }.eachCount()
        lastDebug += " · ${regs.length()} regulations, ${regOf.size} public zones · usage: $usageCounts"
        if (regOf.isEmpty()) return emptyList()

        // 3. Paid days/hours and tariff code per regulation.
        val regSet = regOf.values.flatten().map { it.first }.toHashSet()
        val tfs = JSONArray().apply {
            for (i in 0 until city.tfs.length()) {
                val t = city.tfs.optJSONObject(i) ?: continue
                if (t.optString("regulationid") in regSet && t.optString("enddatetimeframe") > nowS) put(t)
            }
        }
        val windows = HashMap<String, MutableList<Window>>()
        for (i in 0 until tfs.length()) {
            val t = tfs.optJSONObject(i) ?: continue
            if (t.optString("startdatetimeframe") > now14()) continue
            val day = DAYS[t.optString("daytimeframe").lowercase(Locale.ROOT).take(9).trim()]
                ?: DAYS[t.optString("daytimeframe").lowercase(Locale.ROOT).take(3)] ?: continue
            windows.getOrPut(t.optString("regulationid")) { mutableListOf() }.add(
                Window(day, hhmm(t.optString("starttimetimeframe")), hhmm(t.optString("endtimetimeframe")),
                    t.optString("farecalculationcode").takeIf { it != "NULL" }.orEmpty(),
                    t.optString("maxdurationright").toIntOrNull() ?: 0)
            )
        }

        // 4. Tariff parts per code (current ones only).
        val codes = windows.values.flatten().map { it.fareCode }.filter { it.isNotBlank() }.distinct()
        val parts = HashMap<String, MutableList<Part>>()
        if (codes.isNotEmpty()) {
            val inCodes = codes.joinToString(",") { "'" + it.replace("'", "''") + "'" }
            val fps = city.fps   // whole city, filtered by code below
            for (i in 0 until fps.length()) {
                val f = fps.optJSONObject(i) ?: continue
                if (f.optString("startdatefarepart") > today) continue
                parts.getOrPut(f.optString("farecalculationcode")) { mutableListOf() }.add(
                    Part(f.optString("amountfarepart").toDoubleOrNull() ?: continue,
                        f.optString("stepsizefarepart").toIntOrNull()?.coerceAtLeast(1) ?: 1,
                        f.optString("startdurationfarepart").toIntOrNull() ?: 0,
                        f.optString("enddurationfarepart").toIntOrNull() ?: 999999)
                )
            }
        }

        // 5. Build zones: cost for each duration = tariff for the paid minutes within your stay.
        val cal = start ?: Calendar.getInstance()
        val today0 = cal.get(Calendar.DAY_OF_WEEK)
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val out = ArrayList<Zone>()
        lastNoTariff = 0
        val dayNames = listOf("", "Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        fun daysText(ws: List<Window>): String {
            val byTime = ws.groupBy { it.startMin to it.endMin }
            return byTime.entries.joinToString("; ") { (t, list) ->
                val ds = list.map { it.day }.distinct().sortedBy { (it + 5) % 7 }
                val names = if (ds.size >= 6 && ds.map { (it + 5) % 7 }.let { it.max() - it.min() + 1 == it.size })
                    "${dayNames[ds.first()]}–${dayNames[ds.last()]}" else ds.joinToString(", ") { dayNames[it] }
                "$names ${fmt(t.first)}–${fmt(t.second)}"
            }
        }
        // Merge all records of the same zone (before 6 Dec only the first was kept, so a street could be
        // inside the zone in one search and "not in a paid zone" in another).
        val merged = near.groupBy { it.id }.map { (id, ps) ->
            val best = ps.minBy { it.dist }
            Near(id, best.lat, best.lon, best.dist, ps.flatMap { it.pts }, ps.flatMap { it.rings }, ps.map { it.rings })
        }
        for (n in merged) {
            val regsHere = regOf[n.id] ?: continue
            val usages = regsHere.map { it.second }.toSet()
            val kind = when {
                usages.any { it in PAID_USAGE } -> "paid"
                usages.any { it in DISC_USAGE } -> "disc"
                else -> "free"
            }
            val usage = regsHere.firstOrNull { (if (kind == "paid") PAID_USAGE else if (kind == "disc") DISC_USAGE else FREE_USAGE).contains(it.second) }?.second ?: regsHere.first().second
            val relevant = regsHere.filter { (if (kind == "paid") PAID_USAGE else if (kind == "disc") DISC_USAGE else FREE_USAGE).contains(it.second) }
            val w = relevant.flatMap { windows[it.first].orEmpty() }
            val todays = w.filter { it.day == today0 }
            val win = todays.map { ZoneMath.Win(it.startMin, it.endMin, it.fareCode, it.maxMin) }

            when (kind) {
                "disc" -> {
                    val limit = w.map { it.maxMin }.filter { it > 0 }.minOrNull() ?: 0
                    val discNow = todays.any { nowMin in it.startMin until it.endMin }
                    val rules = "Free with a parking disc" + (if (w.isNotEmpty()) " " + daysText(w) else "") +
                        (if (limit > 0) ", max ${dur(limit)}" else ", time limit on the signs (often 1–2 h)")
                    out.add(Zone(
                        areaId = n.id, usage = usage, lat = n.lat, lon = n.lon, distanceM = n.dist,
                        costFor = hours.associateWith { h -> ZoneMath.discCost(win, nowMin, (h * 60).toInt(), limit) },
                        tariffText = if (limit > 0) "Free · disc max ${dur(limit)}" else "Free with disc",
                        paidNow = discNow,
                        paidHoursToday = if (todays.isEmpty()) "no disc needed today" else "disc needed " + todays.joinToString(", ") { "${fmt(it.startMin)}–${fmt(it.endMin)}" },
                        outline = n.pts, rings = n.rings, records = n.records, kind = "disc", limitMin = limit, rules = rules,
                    ))
                }
                "free" -> {
                    val hasPrice = w.any { wi -> parts[wi.fareCode].orEmpty().any { it.amount > 0 } }
                    if (hasPrice) {
                        // A municipal car park with a published tariff: treat like a paid zone below.
                    } else {
                        out.add(Zone(
                            areaId = n.id, usage = usage, lat = n.lat, lon = n.lon, distanceM = n.dist,
                            costFor = hours.associateWith { 0.0 },
                            tariffText = "No tariff published",
                            paidNow = false, paidHoursToday = null, outline = n.pts, rings = n.rings, records = n.records, kind = "free",
                            rules = "Municipal car park with no tariff in the official data: usually free. Check the signs for a disc or time limit.",
                        ))
                        continue
                    }
                }
            }
            if (kind == "disc") continue

            val codes = todays.map { it.fareCode }.ifEmpty { w.map { it.fareCode } }.distinct()
                .filter { c -> parts[c].orEmpty().any { it.amount > 0.0 } }
            if (codes.isEmpty()) { lastNoTariff++; continue }   // paid zone without a usable tariff: counted, not guessed
            val pricedToday = todays.filter { t -> parts[t.fareCode].orEmpty().any { it.amount > 0.0 } }
            val paidNow = pricedToday.any { nowMin in it.startMin until it.endMin }
            val costs = hours.associateWith { h -> ZoneMath.stayCost(win, parts, nowMin, (h * 60).toInt()) }
            // Describe the "short stay" tariff, and mention the day ticket as a maximum.
            val byStep = codes.map { c -> c to parts[c].orEmpty().sortedBy { it.from } }
            val hourly = byStep.minByOrNull { (_, ps) -> ps.minOf { it.step } }
            val daily = byStep.filter { (_, ps) -> ps.size == 1 && ps[0].step >= 240 }.minByOrNull { it.second[0].amount }
            val text = buildString {
                hourly?.let { append(describe(it.second) ?: "") }
                if (daily != null && daily !== hourly) append(" · max ${money(daily.second[0].amount)} per ${dur(daily.second[0].step)}")
            }.ifBlank { null }
            val pricedAll = w.filter { t -> parts[t.fareCode].orEmpty().any { it.amount > 0.0 } }
            // Overlapping windows with different tariffs are often legitimate (an hourly rate next to a day
            // ticket: you pay the cheaper, which stayCost already does). Only flag it when two HOURLY rates
            // for the same time differ by more than 10%: then we can't know which one applies.
            fun hourly(code: String): Double? {
                val ps = parts[code].orEmpty()
                if (ps.size == 1 && ps[0].step >= 240) return null   // day/period ticket, not an hourly rate
                return ZoneMath.tariff(ps.sortedBy { it.from }, 60)
            }
            val conflict = pricedAll.groupBy { it.day }.values.any { ws ->
                ws.any { a -> ws.any { b ->
                    if (a === b || a.fareCode == b.fareCode || a.startMin >= b.endMin || b.startMin >= a.endMin) false
                    else {
                        val ha = hourly(a.fareCode); val hb = hourly(b.fareCode)
                        ha != null && hb != null && Math.abs(ha - hb) > 0.10 * maxOf(ha, hb)
                    }
                } }
            }
            out.add(Zone(
                areaId = n.id, usage = usage, lat = n.lat, lon = n.lon, distanceM = n.dist,
                costFor = costs,
                tariffText = text,
                paidNow = paidNow,
                paidHoursToday = if (pricedToday.isEmpty()) "free all day today"
                    else pricedToday.map { it.startMin to it.endMin }.distinct().sortedBy { it.first }
                        .joinToString(", ") { "paid ${fmt(it.first)}–${fmt(it.second)}" },
                outline = n.pts, rings = n.rings, records = n.records, kind = "paid", conflict = conflict,
                headline = hourly?.second?.let { headline(it) },
                rules = if (pricedAll.isNotEmpty()) "Paid " + daysText(pricedAll.distinctBy { Triple(it.day, it.startMin, it.endMin) }) else null,
            ))
        }
        return out
    }

    private fun tariff(parts: List<Part>, minutes: Int) = ZoneMath.tariff(parts, minutes)

    private fun money(v: Double) = String.format(Locale.US, "€%.2f", v)

    /** Minutes in plain words: "30 min", "1 h", "1 h 30 min", "9 h", "1 day". */
    fun dur(min: Int): String = when {
        min >= 1440 && min % 1440 == 0 -> if (min == 1440) "day" else "${min / 1440} days"
        min < 60 -> "$min min"
        min % 60 == 0 -> "${min / 60} h"
        else -> "${min / 60} h ${min % 60} min"
    }

    /** e.g. "€0.10 first 30 min, €0.60 for 30 min–1 h, then €1.50/h". */
    private fun describe(parts: List<Part>): String? {
        if (parts.isEmpty() || parts.all { it.amount == 0.0 }) return null
        val out = ArrayList<String>()
        for (p in parts.sortedBy { it.from }) {
            val open = p.until >= 999999
            val perHour = p.amount * (60.0 / p.step)
            // A free grace period of a few minutes isn't worth mentioning ("€0.00 first 5 min").
            if (p.amount == 0.0 && p.from == 0 && !open && p.until <= 15) continue
            out.add(when {
                // A block ticket (Amstelveen: €16 per 4 hours) is not an hourly rate.
                open && p.step >= 120 -> "${if (p.from > 0) "then " else ""}${money(p.amount)} per ${dur(p.step)} ticket"
                open && p.from == 0 && p.step <= 60 -> "${money(perHour)}/h"
                open && p.from == 0 -> "${money(p.amount)} per ${dur(p.step)}"
                open -> "then ${money(perHour)}/h"
                p.from == 0 -> "${money(tariff(listOf(p), p.until))} first ${dur(p.until)}"
                else -> "${money(tariff(listOf(p.copyFrom0()), p.until - p.from))} for ${dur(p.from)}–${dur(p.until)}"
            })
        }
        return out.joinToString(", ")
    }

    private fun Part.copyFrom0() = Part(amount, step, 0, until - from)

    /** The main rate: the open-ended part ("then €1.50/h", "€16.00 per 4 h"), not a start fee. */
    private fun headline(parts: List<Part>): String? {
        val open = parts.filter { it.amount > 0 }.maxByOrNull { it.until } ?: return null
        return if (open.step >= 120) "${money(open.amount)}/${dur(open.step)}" else "${money(open.amount * 60.0 / open.step)}/h"
    }

    private fun hhmm(s: String): Int {
        val v = s.filter { it.isDigit() }.toIntOrNull() ?: return 0
        return (v / 100) * 60 + v % 100
    }

    private fun fmt(min: Int) = String.format(Locale.US, "%02d:%02d", (min / 60) % 24, min % 60)

    /** All coordinates from a WKT POLYGON / MULTIPOLYGON as (lat, lon). */
    /**
     * WKT POLYGON / MULTIPOLYGON -> its rings. Before 6 Dec all parts were glued into one shape, which made
     * "is this street inside the zone?" wrong for city centres made of several parts or with holes.
     */
    internal fun parseRings(wkt: String): List<List<Pair<Double, Double>>> {
        val rings = Regex("""\(([^()]+)\)""").findAll(wkt).map { parseWkt(it.groupValues[1]) }.filter { it.size >= 3 }.toList()
        return rings.ifEmpty { listOf(parseWkt(wkt)) }
    }

    /**
     * The closest point ON the zone's edge (not its nearest corner). Long Amstelveen zones have corners
     * hundreds of metres away, across the Beneluxbaan, while their edge runs right past the restaurant.
     */
    internal fun edgePoint(rings: List<List<Pair<Double, Double>>>, lat: Double, lon: Double): Pair<Double, Double> {
        val kx = 111_320.0 * Math.cos(Math.toRadians(lat)); val ky = 110_540.0
        var best = Double.MAX_VALUE; var bp = lat to lon
        for (r in rings) for (i in r.indices) {
            val a = r[i]; val b = r[(i + 1) % r.size]
            val ax = (a.second - lon) * kx; val ay = (a.first - lat) * ky
            val bx = (b.second - lon) * kx; val by = (b.first - lat) * ky
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val px = ax + t * dx; val py = ay + t * dy
            val d = Math.sqrt(px * px + py * py)
            if (d < best) { best = d; bp = (lat + py / ky) to (lon + px / kx) }
        }
        return bp
    }

    /** Metres from a point to the nearest EDGE of a shape (not just its corners: long straight edges matter). */
    internal fun edgeDistanceM(rings: List<List<Pair<Double, Double>>>, lat: Double, lon: Double): Double {
        val kx = 111_320.0 * Math.cos(Math.toRadians(lat)); val ky = 110_540.0
        var best = Double.MAX_VALUE
        for (r in rings) for (i in r.indices) {
            val a = r[i]; val b = r[(i + 1) % r.size]
            val ax = (a.second - lon) * kx; val ay = (a.first - lat) * ky
            val bx = (b.second - lon) * kx; val by = (b.first - lat) * ky
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val px = ax + t * dx; val py = ay + t * dy
            best = minOf(best, Math.sqrt(px * px + py * py))
        }
        return best
    }

    /** Even-odd over all rings: inside a part and not in one of its holes. */
    internal fun containsAny(rings: List<List<Pair<Double, Double>>>, lat: Double, lon: Double): Boolean =
        rings.count { contains(it, lat, lon) } % 2 == 1

    private fun parseWkt(wkt: String): List<Pair<Double, Double>> {
        val nums = Regex("""-?\d+\.\d+""").findAll(wkt).map { it.value.toDouble() }.toList()
        val out = ArrayList<Pair<Double, Double>>(nums.size / 2)
        var i = 0
        while (i + 1 < nums.size) { out.add(nums[i + 1] to nums[i]); i += 2 }
        return out
    }

    internal fun contains(poly: List<Pair<Double, Double>>, lat: Double, lon: Double): Boolean {
        var inside = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val (yi, xi) = poly[i]; val (yj, xj) = poly[j]
            if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi + 1e-12) + xi) inside = !inside
            j = i
        }
        return inside
    }
}
