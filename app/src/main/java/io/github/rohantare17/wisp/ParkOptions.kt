package io.github.rohantare17.wisp

import java.util.Locale

/** One row in the Park list, from official RDW data, OpenStreetMap, a park + charge plan or a probably-free street. */
class ParkRow(
    val name: String, val lat: Double, val lon: Double, val distanceM: Double,
    val cost: Double?, val free: Boolean, val paidUnknown: Boolean, val priceText: String,
    val details: List<String>, val live: String?, val liveFull: Boolean?, val official: Boolean,
    val dialog: String,
    val confidence: String = "Community data",   // Official tariff | Partly published | Community data
    val rules: String? = null,
    /** Charger plans: the real cost of the visit (parking + charging − that energy at home), for fair sorting. */
    val sortCost: Double? = null,
    val pill: String? = null,
    /** Walking metres along real paths (routed), or the straight-line estimate when the router was unreachable. */
    val walkM: Double = Walking.fromOrigin(lat, lon, distanceM),
    val walkRouted: Boolean = Walking.isRouted(lat, lon),
    /** Charger plans only: the parking part, charging minus the same energy at home (negative = cheaper), kWh added. */
    val parkCost: Double? = null,
    val chargeDelta: Double? = null,
    val kwh: Double? = null,
) {
    /** What you pay to park here (0 when free), null when unknown. */
    val price: Double? get() = if (free) 0.0 else cost
}

/**
 * Turns what the data layer found (garages, car parks, zones, probably-free streets, a park + charge plan)
 * into the options you see. Pure: no screen, no globals besides the walking-route cache, so old Go,
 * chat and the new Compose Go all use it, and tests can call it directly.
 */
object ParkOptions {

    val HOUR_OPTIONS = listOf(1.0, 2.0, 4.0, 10.0)
    val GENERIC_PARK = setOf("Car park", "Parking garage", "Underground garage", "Street parking", "P+R")

    class Input(
        val hours: Double,
        /** True when the visit starts more than 30 minutes from now: no live "free now" counts then. */
        val future: Boolean,
        val center: Place?,
        val garages: List<NlParking.Garage>,
        val spots: List<ParkingSpot>,
        val zones: List<NlZones.Zone>,
        val free: List<FreeSpots.Spot>,
        val hourOptions: List<Double> = HOUR_OPTIONS,
    )

    fun whenWord(future: Boolean) = if (future) "at that time" else "right now"

    fun build(i: Input): List<ParkRow> {
        val rows = ArrayList<ParkRow>()
        for (g in i.garages) rows.add(garageRow(g, i))
        // OpenStreetMap: skip spots that are the same place as an official garage.
        // A car park inside an official paid zone (e.g. Winkelcentrum Woensel) gets that zone's real tariff.
        val usedZones = HashSet<String>()
        for (p in i.spots) {
            if (i.garages.any { Geo.distanceM(it.lat, it.lon, p.lat, p.lon) < 90 }) continue
            val zone = if (p.fee != false && p.costFor(i.hours) == null) i.zones.firstOrNull { it.covers(p.lat, p.lon) } else null
            if (zone != null) {
                usedZones.add(zone.areaId)
                rows.add(zoneRow(zone, i, p.name, p.lat, p.lon, p.distanceM, p.capacity))
            } else rows.add(osmRow(p, i.hours))
        }
        // Remaining official zones (street parking and lots not in OpenStreetMap).
        for (z in i.zones) if (z.areaId !in usedZones) rows.add(zoneRow(z, i, null, z.lat, z.lon, z.distanceM, null))
        // Probably free: a parking surface the municipality mapped (BGT), outside every regulated area (RDW).
        for (f in i.free) rows.add(freeRow(f, i.center))
        // A blue zone you'd have to leave before your stay ends isn't an option.
        return rows.filterNot { it.priceText == "Over the disc limit" }
    }

