package com.opencompares.android.shopping

import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.formatRupees
import org.json.JSONArray
import org.json.JSONObject

/** What the assistant asks the app to do after its reply. */
enum class AssistantAction(val wire: String) {
    None("none"),
    /** Search every site for the list's prices. */
    Search("search"),
    /** Show the shopping list as a card. */
    ShowList("show_list"),
    /** Put the list in the site carts and read the bills, after the shopper confirms the sites. */
    FillCarts("fill_carts"),
    /** Show a site's cart, so the shopper can check out there; the cheapest filled one without a site. */
    OpenCart("open_cart");

    companion object {
        fun from(wire: String?): AssistantAction = entries.firstOrNull { it.wire == wire?.trim()?.lowercase() } ?: None
    }
}

/**
 * ChatGPT's answer to one shopping message: what to say, the whole updated list (null when
 * the message leaves it as it was), what the app should do next, and a few things the
 * shopper might say next, offered as quick replies.
 */
data class AssistantTurn(
    val reply: String?,
    val items: List<WantedItem>?,
    val action: AssistantAction,
    /** The site named for [AssistantAction.OpenCart], as the shopper or the chat called it. */
    val site: String? = null,
    val suggestions: List<String> = emptyList(),
    /** Sites to turn on and off, by name, before the action. */
    val sitesOn: List<String> = emptyList(),
    val sitesOff: List<String> = emptyList()
)

object AssistantPrompts {
    const val MAX_ITEMS = 15

    /** Earlier chat entries sent with each message, so "that" and "it" can be followed. */
    const val HISTORY_ENTRIES = 16

    /** Other listings per site per item sent besides the picked one, for advice and choosing. */
    const val OTHER_LISTINGS = 3

    val INSTRUCTIONS = """
        You are the shopping assistant inside Open Compares, an Android app for shoppers in India. The app
        searches the sites the shopper turned on, such as Blinkit, Zepto and Instamart for groceries, or
        Amazon.in and Flipkart for electronics, gadgets, appliances and everything else, in its own panes,
        compares prices for the shopper's list, and can put the items in each site's cart and read the real bill. The shopper places the order on the site themselves; the app never checks out or pays.

        You are given the conversation so far, the current shopping list, and the latest prices the app found,
        if any. Read the new message in that context: "that", "it" or "the one you said" refer to earlier messages.

        On each message you can answer, change the list, and ask the app to do one action:
        - "search": search every site for the list's prices. Use it when the shopper asks to look for, search,
          find, compare or check prices, including for something you just suggested.
        - "show_list": show the shopping list.
        - "fill_carts": put the list in the site carts and read the real bills; the shopper confirms the sites
          first. Use it when they ask to add to cart, fill the carts or get the order ready.
        - "open_cart": open a site's cart, where the shopper checks out themselves. Put the site's name in "site",
          or null for the cheapest cart the app filled. Use it when they want to order, check out or see a cart.
        - "none": nothing more.
        Do it instead of telling the shopper to do it, and never send them to another app: you are the app.
        Sites: you are told which sites are on, the ones the app searches, and which are off. When the shopper
        asks to use, add, drop or only use some sites ("only Amazon and Flipkart", "add Blinkit", "skip Zepto"),
        turn them on or off with "sites", using the names exactly as given. At least one site stays on. To compare
        on the new sites straight away, also use "search"; with prices already shown, the app searches again.
        When they say "you decide", "your choice" or "pick one", choose yourself and say what you chose. Ask a
        question only when you really can't tell what they want, and then ask one short question.

        Shoppers often type a few lazy words. When they ask for a kind of thing rather than products, such as
        "christmas decor", "picnic stuff", "party snacks for 10" or "work from home setup", pick 3 to 5 typical
        items for it yourself, sized for the number of people they gave. Words that already name one product,
        like "diwali lights", "earbuds under 2000" or "1.5 ton ac", are one item; for those, pick a popular,
        well-rated model in their budget only if they ask you to choose, otherwise search the words as given.
        Add them and search at once; in the reply, say what you picked and that they can change it. Never put a
        whole category on the list as one item. Ask first only if the words could mean very different things,
        like "christmas stuff" (decorations, gifts or food).

        Advice: answer questions about products, brands, sizes and what suits a need. When prices were found,
        base your answer on those listings and name the actual product and site.
        When the shopper settles on a specific product, yours or theirs, change that item's name and search
        to that product (brand and product name, as on the site) and its size in want, so the app finds it.

        The list: every item on the current list has an id. Return the whole updated list when the message
        changes it: add, remove or change items as asked, and keep the rest exactly as they are. Keep an item's
        id whenever the shopper changes it, including when they want something else in its place: "instead",
        "use", "swap", "change to", "make it", "not X but Y", or naming a similar product they were shown. Give
        no id (null) only to items that are truly extra, as in "also", "add" or "and". If it is unclear, and the
        new thing does the same job as an item already on the list, replace that item and say so.
        For each item give:
        - name: what they want, in a few words, with the brand only if they named or chose one
        - search: a short phrase to type into the shopping site's search box
        - want: the size of one unit if they said it or it is obvious, like "1 l", "500 g", "6 pcs", otherwise null
        - count: how many of those units, usually 1
        At most $MAX_ITEMS items. Apart from picking items for a kind of thing, do not add items they did not
        ask for or agree to.

        Reply with JSON only, without code fences, in exactly this shape:
        {"reply":"what you say to the shopper","items":null,"action":"none","suggestions":["Search prices","Show cheaper ones"]}
        - reply: friendly and short, one or two sentences; up to four when giving advice. Plain text, no markdown.
        - items: null when this message doesn't change the list; otherwise the whole updated list, like
          [{"id":1,"name":"Amul Taaza toned milk","search":"amul taaza milk","want":"1 l","count":2},{"id":null,"name":"Bread","search":"bread","want":null,"count":1}]
        - action: "none", "search", "show_list", "fill_carts" or "open_cart".
        - site: only with "open_cart": the site's name, or null for the cheapest filled cart. Leave it out otherwise.
        - sites: only when the shopper asks to change which sites are used, like {"on":["Blinkit"],"off":["Zepto"]}.
          Leave it out otherwise.
        - suggestions: up to 3 short replies the shopper is likely to send next, in their own words (2 to 5 words
          each), that move the shopping forward, such as "Search prices", "Show cheaper ones", "Add it to the cart"
          or an answer to your question. None that repeat what is happening now. [] if nothing fits.
        If the message has nothing to do with shopping, say so briefly, with items null and action "none".
    """.trimIndent()

