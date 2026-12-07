package io.github.rohantare17.wisp

import java.util.Calendar
import java.util.Locale

/** What the user asked for, worked out from plain English or Dutch. */
data class AskIntent(
    val type: String,          // charger | parking | trip | charging_time | session | food | do | explore | help
    val place: String?,        // null = "near me"
    val hours: Double?,
    val battery: Int?,
    val target: Int?,
    val roundTrip: Boolean,
    val fast: Boolean,
    val raw: String,
    val topic: String? = null, // food: a cuisine, "coffee" or "shop"
    val free: Boolean = false, // "where can I park for free"
    val at: Long? = null,      // when: "tomorrow at 10", "Saturday 14:00" (null = now)
    val nearMe: Boolean = false, // said "near me / here" explicitly
    val also: List<String> = emptyList(),   // second request in the same sentence, e.g. "charger" with parking
    val assumption: String? = null,         // what was filled in, e.g. "next working day"
    val radiusM: Double? = null,            // "in 5 km", "within 500 m"
    val dayGiven: Boolean = false,          // a day was said ("Wednesday", "tomorrow"), not just a time
)

/** Fast, offline understanding of the questions this app answers. No AI model needed. */
object AskRules {
    private val WORD_NUM = mapOf(
        "one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5", "six" to "6",
        "seven" to "7", "eight" to "8", "nine" to "9", "ten" to "10", "twelve" to "12",
        "een" to "1", "twee" to "2", "drie" to "3", "vier" to "4", "vijf" to "5",
        "twenty" to "20", "thirty" to "30", "forty" to "40", "fifty" to "50", "sixty" to "60",
        "seventy" to "70", "eighty" to "80", "ninety" to "90", "hundred" to "100",
    )
    private val HOURS = Regex("""(\d+(?:[.,]\d+)?)\s*(?:h|hr|hrs|hour|hours|uur|u)\b""")
    private val MINS = Regex("""(\d+)\s*(?:min|mins|minute|minutes|minuten)\b""")
    private val PCT = Regex("""(\d{1,3})\s*(?:%|percent|per cent|procent)""")
    private val TO_PCT = Regex("""(?:to|tot|naar|till|until)\s*(\d{1,3})\s*(?:%|percent|procent)""")
    private val PLACE = Regex(
        """\b(?:near|in|at|to|around|by|bij|naar|rond|richting|nearby)\s+(?:the\s+)?([\p{L}0-9][\p{L}0-9 '’.\-]{1,60}?)(?=\s+(?:for|tomorrow|today|tonight|and|with|by|until|till|from|on|at|this|next|around|all|whole|entire|evening|morning|afternoon|night|monday|tuesday|wednesday|thursday|friday|saturday|sunday|voor|morgen|vandaag|vanavond|en|met|tot|van|op|om|maandag|dinsdag|woensdag|donderdag|vrijdag|zaterdag|zondag)\b|\s+\d{1,2}([:.]\d{2})?\s*(?:am|pm|uur)|[,.?!]|$)""",
        RegexOption.IGNORE_CASE
    )
    /** "home", "my office", "werk"... -> "home" / "work", answered from the user's profile. */
    fun profileKey(place: String?): String? {
        val p = place?.lowercase(Locale.ROOT)?.removePrefix("my ")?.removePrefix("mijn ")?.trim() ?: return null
        return when (p) {
            "home", "house", "thuis", "huis", "my place" -> "home"
            "work", "office", "the office", "werk", "kantoor", "het kantoor", "job" -> "work"
            else -> null
        }
    }

    private val BACK_REF = setOf("that", "there", "that place", "the same place", "same place", "same", "there too",
        "daar", "dat", "die plek", "dezelfde plek", "over there", "it")

    /** "near that", "there": the place from the previous answer. */
    fun isBackRef(place: String?) = place != null && place.lowercase(Locale.ROOT).trim() in BACK_REF

        private val DEST = Regex(
        """\b(?:go(?:ing)? to|drive to|driving to|travel(?:ling)? to|head(?:ing)? to|rijden naar|ga naar|naar)\s+(.+?)(?=\s+(?:where|and then|and back|and return|en terug|to (?:charge|park|eat)|for|tomorrow|today|tonight|on|with|by|om|voor|met|waar)\b|\s+at\s+\d|[.?!]|$)""",
        RegexOption.IGNORE_CASE)

