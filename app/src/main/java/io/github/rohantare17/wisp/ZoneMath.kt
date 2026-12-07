package io.github.rohantare17.wisp

/**
 * Pure parking-price arithmetic (no Android, no network) so it can be unit-tested against real RDW cases.
 * Times are minutes since midnight; a stay is [now, now + minutes).
 */
object ZoneMath {
    /** One paid (or disc) window today, with the ticket ("fare code") sold for it. */
    data class Win(val startMin: Int, val endMin: Int, val code: String, val maxMin: Int = 0)

    /** One step of a tariff: [amount] per [step] minutes, for minutes [from, until) of the stay. */
    data class Part(val amount: Double, val step: Int, val from: Int, val until: Int)

    fun overlap(a1: Int, a2: Int, b1: Int, b2: Int) = maxOf(0, minOf(a2, b2) - maxOf(a1, b1))

    /** Minutes of [s0, s1) inside the union of the windows. */
    fun paidMinutes(windows: List<Pair<Int, Int>>, s0: Int, s1: Int): Int {
        var total = 0
        var cur = s0
        for ((a, b) in windows.sortedBy { it.first }) {
            val from = maxOf(a, cur); val to = minOf(b, s1)
            if (to > from) { total += to - from; cur = to }
        }
        return total
    }

    fun tariff(parts: List<Part>, minutes: Int): Double {
        if (minutes <= 0) return 0.0
        var cost = 0.0
        for (p in parts) {
            val seg = overlap(0, minutes, p.from, p.until)
            if (seg > 0) cost += Math.ceil(seg.toDouble() / p.step) * p.amount
        }
        return Math.round(cost * 100) / 100.0
    }

    /**
     * Cost of a stay in a paid zone. Paid minutes are those inside any window whose ticket costs money.
     * A ticket only counts if its own windows cover all paid minutes (an evening ticket can't pay for the
     * afternoon); among those, the cheapest wins, so a day ticket acts as the daily maximum.
     * Returns 0 when nothing is paid during the stay, null when the price can't be worked out.
     */
    fun stayCost(today: List<Win>, parts: Map<String, List<Part>>, nowMin: Int, minutes: Int): Double? {
        val priced = today.filter { w -> parts[w.code].orEmpty().any { it.amount > 0.0 } }
        val s1 = nowMin + minutes
        val paid = paidMinutes(priced.map { it.startMin to it.endMin }, nowMin, s1)
        if (paid <= 0) return 0.0
        val options = priced.map { it.code }.distinct().map { c ->
            val covered = paidMinutes(priced.filter { it.code == c }.map { it.startMin to it.endMin }, nowMin, s1)
            covered to tariff(parts[c].orEmpty().sortedBy { it.from }, paid)
        }
        return options.filter { it.first >= paid }.minOfOrNull { it.second }
            ?: options.maxByOrNull { it.first }?.second
    }

    /** Blue zone: minutes of the stay during which a parking disc is needed. */
    fun discMinutes(today: List<Win>, nowMin: Int, minutes: Int): Int =
        paidMinutes(today.map { it.startMin to it.endMin }, nowMin, nowMin + minutes)

    /** Assumed disc limit when the council didn't publish one (most Dutch blue zones allow 1–2 h). */
    const val DEFAULT_DISC_LIMIT = 120

    /**
     * Blue zone cost: free if the disc time needed fits the limit, otherwise not allowed (null).
     * [limitMin] 0 means "not published".
     */
    fun discCost(today: List<Win>, nowMin: Int, minutes: Int, limitMin: Int): Double? {
        val need = discMinutes(today, nowMin, minutes)
        val limit = if (limitMin > 0) limitMin else DEFAULT_DISC_LIMIT
        return if (need <= limit) 0.0 else null
    }
}