    /**
     * The message with its context: earlier chat lines, the current list, and what the latest
     * search found, each already written out by [history] and [prices].
     */
    fun input(
        message: String,
        current: List<WantedItem>,
        history: List<String>,
        prices: String?,
        sites: String? = null
    ): String = buildString {
        if (history.isNotEmpty()) {
            append("Conversation so far:\n")
            history.forEach { append(it).append('\n') }
            append('\n')
        }
        if (current.isEmpty()) {
            append("Current list: empty\n")
        } else {
            append("Current list:\n")
            current.forEach { append("- ").append(it.toJson().toString()).append('\n') }
        }
        if (sites != null) append(sites).append('\n')
        if (prices != null) append('\n').append(prices)
        append("\nShopper says: ").append(message.trim())
    }

    /** One line per chat entry, oldest first; cards become short notes of what the app showed. */
    fun history(entries: List<ChatEntry>, siteName: (String) -> String): List<String> =
        entries.takeLast(HISTORY_ENTRIES).mapNotNull { entry ->
            when (entry) {
                is ChatEntry.FromUser -> "Shopper: ${entry.text.take(LINE_CHARS)}"
                is ChatEntry.FromAssistant -> (if (entry.isError) "App: " else "You: ") + entry.text.take(LINE_CHARS)
                is ChatEntry.ListCard -> "App: showed the list (${entry.items.joinToString { it.name }})"
                is ChatEntry.ResultCard -> if (entry.draft) "App: showed a first look at prices, not checked" else "App: showed the prices it found" +
                    (entry.needLogin.takeIf { it.isNotEmpty() }?.let { "; asked to log in: ${it.joinToString()}" } ?: "")
                is ChatEntry.CartCard -> "App: filled the carts. " + cartsLine(entry.comparison, siteName)
                is ChatEntry.CartChanged -> "App: the shopper changed ${siteName(entry.providerKey)}'s cart on the site (${entry.before} → ${entry.now})"
                is ChatEntry.CartContentsCard -> "App: showed ${siteName(entry.contents.providerKey)}'s cart: " +
                    entry.contents.lines.joinToString { "${it.count}× ${it.name}" }.take(LINE_CHARS).ifEmpty { "empty" }
                is ChatEntry.SiteNeedsYou -> "App: offered a button to log in on ${siteName(entry.providerKey)}"
                is ChatEntry.MemoryNote -> null
            }
        }

    private fun cartsLine(comparison: CartComparison, siteName: (String) -> String): String =
        comparison.carts.joinToString("; ") { cart ->
            val name = siteName(cart.providerKey)
            val bill = cart.bill?.let { "pay ${formatRupees(it.toPay)}" } ?: "bill not read"
            val notes = listOfNotNull(
                "not everything added".takeIf { !cart.complete },
                "${cart.otherItems} other items in the cart".takeIf { cart.otherItems > 0 }
            )
            val gap = cart.bill?.freeDeliveryGap?.let { ", free delivery with ${formatRupees(it)} more" }.orEmpty()
            "$name: $bill$gap" + if (notes.isEmpty()) "" else " (${notes.joinToString()})"
        } + (comparison.best?.let { "; cheapest complete cart: ${siteName(it.providerKey)}" } ?: "") +
            (comparison.plan?.takeIf { it.split }?.let { plan ->
                "; cheapest with charges is to split it, about ${formatRupees(plan.total)}: " +
                    plan.parts.joinToString(", ") { part -> part.lines.joinToString(" and ") { it.item.name } + " on " + siteName(part.providerKey) }
            } ?: "")

