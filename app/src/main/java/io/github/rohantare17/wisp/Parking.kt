package io.github.rohantare17.wisp

import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.cos

/** A car park from OpenStreetMap. */
data class ParkingSpot(
    val name: String,
    val kind: String,          // "Garage", "Underground", "Car park", "P+R", ...
    val lat: Double,
    val lon: Double,
    val fee: Boolean?,         // true = paid, false = free, null = unknown
    val chargeText: String?,   // raw OSM "charge" text, e.g. "€2.50/hour"
    val perHour: Double?,      // parsed from chargeText
    val perDay: Double?,       // parsed from chargeText
    val capacity: Int?,
    val evSpaces: Int?,
    val openingHours: String?,
    val operator: String?,
    val access: String?,       // e.g. "customers"
    val distanceM: Double,
) {
    /** Estimated cost for [hours], or 0 for free, or null if unknown. */
    fun costFor(hours: Double): Double? {
        if (fee == false) return 0.0
        val h = perHour?.let { it * hours }
        val d = perDay?.let { it * Math.ceil(hours / 24.0) }
        return listOfNotNull(h, d).minOrNull()
    }
}

/**
 * OpenStreetMap via the Overpass API: car parks anywhere in Europe (free, no key).
 * Prices are only present where volunteers tagged them, so "free" and "known price" come first.
 */
object Parking {
    private const val OVERPASS = "https://overpass-api.de/api/interpreter?data="

    fun near(ctx: android.content.Context, lat: Double, lon: Double, radiusM: Double): List<ParkingSpot> {
        val q = String.format(
            Locale.US,
            "[out:json][timeout:25];(nwr[\"amenity\"=\"parking\"](around:%.0f,%.6f,%.6f);nwr[\"amenity\"=\"fuel\"](around:%.0f,%.6f,%.6f););out center tags 400;",
            radiusM, lat, lon, radiusM + 100, lat, lon
        )
        // Car parks rarely change: cache a week, keyed on a ~100 m grid so nearby searches reuse it.
        val key = String.format(Locale.US, "osm2:%.3f,%.3f,%.0f", lat, lon, radiusM)
        val body = Overpass.get(ctx, q, 7 * Http.DAY, key)
        val els = JSONObject(body).optJSONArray("elements") ?: return emptyList()
        val out = ArrayList<ParkingSpot>()
        // Petrol stations: the "car park" there is the shop's or a trailer-rental spot, not for a day's parking.
        val fuel = ArrayList<Pair<Double, Double>>()
        for (i in 0 until els.length()) {
            val e = els.optJSONObject(i) ?: continue
            if (e.optJSONObject("tags")?.optString("amenity") != "fuel") continue
            val la = if (e.has("lat")) e.optDouble("lat") else e.optJSONObject("center")?.optDouble("lat") ?: continue
            val lo = if (e.has("lon")) e.optDouble("lon") else e.optJSONObject("center")?.optDouble("lon") ?: continue
            fuel.add(la to lo)
        }
        for (i in 0 until els.length()) {
            val e = els.optJSONObject(i) ?: continue
            val tags = e.optJSONObject("tags") ?: continue
            if (tags.optString("amenity") != "parking") continue
            val access = tags.optString("access").ifBlank { null }
            if (access in NOT_PUBLIC) continue
            if (tags.optString("parking") == "street_side" && tags.optString("name").isBlank()) continue

            val la = if (e.has("lat")) e.optDouble("lat") else e.optJSONObject("center")?.optDouble("lat") ?: continue
            val lo = if (e.has("lon")) e.optDouble("lon") else e.optJSONObject("center")?.optDouble("lon") ?: continue

            if (tags.optString("name").isBlank() && fuel.any { Geo.distanceM(la, lo, it.first, it.second) < 60 }) continue
            val feeTag = tags.optString("fee").lowercase()
            val fee = when {
                feeTag == "no" -> false
                feeTag.isNotBlank() -> true   // yes / conditional values
                else -> null
            }
            val charge = tags.optString("charge").ifBlank { null }
            val (perHour, perDay) = parseCharge(charge)
            val kind = when {
                tags.optString("park_ride").let { it.isNotBlank() && it != "no" } -> "P+R"
                tags.optString("parking") == "multi-storey" -> "Parking garage"
                tags.optString("parking") == "underground" -> "Underground garage"
                tags.optString("parking") == "street_side" -> "Street parking"
                else -> "Car park"
            }
            out.add(
                ParkingSpot(
                    name = tags.optString("name").ifBlank { kind },
                    kind = kind,
                    lat = la, lon = lo,
                    fee = fee,
                    chargeText = charge,
                    perHour = perHour,
                    perDay = perDay,
                    capacity = tags.optString("capacity").toIntOrNull(),
                    evSpaces = tags.optString("capacity:charging").toIntOrNull(),
                    openingHours = tags.optString("opening_hours").ifBlank { null },
                    operator = tags.optString("operator").ifBlank { null },
                    access = access,
                    distanceM = Geo.distanceM(lat, lon, la, lo),
                )
            )
        }
        return out.filter { it.distanceM <= radiusM * 1.05 }
    }

    private val NOT_PUBLIC = setOf("private", "no", "permit", "delivery", "employees", "staff", "agricultural", "forestry", "military")

    private val HOUR = Regex("""^(h|hr|hrs|hour|hours|uur|std|stunde|stunden|heure|heures|60\s?min)""")
    private val DAY = Regex("""^(d|day|days|dag|tag|jour|24\s?h)""")
    private val AMOUNT = Regex("""(?:€|eur)?\s*(\d+(?:[.,]\d{1,2})?)\s*(?:€|eur)?\s*(?:/|per|pro|par)\s*(?:1\s*)?([a-z0-9 ]{1,8})""")

    /** Best-effort parse of OSM charge text like "€2.50/hour; €15/day" or "2,50 EUR/h". */
    fun parseCharge(text: String?): Pair<Double?, Double?> {
        if (text.isNullOrBlank()) return null to null
        val t = text.lowercase()
        var hour: Double? = null
        var day: Double? = null
        for (m in AMOUNT.findAll(t)) {
            val v = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: continue
            val unit = m.groupValues[2].trim()
            when {
                HOUR.containsMatchIn(unit) -> hour = minOf(hour ?: v, v)
                DAY.containsMatchIn(unit) -> day = minOf(day ?: v, v)
            }
        }
        return hour to day
    }

    /** Free first, then known cheapest cost for [hours], then paid-unknown, then unknown; distance breaks ties. */
    fun sort(list: List<ParkingSpot>, hours: Double): List<ParkingSpot> = list.sortedWith(
        compareBy<ParkingSpot>(
            {
                when {
                    it.fee == false -> 0
                    it.costFor(hours) != null -> 1
                    it.fee == true -> 2
                    else -> 3
                }
            },
            { it.costFor(hours) ?: 0.0 },
            { it.distanceM }
        )
    )

    /** Bounding box roughly covering Europe, for place search. */
    const val EUROPE_BBOX = "-25,34,45,72"

    @Suppress("unused")
    fun degLon(lat: Double, m: Double) = m / (111_320.0 * cos(Math.toRadians(lat)))
}
