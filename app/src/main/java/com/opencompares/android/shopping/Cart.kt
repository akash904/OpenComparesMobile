package com.opencompares.android.shopping

import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.PageOffers
import org.json.JSONObject
import java.util.Locale

/** What a line on a site's bill is for. */
enum class ChargeKind { Items, Delivery, Handling, SmallCart, Platform, Surge, Discount, Other }

data class BillLine(val label: String, val amount: Double) {
    val kind: ChargeKind
        get() {
            val l = label.lowercase(Locale.ROOT)
            return when {
                amount < 0 || DISCOUNT_RE.containsMatchIn(l) -> ChargeKind.Discount
                ITEMS_RE.containsMatchIn(l) -> ChargeKind.Items
                "small cart" in l || "small order" in l || "low cart" in l || "minimum order" in l -> ChargeKind.SmallCart
                "delivery" in l -> ChargeKind.Delivery
                "handling" in l || "packaging" in l -> ChargeKind.Handling
                "platform" in l || "convenience" in l || "marketplace" in l -> ChargeKind.Platform
                "surge" in l || "rain" in l || "late night" in l || "peak" in l -> ChargeKind.Surge
                else -> ChargeKind.Other
            }
        }

    private companion object {
        // Flipkart's is "Price (1 item)" or "Selling Price", Amazon's "Items".
        val ITEMS_RE = Regex("""^(items?$|items? total|item total|sub ?total|mrp total|items? price|cart total|selling price|price \(\d+ items?\))""")
        val DISCOUNT_RE = Regex("""discount|saving|coupon|offer|cashback|promo""")
    }
}

/**
 * A cashback offer a cart page shows: money back after paying, often only when paying a certain
 * way. Never part of what the bill says to pay. [text] is the site's own words.
 */
