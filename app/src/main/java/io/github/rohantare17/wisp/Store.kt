package io.github.rohantare17.wisp

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** A saved (favourite) charger. */
data class Fav(
    val id: String,
    val name: String,
    val address: String,
    val lat: Double,
    val lon: Double,
    val operator: String,
    val powerKw: Double,
    val fast: Boolean,
    val tariffIds: List<String>,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("address", address)
        .put("lat", lat).put("lon", lon).put("operator", operator)
        .put("powerKw", powerKw).put("fast", fast).put("tariffIds", JSONArray(tariffIds))

    companion object {
        fun from(o: JSONObject): Fav {
            val ids = o.optJSONArray("tariffIds")
            return Fav(
                o.getString("id"), o.optString("name"), o.optString("address"),
                o.getDouble("lat"), o.getDouble("lon"), o.optString("operator"),
                o.optDouble("powerKw", 0.0), o.optBoolean("fast", false),
                if (ids == null) emptyList() else (0 until ids.length()).map { ids.optString(it) },
            )
        }

        fun of(s: Station, name: String = s.address) = Fav(
            s.id, name, s.address, s.lat, s.lon, s.operator, s.powerKw, s.fast, s.tariffIds
        )
    }
}

data class Status(val available: Int, val total: Int, val fetchedAt: Long, val sourceUpdated: Long)

/** A charger being monitored. */
data class WatchItem(val id: String, val name: String, val lat: Double, val lon: Double) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("lat", lat).put("lon", lon)

    companion object {
        fun from(o: JSONObject) = WatchItem(o.getString("id"), o.optString("name"), o.getDouble("lat"), o.getDouble("lon"))
        fun of(f: Fav) = WatchItem(f.id, f.name, f.lat, f.lon)
        fun of(s: Station) = WatchItem(s.id, s.address, s.lat, s.lon)
    }
}

object Store {
    const val PREFS = "charger"

    fun prefs(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** First run: nothing is built in; onboarding asks for your own main charger. */
    fun ensureDefaults(c: Context) {
        val p = prefs(c)
        if (p.getBoolean("v2init", false)) return
        // New installs start empty: onboarding asks for the user's own chargers.
        p.edit().putBoolean("v2init", true).remove("monitoring").apply()
    }

    // ---------- profile (onboarding) ----------

    fun onboarded(c: Context) = prefs(c).getBoolean("onboarded", false)
    fun setOnboarded(c: Context) = prefs(c).edit().putBoolean("onboarded", true).putBoolean("profileChanged", true).apply()
    fun userName(c: Context): String = prefs(c).getString("userName", "") ?: ""
    fun setUserName(c: Context, v: String) = prefs(c).edit().putString("userName", v.trim()).apply()
    /** Confirmed usable battery (kWh) and AC speed (kW); 0 = use the car's default. */
    fun carKwh(c: Context) = prefs(c).getFloat("carKwh", 0f)
    fun carAcKw(c: Context) = prefs(c).getFloat("carAcKw", 0f)
    fun setCarSpecs(c: Context, kwh: Float, acKw: Float) = prefs(c).edit().putFloat("carKwh", kwh).putFloat("carAcKw", acKw).apply()
    fun otherCarName(c: Context): String = prefs(c).getString("otherCarName", "") ?: ""
    fun setOtherCarName(c: Context, v: String) = prefs(c).edit().putString("otherCarName", v.trim()).apply()

    /** What you actually pay per operator party ("NL-ENE"): perKwh;startFee;label. */
    fun priceOverrides(c: Context): Map<String, Tariff> {
        val raw = prefs(c).getString("priceOverrides", "") ?: ""
        return raw.split("\n").mapNotNull { line ->
            val p = line.split(";")
            if (p.size < 3) null else p[0] to Tariff(p[1].toDoubleOrNull() ?: return@mapNotNull null, p[2].toDoubleOrNull() ?: 0.0, 0.0, yours = true)
        }.toMap()
    }
    fun setPriceOverride(c: Context, party: String, t: Tariff?) {
        val m = priceOverrides(c).toMutableMap()
        if (t == null) m.remove(party) else m[party] = t
        prefs(c).edit().putString("priceOverrides", m.entries.joinToString("\n") { "${it.key};${it.value.perKwh};${it.value.startFee}" }).apply()
        Tariffs.overrides = m
    }

        fun chargeCard(c: Context): String = prefs(c).getString("chargeCard", "") ?: ""
    fun setChargeCard(c: Context, id: String) {
        prefs(c).edit().putString("chargeCard", id).apply()
        Tariffs.card = ChargeCards.byId(id)
    }

        /** What you pay per kWh where you usually charge (e.g. €0.30). The yardstick for "charge here or at home?". 0 = not set. */
    /** Your own places: names the open map doesn't know ("Indian Tapas" -> Stratumsedijk 23A). */
    fun myPlaces(c: Context): List<Place> = try {
        val a = org.json.JSONArray(prefs(c).getString("myPlaces", "[]"))
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { o -> Place(o.getString("name"), o.getDouble("lat"), o.getDouble("lon"), "myplace") } }
    } catch (e: Exception) { emptyList() }
    fun saveMyPlace(c: Context, p: Place) {
        val list = myPlaces(c).filter { !it.name.equals(p.name, true) } + p
        prefs(c).edit().putString("myPlaces", org.json.JSONArray(list.map { org.json.JSONObject().put("name", it.name).put("lat", it.lat).put("lon", it.lon) }).toString()).apply()
        PlaceFinder.myPlaces = list
    }