    private fun garageRow(g: NlParking.Garage, i: Input): ParkRow {
        val cost = g.costFor[i.hours]
        val live = if (i.future) null else when {
            g.open == false -> "Closed now"
            g.full == true -> "🔴 Full"
            g.vacant != null -> "🟢 ${g.vacant} free now"
            else -> null
        }
        return ParkRow(
            name = g.name.replace(Regex("""\s*\(.*?\)\s*$"""), ""),
            lat = g.lat, lon = g.lon, distanceM = g.distanceM,
            cost = cost, free = cost == 0.0, paidUnknown = cost == null,
            priceText = g.tariffText?.replace(" per ", "/") ?: if (cost == null) "Paid" else UiText.money(cost),
            details = listOfNotNull("Official", g.capacity?.let { "$it spaces" }, g.evSpaces?.let { "⚡ $it EV" }, Geo.away(g.distanceM)),
            live = live, liveFull = g.full,
            official = true,
            confidence = if (g.tariffText != null && cost != null) "Official tariff" else "Partly published",
            dialog = buildString {
                append("Official garage (RDW)\n${Geo.away(g.distanceM)}")
                append("\n\nTariff: ${g.tariffText ?: "not published"}")
                i.hourOptions.forEach { h ->
                    val c = g.costFor[h]
                    append("\n  ${if (h >= 10) "All day" else "${h.toInt()} h"}: ${if (c == null) "unknown" else UiText.money(c)}")
                }
                g.capacity?.let { append("\nSpaces: $it") }
                g.evSpaces?.let { append("\nEV charging spaces: $it") }
                if (g.vacant != null) append("\nFree right now: ${g.vacant}" + (g.liveUpdated?.let { " (updated ${UiText.ago(it)})" } ?: ""))
                if (g.full == true) append("\nCurrently full")
            },
        )
    }

    private fun osmRow(p: ParkingSpot, hours: Double): ParkRow {
        val cost = p.costFor(hours)
        return ParkRow(
            name = p.name, lat = p.lat, lon = p.lon, distanceM = p.distanceM,
            cost = cost, free = p.fee == false, paidUnknown = p.fee == true && cost == null,
            priceText = when {
                p.fee == false -> "Free"
                p.perHour != null -> UiText.money(p.perHour) + "/h"
                p.perDay != null -> UiText.money(p.perDay) + "/day"
                p.fee == true -> "Paid"
                else -> "?"
            },
            details = listOfNotNull(
                if (p.name != p.kind) p.kind else null,
                p.capacity?.let { "$it spaces" },
                p.evSpaces?.takeIf { it > 0 }?.let { "⚡ $it EV" },
                if (p.access == "customers") "customers only" else null,
                Geo.away(p.distanceM)
            ),
            live = null, liveFull = null, official = false,
            dialog = buildString {
                append(p.kind); p.operator?.let { append(" · $it") }
                append("\n${Geo.away(p.distanceM)}\n\nPrice: ")
                append(when {
                    p.fee == false -> "free"
                    p.chargeText != null -> p.chargeText
                    p.fee == true -> "paid, price not mapped"
                    else -> "unknown"
                })
                p.capacity?.let { append("\nSpaces: $it") }
                p.evSpaces?.let { append("\nEV charging spaces: $it") }
                p.openingHours?.let { append("\nOpening hours: $it") }
                if (p.access == "customers") append("\nFor customers only")
                append("\n\nSource: OpenStreetMap")
            },
        )
    }

    private fun freeRow(f: FreeSpots.Spot, center: Place?): ParkRow {
        val d = center?.let { Geo.distanceM(it.lat, it.lon, f.lat, f.lon) } ?: 0.0
        return ParkRow(
            name = "${f.street} (probably free)", lat = f.lat, lon = f.lon, distanceM = d,
            cost = 0.0, free = true, paidUnknown = false, priceText = "Probably free",
            details = listOf("no paid, blue-zone or permit area here", Geo.away(d)),
            live = null, liveFull = null, official = false,
            dialog = "${f.street}\n${Geo.away(d)}\n\nProbably free: the municipality mapped parking spaces here (BGT, about " +
                "${f.areaM2.toInt()} m²), and the official register (RDW) has no paid zone, blue zone or residents' permit area here.\n\n" +
                "Check the signs on site: local rules and your own tips win.",
            confidence = "Probably free · check signs", pill = "Probably free",
        )
    }

