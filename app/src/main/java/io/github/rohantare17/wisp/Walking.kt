package io.github.rohantare17.wisp

import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Real walking distances (OpenStreetMap foot routing, FOSSGIS server: free, no key, fair use).
 * One "table" request measures every candidate from the destination at once, so a search costs
 * one or two calls. Straight lines got people sent across the Beneluxbaan: never again.
 * When the router can't be reached, we fall back to straight line × 1.35 and say it's an estimate.
 */
object Walking {
    private const val TABLE = "https://routing.openstreetmap.de/routed-foot/table/v1/driving/"
    const val DETOUR = 1.35
    private val cache = ConcurrentHashMap<String, Double>()
    /** Where the current search walks to (set by prefetch); used by rows that only know their own point. */
    @Volatile var origin: Pair<Double, Double>? = null
    @Volatile var lastError: String? = null

    private fun k(a: Double, b: Double, c: Double, d: Double) = String.format(Locale.US, "%.5f,%.5f>%.5f,%.5f", a, b, c, d)

    /** Routed metres from [fromLat],[fromLon] to a point, if measured. */
    fun routed(fromLat: Double, fromLon: Double, lat: Double, lon: Double): Double? = cache[k(fromLat, fromLon, lat, lon)]

    /** Walking metres: routed when we have it, else the straight-line estimate. */
    fun meters(fromLat: Double, fromLon: Double, lat: Double, lon: Double, straight: Double = Geo.distanceM(fromLat, fromLon, lat, lon)): Double =
        if (straight <= 1.0) 0.0 else routed(fromLat, fromLon, lat, lon) ?: straight * DETOUR

    /** Same, from the current search's destination. */
    fun fromOrigin(lat: Double, lon: Double, straight: Double): Double {
        val o = origin ?: return if (straight <= 1.0) 0.0 else straight * DETOUR
        return meters(o.first, o.second, lat, lon, straight)
    }

    fun isRouted(lat: Double, lon: Double): Boolean = origin?.let { routed(it.first, it.second, lat, lon) } != null

    /** Measure walking routes from the destination to every point (batched; best effort, never throws). */
    fun prefetch(fromLat: Double, fromLon: Double, points: List<Pair<Double, Double>>, setOrigin: Boolean = true) {
        if (setOrigin) origin = fromLat to fromLon
        val todo = points.filter { routed(fromLat, fromLon, it.first, it.second) == null && Geo.distanceM(fromLat, fromLon, it.first, it.second) > 1.0 }
            .distinctBy { k(fromLat, fromLon, it.first, it.second) }
        if (todo.isEmpty()) return
        for (chunk in todo.chunked(80)) {
            try {
                val coords = (listOf(fromLat to fromLon) + chunk).joinToString(";") { String.format(Locale.US, "%.6f,%.6f", it.second, it.first) }
                val body = Http.getText("$TABLE$coords?sources=0&annotations=distance", 15_000)
                val j = JSONObject(body)
                if (j.optString("code") != "Ok") { lastError = j.optString("code"); continue }
                val row = j.optJSONArray("distances")?.optJSONArray(0) ?: continue
                // The router walks from the nearest path; add the bit from the point to that path.
                val dest = j.optJSONArray("destinations")
                for (i in chunk.indices) {
                    if (row.isNull(i + 1)) continue
                    var d = row.optDouble(i + 1)
                    if (d.isNaN()) continue
                    d += dest?.optJSONObject(i + 1)?.optDouble("distance")?.takeIf { !it.isNaN() } ?: 0.0
                    val p = chunk[i]
                    cache[k(fromLat, fromLon, p.first, p.second)] = d
                }
                lastError = null
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            }
        }
    }
}
