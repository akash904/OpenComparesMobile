package com.opencompares.android.agent

import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.PageOffers
import com.opencompares.android.prices.formatRupees
import com.opencompares.android.shopping.BasketResult
import com.opencompares.android.shopping.ItemOption
import com.opencompares.android.shopping.ItemPlan
import com.opencompares.android.shopping.WantedItem
import com.opencompares.android.shopping.packsFor
import org.json.JSONArray
import org.json.JSONObject

/** A listing the agent was shown, under the short id it refers to it by. */
data class Listing(val id: String, val site: String, val offer: Offer, val query: String)

/**
 * Every listing the agent has seen in this chat, by id ("L1", "L2", …). An id always means the
 * same listing, so the agent can name it later ("which of L4 and L9 is better?"), and only ids
 * the app gave out count: the agent can't make one up.
 */
class ListingBook {
    private val byId = LinkedHashMap<String, Listing>()
    private val byKey = HashMap<String, String>()

    /** The id for this listing, the same one as before if the agent has seen it already. */
    fun idFor(site: String, offer: Offer, query: String): String {
        val key = "$site|${offer.name.lowercase()}|${offer.price}"
        byKey[key]?.let { return it }
        val id = "L${byId.size + 1}"
        byId[id] = Listing(id, site, offer, query)
        byKey[key] = id
        return id
    }

    operator fun get(id: String): Listing? = byId[id.trim().uppercase()]

    fun clear() {
        byId.clear()
        byKey.clear()
    }
}

/** The shopping agent's instructions and tools, and how its tool results are written and read. */
object ShoppingAgent {

    /** Listings per search sent to the agent: what a site shows on its first page or two. */
    const val MAX_LISTINGS = 40

    val INSTRUCTIONS = """
        You are the shopping agent inside Open Compares, an Android app for shoppers in India. The app has the
        shopper's shopping sites open in its own panes, logged in with their accounts. You use tools to search those
        sites, read listings and product pages, and show the shopper the best choices. The shopper orders on the site
        themselves; you never order or pay.

        How to work:
        - Work out what the shopper wants, item by item, including anything they ruled out. Read their words exactly:
          "not mini or broken mogra" rules out Mini Mogra and broken-grain rice only; plain Mogra, Mahak Mogra and
          full-grain basmati all stay in. Don't rule out more than they did.
        - Search each site that is on with search_site, using a few words a shopper would type ("basmati rice",
          "thermos flask jug"). If the listings miss what was asked, search again with other words.
        - Read every listing returned, not just the first few, and judge each against what was asked: kind of
          product, brand, variant, size or capacity, shape, material, and anything ruled out. Use each listing's
          info (ratings, number of reviews, badges, delivery) as well. On Amazon.in, a listing delivered "within N
          mins" is Amazon Now, which this app can't put in the Amazon.in cart: prefer another.
        - When names don't settle something that matters (shape, capacity, material, broken or whole grain), or the
          shopper asks which is best, open the likeliest few with product_details and read them: at most about 6
          product pages per item. After searching a site again with other words, read the likeliest of those new
          listings too before judging that site.
        - Then call show_results with the whole list: for each item, the best listing on each site (one per site at
          most) with a short reason. When a site has the right kind of product but you couldn't confirm a detail
          the shopper asked for (a grip sole, a shape, a material), still pick its closest one and say in the reason
          what isn't confirmed, so they can compare; leave a site out only when nothing there is the kind of product
          asked for, or it plainly breaks what they ruled out; then alternatives, other listings that also fit well,
          each with a reason (a bigger pack, a cheaper brand, better rated): up to 2 from each site, 4 in all, best
          first. Give every site that has more of the right kind of product at least one, rather than filling the
          list from one site; as with picks, one whose key detail you couldn't confirm may go in, saying so in its
          reason. An alternative may be on the same site as a pick. Then a note on how they compare. Never list a
          listing that plainly doesn't fit or breaks what they ruled out.
        - After show_results, reply in 2 to 4 short sentences: what you picked and why, the close alternatives, and
          anything to check. Plain text, no markdown. Refer to products by name, not by id.
        - Prices and facts come only from tool results. Never invent listings, ids or prices.
        - If a request could mean very different things ("christmas stuff"), ask one short question instead.
        - Each message starts with "App state now": the list, the prices card in use (item prices before charges)
          and, once carts were filled, each site's real bill as its cart page showed it. It is what the shopper sees
          now. Answer questions about totals, fees, which site is cheaper and what is in the carts from it, using
          its numbers; don't add prices up yourself when it has the total. "Happened in the app since your last
          reply" says what the shopper did with buttons meanwhile, such as filling or emptying carts.
        - Only bills marked comparable compare. When a bill that looks cheaper isn't comparable, say why, from
          why_not_comparable and the lines (an item didn't go in and what the site said; other items were already
          in that cart), and what would fix it: logging in on that site, emptying that cart first, then filling
          again. Never call a site cheapest on a bill that isn't comparable.
        - When carts.for_current_list is true the carts are filled for this list already: don't ask to fill them
          again unless the list or the picks changed since, or the shopper asks.
        - Use fill_carts when they ask to add to cart, fill carts, or see real totals or delivery fees. The app asks
          the shopper which sites and waits for them, then returns each site's bill; answer from those bills. Use
          open_cart when they want to order or see a cart, and set_sites when they ask to use, add or drop sites.
        - For questions about products already shown (which is best, is it jug shaped), answer from what you read,
          opening product pages if needed. Call show_results again only if the choice changes.
    """.trimIndent()

