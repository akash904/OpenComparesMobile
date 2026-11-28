package com.opencompares.android.shopping

import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

/** One line of a site's cart, as its cart page shows it. */
data class CartLine(
    val name: String,
    val count: Int,
    /**
     * The price the line shows, not struck through: one unit's on some sites, the whole line's on
     * others. [CartContents.unitPrice] tells which.
     */
    val shownPrice: Double?,
    /** The struck-through list price, if the line shows one. */
    val mrp: Double?,
    /** The pack size the line shows, such as "500 g". */
    val size: String?,
    val link: String?,
    /** The line's text as the page shows it, for when the name came out wrong. */
    val text: String,
    /** Units of this line the app put in during this chat. The rest the shopper added, or an earlier chat did. */
    val appUnits: Int = 0
) {
    val shopperUnits: Int get() = (count - appUnits).coerceAtLeast(0)

    companion object {
        fun parse(o: JSONObject): CartLine? {
            val count = o.optInt("count", 0).takeIf { it > 0 } ?: return null
            val text = o.optString("text").trim()
            val name = o.optString("name").trim().ifEmpty { text.take(80) }.ifEmpty { return null }
            return CartLine(
                name = name,
                count = count,
                shownPrice = o.optPositive("price"),
                mrp = o.optPositive("mrp"),
                size = o.optString("size").trim().takeIf { it.isNotEmpty() && !o.isNull("size") },
                link = o.optString("link").trim().takeIf { it.isNotEmpty() && !o.isNull("link") },
                text = text
            )
        }

        private fun JSONObject.optPositive(key: String): Double? =
            if (isNull(key)) null else optDouble(key).takeIf { !it.isNaN() && it > 0 }
    }
}

/** What a site's cart held when the app last read its cart page: every line, and the bill if it showed. */
data class CartContents(
    val providerKey: String,
    val lines: List<CartLine>,
    val bill: Bill?,
    val readAtMillis: Long
) {
    val units: Int get() = lines.sumOf { it.count }

    /** Units the shopper put in themselves (or an earlier chat did), not the app in this chat. */
    val shopperUnits: Int get() = lines.sumOf { it.shopperUnits }

    /**
     * True when each line's price is for the whole line (count × one unit), false when it is for
     * one unit, told by which way the lines add up to the bill's item total. Null when that can't
     * be told: no bill, a line without a price, or neither way adds up.
     */
    val pricesAreLineTotals: Boolean? by lazy { lineTotals(lines, bill) }

    /** One unit's price on [line], or null if the page didn't show it. */
    fun unitPrice(line: CartLine): Double? =
        line.shownPrice?.let { if (pricesAreLineTotals == true) it / line.count else it }

    /** What [line] costs in all, or null if the page didn't show it. */
    fun lineTotal(line: CartLine): Double? =
        line.shownPrice?.let { if (pricesAreLineTotals == true) it else it * line.count }

    companion object {
        /** Reads the cart script's "items" answer; null if it isn't one. */
        fun parse(providerKey: String, json: JSONObject, bill: Bill?, readAtMillis: Long): CartContents? {
            val rows = json.optJSONArray("lines") ?: return null
            val lines = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let(CartLine::parse) }
            return CartContents(providerKey, lines, bill, readAtMillis)
        }

        /**
         * [lines] with the units the app put in during this chat marked on them, from its ledger
         * ([owned]) for [site]. A cart page names a product much as its search did, give or take a
         * bracketed part or a brand line, so names are matched loosely.
         */
        fun withOwners(lines: List<CartLine>, owned: List<OwnedUnits>, site: String): List<CartLine> {
            val mine = owned.filter { it.providerKey == site }
            if (mine.isEmpty()) return lines
            val units = IntArray(lines.size)
            for (o in mine) {
                val i = lines.indices.firstOrNull { sameProduct(lines[it].name, o.offer.name) } ?: continue
                units[i] += o.units
            }
            return lines.mapIndexed { i, line -> line.copy(appUnits = units[i].coerceAtMost(line.count)) }
        }

        internal fun sameProduct(a: String, b: String): Boolean {
            val x = key(a)
            val y = key(b)
            if (x.isEmpty() || y.isEmpty()) return false
            if (x == y) return true
            val (short, long) = if (x.length <= y.length) x to y else y to x
            return short.length >= MIN_CONTAINED && long.contains(short)
        }

        /** A name without brackets, punctuation, case or extra spaces. */
        private fun key(name: String): String = name.lowercase(Locale.ROOT)
            .replace(Regex("""\([^)]*\)"""), " ")
            .replace(Regex("""[^\p{L}\p{N}]+"""), " ")
            .trim()

        /**
         * Which way the lines add up to the bill: the item total is at list prices on some sites
         * and at selling prices on others, so each way is tried against both.
         */
        internal fun lineTotals(lines: List<CartLine>, bill: Bill?): Boolean? {
            if (lines.isEmpty() || lines.any { it.shownPrice == null }) return null
            // One unit a line: the price is for one unit and for the line alike.
            if (lines.all { it.count == 1 }) return false
            val targets = listOfNotNull(bill?.itemTotal, bill?.goods).distinct()
            if (targets.isEmpty()) return null
            fun miss(perLine: (CartLine) -> Double) = targets.minOf { abs(it - lines.sumOf(perLine)) }
            val asLines = minOf(miss { it.shownPrice!! }, miss { it.mrp ?: it.shownPrice!! })
            val asUnits = minOf(miss { it.shownPrice!! * it.count }, miss { (it.mrp ?: it.shownPrice!!) * it.count })
            val near = maxOf(ADDS_UP_RUPEES, targets.max() * ADDS_UP_SHARE)
            return when {
                asLines <= near && asLines < asUnits -> true
                asUnits <= near && asUnits < asLines -> false
                else -> null
            }
        }

        /** Names this long or longer match when one holds the other, as a brand line added in front. */
        private const val MIN_CONTAINED = 10
        private const val ADDS_UP_RUPEES = 2.0
        private const val ADDS_UP_SHARE = 0.02
    }
}
