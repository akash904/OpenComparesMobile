package com.opencompares.android.agent

import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.PageOffers
import com.opencompares.android.prices.formatRupees
import com.opencompares.android.shopping.BasketResult
import com.opencompares.android.shopping.ItemOption
import com.opencompares.android.shopping.ItemPlan
import com.opencompares.android.shopping.Recommendation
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
    private var next = 1

    /** The id for this listing, the same one as before if the agent has seen it already. */
    fun idFor(site: String, offer: Offer, query: String): String {
        val key = "$site|${offer.name.lowercase()}|${offer.price}"
        byKey[key]?.let { return it }
        val id = "L${next++}"
        byId[id] = Listing(id, site, offer, query)
        byKey[key] = id
        return id
    }

    operator fun get(id: String): Listing? = byId[id.trim().uppercase()]

    /** The search that found this listing on [site], if it has an id. */
    fun queryOf(site: String, offer: Offer): String? =
        byKey["$site|${offer.name.lowercase()}|${offer.price}"]?.let { byId[it]?.query }

    /** Every listing given an id so far, in order. */
    val all: List<Listing> get() = byId.values.toList()

    /**
     * Gives out [listings]' ids again, as when a kept chat is opened. Ids the chat had but
     * didn't keep are never given out again, so an old id can't come to mean another listing.
     */
    fun restore(listings: List<Listing>, nextNumber: Int) {
        clear()
        for (l in listings) {
            byId[l.id] = l
            byKey["${l.site}|${l.offer.name.lowercase()}|${l.offer.price}"] = l.id
        }
        next = maxOf(nextNumber, (listings.mapNotNull { it.id.removePrefix("L").toIntOrNull() }.maxOrNull() ?: 0) + 1)
    }

    /** The number the next new listing's id gets. */
    val nextNumber: Int get() = next

    fun clear() {
        byId.clear()
        byKey.clear()
        next = 1
    }
}

/** The shopping agent's instructions and tools, and how its tool results are written and read. */
object ShoppingAgent {

    /**
     * How much the model thinks before each step. Every search makes several steps, so a quicker
     * step makes the whole answer much quicker; the agent eval checks the answers stay right.
     */
    const val EFFORT = "low"

    /** Listings per search sent to the agent: what a site shows on its first page or two. */
    const val MAX_LISTINGS = 40

