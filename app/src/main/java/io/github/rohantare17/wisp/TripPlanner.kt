package io.github.rohantare17.wisp

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/**
 * Plans fast-charging stops along a route: where, how long, roughly what it costs, and food nearby.
 * Netherlands: NDW chargers with prices. Abroad: OpenStreetMap charging stations (no prices).
 */
object TripPlanner {
    data class Stop(
        val km: Double,              // from the start
        val name: String,
        val operator: String?,
        val lat: Double, val lon: Double,
        val powerKw: Double,
        val tariff: Tariff?,
        val arrivePct: Double,
        val chargeToPct: Double,
        val chargeH: Double,
        val cost: Double?,
        val etaH: Double,            // hours after departure
        val food: List<Poi>,
        val offRouteKm: Double,
    )

    data class Plan(val stops: List<Stop>, val totalKm: Double, val driveH: Double, val chargeH: Double, val cost: Double?,
                    val arrivePct: Double, val unplannedAtKm: Double? = null)

    const val ARRIVE_STOP_PCT = 15.0   // arrive at a charger with ~15%
    const val CHARGE_TO_PCT = 80.0     // fast charging slows down a lot above 80%

    /**
     * Pure: where stops are needed. [kmPerPct] = km driven per 1% battery. Returns km positions.
     * A stop is placed a little before the battery would reach [ARRIVE_STOP_PCT], so there's room to find a charger.
     */
    fun stopPositions(totalKm: Double, kmPerPct: Double, startPct: Double, reservePct: Double): List<Double> {
        val out = ArrayList<Double>()
        var pos = 0.0
        var pct = startPct
        while (out.size < 15) {
            if (pos + (pct - reservePct) * kmPerPct >= totalKm) break
            val leg = (pct - ARRIVE_STOP_PCT) * kmPerPct * 0.92
            if (leg <= 5) break
            pos += leg
            out.add(pos)
            pct = CHARGE_TO_PCT
        }
        return out
    }

    private val FAST_BRANDS = listOf("ionity", "fastned", "tesla", "allego", "enbw", "shell recharge", "electra", "totalenergies",
        "aral pulse", "smatrics", "ewe go", "e.on drive", "atlante", "zunder", "powerdot", "be charge", "free to x", "maingau", "vattenfall")

    private class Cand(val name: String, val operator: String?, val lat: Double, val lon: Double, val kw: Double, val tariff: Tariff?, val dist: Double)

    private fun candidates(ctx: Context, lat: Double, lon: Double): List<Cand> {
        val nl = lat in 50.7..53.6 && lon in 3.2..7.3
        if (nl) {
            val list = try { NdwApi.around(lat, lon, 8000.0) } catch (e: Exception) { emptyList() }
            val fast = list.filter { it.fast && it.powerKw >= 50 }
            if (fast.isNotEmpty()) return fast.map {
                Cand(it.address, it.operator, it.lat, it.lon, it.powerKw, Tariffs.lookup(ctx, it.tariffIds, it.powerKw), Geo.distanceM(lat, lon, it.lat, it.lon))
            }
        }
        val q = String.format(Locale.US, "[out:json][timeout:25];nwr[\"amenity\"=\"charging_station\"](around:8000,%.5f,%.5f);out center tags 80;", lat, lon)
        val key = String.format(Locale.US, "chg:%.2f,%.2f", lat, lon)
        val els = try { JSONObject(Overpass.get(ctx, q, 7 * Http.DAY, key)).optJSONArray("elements") } catch (e: Exception) { null } ?: return emptyList()
        val out = ArrayList<Cand>()
        for (i in 0 until els.length()) {
            val e = els.optJSONObject(i) ?: continue
            val t = e.optJSONObject("tags") ?: continue
            if (t.optString("access").let { it == "private" || it == "customers" && t.optString("operator").contains("tesla", true) }) continue
            var kw = 0.0
            t.keys().forEach { k ->
                if (k.endsWith(":output") || k == "charging_station:output" || k == "maxpower") {
                    Regex("""(\d+(?:\.\d+)?)\s*(kw|kW|KW)?""").find(t.optString(k))?.groupValues?.get(1)?.toDoubleOrNull()?.let { v -> kw = maxOf(kw, if (v > 1000) v / 1000 else v) }
                }
            }
            val label = (t.optString("operator") + " " + t.optString("brand") + " " + t.optString("name")).lowercase(Locale.ROOT)
            if (kw == 0.0 && (t.has("socket:type2_combo") || FAST_BRANDS.any { label.contains(it) })) kw = if (label.contains("ionity") || label.contains("fastned")) 300.0 else 100.0
            if (kw < 50) continue
            val la = if (e.has("lat")) e.optDouble("lat") else e.optJSONObject("center")?.optDouble("lat") ?: continue
            val lo = if (e.has("lon")) e.optDouble("lon") else e.optJSONObject("center")?.optDouble("lon") ?: continue
            val name = t.optString("name").ifBlank { t.optString("operator").ifBlank { t.optString("brand").ifBlank { "Fast charger" } } }
            out.add(Cand(name, t.optString("operator").ifBlank { null }, la, lo, kw, null, Geo.distanceM(lat, lon, la, lo)))
        }
        return out
    }

