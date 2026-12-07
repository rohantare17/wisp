package io.github.rohantare17.wisp

import android.content.Context
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Calendar
import java.util.Locale

/** A place to eat or something to do, from OpenStreetMap. */
data class Poi(
    val name: String,
    val kind: String,          // "Restaurant", "Café", "Museum", ...
    val detail: String?,       // cuisine, or a short description
    val lat: Double,
    val lon: Double,
    val distanceM: Double,
    val hours: String?,        // raw OSM opening_hours
    val website: String?,
) {
    val openState: Hours.State get() = Hours.state(hours)
}

/** Places to eat and things to do via the free Overpass API (OpenStreetMap). No key. */
object Places {
    private const val OVERPASS = "https://overpass-api.de/api/interpreter?data="

    enum class Mode { EAT, COFFEE, SHOP, DO }

    val CUISINES = listOf(
        "indian", "italian", "pizza", "chinese", "japanese", "sushi", "thai", "vietnamese", "korean", "indonesian",
        "turkish", "kebab", "greek", "lebanese", "mexican", "spanish", "tapas", "french", "dutch", "burger",
        "steak", "seafood", "fish", "vegetarian", "vegan", "asian", "middle_eastern", "surinamese", "argentinian",
        "american", "breakfast", "pancake", "ice_cream", "bakery",
    )

    private fun filter(mode: Mode): String = when (mode) {
        Mode.EAT -> """nwr["amenity"~"^(restaurant|fast_food|cafe|food_court)$"]"""
        Mode.COFFEE -> """nwr["amenity"="cafe"]"""
        Mode.SHOP -> """nwr["shop"~"^(supermarket|convenience|bakery|mall)$"]"""
        Mode.DO -> """nwr["tourism"~"^(museum|gallery|attraction|viewpoint|zoo|theme_park|artwork)$"]%1${'$'}s;""" +
            """nwr["leisure"~"^(park|nature_reserve|bowling_alley|escape_game|miniature_golf|trampoline_park|water_park|sports_centre)$"]["name"]%1${'$'}s;""" +
            """nwr["amenity"~"^(cinema|theatre|library|arts_centre|planetarium)$"]%1${'$'}s;""" +
            """nwr["historic"~"^(castle|monument|memorial|church|windmill|ruins|building)$"]["name"]%1${'$'}s;""" +
            """nwr["shop"="mall"]"""
    }

    /** Overpass first (rich: cuisine, opening hours); if every Overpass server fails, Photon (names only). */
    fun near(ctx: Context, lat: Double, lon: Double, radiusM: Double, mode: Mode, cuisine: String? = null): List<Poi> =
        try { nearOverpass(ctx, lat, lon, radiusM, mode, cuisine) } catch (e: Exception) {
            val backup = try { nearPhoton(lat, lon, radiusM, mode, cuisine) } catch (_: Exception) { emptyList() }
            if (backup.isEmpty()) throw e
            backup
        }

    /** Backup source: Photon's reverse search for amenities around a point. No cuisine tags or opening hours. */
    private fun nearPhoton(lat: Double, lon: Double, radiusM: Double, mode: Mode, cuisine: String?): List<Poi> {
        val tags = when (mode) {
            Mode.EAT -> listOf("amenity:restaurant", "amenity:fast_food", "amenity:cafe")
            Mode.COFFEE -> listOf("amenity:cafe")
            Mode.SHOP -> listOf("shop:supermarket", "shop:convenience", "shop:bakery")
            Mode.DO -> listOf("tourism:museum", "tourism:attraction", "leisure:park", "amenity:cinema", "amenity:theatre")
        }
        val url = String.format(Locale.US, "https://photon.komoot.io/reverse?lat=%.5f&lon=%.5f&limit=30&radius=%.1f&lang=en", lat, lon,
            (radiusM / 1000.0).coerceIn(0.2, 10.0)) + tags.joinToString("") { "&osm_tag=$it" }
        val feats = JSONObject(Http.getText(url, 20_000)).optJSONArray("features") ?: return emptyList()
        val out = ArrayList<Poi>()
        for (i in 0 until feats.length()) {
            val f = feats.optJSONObject(i) ?: continue
            val c = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
            val p = f.optJSONObject("properties") ?: continue
            val name = p.optString("name").ifBlank { null } ?: continue
            val la = c.optDouble(1); val lo = c.optDouble(0)
            val d = Geo.distanceM(lat, lon, la, lo)
            if (d > radiusM) continue
            val kind = nice(p.optString("osm_value").ifBlank { "place" })
            out.add(Poi(name, if (kind == "Cafe") "Café" else kind, null, la, lo, d, null, null))
        }
        val list = out.distinctBy { it.name.lowercase(Locale.ROOT) }.sortedBy { it.distanceM }
        return if (cuisine != null) list.filter { it.name.contains(cuisine.take(5), true) } else list
    }

