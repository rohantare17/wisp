package io.github.rohantare17.wisp

import java.util.Locale

/**
 * "Where do I pay the least in total?" Parking for your stay at the charger's spot + charging for what
 * you can actually take on in that time. Pure logic (no Android, no network) so it's unit-tested.
 *
 * Parking at a charger:
 *  - charger inside a garage (within 60 m of an official garage) -> that garage's tariff (often unpublished)
 *  - charger inside a municipal zone -> the zone's tariff for your stay (blue zone: free within the limit)
 *  - neither -> no paid zone in the official register: likely free, labelled "check signs"
 */
object ParkCharge {

    class Option(
        val station: Station,
        val tariff: Tariff?,
        val walkM: Double,
        val parkCost: Double?,       // null = unknown or not allowed for this long
        val parkWhere: String,       // "zone T16B", "Garage Mathildelaan", "no paid zone"
        val parkNote: String,        // where the parking price comes from
        val parkAllowed: Boolean,
        val kwh: Double,
        val chargeCost: Double?,
        val hours: Double,
        val needKwh: Double = kwh,
    ) {
        val total: Double? get() = if (parkCost != null && chargeCost != null) parkCost + chargeCost else null
        /** Price per kWh including parking: the number that makes the trade-off clear. */
        val perKwhAll: Double? get() = total?.let { if (kwh > 0.1) it / kwh else null }
    }

    data class Parking(val cost: Double?, val where: String, val note: String, val allowed: Boolean)

    /** What parking costs for [hours] at this point. */
    fun parkingAt(lat: Double, lon: Double, zones: List<NlZones.Zone>, garages: List<NlParking.Garage>, hours: Double,
                  regulated: List<Pair<String, List<List<Pair<Double, Double>>>>>? = null): Parking {
        garages.filter { Geo.distanceM(lat, lon, it.lat, it.lon) <= 60 }.minByOrNull { Geo.distanceM(lat, lon, it.lat, it.lon) }?.let { g ->
            val c = g.costFor[hours]
            return Parking(c, g.name, if (c != null) "official garage tariff" else "garage price not published", true)
        }
        val inside = zones.filter { it.inside(lat, lon) }
        // Several zones can overlap (e.g. paid + blue): the one you'd actually use is the cheapest allowed.
        val usable = inside.mapNotNull { z ->
            val c = z.costFor[hours]
            if (z.usage == "TIP") return@mapNotNull if (c != null) Parking(c, "your tip", z.tariffText ?: "your tip", true)
                else Parking(null, "your tip", "${z.tariffText}: not for this long", false)
            when (z.kind) {
                "disc" -> if (c != null) Parking(0.0, "blue zone ${z.areaId}", "free with a parking disc", true)
                          else Parking(null, "blue zone ${z.areaId}", "blue zone: max ${if (z.limitMin > 0) NlZones.dur(z.limitMin) else "1–2 h"}", false)
                "free" -> Parking(0.0, "car park ${z.areaId}", "no tariff published: usually free, check signs", true)
                else -> if (c != null) Parking(c, "zone ${z.areaId}",
                    if (z.conflict) "official tariff, but the council's rules overlap: check signs" else "official zone tariff", true) else null
            }
        }
        usable.filter { it.allowed && it.cost != null }.minByOrNull { it.cost!! }?.let { return it }
        usable.firstOrNull()?.let { return it }
        // Not inside any zone, but right next to a paid one (outlines are drawn along the middle of streets,
        // and shapes can be rough): assume you pay that zone's price rather than calling it free.
        zones.filter { it.kind == "paid" && it.costFor[hours] != null }
            .map { it to NlZones.edgeDistanceM(it.rings, lat, lon) }
            .filter { it.second <= 150 }.minByOrNull { it.second }?.let { (z, _) ->
                val c = z.costFor[hours]!!
                // Words must match the price (6 Dec, Veldhoven: "assumed paid" shown with €0.00).
                return if (c < 0.005) Parking(0.0, "zone ${z.areaId} (next to it)", "right next to zone ${z.areaId}, which is free at this time: check signs", true)
                else Parking(c, "zone ${z.areaId} (next to it)", "right next to paid zone ${z.areaId}: assumed paid, check signs", true)
            }
        // Inside an area the register regulates in a way we can't price (a residents' permit area, or a paid area
        // whose tariff isn't published for this time): never call that free (rival test, 7 Dec: Vrijthof).
        regulated?.firstOrNull { NlZones.containsAny(it.second, lat, lon) }?.let { (kind, _) ->
            return when (kind) {
                "permit" -> Parking(null, "permit area", "residents' permit area: visitors usually can't park here, check signs", false)
                "paid" -> Parking(null, "paid area", "paid area, but its tariff for this time isn't in the register: check signs", true)
                "disc" -> Parking(null, "blue zone", "blue zone with an unpublished time limit: check signs", true)
                else -> Parking(null, "regulated area", "special parking rules here: check signs", true)
            }
        }
        return Parking(0.0, "no paid zone", "not in or near a paid zone in the official register: likely free, check signs", true)
    }

