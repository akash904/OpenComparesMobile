package com.opencompares.android.shopping

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** One bill as a site showed it: what the items came to, and each kind of charge on top. */
data class FeeObservation(
    val providerKey: String,
    /** The items at the price paid for them. */
    val goods: Double,
    /** Each kind of charge on the bill, items and discounts left out. */
    val charges: Map<ChargeKind, Double>,
    val freeDeliveryAbove: Double?,
    val atMillis: Long
) {
    fun toJson(): JSONObject = JSONObject()
        .put("site", providerKey)
        .put("goods", goods)
        .put("charges", JSONObject().apply { charges.forEach { (k, v) -> put(k.name, v) } })
        .put("freeAbove", freeDeliveryAbove ?: JSONObject.NULL)
        .put("at", atMillis)

    companion object {
        /** The bill's charges by kind; null for a bill without an item total, whose charges can't be told apart. */
        fun of(providerKey: String, bill: Bill, atMillis: Long): FeeObservation? {
            val goods = bill.goods ?: return null
            val charges = bill.lines
                .filter { it.kind != ChargeKind.Items && it.kind != ChargeKind.Discount }
                .groupBy { it.kind }
                .mapValues { (_, lines) -> lines.sumOf { it.amount } }
            return FeeObservation(providerKey, goods, charges, bill.freeDeliveryAbove, atMillis)
        }

        fun parse(o: JSONObject): FeeObservation? = runCatching {
            val c = o.getJSONObject("charges")
            FeeObservation(
                providerKey = o.getString("site"),
                goods = o.getDouble("goods"),
                charges = c.keys().asSequence().mapNotNull { k ->
                    runCatching { ChargeKind.valueOf(k) }.getOrNull()?.let { it to c.getDouble(k) }
                }.toMap(),
                freeDeliveryAbove = if (o.isNull("freeAbove")) null else o.getDouble("freeAbove"),
                atMillis = o.getLong("at")
            )
        }.getOrNull()
    }
}

/** What a site would likely charge on top of an order of so much, from the bills it showed before. */
data class FeeEstimate(
    val providerKey: String,
    val goods: Double,
    val delivery: Double,
    /** Handling, platform, small-cart and other fees. */
    val other: Double,
    /** Free delivery from this much, when the site said so or bills showed where it starts. */
    val freeDeliveryAbove: Double?,
    /** False when a part had to be guessed: delivery for an amount no bill covered, or a surge fee that comes and goes. */
    val sure: Boolean,
    /** When the newest bill it comes from was read. */
    val fromMillis: Long
) {
    val charges: Double get() = delivery + other
    val total: Double get() = goods + charges

    /** How much more to buy for free delivery, when delivery is charged and where it stops is known. */
    val shortOfFreeDelivery: Double? get() = freeDeliveryAbove?.takeIf { delivery > 0.5 && goods < it }?.let { it - goods }
}

/**
 * The charges each site showed on the bills the app read, kept a few days (sites change their
 * fees by time and place), to tell before filling any cart what an order would cost there.
 */
class FeeBook(observations: List<FeeObservation> = emptyList()) {
    private val seen = observations.toMutableList()

    val all: List<FeeObservation> get() = seen.toList()

    /** Keeps [obs] as the newest of its site, up to [PER_SITE] each. */
    fun record(obs: FeeObservation) {
        // The same bill read twice in a row says nothing new.
        val last = seen.lastOrNull { it.providerKey == obs.providerKey }
        if (last != null && last.goods == obs.goods && last.charges == obs.charges && last.freeDeliveryAbove == obs.freeDeliveryAbove) {
            seen.remove(last)
        }
        seen += obs
        val mine = seen.filter { it.providerKey == obs.providerKey }
        if (mine.size > PER_SITE) seen.removeAll(mine.take(mine.size - PER_SITE).toSet())
    }

    fun knows(site: String, nowMillis: Long): Boolean = fresh(site, nowMillis).isNotEmpty()

    /** Newest first, no older than [MAX_AGE_MS]. */
    private fun fresh(site: String, nowMillis: Long): List<FeeObservation> =
        seen.filter { it.providerKey == site && nowMillis - it.atMillis <= MAX_AGE_MS }.sortedByDescending { it.atMillis }

    /** What [site] would likely charge on an order whose items come to [goods]; null if no recent bill of it is known. */
    fun estimate(site: String, goods: Double, nowMillis: Long): FeeEstimate? {
        val obs = fresh(site, nowMillis)
        val newest = obs.firstOrNull() ?: return null
        var sure = true
        val above = obs.firstNotNullOfOrNull { it.freeDeliveryAbove }
        val paidDelivery = obs.firstOrNull { (it.charges[ChargeKind.Delivery] ?: 0.0) > 0.5 }
        val fee = paidDelivery?.charges?.get(ChargeKind.Delivery)
        val delivery = when {
            above != null -> if (goods >= above) 0.0 else fee ?: 0.0.also { sure = false }
            else -> {
                // Where it starts being free, from the bills: free at or above the smallest free order,
                // charged at or below the biggest charged one; in between nobody knows.
                val freeFrom = obs.filter { (it.charges[ChargeKind.Delivery] ?: 0.0) <= 0.5 }.minOfOrNull { it.goods }
                val chargedUpTo = obs.filter { (it.charges[ChargeKind.Delivery] ?: 0.0) > 0.5 }.maxOfOrNull { it.goods }
                when {
                    freeFrom != null && goods >= freeFrom -> 0.0
                    chargedUpTo != null && goods <= chargedUpTo -> fee ?: 0.0
                    fee != null -> fee.also { sure = false }
                    else -> 0.0.also { sure = false }
                }
            }
        }
        // A small-cart fee applies below some amount: charged on bills up to so much, not on bigger ones.
        val smallFee = obs.firstOrNull { (it.charges[ChargeKind.SmallCart] ?: 0.0) > 0.5 }
        val small = when {
            smallFee == null -> 0.0
            goods <= smallFee.goods -> smallFee.charges.getValue(ChargeKind.SmallCart)
            obs.any { (it.charges[ChargeKind.SmallCart] ?: 0.0) <= 0.5 && it.goods <= goods } -> 0.0
            else -> smallFee.charges.getValue(ChargeKind.SmallCart).also { sure = false }
        }
        // Handling and platform fees stay put; a surge fee comes and goes.
        val steady = listOf(ChargeKind.Handling, ChargeKind.Platform, ChargeKind.Other).sumOf { newest.charges[it] ?: 0.0 }
        val surge = newest.charges[ChargeKind.Surge] ?: 0.0
        if (surge > 0.5) sure = false
        return FeeEstimate(site, goods, delivery, small + steady + surge, above, sure, newest.atMillis)
    }