    fun homePrice(c: Context): Double = prefs(c).getFloat("homePrice", 0f).toDouble()
    fun setHomePrice(c: Context, v: Double) = prefs(c).edit().putFloat("homePrice", v.toFloat()).apply()
    /** Free parking at your work address: charging nearby then has to beat home without any parking cost. */
    fun workFreeParking(c: Context): Boolean = prefs(c).getBoolean("workFreeParking", false)
    fun setWorkFreeParking(c: Context, v: Boolean) = prefs(c).edit().putBoolean("workFreeParking", v).apply()

        /** Favourite cuisines (OpenStreetMap keys like "indian", "italian"), used to personalise food answers. */
    fun cuisines(c: Context): List<String> = (prefs(c).getString("cuisines", "") ?: "").split(",").filter { it.isNotBlank() }
    fun setCuisines(c: Context, v: List<String>) = prefs(c).edit().putString("cuisines", v.joinToString(",")).apply()

        /** "home" or "work". */
    data class OfflineCity(val name: String, val gm: String, val lat: Double, val lon: Double, val on: Boolean)
    private val DEFAULT_CITIES = listOf(
        OfflineCity("Eindhoven", "772", 51.4416, 5.4697, true), OfflineCity("Amsterdam", "363", 52.3731, 4.8926, true),
        OfflineCity("Amstelveen", "362", 52.3030, 4.8580, true), OfflineCity("Utrecht", "344", 52.0907, 5.1214, true))

    /** Settings → Offline cities: the cities whose parking tables are kept on the phone. */
    fun offlineCities(c: Context): List<OfflineCity> {
        val raw = prefs(c).getString("offlineCities", null) ?: return DEFAULT_CITIES
        return raw.split("\n").mapNotNull { l ->
            val p = l.split("|"); if (p.size < 5) null
            else OfflineCity(p[0], p[1], p[2].toDoubleOrNull() ?: return@mapNotNull null, p[3].toDoubleOrNull() ?: return@mapNotNull null, p[4] == "1")
        }
    }

    fun saveOfflineCities(c: Context, list: List<OfflineCity>) {
        prefs(c).edit().putString("offlineCities", list.joinToString("\n") {
            String.format(java.util.Locale.US, "%s|%s|%.4f|%.4f|%s", it.name.replace("|", " "), it.gm, it.lat, it.lon, if (it.on) "1" else "0")
        }).apply()
    }

    /** Last successful download of a city: time and number of zones. */
    fun cityInfo(c: Context, gm: String): Pair<Long, Int>? = prefs(c).getString("cityInfo_$gm", null)?.split("|")?.let {
        val t = it.getOrNull(0)?.toLongOrNull(); val n = it.getOrNull(1)?.toIntOrNull(); if (t != null && n != null) t to n else null
    }
    fun setCityInfo(c: Context, gm: String, zones: Int) = prefs(c).edit().putString("cityInfo_$gm", "${System.currentTimeMillis()}|$zones").apply()

    /** "wifi" (default), "any" or "off". */
    fun cityAuto(c: Context): String = prefs(c).getString("cityAuto", "wifi") ?: "wifi"