    /** kWh you can add in [hours] and what it costs. */
    fun charging(t: Tariff?, chargerKw: Double, fast: Boolean, carAcKw: Double, needKwh: Double, hours: Double): Pair<Double, Double?> {
        val kw = (if (fast) chargerKw.coerceAtMost(150.0) else minOf(chargerKw, carAcKw)) * 0.9
        val kwh = minOf(needKwh, kw * hours).coerceAtLeast(0.0)
        if (t == null) return kwh to null
        // You stay plugged in for your whole stay (a workshop, a dinner): hourly / idle fees count for all of it.
        return kwh to (kwh * t.perKwh + t.startFee + t.perHour * hours)
    }

    fun options(
        stations: List<Station>, tariffOf: (Station) -> Tariff?,
        destLat: Double, destLon: Double,
        zones: List<NlZones.Zone>, garages: List<NlParking.Garage>,
        hours: Double, carAcKw: Double, needKwh: Double,
        /** Every regulated area nearby (paid, blue, permit, special), from [NlZones.regulatedRings]. */
        regulated: List<Pair<String, List<List<Pair<Double, Double>>>>>? = null,
    ): List<Option> = stations.filter { it.total > 0 && (!it.fast || hours <= 1.0) }.map { s ->
        val p = parkingAt(s.lat, s.lon, zones, garages, hours, regulated)
        val t = tariffOf(s)
        val (kwh, cc) = charging(t, s.powerKw, s.fast, carAcKw, needKwh, hours)
        Option(s, t, Walking.meters(destLat, destLon, s.lat, s.lon), p.cost, p.where, p.note, p.allowed, kwh, cc, hours, needKwh)
    }

    /**
     * Like for like: a slow charger that adds only 10 kWh isn't "cheaper" than one that adds 30 —
     * the energy you still need is priced at your home rate ([home], default €0.35).
     * A minute of walking (each way) is worth €0.25, like the parking "best balance".
     */
    fun score(o: Option, home: Double = 0.35, walkPerMin: Double = 0.25): Double =
        o.total!! + (o.needKwh - o.kwh).coerceAtLeast(0.0) * home + 2 * (o.walkM / 80.0) * walkPerMin

    /** How to weigh walking: only the money, the usual balance, or the shortest walk first. */
    enum class Mode(val label: String) { CHEAPEST("Cheapest"), BALANCED("Balanced"), LEAST_WALK("Least walking") }

    fun rank(opts: List<Option>, home: Double = 0.35, mode: Mode = Mode.BALANCED): List<Option> {
        val ok = opts.filter { it.parkAllowed && it.total != null }
        return when (mode) {
            Mode.CHEAPEST -> ok.sortedWith(compareBy<Option>({ score(it, home, 0.0) }, { it.walkM }))
            Mode.BALANCED -> ok.sortedBy { score(it, home, 0.25) }
            // Whole minutes of walking first (a few metres don't matter), then the money.
            Mode.LEAST_WALK -> ok.sortedWith(compareBy<Option>({ Math.round(it.walkM / 80.0) }, { score(it, home, 0.0) }))
        }
    }

    fun money(v: Double) = String.format(Locale.US, "€%.2f", v)

    /** The cheapest way to just park for the stay (no charging): what you'd pay anyway. */
    fun parkOnlyCheapest(zones: List<NlZones.Zone>, garages: List<NlParking.Garage>, hours: Double, maxDistM: Double = 800.0): Pair<Double, String>? {
        val zs = zones.filter { it.distanceM <= maxDistM }.mapNotNull { z ->
            when (z.kind) {
                "disc" -> if (z.costFor[hours] != null) 0.0 to "blue zone ${z.areaId} (parking disc)" else null
                "free" -> 0.0 to "car park ${z.areaId}"
                else -> z.costFor[hours]?.let { it to "zone ${z.areaId}" }
            }
        }
        val gs = garages.filter { it.distanceM <= maxDistM }.mapNotNull { g -> g.costFor[hours]?.let { it to g.name } }
        return (zs + gs).minByOrNull { it.first }
    }

