package io.github.rohantare17.wisp

import android.content.Context
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * The one place a park + charge answer is made (docs/ARCHITECTURE.md). Go, chat and "charge here" build a
 * [Request], call [make] off the main thread, and only display the [Plan]. Every rule lives here or in
 * [ParkCharge]: chargers, your home price, your battery (with the weather), what parking costs anyway,
 * walking routes, and an honest note when official data didn't load.
 */
/** How far to trust a part of an answer (docs/ARCHITECTURE.md, "Trust levels"). */
enum class Trust { OFFICIAL, SAVED, COMMUNITY, ESTIMATE }

/** Where one part of an answer came from, e.g. Source("Parking", Trust.SAVED, "RDW, saved copy of 6 Dec"). */
data class Source(val part: String, val trust: Trust, val what: String) {
    override fun toString() = "$part: $what"
}

object Planner {

    class Request(
        val lat: Double, val lon: Double,
        val hours: Double,
        val start: Calendar?,
        val car: Car,
        val batteryPct: Double,
        val targetPct: Double = 80.0,
        /** Chargers within this walk of the destination (Go and chat 800 m, "charge here" 300 m). */
        val radiusM: Double = 800.0,
        /** What parking costs anyway without charging, if the screen already knows it (Go: its best spot; charge-here: where you park). */
        val parkOnly: Pair<Double, String>? = null,
        /** Zones and garages the screen already loaded for this place; fetched here when null. */
        val zones: List<NlZones.Zone>? = null,
        val garages: List<NlParking.Garage>? = null,
    )

    class Plan(
        val req: Request,
        val stations: List<Station>,
        val options: List<ParkCharge.Option>,
        val battery: ParkCharge.Battery,
        /** Your home price per kWh, or null when you haven't set one and your main charger has no published price. */
        val home: Double?,
        val homeLabel: String,
        val tempC: Double?,
        /** What parking costs anyway, and where. Null when no paid or free spot is known. */
        val parkOnly: Pair<Double, String>?,
        val zones: List<NlZones.Zone>,
        val garages: List<NlParking.Garage>,
        /** Set when the official parking register didn't answer: show it, and don't present a plan as official. */
        val officialFailed: String?,
        /** Charger data couldn't be loaded at all. */
        val chargersFailed: Boolean,
        /** Where each part of this plan came from, and how far to trust it. */
        val sources: List<Source>,
    ) {
        /** One line for under a plan, e.g. "Parking: RDW official · Chargers: NDW published prices · Walking: real routes". */
        fun sourceLine(): String = sources.joinToString(" · ")
        val weakest: Trust get() = sources.maxOfOrNull { it.trust } ?: Trust.ESTIMATE
        val homeOr: Double get() = home ?: DEFAULT_HOME
        val parkOnlyCost: Double get() = parkOnly?.first ?: 0.0
        fun ranked(mode: ParkCharge.Mode = ParkCharge.Mode.BALANCED) = ParkCharge.rank(options, homeOr, mode)
        fun decide(mode: ParkCharge.Mode, parkOnly: Double = parkOnlyCost) = ParkCharge.decide(options, parkOnly, homeOr, battery, mode)
        fun verdict(o: ParkCharge.Option, parkOnly: Double = parkOnlyCost) = home?.let { ParkCharge.verdict(o, parkOnly, it, battery) }
        /** True when the plan rests on official data (or a saved copy of it), not on guesses. */
        val trustworthy: Boolean get() = officialFailed == null && !chargersFailed
    }

    /** Used only to rank chargers before you set a home price; never shown as your price. */
    const val DEFAULT_HOME = 0.35

    enum class Step { CHARGERS, WEATHER }

    private val chargers = ConcurrentHashMap<String, List<Station>>()
    private val temps = ConcurrentHashMap<String, Pair<Double?, Long>>()