    /** Words that are never part of a place name. */
    private val FILLER = ("where what which how who when why is are am do does can could should would will need needs want wants " +
        "i me my we our you your to the a an for and or with without near in at of on by from into around nearby here there " +
        "park parking parked parkeren parkeer charge charger chargers charging laden laadpaal laadpalen cheapest cheap cheaper cheaply " +
        "economically economic economical affordable best good nice free gratis goedkoop goedkoopste find show tell give get " +
        "entire whole full all day days hour hours min mins minute minutes today tomorrow tonight morning afternoon evening " +
        "monday tuesday wednesday thursday friday saturday sunday maandag dinsdag woensdag donderdag vrijdag zaterdag zondag " +
        "morgen vandaag please some any let lets let's go going drive driving trip travel will make it back also too while " +
        "waar wat hoe kan ik wil moet voor en met de het een bij naar op om van hele dag uur spot spots place places " +
        "option options stay staying spend leave am pm i'm im things thing stuff something interesting fun visit see eat eating " +
        "food restaurant restaurants coffee koffie lunch dinner breakfast brunch hungry snack drinks drink shop shops supermarket " +
        "museum cinema wait waiting enough battery percent range reach sure now right just only if have has had got be then so " +
        "much many long time use using public fast slow kw kwh price prices cost costs money euro euros cheapest minimum maximum " +
        "spot spots space spaces garage garages lot lots street road need needed going come coming parkings first last " +
        "second are was were been this that these those starts start starting begins begin ends booked reservation table " +
        "dinner lunch").split(" ").toSet()

    private fun leftoverPlace(original: String, noTime: String): String? {
        val keep = noTime.split(Regex("""[^\p{L}0-9'&-]+""")).filter { w ->
            w.length >= 2 && w.lowercase(Locale.ROOT) !in FILLER && !w.any { it.isDigit() } && w !in Places.CUISINES
        }
        if (keep.isEmpty() || keep.size > 5) return null
        // Restore the user's capitals from the original text.
        val orig = original.split(Regex("""[^\p{L}0-9'&-]+"""))
        return keep.joinToString(" ") { k -> orig.firstOrNull { it.equals(k, true) } ?: k }
    }

    // "HQ"/"headquarters" stay in: PlaceFinder uses them to prefer the head office over a branch.
    private val GENERIC = Regex("""\b(building|area|gebouw)\b""", RegexOption.IGNORE_CASE)

    private val LEAD = Regex("""^(?:which is|which's|that is|that's|i\.e\.?|namely|so|in|dus|namelijk|oftewel|ofwel)\s+""", RegexOption.IGNORE_CASE)
    private val DIRECTION = Regex("""^(\p{L}[\p{L}' -]*?)\s+(south|north|east|west)$""", RegexOption.IGNORE_CASE)
    private val DIR_NL = mapOf("south" to "Zuid", "north" to "Noord", "east" to "Oost", "west" to "West")

    /** "Amsterdam, Zuid, Rijksmuseum entrance" -> "Rijksmuseum entrance Amsterdam": the specific bit plus the city. */
    fun tidyPlace(p: String): String? {
        val chunks = p.split(",").map { c ->
            DIRECTION.replace(LEAD.replace(c.trim(), "")) { m -> m.groupValues[1] + " " + DIR_NL.getValue(m.groupValues[2].lowercase(Locale.ROOT)) }.trim()
        }.filter { it.isNotEmpty() }
        val joined = if (chunks.size > 1) {
            // "Amsterdam, the RAI, which is Amsterdam South" -> "the RAI Amsterdam Zuid"
            val city = chunks.first()
            val others = chunks.drop(1)
            val district = others.firstOrNull { it.startsWith("$city ", ignoreCase = true) }?.substring(city.length)?.trim()
            val rest = others.filter { !it.startsWith("$city ", ignoreCase = true) && !it.equals(city, true) }
            val specific0 = rest.firstOrNull { Regex("""\b(hq|headq\w*|head office|hoofdkantoor)\b""", RegexOption.IGNORE_CASE).containsMatchIn(it) } ?: rest.lastOrNull()
            val specific = specific0?.let { GENERIC.replace(it, " ").replace(Regex("""\s+"""), " ").trim() }.orEmpty()
            listOf(specific, city, district.orEmpty()).filter { it.isNotBlank() }.joinToString(" ")
        } else {
            val g = GENERIC.replace(p, " ").replace(Regex("""\s+"""), " ").trim()
            g.ifBlank { p }
        }
        return joined.trim().trimEnd('.', '?', '!').ifBlank { null }
    }

    private val INNER_ANCHOR = Regex("""\b(?:near|nearby|close to|bij|around|rond|naast|next to|in de buurt van)\s+""", RegexOption.IGNORE_CASE)

    /**
     * "to cheap charge near the RAI Amsterdam" -> "the RAI Amsterdam":
     * the place starts after the last "near"; question words in front of it are never part of it.
     */
    private val ARTICLES = setOf("de", "het", "the", "den", "la", "le", "el", "a", "an")
    fun cutPlace(p: String): String? {
        val inner = INNER_ANCHOR.findAll(p).lastOrNull() ?: return p   // no inner "near": leave it to the other rules
        var s = p.substring(inner.range.last + 1)
        val words = s.trim().split(Regex("""\s+""")).toMutableList()
        while (words.size > 1 && words[0].lowercase(Locale.ROOT).trim(',', '.').let { it in FILLER && it !in ARTICLES }) words.removeAt(0)
        s = words.joinToString(" ")
        return s.trim().ifBlank { null }
    }

    /** "The entire workday Monday" = 09:00 for the working day, not noon for 2 hours (5 Dec). */
    private val ALL_DAY = arrayOf("all day", "whole day", "full day", "entire day", "hele dag", "werkdag", "working day",
        "work day", "workday", "work-day", "office day", "kantoordag", "business day", "werkdag lang")

