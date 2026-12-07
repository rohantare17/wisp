package io.github.rohantare17.wisp

/**
 * The three picks under a parking answer: best (for the chosen mode), cheapest and closest. Pure, so it's tested.
 * Prices are compared to the cent, and a tie always goes to the shorter walk (6 Dec: two spots at €5.30, and
 * Cheapest mode picked the 13-minute one over the 3-minute one because walking counted for nothing).
 */
object Picks {
    data class Result<T>(val best: T?, val cheapest: T?, val closest: T?)

    /**
     * [score]: what ranks "best" (price, or price minus home-charging value for charger plans); [price]: what you pay;
     * [walkMin]: minutes on foot one way; [walkValuePerMin]: euros a minute of walking is worth (0 in Cheapest mode).
     */
    fun <T> choose(trusted: List<T>, usable: List<T>, score: (T) -> Double?, price: (T) -> Double?,
                   walkMin: (T) -> Double, walkValuePerMin: Double): Result<T> {
        fun cents(x: Double) = Math.round(x * 100)
        val best = trusted.filter { score(it) != null }
            .minWithOrNull(compareBy<T>({ cents(score(it)!! + 2 * walkMin(it) * walkValuePerMin) }, { walkMin(it) }))
        val cheapest = trusted.filter { price(it) != null }
            .minWithOrNull(compareBy<T>({ cents(price(it)!!) }, { walkMin(it) }))
        val closest = usable.minByOrNull { walkMin(it) }
        return Result(best, cheapest, closest)
    }
}
