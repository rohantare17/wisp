package io.github.rohantare17.wisp

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale
import kotlin.math.*

/**
 * Turns a place name from a question into coordinates, and says how sure it is.
 *
 * Several map searches are asked (Dutch address register, Photon, Nominatim), every result is
 * scored on how many of the asked words it really contains, and the answer is only "sure" when
 * the best one matches all words and nothing equally good lies somewhere else.
 * Not sure -> the app asks "Which one?" instead of silently searching in the wrong place.
 *
 * Pure Kotlin (no Android), so the live test in CI runs exactly this code.
 */
object PlaceFinder {

    data class Candidate(
        val label: String, val lat: Double, val lon: Double,
        val kind: String, val source: String, val score: Double, val coverage: Double,
    ) {
        fun toPlace() = Place(label, lat, lon, kind)
    }

    data class Result(val best: Candidate?, val sure: Boolean, val choices: List<Candidate>, val why: String)

    /** Your own saved places ("Indian Tapas" = Stratumsedijk 23A): found first, always sure. Set by the app. */
    @Volatile var myPlaces: List<Place> = emptyList()

    private val WHEN_WORDS = Regex("""(?i)\b(\d{1,2}([:.]\d{2})?\s*(%|h|u|uur|hours?|min(utes)?)?|for|hours?|uur|battery|batterij|accu|at|om|on|op|from|till|until|tot|van|today|tonight|tomorrow|vandaag|morgen|vanavond|next|this|monday|tuesday|wednesday|thursday|friday|saturday|sunday|maandag|dinsdag|woensdag|donderdag|vrijdag|zaterdag|zondag|am|pm)\b""")

    /** The words of a Go-box question that name the place: time, duration and battery taken out. */
    fun placeWords(q: String): String = q.replace(WHEN_WORDS, " ").replace(Regex("[,;%]+"), " ").replace(Regex("\\s+"), " ").trim()

    /**
     * Go box: the question parser may keep only the town ("indian tapas eindhoven" → "eindhoven", because
     * "indian" reads as a cuisine). If that's all it kept and you typed more, search everything you typed.
     */
    fun findForGo(parsed: String, typed: String): Result {
        val full = placeWords(typed)
        val extra = keyWords(full).filter { it !in keyWords(parsed) }
        if (full.isBlank() || extra.isEmpty()) return find(parsed)
        val a = find(full)
        if (a.best != null && (a.sure || a.best.kind !in SETTLEMENT)) return a
        val b = find(parsed)
        // Never settle on just the town when you named something in it: show the choices instead.
        return if (b.best != null && b.best.kind in SETTLEMENT) a.copy(sure = false, choices = a.choices.ifEmpty { b.choices }) else b
    }

    /** Where searches are nudged towards (home, or the main charger). Set by the app. */
    @Volatile var bias: Place? = null

    private val STOP = setOf(
        "the", "de", "het", "een", "a", "an", "of", "van", "near", "bij", "in", "at", "to", "naar", "and", "en",
        "nl", "nederland", "netherlands", "holland", "street", "straat",
    )
    private val HQ = Regex("""\b(headquarters?|headq\w*|hq|head office|hoofdkantoor|main office)\b""", RegexOption.IGNORE_CASE)
    private val GENERIC = setOf("headquarters", "headquarter", "hq", "head", "office", "hoofdkantoor", "kantoor", "main",
        "building", "gebouw", "area", "centre", "center", "centrum", "city")
    val SETTLEMENT = setOf("city", "town", "village", "hamlet", "suburb", "neighbourhood", "quarter", "borough",
        "municipality", "locality", "district")

    private val LANDMARK = setOf("city", "town", "station", "theme_park", "garden", "museum", "stadium", "attraction",
        "zoo", "aerodrome", "university", "hospital", "mall", "retail", "commercial", "castle", "park", "beach", "viewpoint")

    /** Names people say vs. names on the map. */
    private val ALIASES = listOf(
        Regex("""\bden bosch\b""", RegexOption.IGNORE_CASE) to "'s-Hertogenbosch",
        Regex("""\bthe hague\b""", RegexOption.IGNORE_CASE) to "Den Haag",
        Regex("""\bden haag\b""", RegexOption.IGNORE_CASE) to "Den Haag",
    )
    fun alias(q: String): String = ALIASES.fold(q) { acc, (r, to) -> r.replace(acc, to) }