data class Cashback(
    val text: String,
    /** Rupees back on this order, when the offer says; null for "₹30 back for every additional item". */
    val amount: Double?,
    /** The amount is a maximum ("up to ₹75"). */
    val upTo: Boolean,
    /** The cart already qualifies ("cashback unlocked", "will be credited"). */
    val unlocked: Boolean,
    /** How to pay to get it ("Amazon Pay Balance", "BHIM App"); null when it doesn't say. */
    val payWith: String?,
    /** The order it needs to come to ("on orders above ₹498", "on ₹500"), when it says. */
    val above: Double? = null
) {
    /**
     * Money that comes back however the shopper pays, on this cart as it is: unlocked, of a set
     * amount, and with no way to pay attached (Amazon Now's "credited to your Amazon Pay Wallet").
     */
    val certain: Boolean get() = unlocked && amount != null && !upTo && payWith == null

    companion object {
        private val AMOUNT = Regex("""(?:₹|rs\.?)\s?([\d,]+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
        /** Words before an amount that make it the order's threshold, not what comes back. */
        private val THRESHOLD_BEFORE = Regex("""(?:above|over|of at least|minimum(?: order)?(?: of)?|min\.?|orders?(?: of)?|\bon)\s*$""", RegexOption.IGNORE_CASE)
        private val PER_ITEM = Regex("""\b(?:every|each|per)\b|additional item|more items?""", RegexOption.IGNORE_CASE)
        private val UP_TO = Regex("""\bup ?to\b""", RegexOption.IGNORE_CASE)
        private val UNLOCKED = Regex("""unlocked|you(?:'ll| will)? get|earned|will be credited""", RegexOption.IGNORE_CASE)
        private val PAY_WITH = Regex("""(?:pay(?:ing)?\s+)?(?:with|using|via)\s+(.+?)\s*(?:[.!,:]|$)""", RegexOption.IGNORE_CASE)
        /** "with Prime" is who gets it, not how to pay. */
        private val NOT_A_WAY_TO_PAY = Regex("""^(?:prime|amazon prime|plus|pass|one)\b""", RegexOption.IGNORE_CASE)

        fun parse(text: String): Cashback {
            val clean = text.replace(Regex("\\s+"), " ").trim()
            val amounts = AMOUNT.findAll(clean).map { m ->
                val value = m.groupValues[1].replace(",", "").toDoubleOrNull()
                value to THRESHOLD_BEFORE.containsMatchIn(clean.substring(0, m.range.first))
            }.filter { it.first != null }.toList()
            val above = amounts.firstOrNull { it.second }?.first
            val amount = if (PER_ITEM.containsMatchIn(clean)) null else amounts.lastOrNull { !it.second }?.first
            val payWith = PAY_WITH.findAll(clean).lastOrNull()?.groupValues?.get(1)?.trim()
                ?.takeIf { it.length in 3..40 && it.first().isLetter() && !NOT_A_WAY_TO_PAY.containsMatchIn(it) }
            return Cashback(clean, amount, UP_TO.containsMatchIn(clean), UNLOCKED.containsMatchIn(clean), payWith, above)
        }
    }
}

/** A site's bill, as shown on its cart page, with its cashback offers apart from it. */
data class Bill(
    val lines: List<BillLine>,
    val toPay: Double,
    val freeDeliveryAbove: Double?,
    val cashback: List<Cashback> = emptyList()
) {
    val itemTotal: Double? get() = lines.firstOrNull { it.kind == ChargeKind.Items }?.amount

    /** Cashback this cart gets however the shopper pays (see [Cashback.certain]). */
    val certainCashback: Double get() = cashback.filter { it.certain }.sumOf { it.amount ?: 0.0 }

    /** What the order really costs: [toPay] less the cashback that comes back for sure. */
    val afterCashback: Double get() = toPay - certainCashback

    /** Everything that isn't the items: fees, minus discounts. */
    val charges: List<BillLine> get() = lines.filter { it.kind != ChargeKind.Items }

    /** Discounts on the bill (negative amounts), e.g. Flipkart's "Discount -₹28" off list prices. */
    val discounts: Double get() = lines.filter { it.kind == ChargeKind.Discount }.sumOf { it.amount }

    /**
     * What the order costs on top of the items at their selling price: delivery, handling and
     * other fees. Discounts lower the items' price; they are not taken off the charges.
     */
    val extra: Double? get() = itemTotal?.let { toPay - (it + discounts) }

    /** The items at the price paid for them: the item total less the bill's discounts. */
    val goods: Double? get() = itemTotal?.let { it + discounts }

    /** What this bill pays for delivery. */
    val deliveryFee: Double get() = lines.filter { it.kind == ChargeKind.Delivery }.sumOf { it.amount }

    /**
     * How much more to buy for free delivery: when this bill pays for delivery and says above
     * what amount it is free. Null otherwise.
     */
    val freeDeliveryGap: Double?
        get() {
            val above = freeDeliveryAbove ?: return null
            val paid = goods ?: return null
            if (deliveryFee < 0.5 || paid >= above) return null
            return above - paid
        }
}

object BillParser {
    fun parse(json: JSONObject): Bill? {
        if (!json.optBoolean("found")) return null
        val toPay = json.optDouble("toPay").takeIf { !it.isNaN() } ?: return null
        val rows = json.optJSONArray("rows")
        val lines = (0 until (rows?.length() ?: 0)).mapNotNull { i ->
            val o = rows!!.optJSONObject(i) ?: return@mapNotNull null
            val label = o.optString("label").trim().ifEmpty { return@mapNotNull null }
            val amount = o.optDouble("amount").takeIf { !it.isNaN() } ?: return@mapNotNull null
            BillLine(label, amount)
        }
        val offers = json.optJSONArray("cashback")
        val cashback = (0 until (offers?.length() ?: 0)).mapNotNull { i -> offers!!.optString(i).trim().ifEmpty { null }?.let(Cashback::parse) }
        return Bill(lines, toPay, json.optDouble("freeDeliveryAbove").takeIf { !it.isNaN() && it > 0 }, cashback)
    }
}

/** What cart_actions.js saw on a product card. */
data class CardState(
    val found: Boolean,
    val count: Int,
    val canAdd: Boolean,
    val canPlus: Boolean,
    val outOfStock: Boolean,
    /** A pack-size picker is open over the page (after "variant" or "confirm"). */
    val picker: Boolean = false,
    /** The card's buttons work; false while a site is still wiring them up, and nothing was pressed. */
    val live: Boolean = true,
    /** On a product page: the count on the site's cart icon, if it shows one. */
    val badge: Int? = null,
    /** On a product page whose Add to cart is a bare icon: how it is drawn, which changes once added. */
    val mark: Int? = null,
    /** Where the app must tap with a real finger, for a button a script can't press. */
    val tap: PageTap? = null,
    /** On an Amazon.in product page: only Amazon Now delivers it, into its own cart, so nothing is pressed. */
    val nowOnly: Boolean = false,
    /** The card has a − that lowers the count by one. */
    val canMinus: Boolean = false,
    /** The card has a Delete that takes out the whole line (Amazon). */
    val canDelete: Boolean = false,
    /** The least the seller sells, when the card says "Minimum quantity required: N". */
    val minQty: Int? = null
) {
    companion object {
        fun parse(json: JSONObject) = CardState(
            found = json.optBoolean("found"),
            live = json.optBoolean("live", true),
            count = json.optInt("count", 0),
            canAdd = json.optBoolean("canAdd"),
            canPlus = json.optBoolean("canPlus"),
            canMinus = json.optBoolean("canMinus"),
            canDelete = json.optBoolean("canDelete"),
            minQty = if (json.has("minQty") && !json.isNull("minQty")) json.optInt("minQty") else null,
            outOfStock = json.optBoolean("outOfStock"),
            picker = json.optBoolean("picker"),
            nowOnly = json.optBoolean("nowOnly"),
            badge = if (json.has("badge") && !json.isNull("badge")) json.optInt("badge") else null,
            mark = if (json.has("mark") && !json.isNull("mark")) json.optInt("mark") else null,
            tap = json.optJSONObject("tap")?.let { t ->
                PageTap(t.optDouble("x").toFloat(), t.optDouble("y").toFloat(), t.optDouble("width").toFloat(), t.optDouble("height").toFloat())
            }
        )
    }
}

/**
 * The cart page for products with these [links]. On Flipkart, products from Flipkart Minutes
 * (links with "marketplace=HYPERLOCAL") show up in search too, and go to the Minutes tab of the
 * cart: when all of them come from one marketplace other than [url]'s, that tab's page.
 */
fun cartTab(url: String, links: List<String?>): String {
    val own = MARKETPLACE_RE.find(url)?.groupValues?.get(1) ?: return url
    // One marketplace for all of them; a link without one, or two different ones, keep the page.
    val theirs = links.map { link -> link?.let { MARKETPLACE_RE.find(it)?.groupValues?.get(1) } }
        .distinct().singleOrNull() ?: return url
    return url.replace("marketplace=$own", "marketplace=$theirs")
}

private val MARKETPLACE_RE = Regex("[?&]marketplace=([A-Za-z_]+)")

/**
 * Listings a site's search mixes in from its quick-delivery store, which has its own cart and
 * its own site in the app: Flipkart's results start with Flipkart Minutes products. By site key.
 */
private val OTHER_STORE = mapOf("flipkart" to Regex("[?&]marketplace=HYPERLOCAL", RegexOption.IGNORE_CASE))

/** Sites whose desktop results mark every product card with an id (data-id), unlike their phone site. */
private val DESKTOP_ID_CARDS = setOf("flipkart")

/**
 * True when a pane in desktop view got the site's phone page anyway (Flipkart does now and then):
 * products, but none of the desktop page's marked cards. Its phone page reads worse: for fashion,
 * a brand's adverts first, all under one short name.
 */
fun isPhonePage(page: PageOffers): Boolean =
    page.providerKey in DESKTOP_ID_CARDS && page.offers.isNotEmpty() && page.idCards == 0

/** [page] without the listings of the site's other store (see [OTHER_STORE]); listings without a link stay. */
fun withoutOtherStore(page: PageOffers): PageOffers {
    val other = OTHER_STORE[page.providerKey] ?: return page
    val kept = page.offers.filter { o -> o.link?.let { !other.containsMatchIn(it) } ?: true }
    return if (kept.size == page.offers.size) page else page.copy(offers = kept, otherStore = page.offers.size - kept.size)
}

/**
 * [page] with the listings of a later read of it ([later]) that it doesn't have yet, after its
 * own. A long list (Flipkart's) drops cards scrolled far off, so each read sees only part of it.
 */
fun mergedPages(page: PageOffers, later: PageOffers): PageOffers {
    val known = page.offers.map { it.name to it.link }.toHashSet()
    val added = later.offers.filter { (it.name to it.link) !in known }
    if (added.isEmpty()) return page
    return page.copy(offers = page.offers + added, scannedPrices = maxOf(page.scannedPrices, later.scannedPrices), readAtMillis = later.readAtMillis)
}

/** A point on a page, in the page's own pixels, and the page's size in them. */
data class PageTap(val x: Float, val y: Float, val pageWidth: Float, val pageHeight: Float)

/** A cart page's lines as the cart script sees them: lines with a stepper, and items across them. */
data class CartLines(
    val lines: Int,
    val units: Int,
    /** The script pressed − (or said yes to a "remove?" prompt). */
    val pressed: Boolean
) {
    companion object {
        fun parse(json: JSONObject) = CartLines(
            lines = json.optInt("lines", 0),
            units = json.optInt("units", 0),
            pressed = json.optBoolean("pressed")
        )
    }
}

/** What emptying one site's cart did. */
data class EmptiedCart(
    val providerKey: String,
    val removed: Int,
    /** Items still in the cart afterwards. */
    val left: Int,
    val wasEmpty: Boolean = false,
    val problem: String? = null
) {
    fun describe(name: String): String = when {
        problem != null -> "$name: $problem"
        wasEmpty -> "$name: already empty."
        left == 0 -> "$name: emptied, took out ${items(removed)}."
        else -> "$name: took out ${items(removed)}, ${items(left)} still there. Open its cart to remove the rest."
    }

    private fun items(n: Int) = "$n item${if (n == 1) "" else "s"}"
}

/** One item the app tried to put in a site's cart. */
data class AddedItem(
    val item: WantedItem,
    val offer: Offer,
    val wanted: Int,
    /** How many were in the cart before the app added any. */
    val before: Int,
    /** How many are in the cart now. */
    val inCart: Int,
    /** Why it isn't all there, in words, or null. */
    val problem: String?,
    /** The shopper's own line in the cart ([offer]) is this item already, so nothing was added for it. */
    val yours: Boolean = false
) {
    val addedByApp: Int get() = (inCart - before).coerceAtLeast(0)
    val complete: Boolean get() = inCart >= wanted

    /**
     * This add, given that the cart page showed [have] units before the fill. A product page or
     * a search card that doesn't show the cart can count from 0; what the app added goes on
     * top of what was there.
     */
    fun withCartBefore(have: Int): AddedItem =
        if (have <= before) this else copy(before = have, inCart = have + addedByApp)

    companion object {
        /** A listing already in the cart, as many as wanted or more: nothing to add. */
        fun alreadyThere(item: WantedItem, offer: Offer, wanted: Int, have: Int) =
            AddedItem(item, offer, wanted, before = have, inCart = have, problem = null)

        /** The shopper's own [line] is this item already: it counts as bought here, as much as they put in. */
        fun yours(item: WantedItem, line: CartLine) =
            AddedItem(item, CartPlanner.offerOf(line), wanted = line.count, before = line.count, inCart = line.count, problem = null, yours = true)
    }
}

/** One site's cart after the app filled it, with its real bill. */
data class SiteCart(
    val providerKey: String,
    val items: List<AddedItem>,
    val bill: Bill?,
    /** Items already in the cart before the app added anything; they are in the bill too. */
    val itemsBefore: Int?,
    val problem: String?
) {
    val complete: Boolean get() = items.isNotEmpty() && items.all { it.complete } && problem == null

    /**
     * Items in the cart that aren't on the list, as far as the app can tell; they're in the
     * bill too. Units of the listed products that were already there don't count.
     */
    val otherItems: Int get() = itemsBefore?.let { (it - items.sumOf { i -> i.before }).coerceAtLeast(0) } ?: 0
}

/** Units of one listing that the app itself put in a site's cart during this chat. */
data class OwnedUnits(val providerKey: String, val itemId: Int, val offer: Offer, val units: Int)

object CartSync {
    /**
     * What to take back out of each site's cart so it holds only the new list: the app's own
     * units of items no longer on it, of a listing it no longer picks, or beyond the packs now
     * needed. Returns, per site, each listing with how many to take out.
     */
    fun removals(owned: List<OwnedUnits>, result: BasketResult): Map<String, List<Pair<Offer, Int>>> =
        owned.mapNotNull { o ->
            val option = result.items.firstOrNull { it.item.id == o.itemId }?.options?.firstOrNull { it.providerKey == o.providerKey }
            val extra = when {
                option == null || option.offer.name != o.offer.name -> o.units
                else -> o.units - option.packs
            }
            if (extra > 0) o to extra else null
        }.groupBy({ it.first.providerKey }, { it.first.offer to it.second })

    /** The ledger after a fill: each listing's units the app added go on top of what it had. */
    fun afterFill(owned: List<OwnedUnits>, carts: List<SiteCart>): List<OwnedUnits> {
        val next = owned.toMutableList()
        for (cart in carts) for (a in cart.items) {
            if (a.addedByApp <= 0) continue
            val i = next.indexOfFirst { it.providerKey == cart.providerKey && it.itemId == a.item.id && it.offer.name == a.offer.name }
            if (i >= 0) next[i] = next[i].copy(units = next[i].units + a.addedByApp)
            else next += OwnedUnits(cart.providerKey, a.item.id, a.offer, a.addedByApp)
        }
        return next
    }

    /** The ledger after [removed] units of a listing came out of a site's cart. */
    fun afterRemoval(owned: List<OwnedUnits>, site: String, offerName: String, removed: Int): List<OwnedUnits> =
        owned.mapNotNull { o ->
            if (o.providerKey != site || o.offer.name != offerName) o
            else o.copy(units = o.units - removed).takeIf { it.units > 0 }
        }
}

/** One item of an order, and the listing bought for it. */
data class OrderLine(val item: WantedItem, val option: ItemOption)

/**
 * Part of an order on one site: the items bought there, that site's charges, and the cashback
 * that comes back for sure on that much (Amazon Now's ₹50 on orders above ₹498).
 */
data class OrderPart(val providerKey: String, val lines: List<OrderLine>, val charges: Double, val cashback: Double = 0.0) {
    val items: Double get() = lines.sumOf { it.option.cost }
    val total: Double get() = items + charges - cashback
}

/** One way to buy the list: all on one site, or split across sites, each paying its own charges. */
data class OrderPlan(val parts: List<OrderPart>) {
    val total: Double get() = parts.sumOf { it.total }
    val split: Boolean get() = parts.size > 1
}

/** How the filled carts compare, all charges included. */
class CartComparison(val carts: List<SiteCart>, val result: BasketResult) {

    /** Sites whose cart holds every item the site had, with a bill read. */
    val billed: List<SiteCart> = carts.filter { it.bill != null }

    /** Billed carts that also hold items not on the list, so their bills aren't comparable. */
    val mixed: List<SiteCart> = billed.filter { it.otherItems > 0 }

    /**
     * Carts that hold the whole list (as far as it was found) and nothing else, so their bills
     * compare: cheapest first by what the order really costs, cashback that comes back for sure
     * (Amazon Now's on orders above ₹498) taken off.
     */
    val comparable: List<SiteCart> = billed
        .filter { it.complete && it.otherItems == 0 && it.items.size == result.items.count { plan -> plan.options.isNotEmpty() } }
        .sortedBy { it.bill!!.afterCashback }

    /** The cheapest bill among the comparable carts. */
    val best: SiteCart? = comparable.firstOrNull()

    /** The next cheapest comparable cart, to say how much [best] saves. */
    val runnerUp: SiteCart? = comparable.getOrNull(1)

    /**
     * A cart whose items cost less than [best]'s, but whose charges make the bill dearer: why
     * the cheapest items aren't the cheapest order. The one with the cheapest items, if any.
     */
    val cheaperItems: SiteCart? = best?.bill?.goods?.let { bestGoods ->
        comparable.filter { (it.bill!!.goods ?: return@filter false) < bestGoods - 0.5 }.minByOrNull { it.bill!!.goods!! }
    }

    /**
     * Each site's charges as its cart showed them. A cart holding other items too still shows
     * the site's fees, so it counts here, though its bill doesn't compare.
     */
    private val charges: Map<String, Double> = billed
        .mapNotNull { cart -> cart.bill!!.extra?.let { cart.providerKey to it.coerceAtLeast(0.0) } }
        .toMap()

    /**
     * Each site's cashback that comes back for sure, as its cart showed it, with the order it
     * needs: the offer's own threshold, or else the cart's item total (it was seen on that much).
     */
    private val cashbackRules: Map<String, List<Pair<Double, Double>>> = billed.associate { cart ->
        val bill = cart.bill!!
        cart.providerKey to bill.cashback.filter { it.certain }.map { c -> (c.above ?: bill.goods ?: bill.toPay) to c.amount!! }
    }

    /** The cashback [site] gives for sure on an order whose items come to [items]. */
    private fun cashbackOn(site: String, items: Double): Double =
        cashbackRules[site].orEmpty().sumOf { (above, amount) -> if (items >= above - 0.5) amount else 0.0 }

    /**
     * A cart holding other items too, whose bill can't compare, but where the list alone would
     * cost less than [best]: its items at their prices plus its charges, less its cashback. With that estimate.
     */
    val mixedCheaper: Pair<SiteCart, Double>? = mixed
        .filter { it.complete && it.items.size == result.items.count { plan -> plan.options.isNotEmpty() } }
        .mapNotNull { cart ->
            charges[cart.providerKey]?.let {
                val items = cart.items.sumOf { a -> a.offer.price * a.wanted }
                cart to items + it - cashbackOn(cart.providerKey, items)
            }
        }
        .filter { (_, estimate) -> best?.bill?.afterCashback?.let { estimate < it - 0.5 } ?: true }
        .minByOrNull { it.second }

    /** Every way to buy what the carts hold, cheapest first, with one or more sites. */
    private val plans: List<OrderPlan> = run {
        val sites = charges.keys.toList()
        // Each item, on the sites whose cart took all of it, cheapest first.
        val supply = result.items.map { plan ->
            plan.options.filter { o ->
                o.providerKey in charges && carts.any { c -> c.providerKey == o.providerKey && c.items.any { it.item == plan.item && it.complete } }
            }.map { OrderLine(plan.item, it) }
        }.filter { it.isNotEmpty() }
        if (supply.isEmpty() || sites.size > MAX_PLAN_SITES) return@run emptyList()
        (1 until (1 shl sites.size)).mapNotNull { mask ->
            val chosen = sites.filterIndexed { i, _ -> mask and (1 shl i) != 0 }.toSet()
            val picks = supply.map { lines -> lines.firstOrNull { it.option.providerKey in chosen } ?: return@mapNotNull null }
            val bySite = picks.groupBy { it.option.providerKey }
            // A site with nothing to buy is just another plan with extra charges.
            if (bySite.size < chosen.size) return@mapNotNull null
            OrderPlan(sites.filter { it in chosen }.map { site ->
                val lines = bySite.getValue(site)
                OrderPart(site, lines, charges.getValue(site), cashbackOn(site, lines.sumOf { it.option.cost }))
            })
        }.sortedBy { it.total }
    }

    /** The cheapest way to buy it all on one site, with that site's charges. */
    private val single: OrderPlan? = plans.firstOrNull { !it.split }

    /**
     * The cheapest way to buy what the carts hold, all charges included: one site, or the list
     * split across sites when that saves at least [SPLIT_MIN_SAVING] (or no one site has it all).
     * A split's charges are each site's as seen on its full cart; a smaller order can pay more.
     */
    val plan: OrderPlan? = plans.firstOrNull()?.let { cheapest ->
        if (cheapest.split && single != null && single.total - cheapest.total < SPLIT_MIN_SAVING) single else cheapest
    }

    /** What [plan] saves over buying everything on one site, when it splits the order; null otherwise. */
    val splitSaving: Double? = plan?.takeIf { it.split }?.let { p -> single?.let { it.total - p.total } }

    /** True when the order could be split, but that costs more once each site's charges are added. */
    val splitNotWorthIt: Boolean = plan?.split == false && plans.any { it.split }

    /** Items on the list that no cart took, so [plan] leaves them out. */
    val notInPlan: List<WantedItem> = plan?.let { p ->
        val inPlan = p.parts.flatMap { part -> part.lines.map { it.item } }.toSet()
        result.items.filter { it.options.isNotEmpty() && it.item !in inPlan }.map { it.item }
    }.orEmpty()

    /**
     * What to take out of each cart so it holds only its part of [plan]: the units the app
     * added of items bought on another site. Carts outside the plan lose all they were given.
     */
    fun removalsForPlan(): Map<String, List<Pair<Offer, Int>>> {
        val p = plan ?: return emptyMap()
        return carts.associate { cart ->
            val keep = p.parts.firstOrNull { it.providerKey == cart.providerKey }?.lines?.map { it.item }.orEmpty()
            cart.providerKey to cart.items.filter { it.addedByApp > 0 && it.item !in keep }.map { it.offer to it.addedByApp }
        }.filterValues { it.isNotEmpty() }
    }

    private companion object {
        /** A split has to save this much to be worth placing two orders. */
        const val SPLIT_MIN_SAVING = 20.0
        /** Sites tried together; 2^6 ways to split is still nothing. */
        const val MAX_PLAN_SITES = 6
    }
}
