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
    val atMillis: Long,
    /** Cashback the bill gave for sure (Amazon Now's ₹50), and the order it needs; null when none. */
    val cashback: Double? = null,
    val cashbackAbove: Double? = null
) {
    fun toJson(): JSONObject = JSONObject()
        .put("site", providerKey)
        .put("goods", goods)
        .put("charges", JSONObject().apply { charges.forEach { (k, v) -> put(k.name, v) } })
        .put("freeAbove", freeDeliveryAbove ?: JSONObject.NULL)
        .put("at", atMillis)
        .put("cashback", cashback ?: JSONObject.NULL)
        .put("cashbackAbove", cashbackAbove ?: JSONObject.NULL)

    companion object {
        /** The bill's charges by kind; null for a bill without an item total, whose charges can't be told apart. */
        fun of(providerKey: String, bill: Bill, atMillis: Long): FeeObservation? {
            val goods = bill.goods ?: return null
            val charges = bill.lines
                .filter { it.kind != ChargeKind.Items && it.kind != ChargeKind.Discount }
                .groupBy { it.kind }
                .mapValues { (_, lines) -> lines.sumOf { it.amount } }
            val sure = bill.cashback.filter { it.certain }
            return FeeObservation(
                providerKey, goods, charges, bill.freeDeliveryAbove, atMillis,
                cashback = sure.sumOf { it.amount!! }.takeIf { it >= 0.5 },
                // Seen on this order; the offer's own threshold when it says one.
                cashbackAbove = if (sure.isEmpty()) null else sure.maxOf { it.above ?: goods }
            )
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
                atMillis = o.getLong("at"),
                cashback = o.optDouble("cashback").takeIf { !it.isNaN() },
                cashbackAbove = o.optDouble("cashbackAbove").takeIf { !it.isNaN() }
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
    /**
     * False when a part had to be guessed: delivery for an amount no bill covered, a surge fee
     * that comes and goes, or a bill too old to go by ([fresh] false).
     */
    val sure: Boolean,
    /** When the bill it goes by was read. */
    val fromMillis: Long,
    /** That bill was read within the last [FeeBook.FRESH_MS]: fees change by the hour. */
    val fresh: Boolean = true,
    /** Cashback that comes back for sure on this order (it reaches [cashbackAbove]). */
    val cashback: Double = 0.0,
    /** The order a bill gave sure cashback on, and how much: Amazon Now's ₹50 above ₹498. */
    val cashbackAbove: Double? = null,
    val cashbackOffered: Double? = null
) {
    val charges: Double get() = delivery + other
    /** What the order really costs, cashback that comes back for sure taken off. */
    val total: Double get() = goods + charges - cashback

    /** How much more to buy for the cashback, when this order is short of it. */
    val shortOfCashback: Double? get() = cashbackAbove?.takeIf { cashback < 0.5 && goods < it }?.let { it - goods }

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

    /** When [site]'s newest bill was read, or null if none in the last days. */
    fun lastReadAt(site: String, nowMillis: Long): Long? = fresh(site, nowMillis).firstOrNull()?.atMillis

    /**
     * The bill to go by for fees that change by the hour: the newest if it is from the last hour,
     * else the newest read at about this time of day on an earlier day, else the newest.
     */
    private fun basis(obs: List<FeeObservation>, nowMillis: Long): FeeObservation? {
        val newest = obs.firstOrNull() ?: return null
        if (nowMillis - newest.atMillis <= FRESH_MS) return newest
        val hourNow = hourOfDay(nowMillis)
        return obs.firstOrNull { o ->
            val d = Math.floorMod(hourOfDay(o.atMillis) - hourNow, 24)
            d <= SAME_TIME_HOURS || d >= 24 - SAME_TIME_HOURS
        } ?: newest
    }

    /** What [site] would likely charge on an order whose items come to [goods]; null if no recent bill of it is known. */
    fun estimate(site: String, goods: Double, nowMillis: Long): FeeEstimate? {
        val obs = fresh(site, nowMillis)
        val newest = basis(obs, nowMillis) ?: return null
        val isFresh = nowMillis - newest.atMillis <= FRESH_MS
        var sure = isFresh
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
        // Cashback a bill gave for sure, on an order at least so big: the newest such bill's.
        val back = obs.firstOrNull { it.cashback != null && it.cashbackAbove != null }
        val cashback = if (back != null && goods >= back.cashbackAbove!! - 0.5) back.cashback!! else 0.0
        return FeeEstimate(
            site, goods, delivery, small + steady + surge, above, sure, newest.atMillis, isFresh,
            cashback = cashback, cashbackAbove = back?.cashbackAbove, cashbackOffered = back?.cashback
        )
    }

    fun toJson(): JSONArray = JSONArray().apply { seen.forEach { put(it.toJson()) } }

    companion object {
        const val PER_SITE = 12
        /** Older bills say little about today's fees. */
        const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
        /** Fees change by the hour (rain, late night, busy times): a bill this recent is today's. */
        const val FRESH_MS = 60L * 60 * 1000
        /** An older bill read within this many hours of the time of day now goes by better than a newer one. */
        private const val SAME_TIME_HOURS = 1

        private fun hourOfDay(millis: Long): Int =
            java.util.Calendar.getInstance().apply { timeInMillis = millis }.get(java.util.Calendar.HOUR_OF_DAY)

        fun parse(json: JSONArray?): FeeBook =
            FeeBook((0 until (json?.length() ?: 0)).mapNotNull { json!!.optJSONObject(it)?.let(FeeObservation::parse) })
    }
}

/** Part of a way to buy the list: the items bought on one site, at their picks there, with that site's charges. */
data class PlanPart(val providerKey: String, val lines: List<Pair<WantedItem, ItemOption>>, val fees: FeeEstimate?) {
    val goods: Double get() = lines.sumOf { it.second.cost }
    val total: Double get() = goods + (fees?.charges ?: 0.0) - (fees?.cashback ?: 0.0)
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

    /**
     * A site to recommend instead of [result]'s recommended one, once charges are counted: it
     * has everything, comes to more than [MIN_SWITCH_SAVING] less than the recommended site with
     * both sites' charges from recent bills, and its picks are no less confirmed. Returns that
     * site's plan and the recommended site's; null when the recommendation stands, is to split,
     * or either site's charges aren't known. [plans] are [plans] for [result]; [avoid] are sites
     * never switched to, such as ones that asked the shopper to log in. Of sites that come to
     * the same, the one whose charges come from the newest bill.
     */
    fun cheaperThanRecommended(result: BasketResult, plans: List<BuyPlan>, avoid: Set<String> = emptySet()): Pair<BuyPlan, BuyPlan>? {
        val recommended = result.recommended?.providerKey ?: return null
        val whole = plans.filter { !it.split && it.missing.isEmpty() && it.feesKnown }
        val current = whole.firstOrNull { it.parts.single().providerKey == recommended } ?: return null
        // Items whose pick on a site still has something the shopper needs unconfirmed.
        fun unsure(site: String) = result.items.count { plan -> plan.options.any { it.providerKey == site && !it.unconfirmed.isNullOrBlank() } }
        val limit = unsure(recommended)
        val candidates = whole.filter { p ->
            val site = p.parts.single().providerKey
            p !== current && site !in avoid && unsure(site) <= limit
        }
        val lowest = candidates.minOfOrNull { it.total } ?: return null
        val better = candidates.filter { it.total < lowest + 0.5 }.maxBy { it.parts.single().fees?.fromMillis ?: 0L }
        return if (better.total < current.total - MIN_SWITCH_SAVING) better to current else null
    }

    /** Below this, a site cheaper with charges isn't worth leading the card with instead of the agent's pick. */
    const val MIN_SWITCH_SAVING = 2.0

    private const val MAX_SITES = 6
    private const val MAX_ROUNDS = 4
}
