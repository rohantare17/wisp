package io.github.rohantare17.wisp

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** One public charge point location from the NDW feed. */
data class Station(
    val id: String,
    val address: String,
    val lat: Double,
    val lon: Double,
    val operator: String,
    val available: Int,
    val total: Int,
    val powerKw: Double,
    val fast: Boolean,
    val tariffIds: List<String>,
    val sourceUpdated: Long,
)

object Http {
    fun open(url: String, accept: String = "application/json", timeoutMs: Int = 60_000, attempt: Int = 0): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = minOf(15_000, timeoutMs)
        c.readTimeout = timeoutMs
        c.setRequestProperty("Accept", accept)
        c.setRequestProperty("Accept-Encoding", "identity")
        c.setRequestProperty("User-Agent", "Wisp-Android/3.0 (+https://github.com/rohantare17)")
        val code = c.responseCode
        // "Too many requests" / busy: wait a moment and try again (twice), instead of failing the answer.
        if ((code == 429 || code == 503) && attempt < 2) {
            c.disconnect()
            Thread.sleep(1500L * (attempt + 1))
            return open(url, accept, timeoutMs, attempt + 1)
        }
        if (code != 200) {
            c.disconnect()
            throw IOException("Server returned HTTP $code")
        }
        return c
    }

    fun getText(url: String, timeoutMs: Int = 60_000): String {
        val c = open(url, timeoutMs = timeoutMs)
        try {
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** How often an older saved copy was used because the server didn't answer (callers compare before/after). */
    @Volatile var staleCount = 0

    /** GET with an on-phone cache: reuse the saved answer if it's younger than [maxAgeMs]. */
    private val refresher = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val refreshing = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * [staleOkMs] > 0: a saved copy younger than that is returned AT ONCE, and refreshed in the background if older
     * than [maxAgeMs]. You never wait for a slow or unreachable server when a usable copy is on the phone.
     */
    fun getCached(ctx: android.content.Context?, url: String, maxAgeMs: Long, key: String = url, timeoutMs: Int = 60_000, staleOkMs: Long = 0): String {
        if (ctx == null) return getText(url, timeoutMs)   // live test on the build machine: no phone cache
        val dir = java.io.File(ctx.applicationContext.cacheDir, "http").apply { mkdirs() }
        val f = java.io.File(dir, Integer.toHexString(key.hashCode()) + "_" + key.length)
        val age = if (f.exists()) System.currentTimeMillis() - f.lastModified() else Long.MAX_VALUE
        if (age < maxAgeMs) {
            try { return f.readText() } catch (_: Exception) { }
        }
        if (age < staleOkMs) {
            try {
                val body = f.readText()
                if (refreshing.add(key)) refresher.execute {
                    try { val fresh = getText(url, timeoutMs); f.writeText(fresh) } catch (_: Exception) { } finally { refreshing.remove(key) }
                }
                return body
            } catch (_: Exception) { }
        }
        return try {
            val body = getText(url, timeoutMs)
            try { f.writeText(body) } catch (_: Exception) { }
            body
        } catch (e: Exception) {
            if (f.exists()) { staleCount++; f.readText() } else throw e   // offline: fall back to an older copy
        }
    }

    const val HOUR = 3_600_000L
    const val DAY = 24 * HOUR
}

/**
 * OpenStreetMap's Overpass API is free but often busy. Try the main server, then public mirrors,
 * and only accept a real JSON answer. Results are cached on the phone.
 */
object Overpass {
    private val SERVERS = listOf(
        "https://overpass-api.de/api/interpreter?data=",
        "https://overpass.kumi.systems/api/interpreter?data=",
        "https://overpass.private.coffee/api/interpreter?data=",
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter?data=",
    )

    /** Why the last call failed, per server, e.g. "overpass-api.de: HTTP 429". Shown in the app to help diagnose. */
    @Volatile var lastError: String? = null

    /**
     * Map data from OpenStreetMap, saved on the phone for [maxAgeMs]. Only VALID data is saved: before 6 Dec an
     * error page from one server was saved as if it were data, and every server then "failed" for a week.
     */
    fun get(ctx: android.content.Context?, query: String, maxAgeMs: Long, key: String): String {
        val f = ctx?.let { java.io.File(java.io.File(it.applicationContext.cacheDir, "overpass").apply { mkdirs() }, Integer.toHexString(key.hashCode()) + "_" + key.length) }
        if (f != null && f.exists()) {
            val old = try { f.readText() } catch (_: Exception) { "" }
            if (valid(old) && System.currentTimeMillis() - f.lastModified() < maxAgeMs) return old
            if (!valid(old)) f.delete()
        }
        val errors = ArrayList<String>()
        // Two rounds over all servers: they're often briefly busy at the same moment.
        for (round in 0..1) for (server in SERVERS) {
            if (round == 1 && server == SERVERS.first()) Thread.sleep(2000)
            val host = server.substringAfter("//").substringBefore("/")
            try {
                val body = post(server.substringBefore("?"), query)
                if (valid(body)) {
                    lastError = null
                    try { f?.writeText(body) } catch (_: Exception) { }
                    return body
                }
                errors.add("$host: " + reason(body))
            } catch (e: Exception) {
                errors.add("$host: " + (e.message ?: e.javaClass.simpleName).take(60))
            }
        }
        lastError = errors.joinToString("; ")
        // Offline or all busy: an older valid copy is better than nothing.
        f?.takeIf { it.exists() }?.readText()?.takeIf { valid(it) }?.let { return it }
        throw IOException("Map servers unavailable ($lastError)")
    }

    private fun valid(body: String) = body.trimStart().startsWith("{") && try { JSONObject(body).has("elements") } catch (_: Exception) { false }

    /** The server's own words from an error page, e.g. "rate_limited" or "Query timed out". */
    private fun reason(body: String): String {
        val txt = body.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
        return when {
            txt.contains("rate_limited", true) || txt.contains("Too Many", true) -> "too many requests"
            txt.contains("timed out", true) || txt.contains("timeout", true) -> "busy (timed out)"
            txt.isBlank() -> "empty answer"
            else -> txt.substringAfter("Error:", txt).take(60)
        }
    }

    /** The standard way to send an Overpass query: a form post (no spaces mangled in a long web address). */
    private fun post(url: String, query: String): String {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 25_000
        c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        c.setRequestProperty("User-Agent", "Wisp-Android/3.0 (+https://github.com/rohantare17)")
        try {
            c.outputStream.use { it.write(("data=" + java.net.URLEncoder.encode(query, "UTF-8")).toByteArray()) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else (c.errorStream ?: throw IOException("HTTP $code"))
            val body = stream.bufferedReader().use { it.readText() }
            if (code !in 200..299 && !valid(body)) throw IOException("HTTP $code: " + reason(body))
            return body
        } finally { c.disconnect() }
    }

    /** One plain sentence for the app. */
    fun friendly(): String = when {
        lastError == null -> "the map servers didn't answer"
        lastError!!.contains("too many") -> "the map servers are busy (too many requests)"
        lastError!!.contains("timed out") || lastError!!.contains("timeout", true) -> "the map servers are busy"
        else -> "the map servers didn't answer"
    }
}

/** NDW DOT-NL: national open data on public charge points (live availability). */
object NdwApi {
    private const val BASE =
        "https://dotnl.ndw.nu/api/rest/geojson/dynamic-road-status/charge-point-data/v1/features?bbox="

    fun box(minLon: Double, minLat: Double, maxLon: Double, maxLat: Double): List<Station> {
        val bbox = String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", minLon, minLat, maxLon, maxLat)
        return parse(Http.getText(BASE + bbox))
    }

    /** All chargers within [radiusM] metres of a point (square box; filter by distance afterwards). */
    fun around(lat: Double, lon: Double, radiusM: Double): List<Station> {
        val dLat = radiusM / 111_320.0
        val dLon = radiusM / (111_320.0 * cos(Math.toRadians(lat)))
        return box(lon - dLon, lat - dLat, lon + dLon, lat + dLat)
    }

    /** Fetch the chargers at these points: one request when they're close together, else one each. */
    fun forPoints(points: List<Pair<Double, Double>>): List<Station> {
        if (points.isEmpty()) return emptyList()
        val pad = 0.0015
        val minLat = points.minOf { it.first } - pad
        val maxLat = points.maxOf { it.first } + pad
        val minLon = points.minOf { it.second } - pad
        val maxLon = points.maxOf { it.second } + pad
        return if (maxLat - minLat < 0.1 && maxLon - minLon < 0.1) {
            box(minLon, minLat, maxLon, maxLat)
        } else {
            points.flatMap { (lat, lon) -> box(lon - pad, lat - pad, lon + pad, lat + pad) }
                .distinctBy { it.id }
        }
    }

    private fun parse(body: String): List<Station> {
        val features = JSONObject(body).optJSONArray("features") ?: return emptyList()
        val out = ArrayList<Station>()
        for (i in 0 until features.length()) {
            val f = features.optJSONObject(i) ?: continue
            val props = f.optJSONObject("properties") ?: continue
            val coords = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
            if (coords.length() < 2) continue

            var available = 0
            var total = 0
            var power = 0.0
            var fast = false
            val tariffs = LinkedHashSet<String>()
            val avs = props.optJSONArray("availabilities") ?: JSONArray()
            for (j in 0 until avs.length()) {
                val a = avs.optJSONObject(j) ?: continue
                available += a.optInt("available", 0)
                total += a.optInt("total", 0)
                val kw = a.optDouble("power_max", 0.0) / 1000.0
                if (kw > power) power = kw
                if (a.optString("power_type").startsWith("DC") || kw >= 50.0) fast = true
                val ids = a.optJSONArray("tariff_ids")
                if (ids != null) for (k in 0 until ids.length()) tariffs.add(ids.optString(k))
            }
            val updated = try {
                java.time.Instant.parse(props.optString("last_updated")).toEpochMilli()
            } catch (_: Exception) { 0L }
            val operator = props.optString("operator_name").ifBlank { props.optString("owner_name") }

            out.add(
                Station(
                    id = f.optString("id"),
                    address = props.optString("address").ifBlank { "Charger" },
                    lat = coords.optDouble(1),
                    lon = coords.optDouble(0),
                    operator = operator.ifBlank { "Unknown operator" },
                    available = available,
                    total = total,
                    powerKw = power,
                    fast = fast,
                    // Tariff ids are only unique per operator ("WS020" exists at several), so prefix the
                    // operator's party ("NL-ENE") from the charger id: "NL-ENE|WS020".
                    tariffIds = tariffs.filter { it.isNotBlank() }.map { t -> Tariffs.partyOf(f.optString("id"))?.let { "$it|$t" } ?: t },
                    sourceUpdated = updated,
                )
            )
        }
        return out
    }
}

/** kind: what the map calls it ("country", "state", "city", ...), empty when unknown. */
data class Place(val name: String, val lat: Double, val lon: Double, val kind: String = "")

object Geo {
    /**
     * Finds addresses AND named places (companies, stations, landmarks, e.g. "Philips Stadion").
     * Queries with numbers (house numbers, postcodes) go to PDOK first; names go to Photon first.
     * Each falls back to the other.
     */
    fun search(q: String): List<Place> {
        val hasNumber = q.any { it.isDigit() } && stationCity(q) == null
        val places: (String) -> List<Place> = { searchPlaces(it) }
        val first = if (hasNumber) ::searchAddress else places
        val second = if (hasNumber) places else ::searchAddress
        val a = try { first(q) } catch (_: Exception) { emptyList() }
        if (a.isNotEmpty()) return a
        return second(q) // let the second one throw so the caller can show a connection error
    }

    /** Does a result look like what was asked? Its label must contain the query's first real word. */
    private fun relevant(q: String, p: Place): Boolean {
        val words = q.lowercase(Locale.ROOT).split(Regex("[^\\p{L}0-9]+")).filter { it.length >= 3 && it !in setOf("the", "near", "naar", "bij") }
        if (words.isEmpty()) return true
        return p.name.lowercase(Locale.ROOT).contains(words.first())
    }

    /** Where searches are nudged towards (home, or the main charger). Set by the app. */
    @Volatile var bias: Place? = null

    private val COUNTRIES = linkedMapOf(
        "the netherlands" to "NL", "netherlands" to "NL", "nederland" to "NL", "holland" to "NL",
        "belgium" to "BE", "belgie" to "BE", "belgië" to "BE", "germany" to "DE", "duitsland" to "DE", "deutschland" to "DE",
        "france" to "FR", "frankrijk" to "FR", "austria" to "AT", "oostenrijk" to "AT", "österreich" to "AT",
        "switzerland" to "CH", "zwitserland" to "CH", "schweiz" to "CH", "italy" to "IT", "italie" to "IT", "italië" to "IT",
        "spain" to "ES", "spanje" to "ES", "portugal" to "PT", "luxembourg" to "LU", "luxemburg" to "LU",
        "denmark" to "DK", "denemarken" to "DK", "czech republic" to "CZ", "czechia" to "CZ", "tsjechie" to "CZ",
        "poland" to "PL", "polen" to "PL", "united kingdom" to "GB", "england" to "GB", "engeland" to "GB", "uk" to "GB",
        "norway" to "NO", "noorwegen" to "NO", "sweden" to "SE", "zweden" to "SE", "croatia" to "HR", "kroatie" to "HR",
        "slovenia" to "SI", "hungary" to "HU", "hongarije" to "HU",
    )

    /** "Innsbruck Austria" -> ("Innsbruck", "AT"). The country narrows the search instead of being searched for. */
    fun splitCountry(q: String): Pair<String, String?> {
        val lower = q.lowercase(Locale.ROOT)
        for ((name, code) in COUNTRIES) {
            val r = Regex("""(^|[\s,])${Regex.escape(name)}($|[\s,.!?])""")
            if (r.containsMatchIn(lower)) {
                val rest = lower.replace(r, " ").replace(Regex("""[\s,]+"""), " ").trim()
                return (if (rest.isBlank()) q.trim() else rest) to code
            }
        }
        return q.trim() to null
    }

    /** A Dutch postcode or "street + number": the government address register (PDOK) is most exact. */
    fun looksLikeDutchAddress(q: String) =
        Regex("""\b\d{4}\s?[a-zA-Z]{2}\b""").containsMatchIn(q) || Regex("""\p{L}{3,}\s+\d{1,4}[a-zA-Z]?\b""").containsMatchIn(q)

    /**
     * One search for everywhere (Europe): a country in the question limits results to that country,
     * Dutch addresses use PDOK, everything else is ranked by OpenStreetMap relevance nudged towards you.
     * Best match first; the rest are alternatives for "Not this place?".
     */
    fun searchSmart(q: String): List<Place> {
        val (query, country) = splitCountry(q)
        if (looksLikeDutchAddress(query) && (country == null || country == "NL") && stationCity(query) == null) {
            val a = try { searchAddress(query) } catch (e: Exception) { emptyList() }
            if (a.isNotEmpty() && relevant(query, a[0])) return a
        }
        stationCity(query)?.let { city ->
            val st = try { photonEu(city, country, "&osm_tag=railway:station") } catch (e: Exception) { emptyList() }
            st.filter { it.name.contains(city, true) }.ifEmpty { st }.let { if (it.isNotEmpty()) return it }
        }
        val hits = try { photonEu(query, country, "") } catch (e: Exception) { emptyList() }
        val good = hits.filter { relevant(query, it) }
        val out = (good + hits.filter { it !in good }).distinctBy { it.name }
        if (out.isNotEmpty()) return out
        return try { search(query) } catch (e: Exception) { emptyList() }
    }

    private fun photonEu(q: String, country: String?, extra: String): List<Place> {
        val b = bias
        val near = if (b != null) String.format(Locale.US, "&lat=%.4f&lon=%.4f&location_bias_scale=0.3&zoom=9", b.lat, b.lon) else ""
        val url = "https://photon.komoot.io/api/?limit=10&lang=en&bbox=${Parking.EUROPE_BBOX}$near$extra&q=" + URLEncoder.encode(q, "UTF-8")
        val features = JSONObject(Http.getText(url)).optJSONArray("features") ?: return emptyList()
        val out = ArrayList<Place>()
        for (i in 0 until features.length()) {
            val f = features.optJSONObject(i) ?: continue
            val c = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
            val p = f.optJSONObject("properties") ?: JSONObject()
            val cc = p.optString("countrycode")
            if (country != null && cc.isNotEmpty() && !cc.equals(country, true)) continue
            val street = listOf(p.optString("street"), p.optString("housenumber")).filter { it.isNotBlank() }.joinToString(" ")
            val label = listOf(p.optString("name"), street, p.optString("city").ifBlank { p.optString("county") },
                if (cc.equals("NL", true)) "" else p.optString("country"))
                .filter { it.isNotBlank() }.distinct().joinToString(", ")
            out.add(Place(label.ifBlank { q }, c.optDouble(1), c.optDouble(0), p.optString("osm_value")))
        }
        return out
    }

    /** Europe-wide place search (for parking abroad). */
    fun searchEurope(q: String): List<Place> = searchPlaces(q, europe = true)

    private val STATION_WORDS = Regex(
        """\b(the|train|railway|rail|central|centraal|trein|one|een|één|1|of|van|het)\b|\b(stations?|treinstation)\b""",
        RegexOption.IGNORE_CASE)

    /** "Eindhoven train station", "station Eindhoven", "Eindhoven one station" (voice) -> "Eindhoven". */
    fun stationCity(q: String): String? {
        if (!Regex("""station""", RegexOption.IGNORE_CASE).containsMatchIn(q)) return null
        return STATION_WORDS.replace(q, " ").replace(Regex("""[^\p{L}\s'-]"""), " ")
            .replace(Regex("""\s+"""), " ").trim().ifBlank { null }
    }

    fun searchPlaces(q: String, europe: Boolean = false): List<Place> {
        // Train stations: ask OpenStreetMap for railway stations in that town, so English or
        // mis-heard phrasing still finds e.g. "Eindhoven Centraal".
        stationCity(q)?.let { city ->
            val hits = try { photon(city, europe, "&osm_tag=railway:station") } catch (_: Exception) { emptyList() }
            val inTown = hits.filter { it.name.contains(city, ignoreCase = true) }
            if (inTown.isNotEmpty()) return inTown
            if (hits.isNotEmpty()) return hits
        }
        return photon(q, europe, "")
    }

    private fun photon(q: String, europe: Boolean, extra: String): List<Place> {
        val bbox = if (europe) Parking.EUROPE_BBOX else "3.2,50.7,7.3,53.6"
        val url = "https://photon.komoot.io/api/?limit=5&lang=en&bbox=$bbox$extra&q=" +
            URLEncoder.encode(q, "UTF-8")
        val features = JSONObject(Http.getText(url)).optJSONArray("features") ?: return emptyList()
        val out = ArrayList<Place>()
        for (i in 0 until features.length()) {
            val f = features.optJSONObject(i) ?: continue
            val c = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
            val p = f.optJSONObject("properties") ?: JSONObject()
            if (!europe && p.optString("countrycode").let { it.isNotEmpty() && it != "NL" }) continue
            val street = listOf(p.optString("street"), p.optString("housenumber")).filter { it.isNotBlank() }.joinToString(" ")
            val label = listOf(p.optString("name"), street, p.optString("city"), if (europe) p.optString("country") else "")
                .filter { it.isNotBlank() }.distinct().joinToString(", ")
            out.add(Place(label.ifBlank { q }, c.optDouble(1), c.optDouble(0)))
        }
        return out
    }

    /** PDOK Locatieserver: the Dutch government's free address search. */
    fun searchAddress(q: String): List<Place> {
        val url = "https://api.pdok.nl/bzk/locatieserver/search/v3_1/free?rows=5" +
            "&fl=weergavenaam,centroide_ll&q=" + URLEncoder.encode(q, "UTF-8")
        val docs = JSONObject(Http.getText(url)).optJSONObject("response")?.optJSONArray("docs")
            ?: return emptyList()
        val out = ArrayList<Place>()
        for (i in 0 until docs.length()) {
            val d = docs.optJSONObject(i) ?: continue
            val point = d.optString("centroide_ll") // "POINT(5.47 51.44)"
            val nums = point.substringAfter("(").substringBefore(")").trim().split(" ")
            if (nums.size < 2) continue
            val lon = nums[0].toDoubleOrNull() ?: continue
            val lat = nums[1].toDoubleOrNull() ?: continue
            out.add(Place(d.optString("weergavenaam"), lat, lon))
        }
        return out
    }

    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }

    /** Straight-line distance plus a rough walking time (streets are ~35% longer than a straight line). */
    fun away(m: Double): String {
        val walkMin = Math.round(m * 1.35 / 1000.0 / 5.0 * 60.0).coerceAtLeast(1)
        return "${format(m)} straight · ~$walkMin min walk"
    }

    fun format(m: Double): String =
        if (m < 1000) "${(m / 10).toInt() * 10} m" else String.format(Locale.US, "%.1f km", m / 1000)
}

/**
 * Usable battery (kWh), max AC/DC charging (kW) and real-world mixed consumption (Wh/km, mild weather).
 * Sources: ev-database.org and the EU Alternative Fuels Observatory; consumption figures are approximate.
 */
data class Car(val name: String, val usableKwh: Double, val acKw: Double, val dcKw: Double, val whPerKm: Double = 180.0)

object Cars {
    val list = listOf(
        Car("Kia EV5 (81.4 kWh)", 78.0, 11.0, 150.0, 190.0),
        Car("Kia EV5 (60.3 kWh)", 58.0, 11.0, 120.0, 187.0),
        Car("Kia EV3 Long Range", 78.0, 11.0, 128.0, 170.0),
        Car("Skoda Elroq 85", 77.0, 11.0, 175.0, 171.0),
        Car("Skoda Elroq 60", 59.0, 11.0, 165.0, 168.0),
        Car("Skoda Elroq 50", 52.0, 11.0, 145.0, 170.0),
        Car("Tesla Model Y Long Range", 75.0, 11.0, 250.0, 165.0),
        Car("Tesla Model 3 Long Range", 75.0, 11.0, 250.0, 145.0),
        Car("Volkswagen ID.3 Pro S", 77.0, 11.0, 175.0, 165.0),
        Car("Renault 5 (52 kWh)", 52.0, 11.0, 100.0, 155.0),
        Car("Renault 5 (40 kWh)", 40.0, 11.0, 80.0, 150.0),
        Car("Kia EV6 / Hyundai Ioniq 5 (84 kWh)", 80.0, 11.0, 240.0, 180.0),
        // Added in v7.2 (keep appending: the saved choice is an index into this list).
        // Usable battery, AC kW, peak DC kW, typical Wh/km. Approximate spec-sheet values; users confirm the battery.
        Car("Audi Q4 e-tron 45", 77.0, 11.0, 175.0, 180.0),
        Car("Audi Q6 e-tron", 94.9, 11.0, 270.0, 185.0),
        Car("BMW i4 eDrive40", 80.7, 11.0, 205.0, 165.0),
        Car("BMW i5 eDrive40", 81.2, 11.0, 205.0, 170.0),
        Car("BMW iX1 eDrive20", 64.7, 11.0, 130.0, 170.0),
        Car("BMW iX3", 74.0, 11.0, 150.0, 180.0),
        Car("BMW iX xDrive40", 71.0, 11.0, 150.0, 200.0),
        Car("BYD Atto 2", 45.1, 11.0, 65.0, 160.0),
        Car("BYD Atto 3", 60.5, 11.0, 88.0, 170.0),
        Car("BYD Dolphin", 60.4, 11.0, 88.0, 160.0),
        Car("BYD Seal", 82.5, 11.0, 150.0, 165.0),
        Car("Citroën ë-C4", 48.1, 11.0, 100.0, 160.0),
        Car("Cupra Born 58", 58.0, 11.0, 120.0, 160.0),
        Car("Cupra Born 77", 77.0, 11.0, 175.0, 165.0),
        Car("Cupra Tavascan", 77.0, 11.0, 135.0, 175.0),
        Car("Dacia Spring", 25.0, 7.0, 30.0, 135.0),
        Car("Fiat 500e", 37.3, 11.0, 85.0, 145.0),
        Car("Fiat 600e", 51.0, 11.0, 100.0, 160.0),
        Car("Ford Explorer EV", 77.0, 11.0, 135.0, 170.0),
        Car("Ford Mustang Mach-E Extended Range", 91.0, 11.0, 150.0, 190.0),
        Car("Ford Mustang Mach-E Standard Range", 72.0, 11.0, 115.0, 185.0),
        Car("Honda e", 28.5, 6.6, 50.0, 175.0),
        Car("Honda e:Ny1", 61.9, 11.0, 78.0, 175.0),
        Car("Hyundai Inster", 46.0, 11.0, 85.0, 145.0),
        Car("Hyundai Ioniq 5 (63 kWh)", 60.0, 11.0, 180.0, 180.0),
        Car("Hyundai Ioniq 6", 74.0, 11.0, 230.0, 150.0),
        Car("Hyundai Kona Electric (65 kWh)", 64.8, 11.0, 100.0, 155.0),
        Car("Hyundai Kona Electric (48 kWh)", 48.4, 11.0, 75.0, 150.0),
        Car("Jeep Avenger Electric", 51.0, 11.0, 100.0, 155.0),
        Car("Kia EV3 Standard Range", 58.3, 11.0, 101.0, 165.0),
        Car("Kia EV4 Long Range", 81.4, 11.0, 128.0, 150.0),
        Car("Kia EV6 (63 kWh)", 63.0, 11.0, 175.0, 175.0),
        Car("Kia EV9", 96.0, 11.0, 210.0, 220.0),
        Car("Kia Niro EV", 64.8, 11.0, 80.0, 160.0),
        Car("Mercedes CLA 250+", 85.0, 11.0, 320.0, 135.0),
        Car("Mercedes EQA 250+", 70.5, 11.0, 100.0, 170.0),
        Car("Mercedes EQB 250+", 70.5, 11.0, 100.0, 180.0),
        Car("Mercedes EQE 300", 89.0, 11.0, 170.0, 175.0),
        Car("MG4 Long Range", 61.7, 11.0, 135.0, 165.0),
        Car("MG4 Standard Range", 49.0, 6.6, 117.0, 160.0),
        Car("MG ZS EV Long Range", 68.3, 11.0, 92.0, 180.0),
        Car("Mini Cooper E", 36.6, 11.0, 75.0, 145.0),
        Car("Mini Cooper SE", 49.2, 11.0, 95.0, 150.0),
        Car("Mini Countryman E", 64.6, 11.0, 130.0, 170.0),
        Car("Nissan Ariya 63 kWh", 63.0, 7.4, 130.0, 180.0),
        Car("Nissan Ariya 87 kWh", 87.0, 7.4, 130.0, 185.0),
        Car("Nissan Leaf (40 kWh)", 39.0, 6.6, 50.0, 160.0),
        Car("Nissan Leaf e+ (62 kWh)", 59.0, 6.6, 100.0, 165.0),
        Car("Opel Corsa Electric", 48.1, 11.0, 100.0, 150.0),
        Car("Opel Mokka Electric", 48.1, 11.0, 100.0, 160.0),
        Car("Peugeot e-208", 48.1, 11.0, 100.0, 150.0),
        Car("Peugeot e-2008", 48.1, 11.0, 100.0, 165.0),
        Car("Peugeot e-3008", 73.0, 11.0, 160.0, 175.0),
        Car("Polestar 2 Long Range", 79.0, 11.0, 205.0, 170.0),
        Car("Polestar 4", 94.0, 22.0, 200.0, 190.0),
        Car("Porsche Taycan (Performance Battery Plus)", 97.0, 11.0, 320.0, 190.0),
        Car("Renault 4 E-Tech", 52.0, 11.0, 100.0, 160.0),
        Car("Renault Megane E-Tech (60 kWh)", 60.0, 11.0, 130.0, 160.0),
        Car("Renault Scenic E-Tech (87 kWh)", 87.0, 22.0, 150.0, 170.0),
        Car("Renault Zoe (52 kWh)", 52.0, 22.0, 50.0, 160.0),
        Car("Skoda Enyaq 60", 59.0, 11.0, 165.0, 175.0),
        Car("Skoda Enyaq 85", 77.0, 11.0, 175.0, 175.0),
        Car("Smart #1", 62.0, 22.0, 150.0, 175.0),
        Car("Tesla Model 3 RWD", 57.5, 11.0, 170.0, 140.0),
        Car("Tesla Model 3 Performance", 78.0, 11.0, 250.0, 160.0),
        Car("Tesla Model Y RWD", 57.5, 11.0, 170.0, 155.0),
        Car("Toyota bZ4X", 64.0, 11.0, 150.0, 175.0),
        Car("Volkswagen ID.3 Pure", 52.0, 11.0, 145.0, 155.0),
        Car("Volkswagen ID.4 Pro", 77.0, 11.0, 175.0, 180.0),
        Car("Volkswagen ID.4 Pure", 52.0, 11.0, 145.0, 175.0),
        Car("Volkswagen ID.5 Pro", 77.0, 11.0, 175.0, 175.0),
        Car("Volkswagen ID.7 Pro", 77.0, 11.0, 175.0, 160.0),
        Car("Volkswagen ID.7 Pro S", 86.0, 11.0, 200.0, 160.0),
        Car("Volkswagen ID. Buzz", 79.0, 11.0, 185.0, 220.0),
        Car("Volvo EX30", 64.0, 11.0, 153.0, 165.0),
        Car("Volvo EX40 / XC40 Recharge", 79.0, 11.0, 200.0, 190.0),
        Car("Volvo EX90", 107.0, 11.0, 250.0, 230.0),
        Car("Xpeng G6", 87.5, 11.0, 280.0, 175.0),
    )
    /** How many cars v7.1 and earlier had (their "Other" index), for migrating saved choices. */
    const val LEGACY_COUNT = 12

    private fun norm(s: String) = s.lowercase(java.util.Locale.ROOT)
        .replace("ë", "e").replace(Regex("[^a-z0-9 ]"), " ").split(' ').filter { it.isNotBlank() }

    private fun close(a: String, b: String): Boolean {
        if (b.startsWith(a)) return true
        if (b.length >= 3 && a.startsWith(b)) return true   // "ioniq5" finds "ioniq", but "elroq" doesn't match "e"
        if (a.length < 3) return false
        // edit distance <= 1 (or 2 for long words), against the same-length prefix of the word
        val w = b.take(a.length + 1)
        val d = IntArray(w.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]; d[0] = i
            for (j in 1..w.length) {
                val tmp = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == w[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        val lo = maxOf(0, a.length - 1); val hi = minOf(w.length, a.length + 1)
        val best = if (lo > hi) d[w.length] else (lo..hi).minOf { d[it] }
        return best <= if (a.length >= 6) 2 else 1
    }

    /** Typo-tolerant search: "hona io" finds Honda and Ioniq models; best matches first. */
    fun search(q: String): List<Int> {
        val qt = norm(q)
        val order = list.indices.sortedBy { list[it].name.lowercase(java.util.Locale.ROOT) }
        if (qt.isEmpty()) return order
        return order.map { i -> i to norm(list[i].name).let { words -> qt.count { t -> words.any { close(t, it) } } } }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .map { it.first }
    }
    const val OTHER = "Other car (enter battery size)"
    val names: List<String> get() = list.map { it.name } + OTHER
}

/** Driving route (OSRM, OpenStreetMap routing). */
data class Route(
    val distanceKm: Double,
    val durationH: Double,
    /** Simplified route line: (lat, lon, km from start). Empty if not requested. */
    val points: List<DoubleArray> = emptyList(),
) {
    /** The point on the route [km] from the start. */
    fun pointAt(km: Double): DoubleArray? {
        if (points.isEmpty()) return null
        val i = points.indexOfFirst { it[2] >= km }
        return if (i <= 0) points[maxOf(i, 0)] else points[i]
    }

    val avgKmh: Double get() = if (durationH > 0) distanceKm / durationH else 80.0
}

object Routing {
    fun route(from: Place, to: Place): Route {
        val url = String.format(
            Locale.US,
            "https://router.project-osrm.org/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=simplified&geometries=geojson",
            from.lon, from.lat, to.lon, to.lat
        )
        val routes = JSONObject(Http.getText(url)).optJSONArray("routes")
        val r = routes?.optJSONObject(0) ?: throw IOException("No route found")
        val coords = r.optJSONObject("geometry")?.optJSONArray("coordinates")
        val pts = ArrayList<DoubleArray>()
        if (coords != null) {
            var km = 0.0
            for (i in 0 until coords.length()) {
                val c = coords.optJSONArray(i) ?: continue
                val lat = c.optDouble(1); val lon = c.optDouble(0)
                if (pts.isNotEmpty()) km += Geo.distanceM(pts.last()[0], pts.last()[1], lat, lon) / 1000.0
                pts.add(doubleArrayOf(lat, lon, km))
            }
            // Straight-line pieces are a bit shorter than the road: stretch to the real distance.
            val real = r.optDouble("distance") / 1000.0
            if (km > 0) pts.forEach { it[2] = it[2] * real / km }
        }
        return Route(r.optDouble("distance") / 1000.0, r.optDouble("duration") / 3600.0, pts)
    }
}

/** Current temperature from Open-Meteo (free, no key). */
object Weather {
    fun currentTempC(lat: Double, lon: Double): Double? = try {
        val url = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m",
            lat, lon
        )
        JSONObject(Http.getText(url)).optJSONObject("current")?.optDouble("temperature_2m")?.takeIf { !it.isNaN() }
    } catch (_: Exception) { null }
}

/**
 * Rule-of-thumb energy model: base consumption, more at higher average speeds (drag) and in
 * cold or hot weather (heating/cooling, battery efficiency). Accuracy roughly +/-10-15%.
 */
object RangeModel {
    data class Estimate(
        val energyKwh: Double,
        val pctUsed: Double,
        val speedPct: Int,
        val tempPct: Int,
        val stylePct: Int,
        val baseKwhPer100: Double,
    )

    fun estimate(car: Car, route: Route, roundTrip: Boolean, tempC: Double, styleFactor: Double): Estimate {
        val v = route.avgKmh
        val speedF = when {
            v > 70 -> 1 + 0.006 * (v - 70)
            v < 40 -> 0.95
            else -> 1.0
        }
        val tempF = when {
            tempC < 15 -> 1 + 0.012 * (15 - tempC)
            tempC > 25 -> 1 + 0.01 * (tempC - 25)
            else -> 1.0
        }
        val km = route.distanceKm * if (roundTrip) 2 else 1
        val kwh = km * car.whPerKm / 1000.0 * speedF * tempF * styleFactor
        return Estimate(
            energyKwh = kwh,
            pctUsed = kwh / car.usableKwh * 100.0,
            speedPct = ((speedF - 1) * 100).toInt(),
            tempPct = ((tempF - 1) * 100).toInt(),
            stylePct = ((styleFactor - 1) * 100).toInt(),
            baseKwhPer100 = car.whPerKm / 10.0,
        )
    }
}

/**
 * CO2 saved versus driving the same distance in a petrol car.
 * Petrol: ~166 g CO2/km, average in-use EU petrol car (EU JRC).
 * Electricity: ~0.20 kg CO2/kWh, Dutch production 2024 (CBS).
 */
object Impact {
    const val PETROL_KG_PER_KM = 0.166
    const val GRID_KG_PER_KWH = 0.20
    const val KG_PER_LEVEL = 25.0
    const val BARGAIN_PRICE = 0.35

    /** kWh bought at the charger -> (km of driving, kg CO2 saved). */
    fun forCharge(kwhBought: Double, car: Car): Pair<Double, Double> {
        val kwhInBattery = kwhBought / 1.10
        val km = kwhInBattery / (car.whPerKm / 1000.0)
        val saved = km * PETROL_KG_PER_KM - kwhBought * GRID_KG_PER_KWH
        return km to saved.coerceAtLeast(0.0)
    }

    fun level(kg: Double): Int = 1 + (kg / KG_PER_LEVEL).toInt()
    fun progressPct(kg: Double): Int = ((kg % KG_PER_LEVEL) / KG_PER_LEVEL * 100).toInt()

    fun treeEmoji(level: Int): String = when {
        level <= 1 -> "🌱"
        level == 2 -> "🌿"
        level <= 4 -> "🌳"
        else -> "🌲🌳"
    }

    /** Consecutive weeks (ending this week or last week) with at least one charge. */
    fun streakWeeks(charges: List<Store.Charge>): Int {
        if (charges.isEmpty()) return 0
        val week = 7 * 24 * 3600 * 1000L
        val now = System.currentTimeMillis()
        val weeks = charges.map { ((now - it.t) / week).toInt() }.toSet()
        var start = if (0 in weeks) 0 else if (1 in weeks) 1 else return 0
        var n = 0
        while (start in weeks) { n++; start++ }
        return n
    }

    fun badges(charges: List<Store.Charge>): List<String> {
        val out = ArrayList<String>()
        if (charges.isNotEmpty()) out.add("⚡ First charge")
        if (charges.any { it.pricePerKwh in 0.01..BARGAIN_PRICE }) out.add("🏷️ Bargain hunter")
        if (streakWeeks(charges) >= 4) out.add("🔥 4-week streak")
        val kg = charges.sumOf { it.co2Kg }
        if (kg >= 100) out.add("🌍 100 kg saved")
        if (charges.size >= 10) out.add("🔟 10 charges")
        return out
    }
}
