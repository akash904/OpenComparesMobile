package com.opencompares.android.shopping

import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.PageOffers
import com.opencompares.android.prices.Quantity
import kotlin.math.abs

/**
 * A first look at prices while the agent still checks: for each item, the cheapest listing on
 * each site whose name has every word of the item's name and whose pack is the size wanted.
 * Shown as soon as the searches are back, marked as not checked, and replaced by the agent's
 * card. Names and sizes alone can be wrong, so it never fills a cart.
 */
object FirstLook {

    fun result(items: List<WantedItem>, pages: List<Pair<String, PageOffers>>, siteKeys: List<String>): BasketResult? {
        if (items.isEmpty()) return null
        val plans = items.map { item ->
            val words = CartPlanner.words(item.name)
            val want = Quantity.parse(item.want)
            val options = siteKeys.mapNotNull { site ->
                // Only each search's top results, as the site ranks them: cheaper odd matches lower
                // down ("paneer phool seeds" for paneer) are what the agent's checking is for.
                pages.filter { it.first == site }.flatMap { it.second.offers.take(TOP_RESULTS) }
                    .filter { o -> o.inStock && words.isNotEmpty() && CartPlanner.words(o.name).containsAll(words) && sizeFits(o, want) }
                    .minByOrNull { it.price }
                    ?.let { ItemOption(site, it, item.count) }
            }.sortedBy { it.cost }
            // A pick many times dearer than another site's for the same pack is a wrong listing
            // (a reseller's ₹328 for a ₹15 packet of noodles), not a price worth showing.
            val cheapest = options.firstOrNull()?.cost
            ItemPlan(item, options.filter { cheapest == null || it.cost <= cheapest * OUTLIER_TIMES }, null)
        }
        if (plans.none { it.options.isNotEmpty() }) return null
        return BasketResult(plans, siteKeys)
    }

    /** Listings from the top of each search page that can be the first look's pick. */
    const val TOP_RESULTS = 6

    /** A site's pick costing more than this many times the cheapest site's is left out. */
    const val OUTLIER_TIMES = 2.5

    /** The listing's pack is the size wanted, within 1%; any size when none was asked for. */
    private fun sizeFits(o: Offer, want: Quantity?): Boolean {
        if (want == null) return true
        val q = o.quantity ?: return false
        return q.unit == want.unit && abs(q.amount - want.amount) <= want.amount * 0.01
    }
}