    private fun schema(vararg props: Pair<String, JSONObject>, required: List<String> = props.map { it.first }) =
        JSONObject()
            .put("type", "object")
            .put("properties", JSONObject().apply { props.forEach { (k, v) -> put(k, v) } })
            .put("required", JSONArray(required))
            .put("additionalProperties", false)

    private fun string(description: String) = JSONObject().put("type", "string").put("description", description)

    private fun strings(description: String) =
        JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("description", description)

    val searchSiteParams = schema(
        "site" to string("The site's name, as in the list of sites that are on"),
        "query" to string("What to type into the site's search box")
    )

    val productDetailsParams = schema("id" to string("A listing id from search_site, like L12"))

    val showResultsParams: JSONObject = run {
        val pick = schema(
            "id" to string("The listing id"),
            "reason" to string("Why this one, in a few words")
        )
        val item = schema(
            "name" to string("What the shopper wants, in a few words, with brand only if they named or chose one"),
            "search" to string("The words searched for it"),
            "want" to JSONObject().put("type", JSONArray().put("string").put("null")).put("description", "Size of one unit, like 1 kg or 500 ml, or null"),
            "count" to JSONObject().put("type", "integer").put("description", "How many of those units, usually 1"),
            "picks" to JSONObject().put("type", "array").put("items", pick).put("description", "The best listing on each site, at most one per site"),
            "alternatives" to JSONObject().put("type", "array").put("items", pick)
                .put("description", "Other listings that also fit well, best first: up to 2 from each site and 4 in all, every site with good ones included; not the picks"),
            "note" to string("How the picks compare, or what to check; may be empty")
        )
        schema("items" to JSONObject().put("type", "array").put("items", item))
    }

    val openCartParams = schema("site" to string("The site's name"))

    val setSitesParams = schema(
        "on" to strings("Sites to turn on"),
        "off" to strings("Sites to turn off")
    )

    val noParams: JSONObject = schema()

    /** A search's listings as the agent reads them: one line each, under ids from [book]. */
    fun listings(siteName: String, query: String, page: PageOffers?, site: String, book: ListingBook): String {
        val out = JSONObject().put("site", siteName).put("query", query)
        when {
            page == null -> out.put("status", "The page didn't load.")
            page.needsLogin -> out.put("status", "$siteName shows a login page instead of results. The shopper needs to log in there.")
            page.needsLocation -> out.put("status", "$siteName wants a delivery address before it shows results.")
            page.offers.isEmpty() -> out.put("status", "No products found.")
            else -> {
                out.put("status", "ok")
                out.put("format", "id | name | pack size | price | MRP | price per unit | info")
                out.put("listings", JSONArray().apply {
                    page.offers.take(MAX_LISTINGS).forEach { o -> put(line(book.idFor(site, o, query), o)) }
                })
            }
        }
        return out.toString()
    }