    /** The last few places you searched in Go (rounded), so their cities are kept ready offline. */
    fun recentCities(c: Context): List<Pair<Double, Double>> =
        prefs(c).getString("recentCities", "").orEmpty().split(";").mapNotNull { s ->
            val p = s.split(","); if (p.size == 2) (p[0].toDoubleOrNull() ?: return@mapNotNull null) to (p[1].toDoubleOrNull() ?: return@mapNotNull null) else null
        }

    fun addRecentCity(c: Context, lat: Double, lon: Double) {
        val list = (listOf(lat to lon) + recentCities(c).filter { Geo.distanceM(it.first, it.second, lat, lon) > 5000 }).take(6)
        prefs(c).edit().putString("recentCities", list.joinToString(";") { String.format(java.util.Locale.US, "%.3f,%.3f", it.first, it.second) }).apply()
    }

    fun place(c: Context, key: String): Place? = prefs(c).getString("place_$key", null)?.let {
        try { val o = JSONObject(it); Place(o.getString("name"), o.getDouble("lat"), o.getDouble("lon")) } catch (_: Exception) { null }
    }
    fun setPlace(c: Context, key: String, p: Place?) = prefs(c).edit().apply {
        if (p == null) remove("place_$key") else putString("place_$key", JSONObject().put("name", p.name).put("lat", p.lat).put("lon", p.lon).toString())
    }.apply()

    // ---------- favourites ----------