    /** Best charger near a route point: fast, close to the route, cheap when the price is known. */
    private fun pick(cands: List<Cand>): Cand? = cands.minByOrNull { c ->
        val price = c.tariff?.effective(c.kw) ?: 0.60
        val speed = when { c.kw >= 150 -> 0.0; c.kw >= 100 -> 0.06; else -> 0.15 }
        price + speed + c.dist / 1000.0 * 0.02
    }

    fun plan(ctx: Context, car: Car, route: Route, startPct: Double, reservePct: Double, tempC: Double, style: Double,
             favCuisines: List<String>): Plan {
        val est = RangeModel.estimate(car, route, false, tempC, style)
        val kmPerPct = route.distanceKm / est.pctUsed
        val positions = stopPositions(route.distanceKm, kmPerPct, startPct, reservePct)
        val stops = ArrayList<Stop>()
        var pos = 0.0
        var pct = startPct
        var hours = 0.0
        var cost: Double? = 0.0
        var unplanned: Double? = null
        for (target in positions) {
            // Look at the planned point, then a bit earlier, until a fast charger turns up.
            var chosen: Cand? = null
            var at = target
            for (back in listOf(0.0, 15.0, 30.0, 45.0)) {
                val km = (target - back).coerceAtLeast(pos + 5)
                val p = route.pointAt(km) ?: break
                chosen = pick(candidates(ctx, p[0], p[1]))
                if (chosen != null) { at = km; break }
            }
            if (chosen == null) { unplanned = target; break }
            val arrive = pct - (at - pos) / kmPerPct
            val restNeed = (route.distanceKm - at) / kmPerPct + reservePct + 3
            val chargeTo = Math.ceil(minOf(CHARGE_TO_PCT, maxOf(arrive + 10, restNeed)) / 5.0) * 5.0
            val ch = ChargeSession.estimateHours(car, chosen.kw, true, arrive, chargeTo)
            hours += route.durationH * (at - pos) / route.distanceKm
            val kwh = (chargeTo - arrive) / 100.0 * car.usableKwh / 0.92
            val c = chosen.tariff?.let { kwh * it.perKwh + it.startFee }
            cost = if (cost != null && c != null) cost + c else null
            val food = try {
                Places.near(ctx, chosen.lat, chosen.lon, 700.0, Places.Mode.EAT)
                    .sortedWith(compareBy({ p -> if (favCuisines.any { Places.matchesCuisine(p, it.replace('_', ' ')) }) 0 else 1 }, { it.distanceM }))
                    .take(2)
            } catch (e: Exception) { emptyList() }
            stops.add(Stop(at, chosen.name, chosen.operator, chosen.lat, chosen.lon, chosen.kw, chosen.tariff, arrive, chargeTo, ch, c,
                hours, food, chosen.dist / 1000.0))
            hours += ch
            pos = at
            pct = chargeTo
        }
        hours += route.durationH * (route.distanceKm - pos) / route.distanceKm
        val arrivePct = pct - (route.distanceKm - pos) / kmPerPct
        return Plan(stops, route.distanceKm, route.durationH, stops.sumOf { it.chargeH }, cost?.takeIf { stops.isNotEmpty() }, arrivePct, unplanned)
    }
}
