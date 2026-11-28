package com.opencompares.android.shopping

/** A tap under the chat: a message to send, or a step the app takes at once. */
sealed interface QuickReply {
    val label: String

    /** Sends [label] as the shopper's message. */
    data class Say(override val label: String) : QuickReply

    /** Asks to fill the carts with the latest prices and read every site's bill. */
    data object CheckCharges : QuickReply {
        override val label = "Compare final bills"
    }

    /** Opens a site's cart, to order there. */
    data class OpenCart(val providerKey: String, override val label: String) : QuickReply
}

/**
 * What the shopper can tap next, so nobody has to think what to type. Before the first message,
 * examples for the sites that are on; after prices or bills, the steps that follow from them;
 * otherwise the assistant's own suggestions.
 */
object QuickReplies {
    const val MAX = 4

    const val CHEAPER = "Make it cheaper"
    const val ALTERNATIVES = "Find alternatives"
    const val FREE_DELIVERY = "What can I add for free delivery?"

    /** Sites for groceries and daily needs, delivered in minutes; the rest get gadget and home examples. */
    private val QUICK_SITES = setOf("blinkit", "zepto", "instamart", "amazon_now", "flipkart_minutes", "jiomart", "bigbasket", "swiggy")

    private val GROCERY_STARTERS = listOf("Milk, bread and eggs", "Snacks for a party of 10", "Weekly groceries for 2")
    private val GADGET_STARTERS = listOf("Earbuds under ₹2000", "Work from home setup", "1.5 ton AC")

    /** An assistant suggestion to search, which the prices on screen have already done. */
    private val SEARCH_AGAIN = Regex("""^(search|find|check|compare|look)\b.*\b(price|prices|sites?)\b""", RegexOption.IGNORE_CASE)

    /**
     * The quick replies after [entries]. [current] is the latest prices when they are for the
     * list as it is now, the only ones whose extra charges can be checked.
     */
    fun next(entries: List<ChatEntry>, siteKeys: List<String>, current: BasketResult?, siteName: (String) -> String): List<QuickReply> {
        val lastUser = entries.indexOfLast { it is ChatEntry.FromUser }
        if (lastUser < 0) return starters(siteKeys).map { QuickReply.Say(it) }
        val since = entries.drop(lastUser + 1)
        val said = since.filterIsInstance<ChatEntry.FromAssistant>().lastOrNull()?.suggestions.orEmpty()
        // A first look isn't checked prices: nothing is offered for it.
        val replies = when (val card = since.lastOrNull { it is ChatEntry.ResultCard && !it.draft || it is ChatEntry.CartCard }) {
            is ChatEntry.CartCard -> afterBills(card.comparison, siteName)
            // What the assistant suggested before the search, less searching again.
            is ChatEntry.ResultCard -> afterPrices(card.result, current) + said.filterNot { SEARCH_AGAIN.containsMatchIn(it) }.map { QuickReply.Say(it) }
            else -> said.map { QuickReply.Say(it) }
        }
        return replies.distinctBy { it.label.lowercase() }.take(MAX)
    }

    /** Examples to start with: groceries for quick-delivery sites, gadgets for the others, both when both are on. */
    fun starters(siteKeys: List<String>): List<String> {
        val quick = siteKeys.any { it in QUICK_SITES }
        val other = siteKeys.any { it !in QUICK_SITES }
        return when {
            quick && other -> GROCERY_STARTERS.take(2) + GADGET_STARTERS.take(2)
            quick -> GROCERY_STARTERS
            else -> GADGET_STARTERS
        }
    }

    private fun afterPrices(result: BasketResult, current: BasketResult?): List<QuickReply> = buildList {
        if (current === result && result.sites.any { it.found.isNotEmpty() }) add(QuickReply.CheckCharges)
        if (result.items.any { it.options.isNotEmpty() }) add(QuickReply.Say(CHEAPER))
        if (result.unavailable.isNotEmpty()) add(QuickReply.Say(ALTERNATIVES))
    }

    private fun afterBills(comparison: CartComparison, siteName: (String) -> String): List<QuickReply> = buildList {
        val best = comparison.best?.takeIf { comparison.plan?.split != true }
        best?.let { add(QuickReply.OpenCart(it.providerKey, "Open ${siteName(it.providerKey)} cart")) }
        if (best?.bill?.freeDeliveryGap != null) add(QuickReply.Say(FREE_DELIVERY))
        add(QuickReply.Say(CHEAPER))
    }
}