    fun zoneRow(z: NlZones.Zone, i: Input, name: String?, lat: Double, lon: Double, dist: Double, capacity: Int?): ParkRow {
        val hours = i.hours
        val ww = whenWord(i.future)
        val cost = z.costFor[hours]
        val kind = when {
            z.kind == "disc" -> "Blue zone"
            z.kind == "free" -> "Municipal car park"
            z.usage == "PARKRIDE" -> "P+R"
            z.usage == "GARAGEP" -> "Garage"
            else -> "Street parking"
        }
        val stay = if (hours >= 10) "all day" else NlZones.dur((hours * 60).toInt())
        return ParkRow(
            name = name ?: if (z.usage == "TIP") "📝 " + (z.rules?.substringAfter("(")?.substringBefore(")") ?: "Your tip") else "$kind (zone ${z.areaId})",
            lat = lat, lon = lon, distanceM = dist,
            cost = cost, free = cost == 0.0, paidUnknown = cost == null && z.kind == "paid",
            priceText = if (z.usage == "TIP") (z.headline ?: "Your tip") else when (z.kind) {
                "disc" -> if (cost == null) "Over the disc limit" else z.tariffText ?: "Free with disc"
                "free" -> "Free (no tariff published)"
                else -> z.headline ?: z.tariffText?.substringBefore(",")?.substringBefore(" ·")?.replace(" first ", "/")?.replace(" per ", "/")
                    ?: if (cost == null) "Paid" else UiText.money(cost)
            },
            details = listOfNotNull(
                if (z.usage == "TIP") "📝 your tip" else when (z.kind) { "disc" -> "🅿️ parking disc"; "free" -> null; else -> "Official tariff" },
                capacity?.let { "$it spaces" },
                when {
                    z.kind == "disc" -> if (z.paidNow == true) "disc needed $ww" else "no disc needed $ww"
                    z.paidNow == false -> "free $ww"
                    z.paidNow == true -> "paid $ww"
                    else -> null
                },
                if (dist <= 0.0) "you're in this zone" else Geo.away(dist)
            ),
            live = null, liveFull = null, official = true,
            confidence = if (z.usage == "TIP") "Your tip (not official)" else when (z.kind) {
                "paid" -> if (z.conflict) "Official data has overlapping rules · check signs" else "Official tariff"
                "disc" -> if (z.limitMin > 0) "Official rules" else "Official zone · time limit not published"
                else -> "Partly published"
            },
            rules = z.rules,
            dialog = buildString {
                append("$kind · RDW zone ${z.areaId}")
                append("\n${if (dist <= 0.0) "Your destination is inside this zone" else Geo.away(dist)}")
                z.rules?.let { append("\n\n$it") }
                if (z.kind == "paid") append("\n\nTariff: ${z.tariffText ?: "not published"}")
                z.paidHoursToday?.let { append("\nToday: $it") }
                append("\n\nFor $stay from now: ${if (cost == null) (if (z.kind == "disc") "longer than the disc allows" else "unknown") else if (cost == 0.0) "free" else UiText.money(cost)}")
                i.hourOptions.filter { it != hours }.forEach { h ->
                    val c = z.costFor[h]
                    append("\n  ${if (h >= 10) "All day" else NlZones.dur((h * 60).toInt())}: ${if (c == null) (if (z.kind == "disc") "too long for a disc" else "unknown") else if (c == 0.0) "free" else UiText.money(c)}")
                }
                capacity?.let { append("\nSpaces: $it") }
                append("\n\nSource: RDW national parking register. App fees and some daily maximums aren't included.")
            },
        )
    }

    /** Spots we can vouch for: official data, a charger plan, or a community spot with a name or a size, open to everyone. */
    fun trusted(p: ParkRow): Boolean = p.official || p.name.startsWith("⚡") ||
        ((p.name !in GENERIC_PARK || p.details.any { it.endsWith(" spaces") }) && p.details.none { it == "customers only" })

    // ---------- Walking and the Cheapest <-> Closest balance ----------

    /** Minutes for [m] metres of actual walking (5 km/h). */
    fun walkMin(m: Double) = m / 1000.0 / 5.0 * 60.0
    fun walkMins(m: Double): Int = Math.round(walkMin(m)).toInt().coerceAtLeast(1)
    fun walkText(p: ParkRow) = "${if (p.walkRouted) "" else "≈"}${walkMins(p.walkM)} min walk"

    /** € per minute of walking, from the 0–100 balance slider (0 = only price counts). */
    fun walkValuePerMin(balance: Float): Double { val x = balance / 100.0; return x * x * 0.5 }

