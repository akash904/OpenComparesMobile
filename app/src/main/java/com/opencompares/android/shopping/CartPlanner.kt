package com.opencompares.android.shopping

import com.opencompares.android.prices.Offer
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** A line the shopper put in a site's cart that may already be one of the list's items, as another product. */
data class Lookalike(val item: WantedItem, val option: ItemOption, val line: CartLine)

/**
 * What making one site's cart match the plan will do, worked out from the cart as it is before
 * anything is pressed. Adding stops at the packs wanted, counting what is there already, so it
 * never adds twice; the shopper's own lines are taken out only once they say yes.
 */
data class SitePlan(
    val providerKey: String,
    /** Each item to buy on this site, with the listing picked for it. */
    val options: List<Pair<WantedItem, ItemOption>>,
    /** The cart as read before any change; null if it couldn't be read. */
    val contents: CartContents?,
    /** Lines the shopper put in that may be one of [options]' items already. */
    val lookalikes: List<Lookalike> = emptyList(),
    /** Lines to take out, with how many units of each. */
    val takeOut: List<Pair<CartLine, Int>> = emptyList(),
    /** Lines asked to be taken out that the cart doesn't hold, by name. */
    val notFound: List<String> = emptyList()
) {
    /** Units of each picked listing already in the cart, or null if the cart couldn't be read. */
    val present: Map<Offer, Int>? get() = contents?.let { c -> CartPlanner.present(options.map { it.second.offer }, c.lines) }
}

/** What the shopper decided about a site's lookalikes and take-outs before the carts change. */
data class CartDecision(
    /** Items to add even though a lookalike is in the cart, by site key and item id. */
    val addAnyway: Set<Pair<String, Int>>,
    /** Lines to take out, by site key and line name. */
    val takeOut: Set<Pair<String, String>>
)

object CartPlanner {

    /**
     * The plan for one site: its cart as read, the items to buy there, shopper lines that may be
     * those items already (to be confirmed), and the lines asked to come out ([takeOutAsked]:
     * product names as the cart shows them, with units).
     */
    fun plan(
        site: String,
        options: List<Pair<WantedItem, ItemOption>>,
        contents: CartContents?,
        takeOutAsked: List<Pair<String, Int>> = emptyList()
    ): SitePlan {
        val lines = contents?.lines.orEmpty()
        val takeOut = mutableListOf<Pair<CartLine, Int>>()
        val notFound = mutableListOf<String>()
        for ((name, units) in takeOutAsked) {
            val line = lines.firstOrNull { CartContents.sameProduct(it.name, name) }
                ?: lines.firstOrNull { it.name.contains(name, ignoreCase = true) || name.contains(it.name, ignoreCase = true) }
            if (line == null || units <= 0) notFound += name
            else if (takeOut.none { it.first == line }) takeOut += line to units.coerceAtMost(line.count)
        }
        return SitePlan(site, options, contents, candidates(options, lines), takeOut, notFound)
    }

    /** Units of each listing in the cart: the lines naming the same product. */
    fun present(offers: List<Offer>, lines: List<CartLine>): Map<Offer, Int> =
        offers.associateWith { offer -> lines.filter { CartContents.sameProduct(it.name, offer.name) }.sumOf { it.count } }

    /**
     * Lines the shopper put in that share a word with an item and aren't any picked listing: maybe
     * that item already, as another brand or pack. Words alone can't tell (milk biscuits aren't
     * milk), so these are only candidates for ChatGPT to confirm ([LookalikePrompts]).
     */
    fun candidates(options: List<Pair<WantedItem, ItemOption>>, lines: List<CartLine>): List<Lookalike> {
        val picked = options.map { it.second.offer.name }
        return options.flatMap { (item, option) ->
            // An item whose pick is in the cart already needs nothing more.
            if (lines.any { CartContents.sameProduct(it.name, option.offer.name) }) return@flatMap emptyList()
            val wanted = words(item.name + " " + item.search)
            lines.filter { line ->
                line.shopperUnits > 0 &&
                    picked.none { CartContents.sameProduct(line.name, it) } &&
                    words(line.name).any { it in wanted }
            }.map { Lookalike(item, option, it) }
        }
    }