    /** [cuisine]: only places of that cuisine (or with it in the name), so a wide radius stays small. */
    private fun nearOverpass(ctx: Context, lat: Double, lon: Double, radiusM: Double, mode: Mode, cuisine: String? = null): List<Poi> {
        val around = String.format(Locale.US, "(around:%.0f,%.6f,%.6f)", radiusM, lat, lon)
        val f = filter(mode)
        val c = cuisine?.replace(Regex("[^a-z_ ]"), "")?.replace(' ', '_')?.takeIf { it.isNotBlank() }
        val body = when {
            mode == Mode.DO -> String.format(Locale.US, f, around) + around + ";"
            c != null -> "$f[\"cuisine\"~\"$c\",i]$around;$f[\"name\"~\"${c.take(5)}\",i]$around;"
            else -> "$f$around;"
        }
        val q = "[out:json][timeout:25];($body);out center tags 250;"
        // Places change slowly; opening state is computed on the phone, so a day's cache is fine.
        val key = String.format(Locale.US, "poi:%s:%s:%.3f,%.3f,%.0f", mode.name, c ?: "", lat, lon, radiusM)
        val text = Overpass.get(ctx, q, Http.DAY, key)
        val els = JSONObject(text).optJSONArray("elements") ?: return emptyList()
        val out = ArrayList<Poi>()
        val seen = HashSet<String>()
        for (i in 0 until els.length()) {
            val e = els.optJSONObject(i) ?: continue
            val tags = e.optJSONObject("tags") ?: continue
            val name = tags.optString("name").ifBlank { null } ?: continue
            if (tags.optString("access").let { it == "private" || it == "no" }) continue
            val la = if (e.has("lat")) e.optDouble("lat") else e.optJSONObject("center")?.optDouble("lat") ?: continue
            val lo = if (e.has("lon")) e.optDouble("lon") else e.optJSONObject("center")?.optDouble("lon") ?: continue
            if (!seen.add(name.lowercase(Locale.ROOT))) continue
            val (kind, detail) = describe(tags)
            if (mode == Mode.DO && kind == "Artwork" && tags.optString("artwork_type").isBlank()) continue
            out.add(Poi(name, kind, detail, la, lo, Geo.distanceM(lat, lon, la, lo),
                tags.optString("opening_hours").ifBlank { null },
                tags.optString("website").ifBlank { tags.optString("contact:website").ifBlank { null } }))
        }
        return out.sortedBy { it.distanceM }
    }

    private fun nice(s: String) = s.split(';').first().replace('_', ' ').trim()
        .replaceFirstChar { it.titlecase(Locale.ROOT) }

    private fun describe(t: JSONObject): Pair<String, String?> {
        val cuisine = t.optString("cuisine").ifBlank { null }?.split(';')?.take(2)?.joinToString(", ") { nice(it) }
        val amenity = t.optString("amenity"); val tourism = t.optString("tourism"); val leisure = t.optString("leisure")
        val historic = t.optString("historic"); val shop = t.optString("shop")
        val kind = when {
            amenity == "restaurant" -> "Restaurant"
            amenity == "fast_food" -> "Fast food"
            amenity == "cafe" -> "Café"
            amenity == "food_court" -> "Food court"
            amenity.isNotBlank() -> nice(amenity)
            tourism == "attraction" -> "Attraction"
            tourism.isNotBlank() -> nice(tourism)
            leisure.isNotBlank() -> nice(leisure)
            historic.isNotBlank() -> "Historic " + nice(historic).lowercase(Locale.ROOT)
            shop == "mall" -> "Shopping centre"
            shop.isNotBlank() -> nice(shop)
            else -> "Place"
        }
        val detail = cuisine ?: t.optString("description").ifBlank { null }?.take(60)
        return kind to detail
    }

