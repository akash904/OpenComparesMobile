package com.opencompares.android.shopping

import org.json.JSONArray
import org.json.JSONObject

/**
 * When the usual read of a search page fails its checks (a site changed its page), ChatGPT is
 * shown the results' text lines and says which lines make up each product. The app reads the
 * products from those lines itself and, from where they sit on the page, learns how the site
 * marks its cards now: ChatGPT never writes a selector, and what it labels is checked like any
 * other read before it is used.
 */
object PageRescue {
    /** Checks a rescue can help with: the page has prices that weren't read as products. */
    val RESCUABLE = setOf("prices_no_products", "junk_names", "one_price")

    /** Rescues of one site at most this often, so a broken site doesn't spend the plan's usage on every search. */
    const val EVERY_MS = 10 * 60_000L

    const val INSTRUCTIONS = """
These are the numbered text lines of a shopping site's search results page, in page order. The
app's usual reading of this page failed. Say which lines make up each product listed for sale.
For each product give the line numbers of: its name (the product's full name, not a brand alone
or a badge), its selling price (what the shopper pays now, a rupee amount), its list price if the
page shows one struck through (marked ~~like this~~), and its pack size if a line shows one
("500 ml", "1 kg", "Pack of 4"). Leave out adverts without a price, filters, headings and
anything that isn't a product. A unit price ("₹6/100 ml") is never the selling price. List the
products in page order, at most 40.
Reply with JSON only: {"products": [{"name": 12, "price": 11, "mrp": null, "size": 13}]}.
"""

    fun input(siteName: String, query: String, lines: List<String>): String =
        "Site: $siteName\nSearched for: $query\n\n" + lines.mapIndexed { i, l -> "$i $l" }.joinToString("\n")

    /** The products' line numbers, each checked to be a line there is; empty if the reply can't be read. */
    fun parse(reply: String, lineCount: Int): JSONArray {
        val json = runCatching { JSONObject(reply.substring(reply.indexOf('{'), reply.lastIndexOf('}') + 1)) }.getOrNull()
            ?: return JSONArray()
        val products = json.optJSONArray("products") ?: return JSONArray()
        fun line(o: JSONObject, key: String): Int? =
            if (o.isNull(key)) null else o.optInt(key, -1).takeIf { it in 0 until lineCount }
        val out = JSONArray()
        for (i in 0 until minOf(products.length(), MAX_PRODUCTS)) {
            val p = products.optJSONObject(i) ?: continue
            val name = line(p, "name") ?: continue
            val price = line(p, "price") ?: continue
            if (name == price) continue
            out.put(JSONObject().put("name", name).put("price", price).putOpt("mrp", line(p, "mrp")).putOpt("size", line(p, "size")))
        }
        return out
    }

    private const val MAX_PRODUCTS = 40
}