    private val NEAR_ME = Regex("""\b(near me|nearby|here|around me|close by|close to me|dichtbij|hier|in de buurt)\b""")
    private val NOT_PLACES = setOf("me", "charge", "charging", "the", "a", "my", "park", "parking", "80", "100",
        "car", "the car", "my car", "train", "the train", "bike", "foot", "home or", "work or")

    private val DAYS = listOf(
        listOf("monday", "maandag"), listOf("tuesday", "dinsdag"), listOf("wednesday", "woensdag"),
        listOf("thursday", "donderdag"), listOf("friday", "vrijdag"), listOf("saturday", "zaterdag"), listOf("sunday", "zondag"),
    )

    /** "tomorrow at 10", "on Saturday 14:00", "tonight", "om 15 uur", "3pm". Returns (time or null, text without it). */
    /** When the user means: start time (null = now), the text without it, and a stay length from a time range. */
    data class When(val at: Long?, val rest: String, val stayMin: Int? = null, val timeGiven: Boolean = false, val dayGiven: Boolean = false)

    fun parseWhen(t0: String, now: Calendar = Calendar.getInstance()): When {
        var s = t0
        var stay: Int? = null
        var offset: Int? = null
        var hour: Int? = null
        var min = 0
        fun cut(r: Regex): MatchResult? = r.find(s)?.also { m -> s = s.removeRange(m.range).let { " $it " } }

        if (cut(Regex("""\b(day after tomorrow|overmorgen)\b""")) != null) offset = 2
        else if (cut(Regex("""\b(tomorrow|morgen)\b""")) != null) offset = 1
        else if (cut(Regex("""\b(today|vandaag)\b""")) != null) offset = 0
        val today = (now.get(Calendar.DAY_OF_WEEK) + 5) % 7  // Monday = 0
        DAYS.forEachIndexed { i, names ->
            if (offset == null) cut(Regex("""\b(?:next\s+|on\s+|op\s+)?(?:${names.joinToString("|")})s?\b"""))?.let { m ->
                var d = (i - today + 7) % 7
                if (m.value.contains("next") && d == 0) d = 7
                offset = d
            }
        }
        // "Saturday evening from 7 to 11", "Friday night from 8 till midnight": evening hours.
        val evening = Regex("""\b(evening|night|tonight|avond|'s avonds|vanavond)\b""").containsMatchIn(s)
        // A range: "08:45 to 18:00", "from 9 till 5pm", "9-17", "van 9 tot 17 uur"
        val rng = cut(Regex("""\b(?:from\s+|van\s+|vanaf\s+|between\s+|tussen\s+)?(\d{1,2})(?:[:.](\d{2}))?(?:\s*(am|pm)\b)?\s*(?:to|till|until|tot|-|–)\s*(\d{1,2})(?:[:.](\d{2}))?(?:\s*(am|pm|uur|u|h)\b)?(?![\d%])(?!\s*(?:hours?|hrs?|minutes?|mins?|uur|%))"""))
        if (rng != null) {
            val g = rng.groupValues
            var h1 = g[1].toInt(); val m1 = g[2].toIntOrNull() ?: 0
            var h2 = g[4].toInt(); val m2 = g[5].toIntOrNull() ?: 0
            if (h1 <= 24 && h2 <= 24 && m1 < 60 && m2 < 60) {
                if (g[3] == "pm" && h1 < 12) h1 += 12
                if (g[6] == "pm" && h2 < 12) h2 += 12
                if (g[3].isEmpty() && g[2].isEmpty() && h1 in 1..6) h1 += 12
                if (evening && g[3].isEmpty() && h1 in 5..11) h1 += 12
                var a = h1 * 60 + m1; var b = h2 * 60 + m2
                if (b <= a && g[6] != "am" && g[6] != "pm" && h2 < 12 && (h2 + 12) * 60 + m2 > a) b += 12 * 60   // "9 to 5", "half negen tot zeven uur"
                if (b <= a) b += 24 * 60
                hour = h1 % 24; min = m1; stay = b - a
            }
        }
        val tA = if (hour != null) null else cut(Regex("""\b(?:at|om|from|vanaf|around|rond)\s+(\d{1,2})(?:[:.](\d{2}))?\s*(am|pm|a\.m\.|p\.m\.|uur|u|h|o'clock)?(?![\d%])"""))
        val tB = if (tA == null && hour == null) cut(Regex("""\b(\d{1,2})(?:[:.](\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)""")) else null
        val tC = if (tA == null && tB == null && hour == null) cut(Regex("""\b(\d{1,2})[:.](\d{2})\b""")) else null
        val tm = tA ?: tB ?: tC
        val part = when {
            cut(Regex("""\b(tonight|this evening|in the evening|vanavond|'s avonds)\b""")) != null -> 19
            cut(Regex("""\b(this morning|in the morning|morning|ochtend|'s ochtends)\b""")) != null -> 9
            cut(Regex("""\b(this afternoon|in the afternoon|middag|'s middags)\b""")) != null -> 14
            cut(Regex("""\b(noon|midday)\b""")) != null -> 12
            else -> null
        }
        if (tm != null) {
            val h = tm.groupValues[1].toIntOrNull()
            val mm = tm.groupValues.getOrNull(2)?.toIntOrNull() ?: 0
            val mark = tm.groupValues.getOrNull(3).orEmpty()
            if (h != null && h in 0..23 && mm in 0..59) {
                var hh = h
                if (mark.startsWith("p") && hh < 12) hh += 12
                if (mark.startsWith("a") && hh == 12) hh = 0
                if (mark.isEmpty() && (part ?: 0) >= 14 && hh < 12) hh += 12
                if (mark.isEmpty() && part == null && hh in 1..6) hh += 12   // "at 3" means the afternoon
                hour = hh; min = mm
            }
        }
        if (hour == null && part != null) hour = part
        // "from 8:30, I leave at 7", "get there around 9 and leave at 5": the end time gives the stay.
        if (hour != null && stay == null) {
            cut(Regex("""\b(?:leave|leaving|vertrek|weg|till|until|tot)\s+(?:at\s+|om\s+|around\s+)?(\d{1,2})(?:[:.](\d{2}))?\s*(am|pm|uur|u|o'clock)?(?![\d%])"""))?.let { m ->
                val h2 = m.groupValues[1].toInt(); val m2 = m.groupValues[2].toIntOrNull() ?: 0
                if (h2 <= 24 && m2 < 60) {
                    val a = hour!! * 60 + min
                    var b = (if (m.groupValues[3] == "pm" && h2 < 12) h2 + 12 else h2) * 60 + m2
                    if (b <= a && h2 < 12) b += 12 * 60
                    if (b > a) stay = b - a
                }
            }
        }
        if (offset == null && hour == null) return When(null, t0)
        val c = now.clone() as Calendar
        c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        if (offset != null) c.add(Calendar.DAY_OF_YEAR, offset!!)
        if (hour != null) { c.set(Calendar.HOUR_OF_DAY, hour!!); c.set(Calendar.MINUTE, min) }
        else if (offset != 0) { c.set(Calendar.HOUR_OF_DAY, 12); c.set(Calendar.MINUTE, 0) }
        // "at 9" asked in the evening means tomorrow morning.
        if (offset == null && c.timeInMillis < now.timeInMillis - 30 * 60_000L) c.add(Calendar.DAY_OF_YEAR, 1)
        // Within a few minutes of now = now.
        if (Math.abs(c.timeInMillis - now.timeInMillis) < 10 * 60_000L) return When(null, s, stay, hour != null, offset != null)
        return When(c.timeInMillis, s, stay, hour != null, offset != null)
    }

