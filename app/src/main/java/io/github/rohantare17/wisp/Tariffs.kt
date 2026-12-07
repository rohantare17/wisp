package io.github.rohantare17.wisp

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Writer
import java.util.zip.GZIPInputStream

/** Price of one tariff, incl. VAT, in euros. */
data class Tariff(
    val perKwh: Double,
    val startFee: Double,
    val perHour: Double,
    /** Looks like the operator's base/wholesale tariff (e.g. id "WS020"): drivers usually pay more. */
    val base: Boolean = false,
    /** The price you told the app you pay at this operator. */
    val yours: Boolean = false,
    /** Priced with this charge card's public rates (e.g. "Eneco"). */
    val card: String? = null,
    /** Not a real price: the operator only publishes a base tariff, so this is a typical card price. */
    val estimate: Boolean = false,
) {
    /** Average price per kWh for a typical 20 kWh session at this power, incl. start/time fees. */
    fun effective(powerKw: Double): Double {
        val kw = if (powerKw > 0) powerKw else 11.0
        return perKwh + (startFee + perHour * (20.0 / kw)) / 20.0
    }
}

/**
 * NDW publishes all Dutch charging tariffs (OCPI format) as one gzipped file.
 * We download it about once a day, keep only what we need (id -> price) in a small
 * tab-separated file, and look prices up from there.
 */
object Tariffs {
    private const val URL_STR = "https://opendata.ndw.nu/charging_point_tariffs_ocpi.json.gz"
    private const val MAX_AGE_MS = 24 * 60 * 60 * 1000L
    private val CONTAINERS = setOf("data", "tariffs", "items", "results")
    private const val NL_VAT = 21.0

    @Volatile private var cache: Map<String, Tariff>? = null
    @Volatile var lastError: String? = null
        private set

    // v2: keys include the operator ("NL-ENE|WS020"); a new name forces a fresh download.
    private fun file(c: Context) = File(c.applicationContext.filesDir, "tariffs2.tsv")

    /** "NL-ENE-885AFA03-…" -> "NL-ENE" (country + OCPI party of the charge point operator). */
    fun partyOf(stationId: String): String? =
        Regex("""^([A-Z]{2})[-*]?([A-Z0-9]{3})[-*]""").find(stationId.uppercase())?.let { "${it.groupValues[1]}-${it.groupValues[2]}" }

    /** Your own prices per operator party ("NL-ENE" -> what you pay). Set by the app from settings. */
    @Volatile var overrides: Map<String, Tariff> = emptyMap()

    /** Operator base tariffs: ids like "WS020" (wholesale), or AC prices too low to be a driver price. */
    fun isBaseTariff(id: String, perKwh: Double): Boolean =
        id.substringAfter('|').startsWith("WS", ignoreCase = true) || perKwh in 0.01..0.26

    /** Your charge card (see [ChargeCards]); null = paying the published price at the charger. */
    @Volatile var card: ChargeCards.Card? = null

    internal fun find(m: Map<String, Tariff>, id: String, powerKw: Double): Tariff? {
        val party = if (id.contains('|')) id.substringBefore('|') else null
        if (party != null) overrides[party]?.let { return it }
        val published = (m[id] ?: m["~" + id.substringAfter('|')])
            ?.let { if (isBaseTariff(id, it.perKwh)) it.copy(base = true) else it }
        card?.let { c -> c.price(party, powerKw >= 50, published)?.let { return it } }
        // A base/wholesale tariff (Eneco's WS020 = €0.24) is never what a driver pays. Without a card
        // we don't know the real price, so use a typical card price and say it's an estimate.
        if (published != null && published.base) {
            val (kwh, start) = if (powerKw >= 50) TYPICAL_FAST else TYPICAL_AC
            return Tariff(kwh, start, 0.0, base = true, estimate = true)
        }
        return published
    }

    /** Typical public card prices in NL (Dec 2026): about €0.55/kWh + €0.39 start on AC, €0.79 + €0.39 fast. */
    val TYPICAL_AC = 0.55 to 0.39
    val TYPICAL_FAST = 0.79 to 0.39