    /** Parking price + walking there and back, valued by the balance. Null if the price is unknown. */
    fun realCost(p: ParkRow, perMin: Double): Double? {
        val c = p.sortCost ?: if (p.free) 0.0 else p.cost ?: return null
        return c + 2 * walkMin(p.walkM) * perMin
    }

    /** The three picks (best balance, cheapest, closest), each with its labels and the trade-off against the best. */
    class Pick(val row: ParkRow, val labels: List<String>, val trade: String?, val isBest: Boolean)

    fun picks(all: List<ParkRow>, balance: Float): List<Pick> {
        val perMin = walkValuePerMin(balance)
        val usable = all.filter { it.liveFull != true }
        val known = usable.filter { realCost(it, perMin) != null }
        val trusted = known.filter { trusted(it) }.ifEmpty { known }
        val pk = Picks.choose(trusted, usable, { it.sortCost ?: it.price }, { it.price }, { walkMin(it.walkM) }, perMin)
        val best = pk.best
        val map = LinkedHashMap<ParkRow, MutableList<String>>()
        val bestLabel = when { balance <= 10f -> "Cheapest"; balance >= 90f -> "Least walking"; else -> "Best balance" }
        best?.let { map.getOrPut(it) { mutableListOf() }.add(bestLabel) }
        pk.cheapest?.let { val l = map.getOrPut(it) { mutableListOf() }; if ("Cheapest" !in l) l.add("Cheapest") }
        pk.closest?.let { val l = map.getOrPut(it) { mutableListOf() }; if ("Closest" !in l) l.add("Closest") }
        return map.map { (p, labels) ->
            val trade = when {
                best == null || p === best -> null
                "Cheapest" in labels -> {
                    val save = (best.price ?: 0.0) - (p.price ?: 0.0)
                    val extra = 2 * (walkMin(p.walkM) - walkMin(best.walkM))
                    if (save > 0.005 && extra > 0.5) String.format(Locale.US, "saves %s for %.0f extra min of walking", UiText.money(save), extra) else null
                }
                "Closest" in labels -> {
                    val more = (p.price ?: Double.NaN) - (best.price ?: 0.0)
                    val saved = 2 * (walkMin(best.walkM) - walkMin(p.walkM))
                    when {
                        more.isNaN() -> "price unknown"
                        more > 0.005 && saved > 0.5 -> String.format(Locale.US, "costs %s more to save %.0f min of walking", UiText.money(more), saved)
                        else -> null
                    }
                }
                else -> null
            }
            Pick(p, labels, trade, p === best)
        }
    }

    /** Every option, parking and park + charge plans together, sorted by the chosen balance. */
    fun sorted(rows: List<ParkRow>, balance: Float): List<ParkRow> {
        val perMin = walkValuePerMin(balance)
        return rows.sortedWith(compareBy<ParkRow>(
            { if (it.liveFull == true) 1 else 0 },
            { if (realCost(it, perMin) != null) 0 else if (it.paidUnknown) 1 else 2 },
            { realCost(it, perMin) ?: 0.0 },
            { it.walkM }
        ))
    }

    // ---------- Park + charge plans ----------

    private fun pct(v: Double) = String.format(Locale.US, "%.0f%%", v)

    /** Up to 8 "park at a charger" plans as rows, so they sort together with plain parking. */
    fun planRows(plan: Planner.Plan, center: Place, parkOnly: Double): List<ParkRow> {
        val home = plan.homeOr
        return ParkCharge.rank(plan.options, home, ParkCharge.Mode.CHEAPEST).distinctBy { it.station.address }.take(8).map { o ->
            val t = o.tariff
            ParkRow(
                name = "⚡ ${o.station.address}", lat = o.station.lat, lon = o.station.lon, distanceM = o.walkM,
                cost = o.total, free = false, paidUnknown = false,
                priceText = "${UiText.priceShort(t)}/kWh",
                details = listOf(
                    "park + charge: ${o.parkWhere} ${ParkCharge.money(o.parkCost!!)} + ${String.format(Locale.US, "%.0f", o.kwh)} kWh ${ParkCharge.money(o.chargeCost!!)}",
                    "${o.station.available}/${o.station.total} free now",
                    Geo.away(o.walkM)),
                live = null, liveFull = null, official = t?.estimate != true,
                dialog = planDetails(o, plan, ParkCharge.verdict(o, parkOnly, home, plan.battery)),
                confidence = if (t?.estimate == true) "Charging price is an estimate" else "Official tariff",
                rules = o.parkNote,
                sortCost = o.total!! - o.kwh * home,
                pill = "${ParkCharge.money(o.total!!)} park+charge",
                walkM = o.walkM, walkRouted = Walking.routed(center.lat, center.lon, o.station.lat, o.station.lon) != null,
                parkCost = o.parkCost, chargeDelta = o.chargeCost!! - o.kwh * home, kwh = o.kwh,
            )
        }
    }

