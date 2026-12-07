package io.github.rohantare17.wisp

import org.junit.Test
import java.io.File
import java.util.Calendar
import java.util.Locale

/**
 * How well does the app understand questions? Scores AskRules (today) on the test set in
 * test/resources/language/examples.tsv plus systematic variations generated below.
 * A question counts as "exactly right" only when every checked field is right.
 * Report only (it doesn't block a build yet): this is the number the on-device model must beat.
 */
class LanguageScoreTest {

    data class Ex(val source: String, val q: String, val type: String, val charge: String, val place: String,
                  val day: String, val start: String, val hours: String)

    private val DOW = mapOf("Mon" to Calendar.MONDAY, "Tue" to Calendar.TUESDAY, "Wed" to Calendar.WEDNESDAY,
        "Thu" to Calendar.THURSDAY, "Fri" to Calendar.FRIDAY, "Sat" to Calendar.SATURDAY, "Sun" to Calendar.SUNDAY)

    private fun load(): List<Ex> {
        val f = File("src/test/resources/language/examples.tsv").takeIf { it.exists() }
            ?: File("app/src/test/resources/language/examples.tsv")
        return f.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { l ->
            val p = l.split('\t')
            Ex(p[0], p[1], p[2], p[3], p[4], p[5], p[6], p[7])
        }
    }

    /** Systematic variations: templates × places × days × times, each with its known answer. */
    private fun generated(): List<Ex> {
        data class T(val text: String, val type: String, val charge: String, val dutch: Boolean = false)
        val templates = listOf(
            T("park and charge near {P} on {D} from {A} to {B}", "parking", "y"),
            T("where can I park near {P} {D} from {A} till {B}", "parking", "n"),
            T("I'm going to {P} on {D}, I need to park from {A} to {B} and charge if it's cheap", "parking", "y"),
            T("{D} I have a meeting at {P}, I'll be there {A} to {B}, where should I park", "parking", "n"),
            T("{P}, {D}, {A} till {B}, park plus charge please", "parking", "y"),
            T("parkeren en laden bij {P} op {D} van {A} tot {B}", "parking", "y", dutch = true),
            T("waar kan ik parkeren bij {P} op {D} van {A} tot {B}", "parking", "n", dutch = true),
            T("{D} from {A} to {B} near {P}, where do I park and charge", "parking", "y"),
        )
        val places = listOf("Utrecht Centraal" to "utrecht", "Gelderlandplein" to "gelderlandplein", "Strijp-S" to "strijp",
            "the Rijksmuseum" to "rijksmuseum", "the Acme Amstelveen office" to "amstelveen", "High Tech Campus" to "high tech campus",
            "Vrijthof Maastricht" to "vrijthof", "the Zuidas" to "zuidas", "Haarlem station" to "haarlem", "the Jaarbeurs" to "jaarbeurs")
        val days = listOf(Triple("Monday", "maandag", "Mon"), Triple("Tuesday", "dinsdag", "Tue"), Triple("Wednesday", "woensdag", "Wed"),
            Triple("Thursday", "donderdag", "Thu"), Triple("Friday", "vrijdag", "Fri"))
        // (said in English, said in Dutch, start, hours)
        val times = listOf(
            listOf("8:30", "7 pm", "8:30", "19:00", "08:30", "10.5"),
            listOf("9", "5", "9", "5", "09:00", "8"),
            listOf("10 am", "2 pm", "10", "14:00", "10:00", "4"),
            listOf("13:00", "15:30", "13:00", "15:30", "13:00", "2.5"),
            listOf("half past eight", "six", "half negen", "zes", "08:30", "9.5"),
        )
        val out = ArrayList<Ex>()
        var n = 0
        for (t in templates) for (p in places) {
            val d = days[n % days.size]; val tm = times[(n / 2) % times.size]; n++
            val q = t.text.replace("{P}", p.first).replace("{D}", if (t.dutch) d.second else d.first)
                .replace("{A}", if (t.dutch) tm[2] else tm[0]).replace("{B}", if (t.dutch) tm[3] else tm[1])
            out.add(Ex(if (t.dutch) "gen-nl" else "gen", q, t.type, t.charge, p.second, d.third, tm[4], tm[5]))
        }
        return out
    }

