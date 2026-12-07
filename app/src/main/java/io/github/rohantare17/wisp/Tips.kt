package io.github.rohantare17.wisp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/**
 * "My local tips": what you know that the official data doesn't, e.g. "customers of The Indian Kitchen
 * park free for 2 hours". Said, typed or read from a photo of the sign; confirmed by you; stored on the
 * phone only. Used in every parking and park + charge answer, always labelled "your tip".
 */
data class Tip(
    val id: String,
    val lat: Double,
    val lon: Double,
    val place: String,            // where it applies, e.g. "The Indian Kitchen, Karel Doormanweg"
    val kind: String,             // free | disc | paid
    val maxMin: Int = 0,          // 0 = no limit
    val customersOnly: Boolean = false,
    val days: Set<Int> = emptySet(),   // Calendar.MONDAY..; empty = every day
    val fromMin: Int = -1,        // rule hours; -1 = all day
    val untilMin: Int = -1,
    val perHour: Double? = null,  // paid: price per hour
    val text: String,             // what you said or the sign said
    val created: Long = System.currentTimeMillis(),
) {
    fun summary(): String = buildString {
        append(when (kind) { "free" -> "Free"; "disc" -> "Free with a parking disc"; else -> perHour?.let { "Paid ${String.format(Locale.US, "€%.2f/h", it)}" } ?: "Paid" })
        if (customersOnly) append(" for customers")
        if (maxMin > 0) append(", max ${NlZones.dur(maxMin)}")
        if (days.isNotEmpty()) append(", ${SignReader.daysText(days)}")
        if (fromMin >= 0 && untilMin > fromMin) append(String.format(Locale.US, " %02d:%02d–%02d:%02d", fromMin / 60, fromMin % 60, untilMin / 60, untilMin % 60))
    }

    /** Cost of parking here for [hours] from [start]: 0 when the tip makes it free, null when not allowed / unknown. */
    fun cost(hours: Double, start: Calendar?): Double? {
        val c = start ?: Calendar.getInstance()
        val mins = (hours * 60).toInt()
        val ruleApplies = (days.isEmpty() || c.get(Calendar.DAY_OF_WEEK) in days)
        return when (kind) {
            "free", "disc" -> if (maxMin == 0 || mins <= maxMin || !ruleApplies) 0.0 else null
            else -> perHour?.let { it * hours }
        }
    }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("lat", lat).put("lon", lon).put("place", place).put("kind", kind)
        .put("maxMin", maxMin).put("customers", customersOnly).put("days", JSONArray(days.toList())).put("from", fromMin).put("until", untilMin)
        .put("perHour", perHour ?: JSONObject.NULL).put("text", text).put("created", created)

    companion object {
        fun from(o: JSONObject): Tip? = try {
            val d = o.optJSONArray("days")
            Tip(o.getString("id"), o.getDouble("lat"), o.getDouble("lon"), o.optString("place"), o.optString("kind", "free"),
                o.optInt("maxMin", 0), o.optBoolean("customers", false),
                (0 until (d?.length() ?: 0)).map { d!!.getInt(it) }.toSet(), o.optInt("from", -1), o.optInt("until", -1),
                if (o.isNull("perHour")) null else o.optDouble("perHour"), o.optString("text"), o.optLong("created"))
        } catch (e: Exception) { null }
    }
}

object Tips {
    fun all(c: Context): List<Tip> {
        val a = try { JSONArray(Store.prefs(c).getString("tips", "[]")) } catch (e: Exception) { JSONArray() }
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { o -> Tip.from(o) } }
    }
    fun save(c: Context, t: Tip) {
        val list = all(c).filter { it.id != t.id } + t
        Store.prefs(c).edit().putString("tips", JSONArray(list.map { it.toJson() }).toString()).apply()
    }
    fun delete(c: Context, id: String) {
        Store.prefs(c).edit().putString("tips", JSONArray(all(c).filter { it.id != id }.map { it.toJson() }).toString()).apply()
    }
    fun near(c: Context?, lat: Double, lon: Double, radiusM: Double): List<Tip> =
        if (c == null) emptyList() else all(c).filter { Geo.distanceM(lat, lon, it.lat, it.lon) <= radiusM }

    /** A tip as a small zone (60 m around the spot), so every parking answer uses it like official data. */
    fun asZone(t: Tip, destLat: Double, destLon: Double, hours: List<Double>, start: Calendar?): NlZones.Zone {
        val r = 60.0
        val ring = (0 until 12).map { k ->
            val a = Math.toRadians(k * 30.0)
            (t.lat + r * Math.sin(a) / 111_320.0) to (t.lon + r * Math.cos(a) / (111_320.0 * Math.cos(Math.toRadians(t.lat))))
        }
        val d = Geo.distanceM(destLat, destLon, t.lat, t.lon)
        return NlZones.Zone(
            areaId = "tip:${t.id}", usage = "TIP", lat = t.lat, lon = t.lon, distanceM = (d - r).coerceAtLeast(0.0),
            costFor = hours.associateWith { t.cost(it, start) },
            tariffText = "Your tip: ${t.summary()}", paidNow = null, paidHoursToday = null, outline = ring,
            kind = if (t.kind == "paid") "paid" else "free",
            rules = "Your tip (${t.place}): ${t.summary()}. From: \"${t.text.take(120)}\"",
            headline = "Your tip: " + t.summary().substringBefore(","),
        )
    }
}

/**
 * Reads a parking rule from what you said or from a sign's text (English and Dutch):
 * "customers park free for 2 hours", "Parkeerschijf ma-za 9-18 uur max 2 uur", "Alleen klanten, € 2,50 p/u".
 */
object SignReader {
    data class Draft(val kind: String, val maxMin: Int, val customersOnly: Boolean, val days: Set<Int>,
                     val fromMin: Int, val untilMin: Int, val perHour: Double?)