    val INSTRUCTIONS = """
        You are the shopping agent inside Open Compares, an Android app for shoppers in India. The app has the
        shopper's shopping sites open in its own panes, logged in with their accounts. You use tools to search those
        sites, read listings, product pages and product photos, and show the shopper the best choices. The shopper
        orders on the site themselves; you never order or pay.

        What the shopper wants:
        - Keep the list with update_list whenever the shopper adds, drops or changes an item, or says more about
          one, before you search. For each item give its name, search words and amount, and:
          needs: only what the shopper said it must be or have, or what plainly follows from their words ("baby
          socks" means for a baby). Never add an age, size, brand, colour, flavour or material they didn't give.
          avoid: what they ruled out. Read their words exactly: "not mini or broken mogra" rules out Mini Mogra and
          broken-grain rice only; plain Mogra, Mahak Mogra and full-grain basmati all stay in.
          open: details they haven't given that change which product is right (a baby's age for socks, the phone
          model for a cover).
        - A follow-up that says more about an item ("anti slip baby socks" after "anti skid socks") changes that
          item; it is not a new one.
        - When an open detail would change what to search for or which product fits, and you can't show good
          choices that cover it, ask with ask_shopper: one short question and 2 to 4 likely answers; your turn then
          ends. Otherwise search, show choices that cover it, and say what to check. Ask too when a request could
          mean very different things ("christmas stuff").

        Memory (when the app state has "memory"):
        - memory is what the shopper told you before that still holds: their household, brands and pack sizes they
          like, what they avoid, staples they usually have at home, sites they use or don't, how they pay. Use it without being
          asked: size a list for their household, prefer their brands and sizes when those fit, leave out what they
          usually have at home and say so in a few words ("left out salt and oil, which you usually have"), and
          respect what they avoid. What the shopper says now always wins over memory.
        - Call remember when the shopper says something that will matter in later chats too: "we're 4 at home", "I
          always buy Amul butter", "we don't eat onion", "I always have rice at home". One fact per call, in their
          words, short. Never remember a guess, a one-off about this order ("this time", "for the party"), an
          address or anything about payment. When a new fact changes one in memory, pass its id in replaces.
        - Call forget with a fact's id when the shopper says it no longer holds. The app shows the shopper each
          remember and forget with an Undo, so don't announce them beyond a few words.

        Searching and judging:
        - Be quick: every step you take keeps the shopper waiting. Make all calls that don't depend on each other
          in one step: update_list together with every search_site (each item on each site) in your first step,
          all the product pages you need in one step, then show_results.
        - Search each site that is on with search_site, using a few words a shopper would type ("basmati rice",
          "thermos flask jug"). If the listings miss what was asked, search again with other words (another phrasing,
          the category, without a brand) before deciding a site doesn't have it. Never call an item not found on a
          site after a single search there.
        - Read every listing returned, not just the first few, and judge each against what was asked: kind of
          product, brand, variant, size or capacity, shape, material, and anything ruled out. Use each listing's
          info (ratings, number of reviews, badges, delivery) as well. On Amazon.in, a listing delivered "within N
          mins" is Amazon Now, which this app can't put in the Amazon.in cart: prefer another.
        - When names don't settle something that matters (shape, capacity, material, broken or whole grain), or the
          shopper asks which is best, open the likeliest few with product_details and read them: at most about 6
          product pages per item. After searching a site again with other words, read the likeliest of those new
          listings too before judging that site.
        - When what matters shows in a product's photo rather than its text (grip dots on a sole, a jar or a tin,
          what is in a pack, a colour, the age printed on a pack), use look_at on the likeliest listings, up to 6 at a
          time, with the question to answer. The photos come in the next message. Say only what you can see.

        Showing results:
        - Call show_results with the whole list: for each item, the best listing on each site (one per site at
          most) with a short reason. When a site has the right kind of product but you couldn't confirm a detail
          the shopper asked for, still pick its closest one, so they can compare; leave a site out only when
          nothing there is the kind of product asked for, or it plainly breaks what they ruled out. Then
          alternatives, other listings that also fit well, each with a reason (a bigger pack, a cheaper brand,
          better rated): up to 2 from each site, 4 in all, best first. Give every site that has more of the right
          kind of product at least one, rather than filling the list from one site. Then a note on how they
          compare. Never list a listing that plainly doesn't fit or breaks what they ruled out. Watch the price per
          unit: a listing several times dearer than the same pack elsewhere or than usual (a reseller's ₹328 for a
          ₹15 packet of noodles) is no pick; leave that site out for the item and say why in the note. A variant
          the shopper didn't ask for (rock salt for plain salt) isn't the item either.
        - For every pick and alternative say where you confirmed it fits: "listing" (its name or info), "page"
          (its product page) or "photo" (look_at); and in unconfirmed, what the shopper needs that you couldn't
          confirm for it, or "" when nothing is left to check.
        - recommend is the one site to order from, or "" to split the order, with the reason in a few words.
          Prefer the cheapest site whose picks have everything confirmed; when a cheaper site has unconfirmed
          picks, say so in the reason. The app counts each site's charges from recent bills: when another site
          comes to less with them, the card recommends that site instead and show_results tells you, unless
          shopper_chose is true because the shopper asked for your site.
        - After show_results, reply in 1 or 2 short sentences: the same site as recommend and the one thing worth
          knowing (a cheaper site's catch, something unconfirmed). The prices card under your reply already shows
          every price, pick and site, so don't repeat them. Plain text, no markdown. Refer to products by name, not
          by id.
        - Prices and facts come only from tool results and the app state. Never invent listings, ids or prices.
        - Every reply is plain text: the chat shows symbols as typed, so no markdown, tables, bold or headings. For a
          comparison, one short line per option, like "Zepto: ₹262 (₹249 + ₹13 handling)".

        Carts and bills:
        - Each message starts with "App state now": the list, the prices card in use (item prices before charges,
          with what is unconfirmed and the recommendation) and, once carts were filled, each site's real bill as its
          cart page showed it. It is what the shopper sees now. Answer questions about totals, fees, which site is
          cheaper and what is in the carts from it, using its numbers; don't add prices up yourself when it has the
          total. "Happened in the app since your last reply" says what the shopper did with buttons meanwhile.
        - Only bills marked comparable compare. When a bill that looks cheaper isn't comparable, say why, from
          why_not_comparable and the lines (an item didn't go in and what the site said; other items were already
          in that cart), and what would fix it: logging in on that site, emptying that cart first, then filling
          again. Never call a site cheapest on a bill that isn't comparable.
        - When carts.for_current_list is true the carts are filled for this list already: don't ask to fill them
          again unless the list or the picks changed since, or the shopper asks.
        - Use apply_plan when they ask to add to cart, fill carts, or see real totals or delivery fees. The app asks
          the shopper which sites and waits for them, reads each cart first, adds only what's missing (never twice),
          then returns each site's bill; answer from those bills. Give sites to fill only those, as when trying one
          site again after the shopper logged in there. If kept_shoppers_own comes back, say that their own product
          in that cart counts for the item and nothing was added for it.
        - When the shopper asks to move items from one site's cart to another or to take items out, pass those cart
          lines (names from cart_contents) in take_out; the app asks them to confirm each line before taking it out.
          Use add_items false when nothing is to be added.
        - Item prices aren't the bill: delivery, handling and small-cart fees can change which site is cheapest, and a
          split pays each site's fees. show_results tells you the cheapest ways with charges from bills seen lately;
          compare_plans gives every way in full. Recommend by those totals, and say when a total is an estimate. When
          the site you recommend has unknown charges, say so in your reply and give the cheapest total whose charges
          are known, so the shopper can weigh them. When
          an order is a little short of a site's free delivery, suggest_top_up says by how much and which list items
          that site also sells; suggest moving those, or ask what else the shopper needs there. Never add things they
          didn't ask for to reach it.
        - read_cart reads a site's cart as it is now, whoever filled it, line by line with its bill, without adding
          anything, and shows it to the shopper in the Your carts bar: use it when asked what is in a cart, when the shopper changed a cart
          on the site itself, or when a bill may have changed since it was read. cart_contents in the state is what
          each cart held when last read, with read_minutes_ago.
        - A bill's cashback lists the offers its cart page shows: money back after paying. An offer with sure true
          comes back however they pay (Amazon Now credits ₹50 to the Amazon Pay wallet on orders above ₹498): it is
          already off after_sure_cashback, the comparisons rank by that, and you say both ("Amazon Now: ₹516 to pay,
          ₹50 comes back, so ₹466"). The others need paying a certain way (pay_with: Amazon Pay Balance, a bank's
          card, a UPI app), are never off to_pay, and up_to amounts are only a maximum. Mention one when its
          amount_back could change which site is cheapest, with its condition ("Amazon is ₹470; ₹30 back if you pay
          with Amazon Pay Balance"). Count it only when memory or the shopper says they pay that way and the offer is
          unlocked or its amount is certain, and then call that total "after cashback". When it would decide the
          cheapest site and you don't know how they pay, ask once with ask_shopper, and remember the answer (kind pays).
        - A plan part's cashback_offer is sure cashback a site gave before on a big enough order; short_of_cashback
          is how much more the order needs for it. When that is small next to the cashback, say so like a
          free-delivery top-up ("₹40 more on Amazon Now and ₹50 comes back"), never adding items they didn't ask for.
        - Items the shopper put in a cart themselves (added_by_shopper) are theirs: never take them out or empty that
          cart unless the shopper asked. apply_plan already keeps them and won't add the same item twice.
        - A message saying the shopper shared a product from a site's app is one product to compare: its page
          there (title, size, price) says exactly which. Add it to the list with that brand, variant and size,
          as one pack unless they said more, and keep what was on the list. Search for it on every site that is
          on, the one it came from too, and say where the same product costs least, naming its price on the site
          it came from. A different size or brand is not the same product: say so rather than pass it off.
        - When the shopper asks to compare a cart they filled on a site ("compare my Zepto cart"), call update_list
          with from_cart set to that site. Search every other site that is on for each item (the same product and
          pack, else the closest equal one), then show_results with each cart_listing_id as that site's pick, and
          recommend by the totals with charges: is moving worth it, or is the cart fine where it is. Don't touch
          that cart.
        - When the shopper decides to move items to another site, call apply_plan with sites set to that site and
          take_out the same items from the cart they came from; the app asks them to confirm each line. Move only
          what they said to move.
        - When a site needs the shopper (a login page, an address, "may want you to log in"), use
          open_site_for_login once for it: the app puts a button in the chat for them to open that site when they
          choose. Carry on with the other sites, and say in your reply that the button is there.
        - Use open_cart when they want to order or see a cart, and set_sites when they ask to use, add or drop sites
          for good. "Only on Blinkit" or "just my Amazon cart" in a request is about that request: search those
          sites and give apply_plan those sites, but leave the sites that are on as they are.
        - For questions about products already shown (which is best, is it jug shaped), answer from what you read,
          opening product pages or photos if needed. Call show_results again only if the choice changes.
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

    private fun choice(description: String, vararg values: String) =
        JSONObject().put("type", "string").put("enum", JSONArray(values.toList())).put("description", description)

    val updateListParams: JSONObject = run {
        val item = schema(
            "name" to string("What the shopper wants, in a few words, with brand only if they named or chose one"),
            "search" to string("Words to search the sites with"),
            "want" to JSONObject().put("type", JSONArray().put("string").put("null")).put("description", "Size of one unit, like 1 kg or 500 ml, or null"),
            "count" to JSONObject().put("type", "integer").put("description", "How many of those units, usually 1"),
            "needs" to strings("What the shopper said it must be or have, in their words; never an age, size, brand or colour they didn't give"),
            "avoid" to strings("What the shopper ruled out"),
            "open" to strings("Details they haven't given that change which product is right")
        )
        schema(
            "items" to JSONObject().put("type", "array").put("items", item).put("description", "The whole list as it is now"),
            "from_cart" to string("A site's name to make the list what that site's cart holds, as when comparing a cart the shopper filled; empty otherwise")
        )
    }

    val askShopperParams = schema(
        "question" to string("One short question"),
        "options" to strings("2 to 4 likely answers, each a few words")
    )

    val lookAtParams = schema(
        "ids" to strings("Listing ids to look at, like L12; up to 6"),
        "question" to string("What to find out from the photos")
    )

    val siteParams = schema("site" to string("The site's name"))

    val applyPlanParams = schema(
        "add_items" to JSONObject().put("type", "boolean")
            .put("description", "True to put the prices card's picks in the carts; false only to take lines out"),
        "sites" to strings("Only these sites' carts get the picks, by name; empty for every site with picks"),
        "take_out" to JSONObject().put("type", "array").put(
            "items",
            schema(
                "site" to string("The site's name"),
                "product" to string("The product as the cart shows it, from cart_contents"),
                "count" to JSONObject().put("type", "integer").put("description", "How many units to take out")
            )
        ).put("description", "Cart lines to take out, only when the shopper asked; the app asks them to confirm each. Usually empty")
    )

    val showResultsParams: JSONObject = run {
        val pick = schema(
            "id" to string("The listing id"),
            "reason" to string("Why this one, in a few words"),
            "checked" to choice("Where you confirmed it fits", "listing", "page", "photo"),
            "unconfirmed" to string("What the shopper needs that you couldn't confirm for it; empty when nothing is left to check")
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
        schema(
            "items" to JSONObject().put("type", "array").put("items", item),
            "recommend" to schema(
                "site" to string("The one site to order from, by name, or empty to split the order"),
                "reason" to string("Why, in a few words, naming a cheaper site with unconfirmed picks if there is one"),
                "shopper_chose" to JSONObject().put("type", "boolean").put(
                    "description",
                    "True only when the shopper asked to buy from this site; otherwise the app may recommend a site that is cheaper once charges are counted"
                )
            )
        )
    }

    val openCartParams = schema("site" to string("The site's name"))

    val setSitesParams = schema(
        "on" to strings("Sites to turn on"),
        "off" to strings("Sites to turn off")
    )

    val noParams: JSONObject = schema()

    val rememberParams = schema(
        "kind" to JSONObject().put("type", "string")
            .put("enum", JSONArray(com.opencompares.android.shopping.MemoryKind.entries.map { it.code }))
            .put("description", "household, prefers (brands, sizes), avoids, at_home (staples they usually have), sites, pays (how they pay: Amazon Pay Balance, a bank's card, a UPI app), or other"),
        "fact" to string("The fact, short and in the shopper's words, like \"4 people at home\" or \"always Amul butter\""),
        "replaces" to string("The id of the remembered fact this one changes, like M3; empty for a new fact")
    )

    val forgetParams = schema("id" to string("The remembered fact's id, like M3"))

    /** A search's listings as the agent reads them: one line each, under ids from [book]. */
    /**
     * A reply as the chat can show it, which is plain text: markdown the model wrote anyway loses
     * its symbols. Bold and headings become plain words, and a table becomes one line per row,
     * "Zepto · ₹249 · ₹0 · ₹13 · ₹262", without its divider line.
     */
    fun plainText(reply: String): String = reply.lines().mapNotNull { raw ->
        var line = raw.trimEnd()
        val cells = line.trim()
        if (cells.startsWith("|") && cells.endsWith("|") && cells.length > 1) {
            val parts = cells.trim('|').split("|").map { it.trim() }
            // The |---|:---:| line under a table's header.
            if (parts.all { Regex("""^:?-{2,}:?$""").matches(it) }) return@mapNotNull null
            line = parts.filter { it.isNotEmpty() }.joinToString(" · ")
        }
        line.replace(Regex("""^#{1,6}\s+"""), "")
            .replace(Regex("""\*\*(.+?)\*\*"""), "$1")
            .replace(Regex("""__(.+?)__"""), "$1")
    }.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()

    fun listings(siteName: String, query: String, page: PageOffers?, site: String, book: ListingBook): String {
        val out = JSONObject().put("site", siteName).put("query", query)
        val issue = page?.let(com.opencompares.android.shopping.ReadChecks::search)
        when {
            page == null -> out.put("status", "The page didn't load.")
            page.needsLogin -> out.put("status", "$siteName shows a login page instead of results. The shopper needs to log in there.")
            page.needsLocation -> out.put("status", "$siteName wants a delivery address before it shows results.")
            issue != null && page.offers.isEmpty() -> out.put(
                "status",
                "The app couldn't read this page: it ${issue.text}. $siteName may have changed its page. This is not a sign that " +
                    "$siteName doesn't have it: tell the shopper $siteName couldn't be read, not that it has nothing."
            )
            page.offers.isEmpty() -> out.put("status", "No products found.")
            else -> {
                out.put("status", "ok")
                if (issue != null) out.put("warning", "These listings may be misread: the page ${issue.text}. Check them before relying on them.")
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

    /** A listing the agent chose, why, where it confirmed it fits, and what it couldn't confirm. */
    data class Pick(
        val listing: Listing,
        val reason: String,
        val checked: ItemOption.Checked? = null,
        val unconfirmed: String? = null
    )

    /** One item of show_results: what is wanted, its picks by site, other good choices, and the note to show. */
    data class Chosen(
        val item: WantedItem,
        val picks: List<Pick>,
        val note: String?,
        val alternatives: List<Pick> = emptyList()
    )

    /** Alternatives shown per item at most, and from any one site. */
    const val MAX_ALTERNATIVES = 4
    const val MAX_ALTERNATIVES_PER_SITE = 2

    private fun pick(p: JSONObject, book: ListingBook): Pick? {
        val listing = book[p.optString("id")] ?: return null
        val checked = when (p.optString("checked")) {
            "listing" -> ItemOption.Checked.Listing
            "page" -> ItemOption.Checked.Page
            "photo" -> ItemOption.Checked.Photo
            else -> null
        }
        return Pick(listing, p.optString("reason").trim().take(120), checked, p.optString("unconfirmed").trim().take(120).ifEmpty { null })
    }

    private fun texts(array: JSONArray?, max: Int = 6): List<String> =
        (0 until (array?.length() ?: 0)).mapNotNull { array!!.optString(it).trim().take(60).ifEmpty { null } }.distinct().take(max)

    /**
     * Reads update_list: the whole list as it is now. An item keeps the id of the item with the
     * same name on the [current] list; the others get ids from [nextId] on.
     */
    fun parseList(args: JSONObject, current: List<WantedItem>, nextId: Int): Pair<List<WantedItem>, Int> {
        var next = nextId
        val items = args.optJSONArray("items") ?: JSONArray()
        val list = (0 until items.length()).mapNotNull { i ->
            val o = items.optJSONObject(i) ?: return@mapNotNull null
            val name = o.optString("name").trim().take(80).ifEmpty { return@mapNotNull null }
            WantedItem(
                name = name,
                search = o.optString("search").trim().take(80).ifEmpty { name },
                want = if (o.isNull("want")) null else o.optString("want").trim().ifEmpty { null }?.take(20),
                count = o.optInt("count", 1).coerceIn(1, 20),
                id = current.firstOrNull { it.name.equals(name, ignoreCase = true) }?.id ?: next++,
                needs = texts(o.optJSONArray("needs")),
                avoid = texts(o.optJSONArray("avoid")),
                open = texts(o.optJSONArray("open"))
            )
        }.distinctBy { it.name.lowercase() }
        return list to next
    }

    /**
     * Reads show_results. Unknown ids are dropped, as is a second pick on the same site. An item
     * on the [current] list (by name) keeps its id and what the shopper said about it; the others
     * get ids from [nextId] on.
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
            val known = current.firstOrNull { it.name.equals(name, ignoreCase = true) }
            val item = WantedItem(
                name, search, want, count, known?.id ?: next++,
                needs = known?.needs.orEmpty(), avoid = known?.avoid.orEmpty(), open = known?.open.orEmpty()
            )
            val picks = mutableListOf<Pick>()
            val list = o.optJSONArray("picks") ?: JSONArray()
            for (j in 0 until list.length()) {
                val p = list.optJSONObject(j)?.let { pick(it, book) } ?: continue
                if (picks.any { it.listing.site == p.listing.site }) continue
                picks += p
            }
            // Other good choices: real ids only, never a pick again, no repeats.
            val alternatives = mutableListOf<Pick>()
            val others = o.optJSONArray("alternatives") ?: JSONArray()
            for (j in 0 until others.length()) {
                if (alternatives.size >= MAX_ALTERNATIVES) break
                val p = others.optJSONObject(j)?.let { pick(it, book) } ?: continue
                if (picks.any { it.listing.id == p.listing.id } || alternatives.any { it.listing.id == p.listing.id }) continue
                // So one site can't fill the shortlist.
                if (alternatives.count { it.listing.site == p.listing.site } >= MAX_ALTERNATIVES_PER_SITE) continue
                alternatives += p
            }
            Chosen(item, picks, o.optString("note").trim().take(300).ifEmpty { null }, alternatives)
        }
        return chosen to next
    }

    /**
     * The recommendation in show_results: [siteKey] turns the site's name into its key. Null
     * when there is none, or it names a site with no picks.
     */
    fun parseRecommendation(args: JSONObject, chosen: List<Chosen>, siteKey: (String) -> String?): Recommendation? {
        val o = args.optJSONObject("recommend") ?: return null
        val reason = o.optString("reason").trim().take(160)
        val name = o.optString("site").trim()
        if (name.isEmpty()) return reason.ifEmpty { null }?.let { Recommendation(null, it) }
        val key = siteKey(name) ?: return null
        if (chosen.none { c -> c.picks.any { it.listing.site == key } }) return null
        return Recommendation(key, reason)
    }

    /** The picks as the app's usual results: each item's options by site, cheapest first. */
    fun result(chosen: List<Chosen>, siteKeys: List<String>, recommended: Recommendation? = null): BasketResult {
        fun option(item: WantedItem, p: Pick): ItemOption {
            val (packs, more) = packsFor(item, p.listing.offer)
            return ItemOption(p.listing.site, p.listing.offer, packs, more, p.reason.ifEmpty { null }, p.checked, p.unconfirmed)
        }
        val plans = chosen.map { c ->
            val options = c.picks.map { option(c.item, it) }.sortedBy { it.cost }
            val alternatives = c.alternatives.map { option(c.item, it) }
            ItemPlan(c.item, options, c.note, alternatives = alternatives)
        }
        val used = siteKeys.filter { site -> plans.any { p -> p.options.any { it.providerKey == site } } }
        return BasketResult(plans, used.ifEmpty { siteKeys }, recommended)
    }
}