    fun updatedAt(c: Context): Long = file(c).let { if (it.exists()) it.lastModified() else 0L }
    fun hasData(c: Context) = file(c).exists()
    fun isStale(c: Context) = System.currentTimeMillis() - updatedAt(c) > MAX_AGE_MS
    fun count(): Int = cache?.size ?: 0

    @Synchronized
    fun download(ctx: Context): Boolean {
        val c = ctx.applicationContext
        val tmp = File(c.filesDir, "tariffs.tmp")
        return try {
            val conn = Http.open(URL_STR, "*/*")
            try {
                val raw = BufferedInputStream(conn.inputStream, 64 * 1024)
                raw.mark(4)
                val b1 = raw.read()
                val b2 = raw.read()
                raw.reset()
                val input: InputStream = if (b1 == 0x1f && b2 == 0x8b) GZIPInputStream(raw, 64 * 1024) else raw
                var n = 0
                JsonReader(InputStreamReader(input, Charsets.UTF_8)).use { r ->
                    tmp.bufferedWriter().use { w -> n = readAny(r, w) }
                }
                if (n == 0) {
                    tmp.delete()
                    lastError = "No prices found in the data"
                    false
                } else {
                    tmp.renameTo(file(c))
                    cache = null
                    lastError = null
                    load(c)
                    true
                }
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            tmp.delete()
            lastError = e.message ?: e.javaClass.simpleName
            false
        }
    }

    fun load(ctx: Context): Map<String, Tariff> {
        cache?.let { return it }
        synchronized(this) {
            cache?.let { return it }
            val m = HashMap<String, Tariff>()
            val stamp = HashMap<String, String>()
            val f = file(ctx)
            if (f.exists()) {
                f.forEachLine { line ->
                    val p = line.split('\t')
                    if (p.size >= 4) {
                        val t = Tariff(
                            p[1].toDoubleOrNull() ?: 0.0,
                            p[2].toDoubleOrNull() ?: 0.0,
                            p[3].toDoubleOrNull() ?: 0.0
                        )
                        val updated = p.getOrNull(4).orEmpty()
                        // Same operator + id twice: keep the most recently updated version.
                        if (m[p[0]] == null || updated > (stamp[p[0]] ?: "")) { m[p[0]] = t; stamp[p[0]] = updated }
                        // Plain id (fallback for old favourites): only trust it when every operator agrees.
                        val plain = "~" + p[0].substringAfter('|')
                        val o = m[plain]
                        if (o == null) m[plain] = t
                        else if (Math.abs(o.perKwh - t.perKwh) > 0.005 && p[0].contains('|')) m[plain] = Tariff(Double.NaN, 0.0, 0.0)
                    }
                }
            }
            m.entries.removeIf { it.value.perKwh.isNaN() }
            cache = m
            return m
        }
    }

    /** Cheapest tariff among these ids (loads the file if needed — call off the main thread). */
    fun lookup(ctx: Context, ids: List<String>, powerKw: Double): Tariff? {
        val m = load(ctx)
        if (overrides.isEmpty()) overrides = Store.priceOverrides(ctx)
        if (card == null) card = ChargeCards.byId(Store.chargeCard(ctx))
        // A real published price beats an estimate made from a base tariff.
        val all = ids.mapNotNull { find(m, it, powerKw) }
        return all.filter { !it.estimate }.ifEmpty { all }.minByOrNull { it.effective(powerKw) }
    }

    /** Same, but only if prices are already in memory (safe on the main thread). */
    fun lookupIfLoaded(ids: List<String>, powerKw: Double): Tariff? {
        val m = cache ?: return null
        // A real published price beats an estimate made from a base tariff.
        val all = ids.mapNotNull { find(m, it, powerKw) }
        return all.filter { !it.estimate }.ifEmpty { all }.minByOrNull { it.effective(powerKw) }
    }

    // ---------- streaming OCPI parser ----------

    private class Elem(val restricted: Boolean, val energy: Double?, val flat: Double?, val time: Double?)

    private fun readAny(r: JsonReader, w: Writer): Int {
        var n = 0
        when (r.peek()) {
            JsonToken.BEGIN_ARRAY -> {
                r.beginArray()
                while (r.hasNext()) {
                    if (r.peek() == JsonToken.BEGIN_OBJECT) n += readObj(r, w) else r.skipValue()
                }
                r.endArray()
            }
            JsonToken.BEGIN_OBJECT -> n += readObj(r, w)
            else -> r.skipValue()
        }
        return n
    }

    /** Either a tariff (has id + elements) or a wrapper like {"data": [...]}. */
    private fun readObj(r: JsonReader, w: Writer): Int {
        var n = 0
        var id: String? = null
        var cc: String? = null
        var party: String? = null
        var updated = ""
        var elems: List<Elem>? = null
        r.beginObject()
        while (r.hasNext()) {
            val name = r.nextName()
            val tok = r.peek()
            when {
                name == "id" && tok == JsonToken.STRING -> id = r.nextString()
                name == "country_code" && tok == JsonToken.STRING -> cc = r.nextString()
                name == "party_id" && tok == JsonToken.STRING -> party = r.nextString()
                name == "last_updated" && tok == JsonToken.STRING -> updated = r.nextString()
                name == "elements" && tok == JsonToken.BEGIN_ARRAY -> elems = readElements(r)
                (tok == JsonToken.BEGIN_ARRAY || tok == JsonToken.BEGIN_OBJECT) && name in CONTAINERS ->
                    n += readAny(r, w)
                else -> r.skipValue()
            }
        }
        r.endObject()
        if (id != null && elems != null) {
            val t = summarise(elems)
            if (t != null) {
                val key = if (cc != null && party != null) "${cc!!.uppercase()}-${party!!.uppercase()}|$id" else id
                w.write("$key\t${t.perKwh}\t${t.startFee}\t${t.perHour}\t$updated\n")
                n++
            }
        }
        return n
    }

    private fun readElements(r: JsonReader): List<Elem> {
        val out = ArrayList<Elem>()
        r.beginArray()
        while (r.hasNext()) {
            if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
            var restricted = false
            var energy: Double? = null
            var flat: Double? = null
            var time: Double? = null
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "price_components" -> {
                        if (r.peek() != JsonToken.BEGIN_ARRAY) { r.skipValue(); continue }
                        r.beginArray()
                        while (r.hasNext()) {
                            val pc = readComponent(r) ?: continue
                            when (pc.first) {
                                "ENERGY" -> energy = pc.second
                                "FLAT" -> flat = pc.second
                                "TIME" -> time = pc.second
                            }
                        }
                        r.endArray()
                    }
                    "restrictions" -> {
                        if (r.peek() == JsonToken.NULL) r.nextNull() else { restricted = true; r.skipValue() }
                    }
                    else -> r.skipValue()
                }
            }
            r.endObject()
            out.add(Elem(restricted, energy, flat, time))
        }
        r.endArray()
        return out
    }

    /** Returns (type, price incl. VAT). OCPI prices are excl. VAT; NL VAT assumed when missing. */
    private fun readComponent(r: JsonReader): Pair<String, Double>? {
        if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); return null }
        var type: String? = null
        var price: Double? = null
        var vat: Double? = null
        r.beginObject()
        while (r.hasNext()) {
            val name = r.nextName()
            if (r.peek() == JsonToken.NULL) { r.nextNull(); continue }
            when (name) {
                "type" -> type = r.nextString()
                "price" -> price = try { r.nextDouble() } catch (_: Exception) { r.skipValue(); null }
                "vat" -> vat = try { r.nextDouble() } catch (_: Exception) { r.skipValue(); null }
                else -> r.skipValue()
            }
        }
        r.endObject()
        if (type == null || price == null) return null
        return type to price * (1 + (vat ?: NL_VAT) / 100.0)
    }

    private fun summarise(elems: List<Elem>): Tariff? {
        if (elems.isEmpty()) return null
        val main = elems.firstOrNull { !it.restricted } ?: elems.first()
        val energy = main.energy ?: elems.mapNotNull { it.energy }.minOrNull()
        val flat = main.flat ?: 0.0
        val time = main.time ?: 0.0
        if (energy == null && flat == 0.0 && time == 0.0) return null
        return Tariff(energy ?: 0.0, flat, time)
    }
}