    private fun check(e: Ex): List<String> {
        val i = AskRules.parse(e.q)
        val wrong = ArrayList<String>()
        if (i.type != e.type) wrong.add("type ${i.type}≠${e.type}")
        val charges = i.type == "charger" || "charger" in i.also
        if (e.charge == "y" && !charges) wrong.add("missed 'charge'")
        if (e.charge == "n" && charges) wrong.add("added 'charge'")
        if (e.place == "@me") { if (i.place != null) wrong.add("place '${i.place}'≠near me") }
        else if (e.place != "-") {
            val pl = i.place?.lowercase(Locale.ROOT).orEmpty()
            val ok = e.place.split(",").all { k ->
                if (k == "home" || k == "work") AskRules.profileKey(i.place) == k else pl.contains(k.trim())
            }
            if (!ok) wrong.add("place '${i.place}'")
        }
        val c = i.at?.let { Calendar.getInstance().apply { timeInMillis = it } }
        if (e.day != "-") {
            val want = when (e.day) {
                "+0" -> Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
                "+1" -> Calendar.getInstance().apply { add(Calendar.DAY_OF_MONTH, 1) }.get(Calendar.DAY_OF_WEEK)
                else -> DOW.getValue(e.day)
            }
            // "on Saturday" said on a Saturday (no time) means now: no explicit time is right then.
            val today = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
            if (!(c == null && want == today) && (c == null || c.get(Calendar.DAY_OF_WEEK) != want)) wrong.add("day ${c?.get(Calendar.DAY_OF_WEEK) ?: "none"}")
        }
        if (e.start != "-") {
            val got = c?.let { String.format(Locale.US, "%02d:%02d", it.get(Calendar.HOUR_OF_DAY), it.get(Calendar.MINUTE)) }
            if (got != e.start) wrong.add("start ${got ?: "none"}≠${e.start}")
        }
        if (e.hours != "-") {
            val want = e.hours.toDouble()
            if (i.hours == null || Math.abs(i.hours!! - want) > 0.26) wrong.add("hours ${i.hours ?: "none"}≠$want")
        }
        return wrong
    }

    @Test fun score() {
        val all = load() + generated()
        val results = all.map { it to check(it) }
        val bySource = results.groupBy { it.first.source }
        val fieldErrors = results.flatMap { it.second }.groupingBy { it.substringBefore(' ') }.eachCount()
        val exact = results.count { it.second.isEmpty() }
        val rep = buildString {
            append(String.format(Locale.US, "## Language scorecard (rules): %d of %d exactly right (%.0f%%)\n\n", exact, all.size, 100.0 * exact / all.size))
            append("| Set | Exactly right |\n|---|---|\n")
            for ((s, rs) in bySource.entries.sortedBy { it.key }) {
                val ok = rs.count { it.second.isEmpty() }
                append(String.format(Locale.US, "| %s | %d / %d (%.0f%%) |\n", s, ok, rs.size, 100.0 * ok / rs.size))
            }
            append("\n**Most common mistakes:** ${fieldErrors.entries.sortedByDescending { it.value }.joinToString(" · ") { "${it.key} ${it.value}×" }}\n\n")
            append("| Set | Question | What went wrong |\n|---|---|---|\n")
            results.filter { it.second.isNotEmpty() && !it.first.source.startsWith("gen") }.forEach { (e, w) ->
                append("| ${e.source} | ${e.q.take(110)} | ${w.joinToString("; ")} |\n")
            }
            append("\n_Generated variations: ${results.count { it.first.source.startsWith("gen") && it.second.isNotEmpty() }} wrong of ${results.count { it.first.source.startsWith("gen") }}; examples:_\n\n")
            results.filter { it.first.source.startsWith("gen") && it.second.isNotEmpty() }.take(12).forEach { (e, w) ->
                append("- ${e.q} → ${w.joinToString("; ")}\n")
            }
        }
        File("build").mkdirs()
        File("build/language-score.md").writeText(rep)
        println(rep)
    }
}
