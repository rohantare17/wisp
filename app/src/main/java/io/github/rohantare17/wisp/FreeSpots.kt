package io.github.rohantare17.wisp

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/**
 * "Probably free" street parking, found by elimination (6 Dec 2026, Rohan's idea after the Holiday Inn case):
 *  1. the municipality mapped a parking surface there (BGT "parkeervlak", PDOK open data, CC-BY 4.0), and
 *  2. it is not in or right next to any regulated area in the official register (RDW): paid, blue zone,
 *     residents' permit, or other special use.
 * If the register can't be read, no free spots are offered at all: we never call something free on missing data.
 * Shown as "Probably free · check signs" (local signs and your tips win).
 */
object FreeSpots {
    data class Spot(val street: String, val lat: Double, val lon: Double, val areaM2: Double)

    private const val BGT = "https://api.pdok.nl/lv/bgt/ogc/v1/collections/wegdeel/items"
    private const val REVERSE = "https://api.pdok.nl/bzk/locatieserver/search/v3_1/reverse"
    /** Why the last search found nothing (for the report), or null. */
    @Volatile var lastNote: String? = null

    private const val TILE_LAT = 0.003
    private const val TILE_LON = 0.005

    /** The fixed tiles that cover a circle (usually 1 to 4). */
    internal fun tilesAround(lat: Double, lon: Double, radiusM: Double): List<Pair<Double, Double>> {
        val dLat = radiusM / 111_320.0
        val dLon = radiusM / (111_320.0 * Math.cos(Math.toRadians(lat)))
        fun snap(v: Double, step: Double) = Math.floor(v / step) * step
        val out = ArrayList<Pair<Double, Double>>()
        var a = snap(lat - dLat, TILE_LAT)
        while (a < lat + dLat) {
            var b = snap(lon - dLon, TILE_LON)
            while (b < lon + dLon) { out.add(Math.round(a * 1e4) / 1e4 to Math.round(b * 1e4) / 1e4); b += TILE_LON }
            a += TILE_LAT
        }
        return out
    }

    fun near(ctx: Context?, lat: Double, lon: Double, radiusM: Double = 300.0): List<Spot> {
        lastNote = null
        val restricted = try { NlZones.regulatedRings(ctx, lat, lon, radiusM + 150) } catch (e: Exception) {
            lastNote = "register unavailable: ${e.message}"; return emptyList()
        }
        // Parking surfaces from fixed map tiles: compact cache on the phone (a few KB per tile), fetched in parallel.
        val tiles = tilesAround(lat, lon, radiusM)
        val got = tiles.map { (tLat, tLon) -> pool.submit<List<Triple<Double, Double, Double>>?> { tile(ctx, tLat, tLon) } }
            .map { try { it.get(50, java.util.concurrent.TimeUnit.SECONDS) } catch (e: Exception) { null } }
        if (got.all { it == null }) { lastNote = "parking surfaces unavailable"; return emptyList() }
        val cands = ArrayList<Spot>()
        for ((cLat, cLon, area) in got.filterNotNull().flatten()) {
            if (Geo.distanceM(lat, lon, cLat, cLon) > radiusM) continue
            // Ruled out: inside any regulated area, or within 15 m of one (outlines follow street middles).
            if (restricted.any { (_, rings) -> NlZones.containsAny(rings, cLat, cLon) || NlZones.edgeDistanceM(rings, cLat, cLon) < 15 }) continue
            cands.add(Spot("", cLat, cLon, area))
        }
        // One spot per street stretch: nearest first, at least 80 m apart, at most 4.
        val picked = ArrayList<Spot>()
        for (c in cands.sortedBy { Geo.distanceM(lat, lon, it.lat, it.lon) }) {
            if (picked.any { Geo.distanceM(it.lat, it.lon, c.lat, c.lon) < 80 }) continue
            picked.add(c); if (picked.size == 4) break
        }
        if (cands.isEmpty()) lastNote = "no unregulated parking surfaces within ${radiusM.toInt()} m"
        return picked.map { sp -> pool.submit<Spot> { sp.copy(street = street(ctx, sp.lat, sp.lon) ?: "Street parking") } }
            .map { f -> try { f.get(10, java.util.concurrent.TimeUnit.SECONDS) } catch (e: Exception) { null } }
            .mapIndexed { i, sp -> sp ?: picked[i].copy(street = "Street parking") }
    }

