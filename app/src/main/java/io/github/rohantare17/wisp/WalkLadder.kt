package io.github.rohantare17.wisp

import java.util.Locale

/**
 * "Walk more, pay less" (decided 12 Dec 2026). The options near a place, closest first, keeping only the ones that
 * are cheaper than everything closer: each tap on "Walk more" lands on a real saving. Cheaper means the whole visit:
 * parking, plus charging when it beats the same energy at home. Pure, so it's tested.
 */
object WalkLadder {
    /** A step must save at least this much against every closer option; nobody walks 500 m for €0.20. */
    const val MIN_SAVING = 0.30

    enum class Charge { IF_IT_PAYS, PARK_ONLY }

    class Step(
        val row: ParkRow,
        val name: String,
        /** What the visit costs here: parking, plus the charging gain or loss against home when you charge. */
        val total: Double,
        val parkCost: Double,
        /** Charging minus the same energy at home (negative = cheaper than home); null when there is no charger. */
        val chargeDelta: Double?,
        val kwh: Double?,
        /** Charge here (it beats home), or just park. */
        val charges: Boolean,
        /** Walking metres one way. */
        val walkM: Double,
        /** Extra metres one way and euros saved against the step before; 0 for the closest. */
        val addM: Double,
        val saves: Double,
    ) {
        val hasCharger: Boolean get() = chargeDelta != null
        /** Euros saved per extra km walked (one way); null for the closest or a tiny step. */
        val perKm: Double? get() = if (addM >= 50.0) saves / (addM / 1000.0) else null
    }

    private class Cand(val row: ParkRow, val park: Double, val delta: Double?, val total: Double, val charges: Boolean)

    private fun cand(r: ParkRow, mode: Charge): Cand? {
        val park = r.parkCost ?: r.price ?: return null
        val delta = r.chargeDelta
        val charges = mode == Charge.IF_IT_PAYS && delta != null && delta < -0.005
        return Cand(r, park, delta, if (charges) park + delta!! else park, charges)
    }

    fun build(rows: List<ParkRow>, mode: Charge = Charge.IF_IT_PAYS, minSaving: Double = MIN_SAVING): List<Step> {
        val usable = rows.filter { it.liveFull != true }.mapNotNull { cand(it, mode) }
        val trusted = usable.filter { ParkOptions.trusted(it.row) }.ifEmpty { usable }
        val sorted = trusted.sortedWith(compareBy<Cand>({ it.row.walkM }, { it.total }))
        val steps = ArrayList<Step>()
        var cheapest = Double.MAX_VALUE
        for (c in sorted) {
            if (steps.isNotEmpty() && c.total > cheapest - minSaving + 1e-9) continue
            val prev = steps.lastOrNull()
            steps.add(Step(c.row, c.row.name.removePrefix("⚡ ").trim(), c.total, c.park, c.delta, c.row.kwh, c.charges,
                c.row.walkM, prev?.let { c.row.walkM - it.walkM } ?: 0.0, prev?.let { it.total - c.total } ?: 0.0))
            cheapest = c.total
        }
        return steps
    }

    /** Where the screen opens: the best balance between price and walking (the same weighing as the classic picks). */
    fun startIndex(steps: List<Step>, balance: Float = 50f): Int {
        if (steps.isEmpty()) return 0
        val perMin = ParkOptions.walkValuePerMin(balance)
        return steps.indices.minByOrNull { steps[it].total + 2 * ParkOptions.walkMin(steps[it].walkM) * perMin } ?: 0
    }

    // ---------- Words ----------

    /** 50 m steps under 1 km ("350 m"), then km with one decimal ("1.2 km"). */
    fun dist(m: Double): String =
        if (m < 975) "${(Math.round(m / 50.0) * 50).coerceAtLeast(50)} m"
        else String.format(Locale.US, "%.1f km", m / 1000.0)

    fun money(v: Double): String = String.format(Locale.US, "€%.2f", v)

    /** "350 m further · saves €2.75". */
    fun savesText(s: Step): String? = if (s.addM <= 0.0) null else "${dist(s.addM)} further · saves ${money(s.saves)}"

    /** "≈ €8/km"; null when it would be noise. */
    fun perKmText(s: Step): String? = s.perKm?.let { String.format(Locale.US, "≈ €%.0f/km", it) }

    /** "P €6.50 · charge here, €1.20 cheaper than home", "P €8.75 · charger costs €1.65 more than home, skip". */
    fun chargeText(s: Step, homeLabel: String = "home"): String {
        val p = "P ${money(s.parkCost)}"
        val d = s.chargeDelta ?: return "$p · no charger"
        val kwh = s.kwh?.let { String.format(Locale.US, "+%.0f kWh, ", it) } ?: ""
        return when {
            s.charges -> "$p · charge here: $kwh${money(-d)} cheaper than $homeLabel"
            d > 0.005 -> "$p · charger costs ${money(d)} more than $homeLabel, skip"
            else -> "$p · charging here costs the same as $homeLabel"
        }
    }
}