    /** Every number behind a plan, for "Details". */
    fun planDetails(o: ParkCharge.Option, plan: Planner.Plan, v: ParkCharge.Verdict?): String = buildString {
        val t = o.tariff
        append("⚡ ${o.station.address} (${o.station.operator}) · ${o.station.powerKw.toInt()} kW · ${o.station.available}/${o.station.total} free now\n\n")
        append("Charging: ${String.format(Locale.US, "%.1f", o.kwh)} kWh in ${NlZones.dur((o.hours * 60).toInt())}")
        if (t != null) {
            append(" × ${ParkCharge.money(t.perKwh)}/kWh")
            if (t.startFee > 0) append(" + ${ParkCharge.money(t.startFee)} start fee")
            if (t.perHour > 0) append(" + ${ParkCharge.money(t.perHour)}/h while plugged in (your whole stay)")
            append(" = ${ParkCharge.money(o.chargeCost ?: 0.0)}\n")
            append("Price source: " + when { t.yours -> "your own price"; t.card != null -> "your ${t.card} card's public rates"; t.estimate -> "estimate (operator only publishes a base tariff)"; else -> "the operator's published price (NDW)" } + "\n")
        } else append(": price not published\n")
        append("\nParking at the charger: ${o.parkWhere} · ${o.parkCost?.let { ParkCharge.money(it) } ?: "unknown"} (${o.parkNote})\n")
        if (v != null) {
            append("\nCharging costs ${ParkCharge.money(v.extra)} (${ParkCharge.money(v.extraPerKwh)}/kWh, start fee${if (v.extra > (o.chargeCost ?: 0.0) + 0.005) " and the extra parking to be at this charger" else ""} included). ")
            append("The same energy at ${plan.homeLabel}: ${ParkCharge.money(o.kwh * v.home)} (${ParkCharge.money(v.home)}/kWh). ")
            append(when { kotlin.math.abs(v.vsHome) < 0.05 -> "Same price as ${plan.homeLabel}."; v.vsHome > 0 -> "Difference: ${ParkCharge.money(v.vsHome)} more here."; else -> "Difference: ${ParkCharge.money(-v.vsHome)} cheaper here." })
            if (v.tiny) append(" Under ${ParkCharge.MIN_KWH.toInt()} kWh: a start fee for very little.")
            if (v.parkSaving > 0.005) append("\n\n🅿️ Separately, parking here is ${ParkCharge.money(v.parkSaving)} cheaper than the best spot without charging (${ParkCharge.money(v.parkOnly)}). That's a parking saving, so it isn't counted as cheap charging.")
        }
        val b = plan.battery
        append("\n\n🔋 Battery ${pct(b.nowPct)} → target ${pct(b.targetPct)}. Getting home needs ~${pct(b.tripHomePct)} + ${pct(b.bufferPct)} buffer${if (b.cold) " (cold weather)" else ""}.")
        append("\n\nRule: charge here if it costs at most 10% (or €1) more than the same energy at home, and adds at least ${ParkCharge.MIN_KWH.toInt()} kWh; always when you can't get home otherwise.")
    }

    /** The ⭐ best plan in words: where to park, charge or not (and why), how you get home. */
    class BestPlan(
        val label: String, val price: String, val title: String, val lines: List<String>, val sourceLine: String,
        val navLat: Double, val navLon: Double, val navName: String, val details: String, val charge: Boolean,
    )