    /**
     * A cart's lines as list items, for comparing a cart the shopper filled on the site: each
     * named as a shopper would search for it ("Aashirvaad Shudh Chakki Atta", without the
     * site's "| No Maida" or "(100% Atta, …)"), with its pack size and how many are in the cart.
     * Ids run from [firstId].
     */
    fun itemsFrom(lines: List<CartLine>, firstId: Int): List<WantedItem> = lines.mapIndexed { i, line ->
        val name = shortName(line.name.split('|', '(', ',').first().trim().ifEmpty { line.name }, 60)
        WantedItem(
            name = name,
            search = name.removeSuffix("…"),
            want = (line.size?.let { PACK_RE.find(it) } ?: PACK_RE.find(line.name))?.value?.lowercase(Locale.ROOT),
            count = line.count,
            id = firstId + i
        )
    }.distinctBy { it.name.lowercase(Locale.ROOT) }

    /** A cart line as a listing, so the cart script can find it on the cart page by name. */
    fun offerOf(line: CartLine): Offer = Offer(
        name = line.name,
        price = line.shownPrice ?: 0.0,
        mrp = line.mrp,
        discountText = null,
        quantity = null,
        quantityText = line.size,
        etaText = null,
        inStock = true,
        canAdd = false,
        link = line.link
    )

    /** Words that say what a product is, without sizes, numbers or filler. */
    internal fun words(text: String): Set<String> = text.lowercase(Locale.ROOT)
        .split(Regex("""[^\p{L}]+"""))
        .filter { it.length >= 3 && it !in FILLER }
        .map { if (it.length > 4 && it.endsWith("es")) it.dropLast(2) else if (it.length > 3 && it.endsWith("s")) it.dropLast(1) else it }
        .toSet()

    /** A pack size in a line's size or name: "5 kg", "500 ml", "30 pcs". */
    private val PACK_RE = Regex("""\d+(\.\d+)?\s*(kg|g|gm|gms|ml|l|ltr|litre|pcs|pieces|pc)\b""", RegexOption.IGNORE_CASE)

    private val FILLER = setOf(
        "the", "and", "with", "for", "pack", "packs", "fresh", "pure", "premium", "best", "new", "pcs", "piece", "pieces",
        "gms", "gram", "grams", "kgs", "litre", "liter", "ltr", "combo", "free", "organic", "natural", "quality", "pouch",
        "bottle", "box", "jar", "family", "value", "super", "special", "daily", "classic", "original", "regular", "rich"
    )
}

/** Asks ChatGPT which shopper lines in a cart already are list items, as another brand or pack. */
object LookalikePrompts {
    const val INSTRUCTIONS = """
Each numbered pair is an item on a shopping list and a product already in the shopper's cart on a
grocery or shopping site. Say for each whether that product already is that item, so buying the item
too would buy the same thing twice. Another brand or pack size of the same kind of product counts
(Tata Sampann toor dal is "toor dal"; a 12-pack of eggs is "eggs"), unless the list item names a brand
the cart's product isn't, or it has a must or a ruled-out that the cart's product breaks. A different
product that only shares a word does not (milk biscuits are not "milk"; a dal masala is not "dal").
Reply with JSON only: {"same": [the numbers of the pairs that are the same item]}.
"""

    fun input(candidates: List<Lookalike>): String = JSONArray().apply {
        candidates.forEachIndexed { i, c ->
            put(
                JSONObject()
                    .put("pair", i + 1)
                    .put("list_item", c.item.name + (c.item.want?.let { " ($it)" } ?: ""))
                    .put("must", JSONArray(c.item.needs))
                    .put("ruled_out", JSONArray(c.item.avoid))
                    .put("in_cart", c.line.name + (c.line.size?.let { " ($it)" } ?: ""))
            )
        }
    }.toString()

    /** The pairs ChatGPT called the same item; none when the reply can't be read. */
    fun parse(reply: String, candidates: List<Lookalike>): List<Lookalike> {
        val json = runCatching { JSONObject(reply.substring(reply.indexOf('{'), reply.lastIndexOf('}') + 1)) }.getOrNull() ?: return emptyList()
        val same = json.optJSONArray("same") ?: return emptyList()
        return (0 until same.length()).mapNotNull { candidates.getOrNull(same.optInt(it, 0) - 1) }.distinct()
    }
}
