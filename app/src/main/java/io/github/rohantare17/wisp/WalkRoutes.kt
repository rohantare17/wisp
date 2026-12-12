package io.github.rohantare17.wisp

import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * The path of a walk, for drawing it on the map: only for the few steps of the walk ladder, never for every car park.
 * Same open router as [Walking] (FOSSGIS OSRM, foot profile). Cached; a straight line when the router is unreachable.
 */
object WalkRoutes {
    private const val ROUTE = "https://routing.openstreetmap.de/routed-foot/route/v1/driving/"
    private val cache = ConcurrentHashMap<String, List<Pair<Double, Double>>>()

    private fun key(a: Double, b: Double, c: Double, d: Double) = String.format(Locale.US, "%.5f,%.5f>%.5f,%.5f", a, b, c, d)

    /** Cached path from the car park to the place, or null when not fetched yet. */
    fun cached(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double) = cache[key(fromLat, fromLon, toLat, toLon)]

    /** Blocking: call off the main thread. Points as (lat, lon), from the car park to the place. */
    fun path(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): List<Pair<Double, Double>> {
        val k = key(fromLat, fromLon, toLat, toLon)
        cache[k]?.let { return it }
        val straight = listOf(fromLat to fromLon, toLat to toLon)
        val url = ROUTE + String.format(Locale.US, "%.6f,%.6f;%.6f,%.6f", fromLon, fromLat, toLon, toLat) +
            "?overview=full&geometries=geojson&steps=false"
        val pts = try {
            val coords = JSONObject(Http.getText(url, 10_000)).optJSONArray("routes")?.optJSONObject(0)
                ?.optJSONObject("geometry")?.optJSONArray("coordinates")
            if (coords == null || coords.length() < 2) null
            else (0 until coords.length()).map { i -> coords.getJSONArray(i).let { it.getDouble(1) to it.getDouble(0) } }
        } catch (e: Exception) { null }
        return (pts ?: straight).also { if (pts != null) cache[k] = it }
    }
}