    /** Street name at a point (PDOK address service), cached. */
    private fun street(ctx: Context?, lat: Double, lon: Double): String? = try {
        val url = String.format(Locale.US, "%s?lat=%.6f&lon=%.6f&type=adres&rows=1&fl=straatnaam", REVERSE, lat, lon)
        val body = Http.getCached(ctx, url, 180 * Http.DAY, String.format(Locale.US, "street:%.4f,%.4f", lat, lon), 8_000)
        JSONObject(body).optJSONObject("response")?.optJSONArray("docs")?.optJSONObject(0)?.optString("straatnaam")?.takeIf { it.isNotBlank() }
    } catch (e: Exception) { null }

    private val pool = java.util.concurrent.Executors.newFixedThreadPool(4)

    /**
     * One map tile's parking surfaces as (lat, lon, m²). BGT sends every attribute of every surface (~6 KB each and
     * it can't be trimmed), so only these three numbers are kept: a few KB per tile, cached a month, older copy used
     * when the service is down.
     */
    private fun tile(ctx: Context?, tLat: Double, tLon: Double): List<Triple<Double, Double, Double>>? {
        val f = ctx?.let { java.io.File(java.io.File(it.applicationContext.cacheDir, "bgt").apply { mkdirs() }, String.format(Locale.US, "%.4f_%.4f.txt", tLat, tLon)) }
        fun read(): List<Triple<Double, Double, Double>>? = try {
            f?.readLines()?.mapNotNull { l -> l.split(",").takeIf { it.size == 3 }?.let { Triple(it[0].toDouble(), it[1].toDouble(), it[2].toDouble()) } }
        } catch (e: Exception) { null }
        if (f != null && f.exists() && System.currentTimeMillis() - f.lastModified() < 30 * Http.DAY) read()?.let { return it }
        val url = String.format(Locale.US, "%s?f=json&functie=parkeervlak&limit=1000&bbox=%.4f,%.4f,%.4f,%.4f", BGT, tLon, tLat, tLon + TILE_LON, tLat + TILE_LAT)
        val body = try { Http.getText(url, 45_000) } catch (e: Exception) { return if (f != null && f.exists()) read() else null }
        val feats = try { JSONObject(body).optJSONArray("features") } catch (e: Exception) { null } ?: return if (f != null && f.exists()) read() else null
        val out = ArrayList<Triple<Double, Double, Double>>()
        for (i in 0 until feats.length()) {
            val ft = feats.optJSONObject(i) ?: continue
            val pr = ft.optJSONObject("properties") ?: continue
            if (pr.optString("functie") != "parkeervlak") continue
            if (!pr.isNull("eind_registratie") && pr.optString("eind_registratie").isNotBlank()) continue   // no longer exists
            val ring = ft.optJSONObject("geometry")?.optJSONArray("coordinates")?.optJSONArray(0) ?: continue
            val pts = (0 until ring.length()).mapNotNull { k -> ring.optJSONArray(k)?.let { it.optDouble(1) to it.optDouble(0) } }
            if (pts.size < 3) continue
            val area = areaM2(pts)
            if (area < 10) continue   // smaller than one car
            out.add(Triple(pts.sumOf { it.first } / pts.size, pts.sumOf { it.second } / pts.size, area))
        }
        try { f?.writeText(out.joinToString("\n") { String.format(Locale.US, "%.6f,%.6f,%.0f", it.first, it.second, it.third) }) } catch (_: Exception) { }
        return out
    }

    /** Background (daily, Settings → Download now): have the parking surfaces of an area on the phone. */
    fun prefetch(ctx: Context, lat: Double, lon: Double, radiusM: Double) {
        tilesAround(lat, lon, radiusM).map { (a, b) -> pool.submit { tile(ctx, a, b) } }.forEach { try { it.get(60, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) { } }
    }

    private fun areaM2(pts: List<Pair<Double, Double>>): Double {
        val lat0 = pts[0].first
        val kx = 111_320.0 * Math.cos(Math.toRadians(lat0)); val ky = 110_540.0
        var a = 0.0
        for (i in pts.indices) {
            val (y1, x1) = pts[i]; val (y2, x2) = pts[(i + 1) % pts.size]
            a += (x1 * kx) * (y2 * ky) - (x2 * kx) * (y1 * ky)
        }
        return Math.abs(a) / 2
    }
}