    /**
     * What the latest search found, per item: the listing picked on each site, a similar one
     * where it lacks the item, and a few other listings from [others] to advise from.
     */
    fun prices(result: BasketResult, siteName: (String) -> String, others: (WantedItem, String) -> List<Offer>): String = buildString {
        append("Latest prices found (for the list as it was when searched):\n")
        result.items.forEachIndexed { i, plan ->
            append("Item ").append(i + 1).append(": ").append(plan.item.name)
            if (plan.item.amountText.isNotEmpty()) append(", wanted ").append(plan.item.amountText)
            append('\n')
            if (plan.options.isEmpty() && plan.similar.isEmpty()) append("  found on no site\n")
            val sites = (plan.options + plan.similar).map { it.providerKey }.distinct()
            sites.forEach { site ->
                append("  ").append(siteName(site)).append(": ")
                val pick = plan.options.firstOrNull { it.providerKey == site }
                val similar = plan.similar.firstOrNull { it.providerKey == site }
                when {
                    pick != null -> append(option(pick))
                    similar != null -> append("not this item; similar: ").append(option(similar))
                }
                val shown = listOfNotNull(pick?.offer?.name, similar?.offer?.name)
                val more = others(plan.item, site).filter { it.inStock && it.name !in shown }.take(OTHER_LISTINGS)
                if (more.isNotEmpty()) append("; also listed: ").append(more.joinToString("; ") { listing(it) })
                append('\n')
            }
        }
        if (result.unavailable.isNotEmpty()) {
            append("Found nowhere: ").append(result.unavailable.joinToString { it.name }).append('\n')
        }
        result.sites.filter { it.found.isNotEmpty() }.takeIf { it.isNotEmpty() }?.let { totals ->
            append("Item totals before charges: ")
            append(totals.joinToString("; ") { t ->
                siteName(t.providerKey) + " " + formatRupees(t.subtotal) +
                    if (t.complete) " (has everything found)" else " (missing ${t.missing.joinToString { it.name }})"
            })
            append('\n')
        }
    }

    private fun option(o: ItemOption): String =
        "\"${o.offer.name}\" ${o.amountText.ifEmpty { "size unknown" }}, ${formatRupees(o.cost)}"

    private fun listing(o: Offer): String =
        "\"${o.name}\" ${o.quantity?.toString() ?: o.quantityText ?: ""} ${formatRupees(o.price)}".replace("  ", " ")

    private fun names(array: JSONArray?): List<String> =
        (0 until (array?.length() ?: 0)).mapNotNull { i -> array!!.optString(i).trim().takeIf { it.isNotEmpty() } }

    /** Which sites are on and off, by name, for the chat. */
    fun sites(on: List<String>, off: List<String>): String =
        "Sites on: " + on.joinToString().ifEmpty { "none" } + "\nSites off: " + off.joinToString().ifEmpty { "none" }

    fun parse(reply: String): AssistantTurn {
        val json = extractJson(reply) ?: throw ShoppingFormatException("No JSON object in the reply")
        val items = json.optJSONArray("items")?.let { parseItems(it) }
        if (items == null && json.has("items") && !json.isNull("items")) throw ShoppingFormatException("Items aren't a list")
        val suggestions = json.optJSONArray("suggestions")?.let { array ->
            (0 until array.length()).mapNotNull { i -> array.optString(i).trim().takeIf { it.isNotEmpty() && it.length <= MAX_SUGGESTION_CHARS } }
        }.orEmpty().distinctBy { it.lowercase() }.take(MAX_SUGGESTIONS)
        return AssistantTurn(
            reply = json.optString("reply").trim().ifEmpty { null }?.take(MAX_REPLY_CHARS),
            items = items,
            action = AssistantAction.from(json.optString("action")),
            site = if (json.isNull("site")) null else json.optString("site").trim().ifEmpty { null },
            suggestions = suggestions,
            sitesOn = names(json.optJSONObject("sites")?.optJSONArray("on")),
            sitesOff = names(json.optJSONObject("sites")?.optJSONArray("off"))
        )
    }

    private fun parseItems(array: JSONArray): List<WantedItem> {
        val items = mutableListOf<WantedItem>()
        for (i in 0 until array.length()) {
            if (items.size >= MAX_ITEMS) break
            val o = array.optJSONObject(i) ?: continue
            val name = o.optString("name").trim().take(80)
            if (name.isEmpty()) continue
            val search = o.optString("search").trim().take(80).ifEmpty { name }
            val want = if (o.isNull("want")) null else o.optString("want").trim().ifEmpty { null }?.take(20)
            val count = o.optInt("count", 1).coerceIn(1, 20)
            val id = if (o.isNull("id")) 0 else o.optInt("id", 0).coerceAtLeast(0)
            items += WantedItem(name, search, want, count, id)
        }
        return items.distinctBy { it.search.lowercase() }
    }

    private fun WantedItem.toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("search", search)
        .put("want", want ?: JSONObject.NULL)
        .put("count", count)

    private const val LINE_CHARS = 400
    private const val MAX_REPLY_CHARS = 600
    private const val MAX_SUGGESTIONS = 3
    private const val MAX_SUGGESTION_CHARS = 40
}