    fun norm(s: String): String = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("""\p{M}+"""), "").replace("'s-", "s").replace(Regex("""[^a-z0-9]+"""), " ").trim()

    /** The words that must appear in a good match. */
    fun keyWords(q: String): List<String> {
        val (rest, _) = Geo.splitCountry(q)
        return norm(rest).split(" ").filter { it.length >= 2 && it !in STOP && it !in GENERIC && !it.startsWith("headq") }.distinct()
    }

    private fun has(text: String, w: String): Boolean {
        val words = text.split(" ")
        return words.any { it == w || (w.length >= 4 && it.startsWith(w)) || (it.length >= 4 && w.startsWith(it) && w.length - it.length <= 2) } ||
            (w.length >= 5 && text.replace(" ", "").contains(w))
    }

    fun coverage(q: String, label: String): Double {
        val ws = keyWords(q)
        if (ws.isEmpty()) return 1.0
        val t = norm(label)
        return ws.count { has(t, it) }.toDouble() / ws.size
    }

    fun km(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val dLat = Math.toRadians(bLat - aLat); val dLon = Math.toRadians(bLon - aLon)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(aLat)) * cos(Math.toRadians(bLat)) * sin(dLon / 2).pow(2)
        return 6371.0 * 2 * asin(sqrt(h))
    }

    /** Score raw hits; pure, so it is unit-tested with recorded answers. */
    fun rank(q: String, raws: List<Triple<String, Pair<Double, Double>, Pair<String, String>>>): List<Candidate> {
        // (label, lat/lon, kind/source) in source order
        val wantsHq = HQ.containsMatchIn(q)
        val single = keyWords(q).size == 1
        return raws.mapIndexed { i, (label, ll, ks) ->
            val cov = coverage(q, label)
            val (kind, source) = ks
            var s = cov * 100 - i * 0.5
            val nameCov = coverage(q, label.substringBefore(","))
            s += nameCov * 15
            if (single && kind in SETTLEMENT) s += 12
            if (kind == "station" && Regex("station", RegexOption.IGNORE_CASE).containsMatchIn(q)) s += 10
            // "HQ": the place that calls itself the head office beats a branch with the same name.
            if (wantsHq && HQ.containsMatchIn(label.substringBefore(","))) s += 15
            if (wantsHq && kind in setOf("bank", "atm")) s -= 4
            // Exactly the asked name ("Rijksmuseum") beats a longer one ("Rijksmuseum van Oudheden").
            if (norm(label.substringBefore(",")) == keyWords(q).joinToString(" ")) s += 8
            // Well-known destinations beat a hamlet or street with the same name ("Keukenhof" the garden).
            if (kind in LANDMARK) s += 7
            if (kind in setOf("bus_stop", "platform", "atm", "vending_machine", "post_box", "charging_station")) s -= 10
            // Near you beats far away: "de Burger" in Eindhoven, not Bürgerwiese in Geldern (6 Dec 2026).
            bias?.let { b -> s -= minOf(20.0, km(b.lat, b.lon, ll.first, ll.second) / 10.0) }
                ?: run { if (ll.first in 50.7..53.6 && ll.second in 3.3..7.3) s += 8 }   // no location: the Netherlands first
            Candidate(label, ll.first, ll.second, kind, source, s, cov)
        }.sortedByDescending { it.score }.let { all ->
            // When something close matches, far lookalikes (over 150 km) don't belong in "Which one?".
            // Only when the close one matches your words at least as well ("Grote Markt Groningen" stays findable).
            val b = bias
            val nearCov = b?.let { bb -> all.filter { km(bb.lat, bb.lon, it.lat, it.lon) <= 60 }.maxOfOrNull { it.coverage } }
            if (b == null || nearCov == null) all
            else all.filter { km(b.lat, b.lon, it.lat, it.lon) <= 150 || it.coverage > nearCov + 0.01 }
        }
    }

    /** Decide: sure, or ask the user to choose. */
    fun decide(q: String, ranked: List<Candidate>): Result {
        if (ranked.isEmpty()) return Result(null, false, emptyList(), "nothing found")
        val best = ranked[0]
        // Distinct alternatives: at least 1.5 km apart.
        val distinct = ArrayList<Candidate>()
        for (c in ranked) if (distinct.none { km(it.lat, it.lon, c.lat, c.lon) < 1.5 }) distinct.add(c)
        val choices = distinct.filter { it.coverage >= 0.5 }.take(4).ifEmpty { distinct.take(3) }
        if (best.coverage < 1.0)
            return Result(best, false, choices, "best match only has ${(best.coverage * 100).roundToInt()}% of your words")
        val rivals = distinct.drop(1).filter { it.coverage >= 1.0 && it.score >= best.score - 6 }
        if (rivals.isNotEmpty() && best.kind !in SETTLEMENT)
            return Result(best, false, choices, "${rivals.size + 1} equally good places, ${km(best.lat, best.lon, rivals[0].lat, rivals[0].lon).roundToInt()} km apart")
        return Result(best, true, choices, "all words matched")
    }

    // ---------- live sources ----------

    private fun photon(q: String, country: String?, extra: String = "", around: Pair<Double, Double>? = null): List<Triple<String, Pair<Double, Double>, Pair<String, String>>> {
        val b = around?.let { Place("", it.first, it.second) } ?: bias
        val near = if (b != null) String.format(Locale.US, "&lat=%.4f&lon=%.4f&location_bias_scale=%s&zoom=%d", b.lat, b.lon, if (around != null) "0.1" else "0.3", if (around != null) 13 else 9) else ""
        val url = "https://photon.komoot.io/api/?limit=10&lang=en&bbox=${Parking.EUROPE_BBOX}$near$extra&q=" + URLEncoder.encode(q, "UTF-8")
        val features = JSONObject(Http.getText(url, timeoutMs = 15_000)).optJSONArray("features") ?: return emptyList()
        val out = ArrayList<Triple<String, Pair<Double, Double>, Pair<String, String>>>()
        for (i in 0 until features.length()) {
            val f = features.optJSONObject(i) ?: continue
            val c = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
            val p = f.optJSONObject("properties") ?: JSONObject()
            val cc = p.optString("countrycode")
            if (country != null && cc.isNotEmpty() && !cc.equals(country, true)) continue
            val street = listOf(p.optString("street"), p.optString("housenumber")).filter { it.isNotBlank() }.joinToString(" ")
            val label = listOf(p.optString("name"), street, p.optString("district"), p.optString("city").ifBlank { p.optString("county") },
                if (cc.equals("NL", true)) "" else p.optString("country"))
                .filter { it.isNotBlank() }.distinct().joinToString(", ")
            if (label.isBlank()) continue
            out.add(Triple(label, c.optDouble(1) to c.optDouble(0), p.optString("osm_value") to "photon"))
        }
        return out
    }

    private val nominatimLock = Any()
    private var nominatimLast = 0L

    /** Nominatim's usage policy: at most one request per second per app. Searches wait their turn. */
    private fun nominatimGate() = synchronized(nominatimLock) {
        val wait = nominatimLast + 1100 - System.currentTimeMillis()
        if (wait > 0) Thread.sleep(wait)
        nominatimLast = System.currentTimeMillis()
    }

    private fun nominatim(q: String, country: String?): List<Triple<String, Pair<Double, Double>, Pair<String, String>>> {
        val cc = country?.let { "&countrycodes=" + it.lowercase(Locale.ROOT) } ?: ""
        val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=8&accept-language=en$cc&q=" + URLEncoder.encode(q, "UTF-8")
        nominatimGate()
        val arr = JSONArray(Http.getText(url, timeoutMs = 15_000))
        val out = ArrayList<Triple<String, Pair<Double, Double>, Pair<String, String>>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name")
            val dn = o.optString("display_name").split(", ")
            // "RAI, 1, Europaplein, Amsterdam, ..." -> keep the useful start
            val label = (listOf(name) + dn.drop(if (name.isNotBlank() && dn.firstOrNull() == name) 1 else 0).take(4))
                .filter { it.isNotBlank() && !it.matches(Regex("""\d{4} ?[A-Z]{2}""")) }.distinct().joinToString(", ")
            out.add(Triple(label, o.optDouble("lat") to o.optDouble("lon"), o.optString("type") to "nominatim"))
        }
        return out
    }

    private fun pdok(q: String): List<Triple<String, Pair<Double, Double>, Pair<String, String>>> =
        Geo.searchAddress(q).map { Triple(it.name, it.lat to it.lon, "address" to "pdok") }

    /** The full search. Network: call off the main thread. */
    fun find(q0: String): Result {
        val q = alias(q0.trim())
        // My places: "indian tapas eindhoven" matches a saved "Indian Tapas" (all its words in the question).
        myPlaces.filter { mp -> val w = keyWords(mp.name); w.isNotEmpty() && w.all { k -> keyWords(q).any { it == k || it.startsWith(k) } } }
            .maxByOrNull { keyWords(it.name).size }?.let { mp ->
                val c = Candidate("⭐ " + mp.name, mp.lat, mp.lon, "myplace", "my places", 999.0, 1.0)
                return Result(c, true, listOf(c), "one of your places")
            }
        val (query, country) = Geo.splitCountry(q)
        val plain = norm(query).split(" ").filter { it !in GENERIC && !it.startsWith("headq") }.joinToString(" ").ifBlank { query }
        val errors = ArrayList<String>()
        fun <T> safe(name: String, f: () -> List<T>): List<T> = try { f() } catch (e: Exception) { errors.add("$name: ${e.message}"); emptyList() }

        // Train stations keep their special handling.
        Geo.stationCity(query)?.let { city ->
            val st = safe("station") { Geo.searchSmart(q) }
            if (st.isNotEmpty()) {
                val r = rank(q, st.map { Triple(it.name, it.lat to it.lon, "station" to "photon") })
                return Result(r[0], true, r.take(3), "train station")
            }
        }
        val raws = ArrayList<Triple<String, Pair<Double, Double>, Pair<String, String>>>()
        if (Geo.looksLikeDutchAddress(query) && (country == null || country == "NL")) raws += safe("pdok") { pdok(query) }
        raws += safe("photon") { photon(plain, country) }

        // "Indian Tapas Eindhoven": a town at the end limits the search to that town (not "Indian Tapas" in England).
        val words = plain.split(" ").filter { it.isNotBlank() }
        // Only when nothing matches all your words already ("Johan Cruijff Arena" is fine as it is).
        val fullMatch = raws.any { coverage(q, it.first) >= 0.99 }
        val town = if (words.size >= 2 && !fullMatch) (2 downTo 1).asSequence().mapNotNull { n ->
            val w = words.takeLast(n).joinToString(" ")
            safe("town") { photon(w, country, "&osm_tag=place:city&osm_tag=place:town&osm_tag=place:village") }
                .firstOrNull { norm(it.first.substringBefore(",")) == w }?.let { Triple(w, it.second, n) }
        }.firstOrNull() else null
        if (town != null) {
            val (tLat, tLon) = town.second
            val rest = words.dropLast(town.third).joinToString(" ")
            fun inTown(x: Triple<String, Pair<Double, Double>, Pair<String, String>>) = km(x.second.first, x.second.second, tLat, tLon) <= 15.0
            if (raws.none(::inTown) && rest.isNotBlank()) raws += safe("photon-town") { photon(rest, country, "", tLat to tLon) }.filter(::inTown)
            raws.removeAll { !inTown(it) }
            if (raws.none { coverage(rest, it.first) >= 0.99 }) raws += safe("nominatim-town") { nominatim("$rest ${town.first}", country) }.filter(::inTown)
            if (raws.isEmpty()) {
                val c = Candidate(town.first.replaceFirstChar { it.uppercase() } + " (centre)", tLat, tLon, "city", "photon", 0.0, 0.5)
                return Result(c, false, listOf(c), "\"$rest\" not found in ${town.first}")
            }
        }
        var r = decide(q, rank(q, raws))
        if (!r.sure) {
            // Second opinion: Nominatim knows more company and building names.
            raws += safe("nominatim") { nominatim(plain, country) }
            r = decide(q, rank(q, raws))
        }
        if (r.best == null && errors.isNotEmpty()) throw java.io.IOException(errors.joinToString("; "))
        return r
    }
}