    fun favs(c: Context): List<Fav> {
        val a = JSONArray(prefs(c).getString("favs", "[]"))
        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { Fav.from(it) } }
    }

    fun saveFavs(c: Context, list: List<Fav>) {
        prefs(c).edit().putString("favs", JSONArray(list.map { it.toJson() }).toString()).apply()
    }

    fun isFav(c: Context, id: String) = favs(c).any { it.id == id }

    fun addFav(c: Context, f: Fav) {
        if (!isFav(c, f.id)) saveFavs(c, favs(c) + f)
        if (prefs(c).getString("mainId", null) == null) setMain(c, f.id)
    }

    fun removeFav(c: Context, id: String) {
        saveFavs(c, favs(c).filter { it.id != id })
        if (prefs(c).getString("mainId", null) == id) setMain(c, favs(c).firstOrNull()?.id)
    }

    fun renameFav(c: Context, id: String, name: String) {
        saveFavs(c, favs(c).map { if (it.id == id) it.copy(name = name) else it })
    }

    /** Keep favourites' tariff ids / power up to date from fresh data. */
    fun updateFavDetails(c: Context, stations: Map<String, Station>) {
        val old = favs(c)
        val new = old.map { f ->
            val s = stations[f.id] ?: return@map f
            f.copy(tariffIds = s.tariffIds, powerKw = s.powerKw, fast = s.fast,
                operator = s.operator.ifBlank { f.operator })
        }
        if (new != old) saveFavs(c, new)
    }

    fun mainId(c: Context): String? {
        val list = favs(c)
        val id = prefs(c).getString("mainId", null)
        return if (list.any { it.id == id }) id else list.firstOrNull()?.id
    }

    fun mainFav(c: Context): Fav? = mainId(c)?.let { id -> favs(c).find { it.id == id } }

    fun setMain(c: Context, id: String?) {
        prefs(c).edit().apply { if (id == null) remove("mainId") else putString("mainId", id) }.apply()
    }

    // ---------- live statuses ----------

    fun status(c: Context, id: String): Status? {
        val o = JSONObject(prefs(c).getString("statuses", "{}")).optJSONObject(id) ?: return null
        return Status(o.optInt("a", -1), o.optInt("t", 0), o.optLong("f", 0L), o.optLong("s", 0L))
    }

    @Synchronized
    fun putStatuses(c: Context, m: Map<String, Status>) {
        val o = JSONObject(prefs(c).getString("statuses", "{}"))
        for ((id, s) in m) {
            o.put(id, JSONObject().put("a", s.available).put("t", s.total).put("f", s.fetchedAt).put("s", s.sourceUpdated))
        }
        prefs(c).edit()
            .putString("statuses", o.toString())
            .putLong("lastRefresh", System.currentTimeMillis())
            .remove("error")
            .apply()
    }

    fun putStation(c: Context, s: Station) =
        putStatuses(c, mapOf(s.id to Status(s.available, s.total, System.currentTimeMillis(), s.sourceUpdated)))

    fun lastRefresh(c: Context) = prefs(c).getLong("lastRefresh", 0L)
    fun error(c: Context): String? = prefs(c).getString("error", null)
    fun setError(c: Context, msg: String) = prefs(c).edit().putString("error", msg).apply()

    // ---------- monitoring ----------

    fun watch(c: Context): List<WatchItem> {
        val a = JSONArray(prefs(c).getString("watch", "[]"))
        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { WatchItem.from(it) } }
    }

    fun setWatch(c: Context, items: List<WatchItem>, label: String?) {
        val wasEmpty = watch(c).isEmpty()
        prefs(c).edit().apply {
            putString("watch", JSONArray(items.map { it.toJson() }).toString())
            if (label == null) remove("watchLabel") else putString("watchLabel", label)
            if (items.isNotEmpty() && wasEmpty) putLong("watchSince", System.currentTimeMillis())
        }.apply()
    }

    fun watchLabel(c: Context): String? = prefs(c).getString("watchLabel", null)
    fun watchSince(c: Context) = prefs(c).getLong("watchSince", 0L)
    fun isMonitoring(c: Context) = watch(c).isNotEmpty()
    fun isWatched(c: Context, id: String) = watch(c).any { it.id == id }

    /** Notify on busy -> free of the main charger when not monitoring. */
    fun alwaysNotify(c: Context) = prefs(c).getBoolean("alwaysNotify", true)
    fun setAlwaysNotify(c: Context, on: Boolean) = prefs(c).edit().putBoolean("alwaysNotify", on).apply()

    // ---------- cost calculator ----------

    fun carIndex(c: Context): Int {
        val p = prefs(c)
        var i = p.getInt("carIndex", 0)
        if (!p.getBoolean("carsV2", false)) {
            // v7.2 added cars after the original 12: an old "Other" choice moves to the new Other position.
            if (i >= Cars.LEGACY_COUNT) i = Cars.list.size
            p.edit().putInt("carIndex", i).putBoolean("carsV2", true).apply()
        }
        return i
    }
    fun setCarIndex(c: Context, i: Int) = prefs(c).edit().putInt("carIndex", i).apply()
    fun customKwh(c: Context): String = prefs(c).getString("customKwh", "") ?: ""
    fun setCustomKwh(c: Context, v: String) = prefs(c).edit().putString("customKwh", v).apply()
    fun fromPct(c: Context) = prefs(c).getFloat("fromPct", 20f)
    fun toPct(c: Context) = prefs(c).getFloat("toPct", 100f)
    fun setPcts(c: Context, from: Float, to: Float) =
        prefs(c).edit().putFloat("fromPct", from).putFloat("toPct", to).apply()

    // ---------- charge log (for CO2 / tree) ----------

    data class Charge(val t: Long, val kwh: Double, val km: Double, val co2Kg: Double, val cost: Double, val name: String, val pricePerKwh: Double)

    fun charges(c: Context): List<Charge> {
        val a = JSONArray(prefs(c).getString("charges", "[]"))
        return (0 until a.length()).mapNotNull { i ->
            a.optJSONObject(i)?.let {
                Charge(it.optLong("t"), it.optDouble("kwh"), it.optDouble("km"), it.optDouble("co2"),
                    it.optDouble("cost", 0.0), it.optString("name"), it.optDouble("p", 0.0))
            }
        }
    }

    fun addCharge(c: Context, ch: Charge) {
        val a = JSONArray(prefs(c).getString("charges", "[]"))
        a.put(JSONObject().put("t", ch.t).put("kwh", ch.kwh).put("km", ch.km).put("co2", ch.co2Kg)
            .put("cost", ch.cost).put("name", ch.name).put("p", ch.pricePerKwh))
        prefs(c).edit().putString("charges", a.toString()).apply()
    }

    // ---------- trip ----------

    fun tripPct(c: Context) = prefs(c).getFloat("tripPct", 60f)
    fun tripBuffer(c: Context) = prefs(c).getFloat("tripBuffer", 10f)
    fun tripRound(c: Context) = prefs(c).getBoolean("tripRound", false)
    fun tripTo(c: Context): String = prefs(c).getString("tripTo", "") ?: ""
    fun tripFrom(c: Context): String = prefs(c).getString("tripFrom", "") ?: ""
    fun saveTrip(c: Context, pct: Float, buffer: Float, round: Boolean, from: String, to: String) =
        prefs(c).edit().putFloat("tripPct", pct).putFloat("tripBuffer", buffer).putBoolean("tripRound", round)
            .putString("tripFrom", from).putString("tripTo", to).apply()
}
