package com.opencompares.android.shopping

import androidx.compose.runtime.mutableStateMapOf
import com.opencompares.android.prices.PageOffers
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/** What the app reads off a site's pages. */
enum class ReadKind { Search, Cart, Bill }

/**
 * A read that doesn't hold together: [code] for reports, [text] for the shopper ("showed
 * prices, but no products could be made out"), after the site's name.
 */
data class ReadIssue(val code: String, val text: String)

/**
 * Checks each read against what the page itself says, so a page the reader can no longer make
 * out (a site changed its layout) is told from a page that really has nothing. The checks use
 * only facts on the page: prices shown, the bill's own total. Nothing is guessed per site.
 */
object ReadChecks {
    /** A page this short didn't draw. */
    private const val BLANK_TEXT = 120
    /** Prices on a page that yields no products: the reader missed them. */
    private const val PRICES_WITHOUT_PRODUCTS = 6
    private const val MIN_FOR_SHAPE_CHECKS = 4

    fun search(page: PageOffers): ReadIssue? {
        if (page.needsLogin || page.needsLocation) return null
        val offers = page.offers
        if (offers.isEmpty()) {
            // Products were read, only all of them the site's other store's.
            if (page.otherStore > 0) return null
            if (page.textLength in 0 until BLANK_TEXT) return ReadIssue("blank", "showed a blank page")
            if (page.scannedPrices >= PRICES_WITHOUT_PRODUCTS) {
                return ReadIssue("prices_no_products", "showed ${page.scannedPrices} prices, but no products could be made out")
            }
            return null
        }
        if (offers.size >= MIN_FOR_SHAPE_CHECKS && offers.count { junkName(it.name) } * 2 > offers.size) {
            return ReadIssue("junk_names", "showed products whose names couldn't be read")
        }
        if (offers.size >= MIN_FOR_SHAPE_CHECKS + 2 && offers.map { it.name.lowercase() }.distinct().size >= MIN_FOR_SHAPE_CHECKS + 2 &&
            offers.map { it.price }.distinct().size == 1
        ) {
            return ReadIssue("one_price", "showed one price for every product")
        }
        return null
    }

    /** A name that is mostly not words: a price, a pack size or a button's label read as the name. */
    internal fun junkName(name: String): Boolean = name.count { it.isLetter() } < 3 ||
        Regex("""^\s*(?:₹|rs\.?)?\s*[\d,.]+\s*(?:g|kg|ml|l|pcs?|off|%)?\s*$""", RegexOption.IGNORE_CASE).matches(name)

    /**
     * A bill whose lines don't come to its amount to pay, or without an item total: its
     * charges can't be told, so they mustn't be noted as the site's fees.
     */
    fun bill(bill: Bill): ReadIssue? {
        if (bill.itemTotal == null) return ReadIssue("no_item_total", "showed a bill without an item total")
        val sum = bill.lines.sumOf { it.amount }
        if (abs(sum - bill.toPay) > maxOf(ADDS_UP_RUPEES, bill.toPay * ADDS_UP_SHARE)) {
            return ReadIssue("bill_sum", "showed a bill whose lines don't add up to its total")
        }
        return null
    }

    /**
     * Cart lines that don't add up to the bill's item total either way (each line's price as
     * one unit's, or as the whole line's): a line was missed or misread.
     */
    fun cart(contents: CartContents): ReadIssue? {
        val bill = contents.bill ?: return null
        if (contents.lines.isEmpty() || contents.lines.any { it.shownPrice == null }) return null
        if (bill.itemTotal == null) return null
        if (contents.pricesAreLineTotals == null) {
            return ReadIssue("lines_vs_bill", "showed cart lines that don't add up to its bill")
        }
        return null
    }

    private const val ADDS_UP_RUPEES = 2.0
    private const val ADDS_UP_SHARE = 0.02
}