    fun toJson(): JSONArray = JSONArray().apply { seen.forEach { put(it.toJson()) } }

    companion object {
        const val PER_SITE = 12
        /** Older bills say little about today's fees. */
        const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

        fun parse(json: JSONArray?): FeeBook =
            FeeBook((0 until (json?.length() ?: 0)).mapNotNull { json!!.optJSONObject(it)?.let(FeeObservation::parse) })
    }
}

/** Part of a way to buy the list: the items bought on one site, at their picks there, with that site's charges. */
data class PlanPart(val providerKey: String, val lines: List<Pair<WantedItem, ItemOption>>, val fees: FeeEstimate?) {
    val goods: Double get() = lines.sumOf { it.second.cost }
    val total: Double get() = goods + (fees?.charges ?: 0.0)
}

/** One way to buy the list, on one site or split, with each site's charges as far as they are known. */
data class BuyPlan(val parts: List<PlanPart>, val missing: List<WantedItem>) {
    val total: Double get() = parts.sumOf { it.total }
    val split: Boolean get() = parts.size > 1

    /** Every site's charges come from earlier bills. */
    val feesKnown: Boolean get() = parts.all { it.fees != null }
    val feesSure: Boolean get() = parts.all { it.fees?.sure == true }
}

object PlanCalculator {

    /**
     * Ways to buy [result]'s items, cheapest first with each site's charges ([fees], by site and
     * item total): every set of sites, each item from the one in the set where it costs least,
     * then moved between them while that lowers the total (one site may reach free delivery).
     * Plans that miss an item another plan gets come after the ones that don't.
     */
    fun plans(result: BasketResult, fees: (String, Double) -> FeeEstimate?): List<BuyPlan> {
        val sites = result.sites.filter { it.found.isNotEmpty() }.map { it.providerKey }
        val wanted = result.items.filter { it.options.isNotEmpty() }
        if (sites.isEmpty() || sites.size > MAX_SITES) return emptyList()
        val plans = (1 until (1 shl sites.size)).mapNotNull { mask ->
            val chosen = sites.filterIndexed { i, _ -> mask and (1 shl i) != 0 }
            val (got, missing) = wanted.partition { plan -> plan.options.any { it.providerKey in chosen } }
            if (got.isEmpty()) return@mapNotNull null
            val pick = got.associate { plan -> plan.item.id to plan.options.filter { it.providerKey in chosen }.minBy { it.cost } }.toMutableMap()
            fun build(): BuyPlan = BuyPlan(
                chosen.mapNotNull { site ->
                    val lines = got.mapNotNull { plan -> pick.getValue(plan.item.id).takeIf { it.providerKey == site }?.let { plan.item to it } }
                    if (lines.isEmpty()) null else PlanPart(site, lines, fees(site, lines.sumOf { it.second.cost }))
                },
                missing.map { it.item }
            )
            var best = build()
            // Moving an item to another chosen site can pay: free delivery there, fees gone here.
            var improved = true
            var rounds = 0
            while (improved && rounds++ < MAX_ROUNDS) {
                improved = false
                for (plan in got) for (option in plan.options.filter { it.providerKey in chosen }) {
                    val was = pick.getValue(plan.item.id)
                    if (option == was) continue
                    pick[plan.item.id] = option
                    val tried = build()
                    // A move that leaves a site with nothing is a smaller set's plan, worked out on its own.
                    if (tried.parts.size == chosen.size && tried.total < best.total - 0.5) {
                        best = tried
                        improved = true
                    } else {
                        pick[plan.item.id] = was
                    }
                }
            }
            // A set whose every site isn't used is the same plan as a smaller set.
            best.takeIf { it.parts.size == chosen.size }
        }
        return plans.sortedWith(compareBy<BuyPlan> { it.missing.size }.thenBy { it.total })
    }

    /**
     * Moves that bring [site]'s order up towards free delivery: items bought elsewhere in [plan]
     * that [site] also sells, with what each costs there. Cheapest first.
     */
    fun topUpMoves(site: String, plan: BuyPlan, result: BasketResult): List<Pair<WantedItem, ItemOption>> =
        plan.parts.filter { it.providerKey != site }.flatMap { it.lines }.mapNotNull { (item, _) ->
            result.items.firstOrNull { it.item.id == item.id }?.options?.firstOrNull { it.providerKey == site }?.let { item to it }
        }.sortedBy { it.second.cost }

    /** "Blinkit: atta, milk" for a plan's parts, with the site names given. */
    fun describe(plan: BuyPlan, siteName: (String) -> String): String =
        plan.parts.joinToString(" + ") { p -> siteName(p.providerKey) + " (" + p.lines.joinToString { it.first.name.lowercase(Locale.ROOT) } + ")" }

    private const val MAX_SITES = 6
    private const val MAX_ROUNDS = 4
}