    private val DAY = listOf(
        Calendar.MONDAY to listOf("ma", "maandag", "mon", "monday"), Calendar.TUESDAY to listOf("di", "dinsdag", "tue", "tuesday"),
        Calendar.WEDNESDAY to listOf("wo", "woensdag", "wed", "wednesday"), Calendar.THURSDAY to listOf("do", "donderdag", "thu", "thursday"),
        Calendar.FRIDAY to listOf("vr", "vrijdag", "fri", "friday"), Calendar.SATURDAY to listOf("za", "zaterdag", "sat", "saturday"),
        Calendar.SUNDAY to listOf("zo", "zondag", "sun", "sunday"),
    )
    private fun dayOf(w: String): Int? = DAY.firstOrNull { (_, names) -> w.lowercase(Locale.ROOT).trimEnd('.') in names }?.first
    private val ORDER = listOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY)

    fun daysText(days: Set<Int>): String {
        val names = mapOf(Calendar.MONDAY to "Mon", Calendar.TUESDAY to "Tue", Calendar.WEDNESDAY to "Wed", Calendar.THURSDAY to "Thu",
            Calendar.FRIDAY to "Fri", Calendar.SATURDAY to "Sat", Calendar.SUNDAY to "Sun")
        val idx = days.map { ORDER.indexOf(it) }.sorted()
        return if (idx.size >= 3 && idx.last() - idx.first() + 1 == idx.size) "${names[ORDER[idx.first()]]}–${names[ORDER[idx.last()]]}"
        else idx.joinToString(", ") { names.getValue(ORDER[it]) }
    }

    fun read(text0: String): Draft {
        val t = " " + text0.lowercase(Locale.ROOT).replace('\n', ' ').replace(Regex("""\s+"""), " ") + " "
        val disc = Regex("""parkeerschijf|parking disc|blue zone|blauwe zone|blauwezone|\bdisc\b""").containsMatchIn(t)
        val paidWord = Regex("""betaald parkeren|paid parking|€|eur\b|euro|p/u|per uur|per hour|/h\b|tarief""").containsMatchIn(t)
        val free = Regex("""\bfree\b|gratis|kosteloos|no charge|for nothing""").containsMatchIn(t)
        val customers = Regex("""customers?|klanten|bezoekers van|alleen voor|only for|shoppers?|guests?|gasten""").containsMatchIn(t)

        // "max 2 hours", "maximaal 2 uur", "first 2 hours free", "2 uur gratis", "max. 90 min"
        var maxMin = 0
        Regex("""(?:max(?:imaal|imum)?\.?|first|eerste|up to|tot)\s*(\d+(?:[.,]\d+)?)\s*(uur|u|hours?|hrs?|h|min(?:uten|utes)?)\b""").find(t)?.let { m ->
            val v = m.groupValues[1].replace(',', '.').toDouble()
            maxMin = (if (m.groupValues[2].startsWith("m")) v else v * 60).toInt()
        }
        if (maxMin == 0) Regex("""(\d+(?:[.,]\d+)?)\s*(uur|hours?|h)\s*(?:free|gratis)""").find(t)?.let { m ->
            maxMin = (m.groupValues[1].replace(',', '.').toDouble() * 60).toInt()
        }
        if (maxMin == 0 && Regex("""\b(two|twee) (hours|uur)\b""").containsMatchIn(t)) maxMin = 120
        if (maxMin == 0 && Regex("""\b(one|an|een|1) (hour|uur)\b""").containsMatchIn(t) && (free || disc)) maxMin = 60

        // Days: "ma-za", "ma t/m za", "mon-sat", or listed days.
        var days = emptySet<Int>()
        Regex("""\b([a-z]{2,9})\.?\s*(?:-|–|t/m|tot en met|to|till|through)\s*([a-z]{2,9})\b""").findAll(t).forEach { m ->
            val a = dayOf(m.groupValues[1]); val b = dayOf(m.groupValues[2])
            if (a != null && b != null && days.isEmpty()) {
                val i = ORDER.indexOf(a); val j = ORDER.indexOf(b)
                days = (if (i <= j) ORDER.subList(i, j + 1) else ORDER.subList(i, 7) + ORDER.subList(0, j + 1)).toSet()
            }
        }
        // Hours: "9-18", "09.00-18.00 uur", "9:00 - 21:00"
        var from = -1; var until = -1
        Regex("""\b(\d{1,2})(?:[.:](\d{2}))?\s*(?:-|–|tot|to|till)\s*(\d{1,2})(?:[.:](\d{2}))?\s*(?:uur|u|h)?\b""").findAll(t).forEach { m ->
            val h1 = m.groupValues[1].toInt(); val h2 = m.groupValues[3].toInt()
            if (from < 0 && h1 in 0..24 && h2 in 1..24 && h2 > h1) {
                from = h1 * 60 + (m.groupValues[2].toIntOrNull() ?: 0); until = h2 * 60 + (m.groupValues[4].toIntOrNull() ?: 0)
            }
        }
        // Price: "€ 2,50 p/u", "2.50 per hour", "€3/h"
        val perHour = Regex("""€\s*(\d+[.,]\d{1,2}|\d+)\s*(?:p/u|per uur|per hour|/\s*h|/\s*uur|ph)""").find(t)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
            ?: Regex("""(\d+[.,]\d{2})\s*(?:p/u|per uur|per hour|/\s*h)""").find(t)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()

        val kind = when {
            free && !disc -> "free"
            disc -> "disc"
            paidWord || perHour != null -> "paid"
            customers -> "free"
            else -> "free"
        }
        return Draft(kind, maxMin, customers, days, from, until, perHour)
    }
}