/** One read of a site's page and how it went. [detail] is for reports: counts and page shape, nothing personal. */
data class ReadOutcome(
    val site: String,
    val kind: ReadKind,
    val atMillis: Long,
    val issue: ReadIssue?,
    val detail: String = ""
)

/**
 * How reading each site has gone lately, kept on the phone: a site whose latest read of some
 * kind failed its check is in trouble until a read of that kind works again. A report of it
 * can be shared with whoever keeps the reader up to date.
 */
class SiteHealth(private val file: File? = null) {
    private val bySite = mutableStateMapOf<String, List<ReadOutcome>>()

    init {
        runCatching {
            val a = JSONArray(file?.takeIf { it.exists() }?.readText() ?: return@runCatching)
            (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::outcome) }
                .groupBy { it.site }.forEach { (site, list) -> bySite[site] = list.takeLast(KEEP) }
        }
    }

    fun note(outcome: ReadOutcome) {
        bySite[outcome.site] = (bySite[outcome.site].orEmpty() + outcome).takeLast(KEEP)
    }

    /** The JSON to keep on the phone, read here; write it off the main thread. */
    fun toJson(): String = JSONArray().apply { bySite.values.flatten().forEach { put(json(it)) } }.toString()

    val keepFile: File? get() = file

    /**
     * The site's newest failed read, if a read of that kind hasn't worked since and it is
     * recent; null when reading the site looks fine.
     */
    fun trouble(site: String, now: Long = System.currentTimeMillis()): ReadOutcome? =
        bySite[site].orEmpty()
            .groupBy { it.kind }.values.mapNotNull { it.lastOrNull() }
            .filter { it.issue != null && now - it.atMillis < TROUBLE_MS }
            .maxByOrNull { it.atMillis }

    /** A plain-text report of [site]'s recent reads, for the shopper to send on. */
    fun report(site: String, siteName: String, appVersion: String, android: String): String {
        val reads = bySite[site].orEmpty().takeLast(REPORT_READS)
        val time = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ROOT)
        return buildString {
            appendLine("Open Compares $appVersion, Android $android")
            appendLine("Reading problem on $siteName ($site)")
            appendLine()
            for (r in reads.reversed()) {
                append(time.format(java.util.Date(r.atMillis))).append("  ").append(r.kind.name.lowercase()).append("  ")
                appendLine(r.issue?.code ?: "ok")
                if (r.detail.isNotEmpty()) appendLine("    ${r.detail}")
            }
        }.trimEnd()
    }

    private fun json(o: ReadOutcome) = JSONObject().put("site", o.site).put("kind", o.kind.name).put("at", o.atMillis)
        .putOpt("code", o.issue?.code).putOpt("text", o.issue?.text).put("detail", o.detail)

    private fun outcome(o: JSONObject): ReadOutcome? = runCatching {
        val code = if (o.isNull("code")) null else o.getString("code")
        ReadOutcome(
            o.getString("site"), ReadKind.valueOf(o.getString("kind")), o.getLong("at"),
            code?.let { ReadIssue(it, o.optString("text")) }, o.optString("detail")
        )
    }.getOrNull()

    companion object {
        private const val KEEP = 12
        private const val REPORT_READS = 8
        /** A failed read older than this no longer marks the site as in trouble. */
        const val TROUBLE_MS = 3 * 24 * 60 * 60_000L

        /** A search page's counts and shape, for a report: no prices, names or addresses. */
        fun searchDetail(query: String, page: PageOffers): String {
            val path = runCatching { java.net.URI(page.url).let { "${it.host}${it.path}" } }.getOrDefault("")
            return "query \"$query\" · $path · ${page.offers.size} products, ${page.scannedPrices} prices, " +
                "${page.offers.count { it.link != null }} linked, ${page.offers.count { it.canAdd }} addable, text ${page.textLength}" +
                page.probe.joinToString("") { "\n    shape: $it" }
        }
    }
}