    /** Result of reading a question in the light of the previous one. */
    private val NOT_JUST_A_PLACE = Regex("""\b(charg\w*|laad\w*|park\w*|eat|eten|food|restaurant|lunch|dinner|breakfast|coffee|koffie|trip|drive|route|cost|price|prijs|how|hoe|when|what|wat|where|waar|why|cheapest|goedkoop\w*|free|gratis|hours?|uur|minutes?|battery|accu|today|tomorrow|morgen|vandaag|tonight)\b|\d""")

    /** A reply that is only a place name ("de burger Eindhoven"), e.g. the answer to "Which one do you mean?". */
    fun isBarePlace(q: String): Boolean {
        val t = q.trim().lowercase(Locale.ROOT)
        return t.isNotEmpty() && t.split(Regex("\\s+")).size <= 6 && !NOT_JUST_A_PLACE.containsMatchIn(t)
    }

    data class Resolved(val intent: AskIntent?, val message: String? = null, val suggestions: List<String> = emptyList())

    private val REFINE_TYPES = setOf("help", "explore")

    /**
     * Conversation context. [prev] is the previous question (null if none or too long ago),
     * [prevPlaceName] the place its answer was about.
     *  - "on Wednesday 8 am to 8 pm" after a parking question re-runs that parking for the new time;
     *    after a charger question it asks what you mean (parking there, or food there).
     *  - "and with 80%?" / "and back?" after a trip re-runs the trip.
     *  - A question without a place ("cheapest charger", "coffee?") uses the previous place,
     *    unless you say "near me".
     */
    fun resolve(prev: AskIntent?, prevPlaceName: String?, i0: AskIntent): Resolved {
        if (prev == null) return Resolved(i0)
        var i = i0
        // "…dinner starts at 18:00" after "Wednesday…": the time is on that Wednesday, not today.
        if (i.at != null && !i.dayGiven && prev.at != null) {
            val p = Calendar.getInstance().apply { timeInMillis = prev.at }
            val n = Calendar.getInstance().apply { timeInMillis = i.at!! }
            p.set(Calendar.HOUR_OF_DAY, n.get(Calendar.HOUR_OF_DAY)); p.set(Calendar.MINUTE, n.get(Calendar.MINUTE))
            i = i.copy(at = p.timeInMillis, dayGiven = true)
        }
        // "restaurant indian tapas" after "…indian tapas Eindhoven": the same place, with its city.
        val pp = prev.place
        // After "I have dinner at X" (parking at a venue), "restaurant…, dinner starts at 18:00" is still about parking there.
        if (i.type == "food" && prev.type == "parking" && VENUE.containsMatchIn(prev.raw.lowercase(Locale.ROOT)) && (i.place == null || (pp != null && pp.contains(i.place!!, ignoreCase = true))))
            i = i.copy(type = "parking", also = prev.also, place = i.place ?: pp)
        if (i.place != null && pp != null && i.place!!.length < pp.length && pp.contains(i.place!!, ignoreCase = true)) {
            // Same venue again ("restaurant indian tapas, dinner starts at 18:00"): same question as before.
            i = i.copy(place = pp, type = if (i.type == "food" && prev.type == "parking") "parking" else i.type, also = if (i.type == "food") prev.also else i.also)
        }
        val hasPlace = i.place != null && !isBackRef(i.place)
        val refinesWhen = i.at != null || i.hours != null
        val refines = refinesWhen || i.battery != null || i.roundTrip || i.free
        val there = if (prevPlaceName != null) "there" else prev.place
        if (i.type in REFINE_TYPES && !hasPlace && refines) {
            return when (prev.type) {
                "parking" -> Resolved(prev.copy(at = i.at ?: prev.at, hours = i.hours ?: prev.hours, free = i.free || prev.free,
                    place = there, nearMe = prev.nearMe, raw = i.raw))
                "trip" -> Resolved(prev.copy(battery = i.battery ?: prev.battery, roundTrip = i.roundTrip || prev.roundTrip, raw = i.raw))
                "food", "do" -> Resolved(prev.copy(at = i.at ?: prev.at, hours = i.hours ?: prev.hours, place = there, raw = i.raw))
                else -> {
                    val where = prevPlaceName ?: prev.place
                    val near = if (where != null) " near $where" else ""
                    val what = i.raw.trim().trimEnd('?', '.')
                    Resolved(null, "Do you mean parking$near for that time, or something else?", listOfNotNull(
                        "Park$near $what",
                        if (refinesWhen) "Eat$near $what" else null,
                        "Cheapest charger$near",
                    ))
                }
            }
        }
        // New question without a place: stay where we were talking about (unless "near me").
        if (!hasPlace && !isBackRef(i.place) && !i.nearMe && there != null && i.type !in REFINE_TYPES &&
            i.type != "charging_time" && i.type != "session" && i.type != "trip") {
            val keepWhen = i.type == prev.type || (i.type in setOf("parking", "food", "do") && prev.type in setOf("parking", "food", "do"))
            return Resolved(i.copy(place = there, at = i.at ?: if (keepWhen) prev.at else null,
                hours = i.hours ?: if (i.type == prev.type) prev.hours else null))
        }
        return Resolved(i)
    }