    fun bestPlan(plan: Planner.Plan, bestPark: ParkRow, hours: Double, whenText: String, car: Car, mode: ParkCharge.Mode): BestPlan {
        val parkOnly = bestPark.price ?: 0.0
        val home = plan.homeOr
        val homeLabel = plan.homeLabel
        val d = ParkCharge.decide(plan.options, parkOnly, home, plan.battery, mode)
        val o = d.option; val v = d.verdict; val b = plan.battery
        val hl = NlZones.dur((hours * 60).toInt())
        val lines = ArrayList<String>()
        val charge = d.charge && o != null
        if (charge) {
            o!!
            lines.add("🅿️ Park at the charger: ${o.parkWhere} · ${if ((o.parkCost ?: 0.0) == 0.0) "free" else ParkCharge.money(o.parkCost!!)} · ${walkMins(o.walkM)} min walk")
            lines.add(if (d.must) "🔴 Charge here: you need at least ${String.format(Locale.US, "%.0f", b.minKwh)} kWh to get home. +${String.format(Locale.US, "%.0f", o.kwh)} kWh for ${ParkCharge.money(o.chargeCost!!)}"
                else "✅ Charge here: +${String.format(Locale.US, "%.0f", o.kwh)} kWh for ${ParkCharge.money(o.chargeCost!!)} (${ParkCharge.money(v!!.extraPerKwh)}/kWh all-in) · " +
                    (if (v.vsHome >= -0.005) (if (v.vsHome < 0.05) "same price as $homeLabel" else "${ParkCharge.money(v.vsHome)} more than $homeLabel, about the same") else "${ParkCharge.money(-v.vsHome)} cheaper than $homeLabel"))
            if (v != null && v.parkSaving > 0.005) lines.add("💡 Parking here is ${ParkCharge.money(v.parkSaving)} cheaper than ${bestPark.name} (${walkMins(bestPark.walkM)} min walk)")
        } else {
            lines.add("🅿️ Park: ${bestPark.name} · ${if (parkOnly == 0.0) "free" else ParkCharge.money(parkOnly)} for $hl · ${walkMins(bestPark.walkM)} min walk")
            lines.add(when {
                b.need == ParkCharge.Need.NO_NEED && (v == null || !v.charge) -> "🟢 No need to charge: you're at ${pct(b.nowPct)}."
                d.must && o == null -> "🔴 You need to charge to get home, but there's no charger with a known price within 800 m. Try a wider search."
                o == null || v == null -> "⚡ No charger with a known price within 800 m. Charge at $homeLabel."
                v.tiny -> "❌ Don't charge here: only ${String.format(Locale.US, "%.0f", o.kwh)} kWh fits in $hl, not worth a start fee. Charge at $homeLabel."
                else -> "❌ Don't charge here: the best charger adds +${String.format(Locale.US, "%.0f", o.kwh)} kWh for ${ParkCharge.money(v.extra)} (${ParkCharge.money(v.extraPerKwh)}/kWh incl. start fee${if ((o.parkCost ?: 0.0) > parkOnly + 0.005) " and extra parking" else ""}) = ${ParkCharge.money(v.vsHome)} more than $homeLabel."
            })
        }
        val addPct = if (charge) o!!.kwh / car.usableKwh * 100 else 0.0
        val arrive = (b.nowPct + addPct).coerceAtMost(100.0) - b.tripHomePct
        lines.add("🏠 You'll arrive home with ~${pct(arrive)} left (safe: ${pct(b.bufferPct)} or more${if (b.cold) ", cold weather" else ""})" +
            (if (!charge && arrive >= b.bufferPct) ". Charge at $homeLabel." else ""))
        return BestPlan(
            label = "⭐ Best plan · $whenText · $hl · 🔋 ${pct(b.nowPct)} → ${pct(b.targetPct)}",
            price = if (charge) ParkCharge.money(o!!.total!!) else if (parkOnly == 0.0) "Free" else ParkCharge.money(parkOnly),
            title = lines.first().removePrefix("🅿️ "),
            lines = lines.drop(1),
            sourceLine = plan.sourceLine() + " · plugged in for your whole stay",
            navLat = if (charge) o!!.station.lat else bestPark.lat,
            navLon = if (charge) o!!.station.lon else bestPark.lon,
            navName = if (charge) o!!.station.address else bestPark.name,
            details = if (o != null) planDetails(o, plan, v) else "No charger with a known price nearby.\n\n🔋 Battery ${pct(b.nowPct)}; getting home needs ~${pct(b.homeNeedPct)}.",
            charge = charge,
        )
    }
}