    fun line(id: String, o: Offer): String = listOf(
        id,
        o.name.replace('|', '/'),
        o.quantity?.toString() ?: o.quantityText ?: "-",
        formatRupees(o.price),
        o.mrp?.let { formatRupees(it) } ?: "-",
        o.unitPrice?.toString() ?: "-",
        listOfNotNull(o.info, "out of stock".takeIf { !o.inStock }).joinToString(" · ").ifEmpty { "-" }
    ).joinToString(" | ")

    /** One item of show_results: what is wanted, its picks by site, other good choices, and the note to show. */
    data class Chosen(
        val item: WantedItem,
        val picks: List<Pair<Listing, String>>,
        val note: String?,
        val alternatives: List<Pair<Listing, String>> = emptyList()
    )

    /** Alternatives shown per item at most, and from any one site. */
    const val MAX_ALTERNATIVES = 4
    const val MAX_ALTERNATIVES_PER_SITE = 2

    /**
     * Reads show_results. Unknown ids are dropped, as is a second pick on the same site; items
     * get ids from [nextId] on, or keep the id of the same item on the [current] list.
     */
    fun parseResults(args: JSONObject, book: ListingBook, current: List<WantedItem>, nextId: Int): Pair<List<Chosen>, Int> {
        var next = nextId
        val items = args.optJSONArray("items") ?: JSONArray()
        val chosen = (0 until items.length()).mapNotNull { i ->
            val o = items.optJSONObject(i) ?: return@mapNotNull null
            val name = o.optString("name").trim().take(80).ifEmpty { return@mapNotNull null }
            val search = o.optString("search").trim().take(80).ifEmpty { name }
            val want = if (o.isNull("want")) null else o.optString("want").trim().ifEmpty { null }?.take(20)
            val count = o.optInt("count", 1).coerceIn(1, 20)
            val id = current.firstOrNull { it.name.equals(name, ignoreCase = true) }?.id ?: next++
            val picks = mutableListOf<Pair<Listing, String>>()
            val list = o.optJSONArray("picks") ?: JSONArray()
            for (j in 0 until list.length()) {
                val p = list.optJSONObject(j) ?: continue
                val listing = book[p.optString("id")] ?: continue
                if (picks.any { it.first.site == listing.site }) continue
                picks += listing to p.optString("reason").trim().take(120)
            }
            // Other good choices: real ids only, never a pick again, no repeats.
            val alternatives = mutableListOf<Pair<Listing, String>>()
            val others = o.optJSONArray("alternatives") ?: JSONArray()
            for (j in 0 until others.length()) {
                if (alternatives.size >= MAX_ALTERNATIVES) break
                val p = others.optJSONObject(j) ?: continue
                val listing = book[p.optString("id")] ?: continue
                if (picks.any { it.first.id == listing.id } || alternatives.any { it.first.id == listing.id }) continue
                // So one site can't fill the shortlist.
                if (alternatives.count { it.first.site == listing.site } >= MAX_ALTERNATIVES_PER_SITE) continue
                alternatives += listing to p.optString("reason").trim().take(120)
            }
            Chosen(WantedItem(name, search, want, count, id), picks, o.optString("note").trim().take(300).ifEmpty { null }, alternatives)
        }
        return chosen to next
    }

    /** The picks as the app's usual results: each item's options by site, cheapest first. */
    fun result(chosen: List<Chosen>, siteKeys: List<String>, siteName: (String) -> String): BasketResult {
        fun option(item: WantedItem, listing: Listing, reason: String): ItemOption {
            val (packs, more) = packsFor(item, listing.offer)
            return ItemOption(listing.site, listing.offer, packs, more, reason.ifEmpty { null })
        }
        val plans = chosen.map { c ->
            val options = c.picks.map { (listing, reason) -> option(c.item, listing, reason) }.sortedBy { it.cost }
            val alternatives = c.alternatives.map { (listing, reason) -> option(c.item, listing, reason) }
            ItemPlan(c.item, options, c.note, alternatives = alternatives)
        }
        val used = siteKeys.filter { site -> plans.any { p -> p.options.any { it.providerKey == site } } }
        return BasketResult(plans, used.ifEmpty { siteKeys })
    }
}