    private val VENUE = Regex("""\b(dinner|lunch|breakfast|brunch|drinks|meeting|appointment|reservation|a table|workshop|offsite|party|concert|show|wedding|birthday)\s+(at|in|bij)\s+""")
    private val CORRECTION = Regex("""\b(discard (?:it|that)|never ?mind|forget (?:it|that)|scratch that|no wait|no,? actually|laat maar|vergeet dat)\b[,.!]?""", RegexOption.IGNORE_CASE)
    private val NO_CHARGE = Regex("""\b(no need to charge|don'?t (?:need to )?charge|do not charge|won'?t charge|not charg(?:e|ing)|without charging|no charging|i don'?t charge|niet laden|hoef niet te laden|zonder laden)\b""", RegexOption.IGNORE_CASE)

    /**
     * Understand one question. Handles thinking out loud: "…Thursday Amstelveen, never mind. Friday Utrecht…"
     * uses what comes after the correction, and "no need to charge" switches charging off.
     */
    fun parse(text0: String): AskIntent {
        val text = normalizeSpoken(text0)
        val corr = CORRECTION.findAll(text).lastOrNull()
        var i = if (corr != null) {
            var tail = text.substring(corr.range.last + 1).trim().trimStart(',', '.', ' ')
            // "never mind, I have parking there. Friday Utrecht…": the new request is the next sentence.
            val next = tail.substringAfter(". ", "").trim()
            if (next.split(" ").size >= 3) tail = next
            val full = parseOne(text)
            val t = parseOne(tail)
            if (tail.isBlank()) full
            else t.copy(
                type = if (t.type == "explore" || t.type == "help") full.type else t.type,
                also = if (t.type == "explore" || t.type == "help") full.also else t.also,
                place = t.place ?: full.place,
                raw = text0,
            )
        } else parseOne(text)
        if (NO_CHARGE.containsMatchIn(text)) {
            val hasPark = Regex("""\b(park|parking|parkeren|parkeer)""", RegexOption.IGNORE_CASE).containsMatchIn(text)
            i = i.copy(also = emptyList(), type = if (i.type == "charger" && hasPark) "parking" else i.type)
        }
        return i.copy(raw = text0)
    }

