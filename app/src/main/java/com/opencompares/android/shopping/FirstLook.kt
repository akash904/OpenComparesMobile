package com.opencompares.android.shopping

import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.PageOffers
import com.opencompares.android.prices.Quantity
import kotlin.math.abs

/**
 * A first look at prices while the agent still checks: for each item, the cheapest listing on
 * each site whose name has every word of the item's name and whose pack is the size wanted
 * (with no size asked for, the pack most of the sites' listings come in).
 * Shown as soon as the searches are back, marked as not checked, and replaced by the agent's
 * card. Names and sizes alone can be wrong, so it never fills a cart.
 */
object FirstLook {

    /**
     * [earlier]: the checked prices shown before, if any. An item this run found nothing for yet
     * (often one it isn't searching at all, as when one item was added to the list) keeps its
     * picks from there, so the first look is for the whole list, not just the new item.
     */
    fun result(
        items: List<WantedItem>,
        pages: List<Pair<String, PageOffers>>,
        siteKeys: List<String>,
        earlier: BasketResult? = null
    ): BasketResult? {
        if (items.isEmpty()) return null
        val fresh = items.map { item ->
            val words = CartPlanner.words(item.name)
            // Only each search's top results, as the site ranks them: cheaper odd matches lower
            // down ("paneer phool seeds" for paneer) are what the agent's checking is for.
            val matches = siteKeys.associateWith { site ->
                pages.filter { it.first == site }.flatMap { it.second.offers.take(TOP_RESULTS) }
                    .filter { o -> o.inStock && words.isNotEmpty() && CartPlanner.words(o.name).containsAll(words) }
            }
            val want = Quantity.parse(item.want)
            // No size asked for: the usual pack, so a tiny one (115 ml of milk) or an odd listing
            // (125 g of dried apples for apples) isn't the "cheapest", and the sites show one size.
            val size = want ?: usualSize(matches.values.flatten())
            val slack = if (want != null) WANTED_SLACK else USUAL_SLACK
            val options = siteKeys.mapNotNull { site ->
                matches.getValue(site).filter { sizeFits(it, size, slack) }
                    .minByOrNull { it.price }
                    ?.let { ItemOption(site, it, item.count) }
            }.sortedBy { it.cost }
            // A pick many times dearer than another site's for the same pack is a wrong listing
            // (a reseller's ₹328 for a ₹15 packet of noodles), not a price worth showing.
            val cheapest = options.firstOrNull()?.cost
            ItemPlan(item, options.filter { cheapest == null || it.cost <= cheapest * OUTLIER_TIMES }, null)
        }
        // Nothing found this run is a first look only once something is.
        if (fresh.none { it.options.isNotEmpty() }) return null
        val plans = fresh.map { plan ->
            if (plan.options.isNotEmpty()) return@map plan
            // The same item as before: same name, size and count, so the checked picks still fit.
            val before = earlier?.items?.firstOrNull { it.item == plan.item }
            if (before == null || before.options.isEmpty()) plan else plan.copy(options = before.options.filter { it.providerKey in siteKeys })
        }
        return BasketResult(plans, siteKeys)
    }

    /** Listings from the top of each search page that can be the first look's pick. */
    const val TOP_RESULTS = 6

    /** A site's pick costing more than this many times the cheapest site's is left out. */
    const val OUTLIER_TIMES = 2.5

    /** How far a pack may be from the size asked for. */
    private const val WANTED_SLACK = 0.01

    /** How far a pack may be from the usual one, when no size was asked for: 450 g is 500 g, 1 kg isn't. */
    private const val USUAL_SLACK = 0.2

    /** The listing's pack is [size], within [slack]; any size when there is none. */
    private fun sizeFits(o: Offer, size: Quantity?, slack: Double): Boolean {
        if (size == null) return true
        val q = o.quantity ?: return false
        return q.unit == size.unit && abs(q.amount - size.amount) <= size.amount * slack
    }

    /**
     * The pack size most of [offers] come in, as the sites' top results for an item; with no
     * size more common than the rest, the middle one. Null when none says its size.
     */
    internal fun usualSize(offers: List<Offer>): Quantity? {
        val sizes = offers.mapNotNull { it.quantity }.filter { it.amount > 0 }
        if (sizes.isEmpty()) return null
        val unit = sizes.groupingBy { it.unit }.eachCount().maxBy { it.value }.key
        val amounts = sizes.filter { it.unit == unit }.map { it.amount }.sorted()
        val middle = amounts[(amounts.size - 1) / 2]
        // Packs within the slack of each other are one size; the most common wins, the one
        // nearest the middle when two are as common.
        val counts = amounts.distinct().map { a -> a to amounts.count { abs(it - a) <= a * USUAL_SLACK } }
        val most = counts.maxOf { it.second }
        if (most < 2) return Quantity(middle, unit)
        val amount = counts.filter { it.second == most }.minBy { abs(kotlin.math.ln(it.first / middle)) }.first
        return Quantity(amount, unit)
    }
}