    /** Blocking: call off the main thread. [progress] reports each source as it answers (for the checklist). */
    fun make(ctx: Context, req: Request, progress: (Step, String) -> Unit = { _, _ -> }): Plan {
        val app = ctx.applicationContext
        val hourOpts = listOf(req.hours)

        // Parking: reuse what the screen loaded, else fetch it here (official register, then saved copies).
        var officialFailed: String? = null
        val zones = req.zones ?: try {
            NlZones.near(app, req.lat, req.lon, req.radiusM + 300, hourOpts, req.start).also { if (NlZones.lastError != null) officialFailed = "zones: ${NlZones.lastError}" }
        } catch (e: Exception) { officialFailed = "zones: ${e.message ?: "no answer"}"; emptyList() }
        val garages = req.garages ?: try { NlParking.near(app, req.lat, req.lon, req.radiusM + 100, hourOpts, req.start) } catch (e: Exception) { emptyList() }

        // Chargers within walking distance.
        val ck = String.format(Locale.US, "%.4f,%.4f,%.0f", req.lat, req.lon, req.radiusM)
        var chargersFailed = false
        val st = chargers[ck] ?: try {
            NdwApi.around(req.lat, req.lon, req.radiusM).filter { Geo.distanceM(req.lat, req.lon, it.lat, it.lon) <= req.radiusM }.also { chargers[ck] = it }
        } catch (e: Exception) { chargersFailed = true; emptyList() }
        progress(Step.CHARGERS, if (chargersFailed) "didn't load" else "${st.size} chargers")

        // Weather (cold costs range), your home price, your battery.
        val tempC = temp(req.lat, req.lon)
        val (home, homeLabel) = home(app)
        val bat = battery(app, req, tempC)
        progress(Step.WEATHER, tempC?.let { String.format(Locale.US, "%.0f °C%s", it, if (it < 5) ", cold" else "") } ?: "range ok")

        // Real walking routes to every charger, then every option priced and walked.
        Walking.prefetch(req.lat, req.lon, st.map { it.lat to it.lon }, setOrigin = false)
        // Every regulated area nearby (permit, special, unpriced paid), so a charger there is never called free.
        val regulated = if (st.isEmpty()) null else try { NlZones.regulatedRings(app, req.lat, req.lon, req.radiusM + 300) } catch (e: Exception) { null }
        val opts = ParkCharge.options(st, { s -> Tariffs.lookup(app, s.tariffIds, s.powerKw) }, req.lat, req.lon, zones, garages, req.hours, req.car.acKw, bat.wantKwh, regulated)

        // What you'd pay just to park: free at work if you said so, the screen's own pick, or the cheapest nearby.
        val work = Store.place(app, "work")
        val atFreeWork = work != null && Store.workFreeParking(app) && Geo.distanceM(req.lat, req.lon, work.lat, work.lon) <= 400
        val parkOnly = when {
            atFreeWork -> 0.0 to "your free parking at work"
            req.parkOnly != null -> req.parkOnly
            else -> ParkCharge.parkOnlyCheapest(zones, garages, req.hours)
        }
        val sources = listOf(
            when {
                officialFailed != null -> Source("Parking", Trust.ESTIMATE, "official register didn't answer")
                NlZones.lastStale -> Source("Parking", Trust.SAVED, "RDW, saved copy" + (NlZones.bundledDate(app)?.let { " ($it)" } ?: ""))
                else -> Source("Parking", Trust.OFFICIAL, "RDW official tariffs")
            },
            when {
                chargersFailed -> Source("Chargers", Trust.ESTIMATE, "didn't load")
                opts.any { it.tariff?.estimate == true } -> Source("Chargers", Trust.ESTIMATE, "NDW, some prices estimated (≈)")
                Tariffs.card != null -> Source("Chargers", Trust.OFFICIAL, "NDW, your ${Tariffs.card!!.name} card's rates")
                else -> Source("Chargers", Trust.OFFICIAL, "NDW published prices")
            },
            if (Walking.lastError == null) Source("Walking", Trust.COMMUNITY, "real routes (OpenStreetMap)")
            else Source("Walking", Trust.ESTIMATE, "≈ straight-line estimate"),
            Source("Home", if (home != null) Trust.OFFICIAL else Trust.ESTIMATE, home?.let { "${ParkCharge.money(it)}/kWh ($homeLabel)" } ?: "not set"),
        )
        return Plan(req, st, opts, bat, home, homeLabel, tempC, parkOnly, zones, garages, officialFailed, chargersFailed, sources)
    }

    /** Your yardstick: the home price you set, or your main charger's published price until you do. */
    fun home(ctx: Context): Pair<Double?, String> {
        Store.homePrice(ctx).takeIf { it > 0 }?.let { return it to "home" }
        val m = Store.mainFav(ctx) ?: return null to "home"
        val t = try { Tariffs.lookup(ctx, m.tariffIds, m.powerKw) } catch (e: Exception) { null }
        return t?.takeIf { !it.estimate }?.perKwh to m.name
    }

    /** Can you get home from here? Uses the weather: cold weather costs range and needs a bigger buffer. */
    fun battery(ctx: Context, req: Request, tempC: Double?): ParkCharge.Battery {
        val home = Store.place(ctx, "home") ?: Store.mainFav(ctx)?.let { Place(it.name, it.lat, it.lon) }
        val km = home?.let { Geo.distanceM(req.lat, req.lon, it.lat, it.lon) / 1000.0 } ?: 0.0
        return ParkCharge.battery(req.batteryPct, req.targetPct, req.car.usableKwh, km, req.car.whPerKm, tempC)
    }

    /** Current temperature, kept 30 minutes per ~1 km. */
    private fun temp(lat: Double, lon: Double): Double? {
        val k = String.format(Locale.US, "%.2f,%.2f", lat, lon)
        temps[k]?.let { (t, at) -> if (System.currentTimeMillis() - at < 30 * 60_000L) return t }
        val t = try { Weather.currentTempC(lat, lon) } catch (e: Exception) { null }
        temps[k] = t to System.currentTimeMillis()
        return t
    }
}