    fun matchesCuisine(p: Poi, want: String): Boolean {
        val w = want.replace(' ', '_')
        return (p.detail ?: "").lowercase(Locale.ROOT).replace(' ', '_').contains(w) ||
            p.name.lowercase(Locale.ROOT).contains(want)
    }
}

/**
 * Reads the common forms of OpenStreetMap opening_hours ("Mo-Fr 09:00-18:00; Sa 10:00-17:00; Su off",
 * "24/7", "Tu-Su 11:30-14:00,17:00-22:00"). Anything unusual comes back as unknown rather than wrong.
 */
object Hours {
    data class State(val open: Boolean?, val text: String)

    private val DAYS = listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su")

    fun state(raw: String?, now: Calendar = Calendar.getInstance()): State {
        if (raw.isNullOrBlank()) return State(null, "hours unknown")
        val s = raw.trim()
        if (s == "24/7") return State(true, "open 24/7")
        // Monday = 0
        val today = (now.get(Calendar.DAY_OF_WEEK) + 5) % 7
        val minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val ranges = Array(7) { ArrayList<IntRange>() }
        var understood = false
        try {
            for (rule0 in s.split(';')) {
                val rule = rule0.trim()
                if (rule.isEmpty()) continue
                if (rule.contains("PH") || rule.contains("SH") || Regex("""\b(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec|week)\b""").containsMatchIn(rule)) continue
                val m = Regex("""^((?:Mo|Tu|We|Th|Fr|Sa|Su)(?:\s*[-,]\s*(?:Mo|Tu|We|Th|Fr|Sa|Su))*)?\s*(.*)$""").find(rule) ?: return State(null, "see hours")
                val daysPart = m.groupValues[1]
                val timePart = m.groupValues[2].trim()
                val days = if (daysPart.isBlank()) (0..6).toList() else parseDays(daysPart)
                if (timePart == "off" || timePart == "closed") { days.forEach { ranges[it].clear() }; understood = true; continue }
                val spans = Regex("""(\d{1,2}):(\d{2})\s*-\s*(\d{1,2}):(\d{2})\+?""").findAll(timePart).map {
                    val a = it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt()
                    var b = it.groupValues[3].toInt() * 60 + it.groupValues[4].toInt()
                    if (b <= a) b += 24 * 60
                    a until b
                }.toList()
                if (spans.isEmpty()) return State(null, "see hours")
                days.forEach { d -> ranges[d].clear(); ranges[d].addAll(spans) }
                understood = true
            }
        } catch (e: Exception) { return State(null, "see hours") }
        if (!understood) return State(null, "see hours")

        fun fmt(min: Int) = String.format(Locale.US, "%02d:%02d", (min / 60) % 24, min % 60)
        // Still open from yesterday's late range?
        val yesterday = (today + 6) % 7
        ranges[yesterday].firstOrNull { it.last >= 24 * 60 && minute + 24 * 60 in it }?.let {
            return State(true, "open until ${fmt(it.last + 1)}")
        }
        ranges[today].firstOrNull { minute in it }?.let { return State(true, "open until ${fmt(it.last + 1)}") }
        ranges[today].filter { it.first > minute }.minByOrNull { it.first }?.let { return State(false, "opens ${fmt(it.first)}") }
        for (k in 1..6) {
            val d = (today + k) % 7
            ranges[d].minByOrNull { it.first }?.let { return State(false, "opens ${if (k == 1) "tomorrow" else DAYS[d]} ${fmt(it.first)}") }
        }
        return State(false, "closed")
    }

    private fun parseDays(p: String): List<Int> {
        val out = LinkedHashSet<Int>()
        for (part in p.split(',')) {
            val ends = part.split('-').map { DAYS.indexOf(it.trim()) }
            if (ends.size == 2 && ends.all { it >= 0 }) {
                var d = ends[0]
                while (true) { out.add(d); if (d == ends[1]) break; d = (d + 1) % 7 }
            } else ends.firstOrNull()?.takeIf { it >= 0 }?.let { out.add(it) }
        }
        return out.toList()
    }
}
