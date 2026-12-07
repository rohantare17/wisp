package io.github.rohantare17.wisp

/**
 * Public rates of common Dutch charge cards, so prices match what you actually pay.
 * Source: the cards' own sites as summarised by ANWB, Keuze.nl and Selectra (checked December 2026).
 * Rates change: your own price per operator ("I pay a different price") always wins.
 */
object ChargeCards {
    class Card(
        val id: String,
        val name: String,
        val note: String,
        /** Fixed rates: own network (operator parties), other AC, fast DC. Null = the charger's published price. */
        private val ownParties: Set<String> = emptySet(),
        private val own: Pair<Double, Double>? = null,      // perKwh, start fee
        private val otherAc: Pair<Double, Double>? = null,
        private val fast: Pair<Double, Double>? = null,
        /** For cards that pass on the charger's price: multiplier (1.10 = 10% on top, 0.9 = 10% off). */
        private val factor: Double = 1.0,
    ) {
        fun price(party: String?, isFast: Boolean, published: Tariff?): Tariff? {
            val fixed = when {
                party != null && party in ownParties -> own
                isFast -> fast
                else -> otherAc
            }
            if (fixed != null) return Tariff(fixed.first, fixed.second, 0.0, card = name)
            if (published == null) return null
            if (factor == 1.0) return published
            return published.copy(perKwh = published.perKwh * factor, card = name)
        }
    }

    val ALL = listOf(
        Card("eneco", "Eneco", "€0.42/kWh at Eneco chargers · €0.54 + €0.39 start elsewhere · fast €0.80",
            ownParties = setOf("NL-ENE"), own = 0.42 to 0.0, otherAc = 0.54 to 0.39, fast = 0.80 to 0.39),
        Card("anwb", "ANWB", "The charger's own price, no markup"),
        Card("tap", "Tap Electric", "The charger's price + 10% (free plan)", factor = 1.10),
        Card("bonnet", "Bonnet", "10% off the charger's price (Light plan)", factor = 0.90),
        Card("mkb", "MKB Brandstof", "€0.57/kWh (fast €0.74) + €0.39 start, excl. VAT",
            otherAc = 0.57 * 1.21 to 0.39 * 1.21, fast = 0.74 * 1.21 to 0.39 * 1.21),
        Card("other", "Other / pay at the charger", "The charger's published price"),
    )

    fun byId(id: String?): Card? = ALL.firstOrNull { it.id == id && it.id != "other" && it.id != "anwb" }
}