    /**
     * Charge here or at home? What charging adds on top of the parking you'd pay anyway, per kWh,
     * against your home price (e.g. €0.30/kWh). Within 10% of home counts as "about the same".
     */
    data class Verdict(
        val charge: Boolean,
        val extraPerKwh: Double,   // what charging adds to this visit, per kWh (start fee, hourly fees, extra parking included)
        val home: Double,
        val parkOnly: Double,
        val extra: Double = 0.0,   // what charging adds to this visit, in euros
        val vsHome: Double = 0.0,  // extra minus the same energy at home: > 0 costs more than home
        val tiny: Boolean = false, // under 5 kWh: a start fee for almost nothing
        val parkSaving: Double = 0.0, // parking at the charger is this much cheaper than your best park-only spot (a parking win, not a charging one)
    )

    /**
     * Charge here or at home? "Worth it" = no more than 10% (or €1 per session, whichever is larger) above
     * the same energy at home. Under 5 kWh is never worth a session, unless you must charge to get home.
     */
    fun verdict(o: Option, parkOnly: Double, home: Double, bat: Battery? = null): Verdict? {
        if (o.total == null) return null
        val chargeCost = o.chargeCost ?: return null
        if (o.kwh < 0.5) return null
        // What charging really costs: energy, start fee, hourly fees, plus any EXTRA parking the charger forces on you.
        // A cheaper parking spot at the charger is a parking saving; it must never make the electricity look cheaper.
        val park = o.parkCost ?: 0.0
        val extra = chargeCost + (park - parkOnly).coerceAtLeast(0.0)
        val parkSaving = (parkOnly - park).coerceAtLeast(0.0)
        val per = extra / o.kwh
        val vsHome = extra - o.kwh * home
        val tiny = o.kwh < MIN_KWH
        val worth = vsHome <= maxOf(0.10 * home * o.kwh, 1.0) + 0.005
        val charge = when (bat?.need) {
            Need.MUST -> o.kwh + 0.01 >= bat.minKwh
            Need.NO_NEED -> vsHome < 0 && !tiny   // only if it's actually cheaper than home
            else -> worth && !tiny
        }
        return Verdict(charge, per, home, parkOnly, extra, vsHome, tiny, parkSaving)
    }

    const val MIN_KWH = 5.0

    // ---------- battery: must charge, optional, or no need ----------

    enum class Need { MUST, OPTIONAL, NO_NEED }

    data class Battery(
        val nowPct: Double, val targetPct: Double, val tripHomePct: Double, val bufferPct: Double,
        val need: Need, val minKwh: Double, val wantKwh: Double, val cold: Boolean,
    ) {
        val homeNeedPct get() = tripHomePct + bufferPct
    }

    /**
     * Can you get home? Straight-line distance × 1.25 for roads, your car's use per km, +15% when it's cold.
     * Buffer: 15% on arrival, 20% below 5°C.
     */
    fun battery(nowPct: Double, targetPct: Double, usableKwh: Double, kmHome: Double, whPerKm: Double, tempC: Double?): Battery {
        val cold = tempC != null && tempC < 5.0
        val buffer = if (cold) 20.0 else 15.0
        val trip = kmHome * 1.25 * whPerKm / 1000.0 * (if (cold) 1.15 else 1.0) / usableKwh * 100.0
        val need = when {
            nowPct < trip + buffer -> Need.MUST
            nowPct >= targetPct - 2 -> Need.NO_NEED
            else -> Need.OPTIONAL
        }
        val minKwh = if (need == Need.MUST) (trip + buffer - nowPct) / 100.0 * usableKwh else 0.0
        val want = ((targetPct - nowPct).coerceAtLeast(0.0) / 100.0 * usableKwh).coerceAtLeast(minKwh)
        return Battery(nowPct, targetPct, trip, buffer, need, minKwh, want, cold)
    }

    /** The plan: which charger (if any), and why. */
    data class Decision(val charge: Boolean, val option: Option?, val verdict: Verdict?, val must: Boolean, val noCharger: Boolean)

    fun decide(opts: List<Option>, parkOnly: Double, home: Double, bat: Battery?, mode: Mode = Mode.BALANCED): Decision {
        val ranked = rank(opts, home, mode)
        if (bat?.need == Need.MUST) {
            val o = ranked.firstOrNull { it.kwh + 0.01 >= bat.minKwh } ?: ranked.maxByOrNull { it.kwh }
            return Decision(o != null, o, o?.let { verdict(it, parkOnly, home, bat) }, true, o == null)
        }
        // Best plan worth a session (5 kWh or more); otherwise the best one, to show why it isn't.
        val o = ranked.firstOrNull { it.kwh >= MIN_KWH } ?: ranked.firstOrNull()
        val v = o?.let { verdict(it, parkOnly, home, bat) }
        return Decision(v?.charge == true, o, v, false, o == null)
    }
}