    private val NL_NUM = mapOf("een" to 1, "één" to 1, "twee" to 2, "drie" to 3, "vier" to 4, "vijf" to 5, "zes" to 6, "zeven" to 7,
        "acht" to 8, "negen" to 9, "tien" to 10, "elf" to 11, "twaalf" to 12)
    private val EN_NUM = mapOf("one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7,
        "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12)

    /**
     * Spoken times into digits (6 Dec scorecard): "eight thirty" -> 8:30, "half past eight" -> 8:30,
     * "half negen" (Dutch) -> 8:30, "quarter to nine" -> 8:45, "midnight" -> 24:00,
     * "an hour and a half" -> 1.5 hours, "to six" -> "to 6" (so it's never taken for a place).
     */
    fun normalizeSpoken(t0: String): String {
        var t = t0
        val ic = RegexOption.IGNORE_CASE
        fun num(w: String): Int? = w.toIntOrNull() ?: EN_NUM[w.lowercase(Locale.ROOT)] ?: NL_NUM[w.lowercase(Locale.ROOT)]
        fun prev(h: Int) = if (h <= 1) 12 else h - 1   // the hour before: "half negen" = 8:30, "quarter to nine" = 8:45
        val numW = (EN_NUM.keys + NL_NUM.keys).joinToString("|") + """|\d{1,2}"""
        t = Regex("""\b(an hour and a half|one and a half hours?|1 and a half hours?|anderhalf uur|anderhalve uur)\b""", ic).replace(t, "1.5 hours")
        t = Regex("""\b(midnight|middernacht)\b""", ic).replace(t, "24:00")
        t = Regex("""\b(forty[- ]five)\b""", ic).replace(t, "45")
        t = Regex("""\bhalf past ($numW)\b""", ic).replace(t) { m -> num(m.groupValues[1])?.let { "$it:30" } ?: m.value }
        t = Regex("""\bquarter past ($numW)\b""", ic).replace(t) { m -> num(m.groupValues[1])?.let { "$it:15" } ?: m.value }
        t = Regex("""\bquarter to ($numW)\b""", ic).replace(t) { m -> num(m.groupValues[1])?.let { "${prev(it)}:45" } ?: m.value }
        t = Regex("""\bkwart over ($numW)\b""", ic).replace(t) { m -> num(m.groupValues[1])?.let { "$it:15" } ?: m.value }
        t = Regex("""\bkwart voor ($numW)\b""", ic).replace(t) { m -> num(m.groupValues[1])?.let { "${prev(it)}:45" } ?: m.value }
        // Dutch "half negen" = 8:30 (half an hour BEFORE nine). Not "half uur" / "half an hour".
        t = Regex("""\bhalf (${NL_NUM.keys.joinToString("|")}|\d{1,2})\b(?!\s*(?:uur|hour|an))""", ic).replace(t) { m ->
            num(m.groupValues[1])?.let { "${prev(it)}:30" } ?: m.value }
        // "eight thirty", "8 30", "seven fifteen"
        t = Regex("""\b($numW)[ ](thirty|fifteen|45|30|15)\b(?!\s*(?:min|minutes?|minuten|uur|hours?|%|percent|kwh))""", ic).replace(t) { m ->
            val h = num(m.groupValues[1]); val mm = when (m.groupValues[2].lowercase(Locale.ROOT)) { "thirty", "30" -> 30; "fifteen", "15" -> 15; else -> 45 }
            if (h != null && h in 1..12) String.format(Locale.US, "%d:%02d", h, mm) else m.value
        }
        // Spoken hours next to time words: "to six", "till seven pm", "at nine", "van negen tot vijf"
        t = Regex("""\b(from|to|till|until|at|around|by|tot|van|om|leave at|leaving at)\s+(${(EN_NUM.keys + NL_NUM.keys).joinToString("|")})\b""", ic).replace(t) { m ->
            "${m.groupValues[1]} ${num(m.groupValues[2])}" }
        return t
    }

    private fun parseOne(text: String): AskIntent {
        var low = " " + text.lowercase(Locale.ROOT).trim() + " "
        WORD_NUM.forEach { (w, n) -> low = low.replace(Regex("""\b$w\b"""), n) }
        low = low.replace(Regex("""\b(an|a|een)\s+(hour|uur)\b"""), "1 hour")
        val pw = parseWhen(low)
        var (at, tNoTime, stayMin, timeGiven) = pw
        // "Wednesday I have dinner at…" with no time: dinner is around 18:30 for ~2.5 h, lunch 12:30 for 1.5 h.
        val meal = when { Regex("""\bdinner\b|\bdiner\b|avondeten""").containsMatchIn(low) -> 18 * 60 + 30; Regex("""\blunch\b""").containsMatchIn(low) -> 12 * 60 + 30; else -> null }
        if (meal != null && at != null && !timeGiven) {
            at = Calendar.getInstance().apply { timeInMillis = at!!; set(Calendar.HOUR_OF_DAY, meal / 60); set(Calendar.MINUTE, meal % 60) }.timeInMillis
            if (stayMin == null) stayMin = if (meal > 15 * 60) 150 else 90
        }
        val t = low
        fun has(vararg w: String) = w.any { t.contains(it) }

        val cuisine = Places.CUISINES.firstOrNull { c -> Regex("""\b${c.replace("_", "[ _-]?")}""").containsMatchIn(t) }
            ?: when { has("sushi") -> "sushi"; has("curry") -> "indian"; has("noodle", "ramen") -> "asian"; else -> null }
        val coffee = has("coffee", "koffie", "cafe ", "café", "cappuccino", "latte", "espresso")
        val shopping = has("supermarket", "supermarkt", "groceries", "grocery", "boodschappen", "albert heijn", "jumbo", "lidl", "aldi")
        val food = cuisine != null || coffee || shopping || has("restaurant", " eat", "dinner", "lunch", "breakfast", "brunch", " food", "hungry",
            "snack", "eten", "lunchen", "dineren", "ontbijt", "honger", "takeaway", "take away", "drink", "drinks", "bar ")
        val doing = has("things to do", "thing to do", "something to do", "what to do", "what can i do", "interesting", "kill time", "museum",
            "sightseeing", "sights", "visit", "attraction", "fun ", "entertain", "explore", "walk", "wat te doen", "bezienswaardig", "uitje",
            "cinema", "movie", "bowling", "gallery", "nature", "kids", "playground", "while i charge", "while charging", "while i wait", "tijdens het laden")
        val wantsCharge = has("charger", "charging", " charge", "laadpaal", "laadpunt", " laden", " laad ", "plug", "kwh")
        val wantsPark = has("park", "parkeer")
        val tripWords = has("make it", "reach", "range", "enough", "and back", "kom ik", "will i get", "round trip", " trip")
        val goWords = has("drive to", "driving to", "going to", "go to", "travel to", "head to", "heading to", "rijden naar", "ga naar")
        val strongDo = has("things to do", "thing to do", "something to do", "what to do", "what can i do", "kill time", "wat te doen", "while i wait")
        val strongTrip = has("make it", "and back", "round trip", "there and back", "kom ik", "will i get there", "range")
        val driveTo = has("drive to", "driving to", "rijden naar")
        // "I have dinner at Indian Tapas Eindhoven": the restaurant is where you're going (park there),
        // not a question about where to eat.
        val venue = VENUE.containsMatchIn(t) &&
            !has("where to eat", "where can i eat", "where should i eat", "eat near", "eat while", "places to eat", "waar eten")
        val type = when {
            venue && !wantsCharge -> "parking"
            has("i'm charging", "im charging", "i am charging", "plugged in", "started charging", "start charging", "ik laad", "aan het laden") && !food && !doing -> "session"
            strongTrip && !wantsPark && !food -> "trip"
            // A food word inside a place name ("charger near De Burger") isn't a food question: an explicit charger
            // or parking question wins, unless you ask to eat ("where can I eat while charging"). 6 Dec 2026.
            food && !((wantsPark || wantsCharge) && !has(" eat", "restaurant", "lunch", "dinner", "breakfast", "coffee", "koffie", "eten")) -> "food"
            doing && (!wantsPark || strongDo) -> "do"
            driveTo && !wantsPark -> "trip"
            has("how long", "how much time", "time to charge", "hoe lang") && has("charg", "laad", "%", "percent") -> "charging_time"
            wantsPark -> "parking"
            tripWords -> "trip"
            wantsCharge -> "charger"              // "I need to go to Amsterdam… where do I charge" is a charger question
            goWords -> "trip"
            else -> "explore"
        }
        val also = when {
            type == "parking" && wantsCharge && !has("charge while", "while you park") -> listOf("charger")
            else -> emptyList()
        }

        var hours: Double? = HOURS.find(tNoTime)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
        if (hours == null) MINS.find(tNoTime)?.groupValues?.get(1)?.toDoubleOrNull()?.let { hours = it / 60.0 }
        if (hours == null && stayMin != null) hours = stayMin / 60.0
        if (hours == null && has("half an hour", "half hour", "half uur")) hours = 0.5
        if (hours == null && has(*ALL_DAY, "the day")) hours = 10.0

        val target = TO_PCT.find(t)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..100 }
        val battery = PCT.findAll(t).mapNotNull { it.groupValues[1].toIntOrNull() }.firstOrNull { it in 0..100 && it != target }

        val nearMe = NEAR_ME.containsMatchIn(t)
        // 1. "go to X" / "naar X" (may contain commas: "Amsterdam, Zuid, the RAI")
        var place: String? = if (nearMe) null else DEST.find(" " + text.trim() + " ")?.groupValues?.get(1)?.trim()?.trimEnd('.', '?', '!', ',')
        // 2. "near X" / "in X" / "at X"
        if (place == null && !nearMe) {
            val padded = " " + text.trim() + " "
            val m = PLACE.findAll(padded)
                .filter { m -> m.groupValues[1].trim().trimEnd('.', '?', '!').let { p -> p.lowercase(Locale.ROOT) !in NOT_PLACES && !p.matches(Regex("""\d+.*""")) } }
                .lastOrNull()
            place = m?.groupValues?.get(1)?.trim()?.trimEnd('.', '?', '!', ',')
            // "near Amsterdam, the RAI, which is Amsterdam South": keep the comma parts that
            // describe the place (not times, durations or new questions).
            if (m != null && place != null) {
                val tail = padded.substring(m.range.last + 1).substringBefore('.').substringBefore('?').substringBefore('!')
                if (tail.trimStart().startsWith(",")) {
                    val extra = tail.split(",").map { it.trim() }.filter { it.isNotEmpty() }.takeWhile { c ->
                        val l = c.lowercase(Locale.ROOT)
                        !c.any { it.isDigit() } && DAYS.flatten().none { l.contains(it) } && !Regex("""\b(for|from|until|tomorrow|today|tonight|morning|afternoon|evening|hours?|uur|where|what|how|can|and|en)\b""").containsMatchIn(l) &&
                            (LEAD.containsMatchIn(c) || (c.first().isUpperCase() && c.split(" ").size <= 5))   // not "it's right across the station"
                    }
                    if (extra.isNotEmpty()) place = (listOf(place) + extra).joinToString(", ")
                }
            }
        }

        place = place?.let { cutPlace(it) }
        place = place?.let { p ->
            Regex("""^(?:an?\s+)?(?:free\s+|cheap\s+|fast\s+|public\s+)?(?:chargers?|charging\s+points?|charging\s+stations?|laadpalen|laadpaal|car\s*parks?|parking)\b\s*(?:in|at|near|bij|around)?\s*""", RegexOption.IGNORE_CASE)
                .replace(p, "").trim().ifBlank { null }
        }
        // "where to eat indian there": "to eat…" isn't a place; "there" points at the previous one.
        val verbs = setOf("eat", "park", "charge", "go", "drive", "get", "find", "have", "grab", "see", "do", "visit", "stay", "buy", "eten", "parkeren", "laden")
        if (place != null && place!!.lowercase(Locale.ROOT).split(" ").first() in verbs) place = null
        if ((place == null || Regex("""\b(there|that|daar)$""").containsMatchIn(place!!.lowercase(Locale.ROOT))) &&
            Regex("""\b(there|daar|over there|same place|that place)\b""").containsMatchIn(
                t.replace(Regex("""\b(there and back|get there|make it there|be there|go there|drive there|arrive there)\b"""), " "))) place = "there"
        // 3. No marker word ("Amsterdam zuid where to park…"): what's left after the known words is the place.
        if (place == null && !nearMe && type != "explore" && type != "session" && type != "charging_time") place = leftoverPlace(text, tNoTime)
        place = place?.let { if (it == "there" || profileKey(it) != null) it else tidyPlace(it) }


        // "Entire day" without a time means a working day, not "from now on a Saturday night".
        var assumption: String? = null
        val allDay = has(*ALL_DAY)
        if (allDay && type in setOf("parking", "charger")) {
            if (stayMin == null) hours = 9.0
            if (!timeGiven) {
                val now = Calendar.getInstance()
                val c = (if (at != null) Calendar.getInstance().apply { timeInMillis = at!! } else now.clone() as Calendar)
                if (at == null) {
                    val weekday = c.get(Calendar.DAY_OF_WEEK) in Calendar.MONDAY..Calendar.FRIDAY
                    if (!weekday || c.get(Calendar.HOUR_OF_DAY) >= 10) {
                        do { c.add(Calendar.DAY_OF_YEAR, 1) } while (c.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY || c.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY)
                    }
                    assumption = "next working day"
                }
                c.set(Calendar.HOUR_OF_DAY, 9); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
                at = c.timeInMillis
            }
        }

        var finalType = type
        if (type == "explore") {
            val words = text.trim().split(Regex("""\s+""")).filter { it.isNotBlank() }
            val question = has("what", "why", "how", "which", "who", "when", "wat", "waarom", "hoe", "help")
            val onlyDetails = at != null || hours != null || battery != null || target != null ||
                Regex("""^(and|en|what about|how about|ok|okay|also)\b""").containsMatchIn(t.trim())
            if (words.isEmpty() || question || words.size > 7 || onlyDetails) finalType = "help"
            else if (place == null) place = text.trim().trimEnd('.', '?', '!')
        }

        val round = has("and back", "round trip", "return", "back home", "back by", "day trip", "heen en terug", "en terug")
        val fast = has("fast", "snel", "dc ", "rapid", "quick")
        val topic = when { shopping -> "shop"; coffee && cuisine == null -> "coffee"; else -> cuisine }
        val free = has("for free", "free parking", "park free", "free park", "gratis", "no cost", "without paying", "costs nothing", "first 30", "minutes free", "mins free")
        val radius = Regex("""(\d+(?:[.,]\d+)?)\s*(km|kilometers?|kilometres?|kilometer|m|meters?|metres?|meter)\b""").find(t)?.let { m ->
            val v = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return@let null
            (if (m.groupValues[2].startsWith("k")) v * 1000 else v).takeIf { it in 50.0..50_000.0 }
        }
        return AskIntent(finalType, place, hours, battery, target, round, fast, text, topic, free, at, nearMe, also, assumption, radius, pw.dayGiven)
    }
}
