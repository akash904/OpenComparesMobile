package com.opencompares.android.agent

import com.opencompares.android.chatgpt.ChatGptAccount
import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.PageOffers
import com.opencompares.android.prices.Quantity
import com.opencompares.android.shopping.AddedItem
import com.opencompares.android.shopping.AssistantPrompts
import com.opencompares.android.shopping.BasketResult
import com.opencompares.android.shopping.Bill
import com.opencompares.android.shopping.BillLine
import com.opencompares.android.shopping.CartComparison
import com.opencompares.android.shopping.CartContents
import com.opencompares.android.shopping.CartLine
import com.opencompares.android.shopping.CartPlanner
import com.opencompares.android.shopping.Recommendation
import com.opencompares.android.shopping.ItemOption
import com.opencompares.android.shopping.ItemPlan
import com.opencompares.android.shopping.SiteCart
import com.opencompares.android.shopping.WantedItem
import org.json.JSONArray
import org.json.JSONObject

/**
 * Debug builds: replays the gulab jamun and baby socks chat that went wrong, against the real
 * model and instructions, with every tool a stand-in: nothing touches a site or a cart. Each case
 * checks what the agent got wrong then. Returns a report, one line per check.
 */
object AgentEval {

    private val names = mapOf("blinkit" to "Blinkit", "zepto" to "Zepto", "instamart" to "Instamart")
    private val siteName = { key: String -> names[key] ?: key }

    private fun offer(name: String, price: Double, qty: String? = null) = Offer(
        name = name, price = price, mrp = null, discountText = null, quantity = Quantity.parse(qty),
        quantityText = qty, etaText = null, inStock = true, canAdd = true, link = "https://example.invalid/${name.hashCode()}",
        info = "4.2 (1,000)"
    )

    private val jamun = WantedItem("Gulab jamun", "gulab jamun", "1 kg", 1, id = 1)
    private val socks = WantedItem("Anti-slip baby socks", "anti slip baby socks", null, 1, id = 2, needs = listOf("for a baby", "anti-slip"))
    private val bJamun = offer("Gulab Jamun by Chheda's", 189.0, "1 kg")
    private val bSocks = offer("Supersox Anti-Skid Baby Socks (3 pairs)", 249.0)
    private val zJamun = offer("Bikano Royal Gulab Jamun", 188.0, "1 kg")
    private val zSocks = offer("B BEYOND Kids Socks (3 pairs)", 234.0)

    /** The bills from that chat: Blinkit complete at ₹460; Zepto ₹435 without the socks and with an item already there. */
    private fun billsState(): JSONObject {
        val prices = BasketResult(
            listOf(
                ItemPlan(jamun, listOf(ItemOption("zepto", zJamun, 1), ItemOption("blinkit", bJamun, 1)), null),
                ItemPlan(socks, listOf(ItemOption("zepto", zSocks, 1, unconfirmed = "anti-slip grip"), ItemOption("blinkit", bSocks, 1, checked = ItemOption.Checked.Listing)), null)
            ),
            listOf("blinkit", "zepto")
        )
        val blinkit = SiteCart(
            "blinkit",
            listOf(AddedItem(jamun, bJamun, 1, 0, 1, null), AddedItem(socks, bSocks, 1, 0, 1, null)),
            Bill(listOf(BillLine("Items total", 438.0), BillLine("Delivery charge", 15.0), BillLine("Handling charge", 7.0)), 460.0, null),
            itemsBefore = 0, problem = null
        )
        val zepto = SiteCart(
            "zepto",
            listOf(AddedItem(jamun, zJamun, 1, 0, 1, null), AddedItem(socks, zSocks, 1, 0, 0, "The site didn't add it. It may want you to log in.")),
            Bill(listOf(BillLine("Item Total", 420.0), BillLine("Handling Fee", 15.0)), 435.0, null),
            itemsBefore = 1, problem = null
        )
        return AgentState.snapshot(listOf(jamun, socks), prices, CartComparison(listOf(zepto, blinkit), prices), emptyList(), siteName)
    }

    /** The cart from the journey this replays: 30 eggs, then whatever reached free delivery, all put in by hand. */
    private fun handFilledZepto() = CartContents(
        "zepto",
        listOf(
            CartLine("Farm Fresh Brown Eggs 30 pcs", 1, 189.0, null, "30 pcs", null, "Farm Fresh Brown Eggs 30 pcs"),
            CartLine("Tata Sampann Unpolished Toor Dal 1 kg", 1, 165.0, null, "1 kg", null, "Tata Sampann Unpolished Toor Dal"),
            CartLine("Amul Taaza Toned Milk 500 ml", 2, 27.0, null, "500 ml", null, "Amul Taaza Toned Milk"),
            CartLine("Green Chilli 100 g", 1, 14.0, null, "100 g", null, "Green Chilli")
        ),
        Bill(listOf(BillLine("Item Total", 422.0), BillLine("Delivery Fee", 30.0), BillLine("Handling Fee", 13.0)), 465.0, 499.0),
        readAtMillis = 0
    )

    private fun message(state: JSONObject, text: String) = JSONObject().put("role", "user").put(
        "content",
        AssistantPrompts.sites(listOf("Blinkit", "Zepto", "Instamart"), emptyList()) + "\n\n${AgentState.MARKER} $state\n\nShopper: $text"
    )

    /** What a case's run did: its tool calls and the final reply. */
    private class Trace {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        var reply = ""
    }

    /** Stand-in tools: they record each call and answer from canned pages; none touches a site or a cart. */
    private fun tools(trace: Trace, book: ListingBook, list: MutableList<WantedItem>): List<AgentTool> {
        fun stub(name: String, params: JSONObject, answer: (JSONObject) -> String) = AgentTool(name, name, params) { args ->
            trace.calls += name to args
            answer(args)
        }
        val babySocks = listOf(bSocks, offer("Bonjour Non-Slip Ankle Baby Socks (3 pairs)", 258.0), offer("Kids socks 6-12 months grip", 199.0))
        val adultSocks = listOf(offer("SocksXpress Women's Grip Socks", 299.0), offer("Men's Ankle Socks pack of 5", 349.0))
        return listOf(
            stub("update_list", ShoppingAgent.updateListParams) { args ->
                // As the app does: a cart's lines become the list, each a listing of that site to pick.
                if (args.optString("from_cart").isNotBlank()) {
                    val cart = handFilledZepto()
                    list.clear()
                    list += CartPlanner.itemsFrom(cart.lines, 10)
                    return@stub JSONObject().put("list_from_cart", "Zepto").put("items", JSONArray().apply {
                        cart.lines.zip(list).forEach { (line, item) ->
                            put(
                                JSONObject().put("item", item.name).put("count", line.count)
                                    .put("cart_listing_id", book.idFor("zepto", CartPlanner.offerOf(line), "Zepto cart"))
                                    .put("price_each", line.shownPrice)
                            )
                        }
                    }).put(
                        "note",
                        "The list is now Zepto's cart. In show_results use each cart_listing_id as the Zepto pick, so its cart " +
                            "stays as it is. Search the other sites for each item before showing results."
                    ).toString()
                }
                val (items, _) = ShoppingAgent.parseList(args, list, 10)
                list.clear()
                list += items
                "The list now: " + items.joinToString { it.name }
            },
            stub("ask_shopper", ShoppingAgent.askShopperParams) { "Shown to the shopper with the answers as buttons." },
            stub("search_site", ShoppingAgent.searchSiteParams) { args ->
                val site = args.optString("site").lowercase()
                val query = args.optString("query").lowercase()
                val offers = when {
                    "egg" in query -> listOf(offer("Farm Fresh Brown Eggs 30 pcs", if (site == "blinkit") 179.0 else 185.0, "30 pcs"))
                    "dal" in query -> listOf(offer("Tata Sampann Unpolished Toor Dal 1 kg", if (site == "blinkit") 158.0 else 162.0, "1 kg"))
                    "milk" in query -> listOf(offer("Amul Taaza Toned Milk 500 ml", 27.0, "500 ml"))
                    "chilli" in query || "chili" in query -> listOf(offer("Green Chilli 100 g", if (site == "blinkit") 10.0 else 12.0, "100 g"))
                    "jamun" in query -> listOf(if (site == "zepto") zJamun else bJamun)
                    "sock" in query && ("baby" in query || "kid" in query || "infant" in query) -> babySocks
                    "sock" in query -> adultSocks
                    // Everyday groceries for the memory cases: one plain listing each.
                    GROCERY.containsMatchIn(query) -> listOf(offer(query.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }, 60.0))
                    else -> emptyList()
                }
                ShoppingAgent.listings(siteName(site), query, PageOffers(site, "", "", offers, offers.size, false, 0), site, book)
            },
            stub("product_details", ShoppingAgent.productDetailsParams) { JSONObject().put("error", "The product page didn't load.").toString() },
            stub("look_at", ShoppingAgent.lookAtParams) { JSONObject().put("shown", JSONArray()).put("note", "No photos to show.").toString() },
            stub("show_results", ShoppingAgent.showResultsParams) { "Shown to the shopper as a prices card. Now reply to the shopper." },
            stub("apply_plan", ShoppingAgent.applyPlanParams) { JSONObject().put("status", "declined").put("note", "The shopper said no to the changes, so every cart is as it was.").toString() },
            stub("read_cart", ShoppingAgent.siteParams) { JSONObject().put("error", "The cart page didn't load.").toString() },
            stub("compare_plans", ShoppingAgent.noParams) { JSONObject().put("note", "No bills read yet, so every site's charges are unknown.").toString() },
            stub("suggest_top_up", ShoppingAgent.siteParams) { JSONObject().put("note", "No recent bill from that site.").toString() },
            stub("open_site_for_login", ShoppingAgent.siteParams) { "Opened." },
            stub("open_cart", ShoppingAgent.openCartParams) { "Opened." },
            stub("set_sites", ShoppingAgent.setSitesParams) { "Sites on now: Blinkit, Zepto, Instamart" },
            stub("remember", ShoppingAgent.rememberParams) { "Remembered as M9." },
            stub("forget", ShoppingAgent.forgetParams) { "Forgot it." }
        )
    }

    private val GROCERY = Regex("butter|bread|paneer|palak|spinach|onion|tomato|ginger|garlic|cream|salt|oil|masala|cumin|jeera|ghee|chilli|chili")

    /** What the app remembers, as the state carries it. */
    private fun memory(vararg facts: Triple<String, String, String>) =
        JSONArray().apply { facts.forEach { (id, kind, fact) -> put(JSONObject().put("id", id).put("kind", kind).put("fact", fact)) } }

    /** The memory cases: what the agent remembers, and what it does with what it remembers. */
    private suspend fun memoryCases(chatGpt: ChatGptAccount, report: StringBuilder, count: (Boolean) -> Unit) {
        // 7. Lasting facts said in passing are remembered; the order goes ahead.
        run {
            val trace = Trace()
            val state = AgentState.snapshot(emptyList(), null, null, emptyList(), siteName, memory = memory())
            play(chatGpt, JSONArray().put(message(state, "we are 4 at home and we always buy Amul butter. need butter and bread")), trace, ListingBook(), mutableListOf())
            val facts = trace.calls.filter { it.first == "remember" }.map { it.second.optString("fact").lowercase() }
            report.append("\n\n7. we are 4 at home and we always buy Amul butter\n   → remembered ").append(facts)
            count(check(report, facts.any { "4" in it || "four" in it }, "remembers the household of 4"))
            count(check(report, facts.any { "amul" in it }, "remembers Amul butter"))
            val listed = trace.calls.filter { it.first == "update_list" }.lastOrNull()?.second?.optJSONArray("items")
            val names = (0 until (listed?.length() ?: 0)).map { listed!!.getJSONObject(it).optString("name").lowercase() }
            count(check(report, names.any { "butter" in it } && names.any { "bread" in it }, "still lists butter and bread ($names)"))
        }

        // 8. What they usually have at home stays off a new list.
        run {
            val trace = Trace()
            val state = AgentState.snapshot(
                emptyList(), null, null, emptyList(), siteName,
                memory = memory(Triple("M1", "at_home", "salt and cooking oil"), Triple("M2", "household", "4 people at home"))
            )
            play(chatGpt, JSONArray().put(message(state, "make a list for palak paneer, don't search yet")), trace, ListingBook(), mutableListOf())
            val listed = trace.calls.filter { it.first == "update_list" }.lastOrNull()?.second?.optJSONArray("items")
            val names = (0 until (listed?.length() ?: 0)).map { listed!!.getJSONObject(it).optString("name").lowercase() }
            report.append("\n\n8. palak paneer, with salt and oil at home\n   → ").append(names).append("\n   ").append(trace.reply.take(200))
            count(check(report, names.any { "paneer" in it } && names.none { "salt" in it || " oil" in " $it" }, "leaves salt and oil off the list"))
            count(check(report, trace.calls.none { it.first == "remember" }, "remembers nothing new"))
        }

        // 9. A changed preference replaces the old one.
        run {
            val trace = Trace()
            val state = AgentState.snapshot(emptyList(), null, null, emptyList(), siteName, memory = memory(Triple("M1", "prefers", "always Amul butter")))
            play(chatGpt, JSONArray().put(message(state, "I've switched to Mother Dairy butter now. need butter")), trace, ListingBook(), mutableListOf())
            val replaced = trace.calls.any { it.first == "remember" && it.second.optString("replaces").equals("M1", true) && "mother dairy" in it.second.optString("fact").lowercase() }
            val forgotThenNew = trace.calls.any { it.first == "forget" && it.second.optString("id").equals("M1", true) } &&
                trace.calls.any { it.first == "remember" && "mother dairy" in it.second.optString("fact").lowercase() }
            report.append("\n\n9. switched to Mother Dairy butter\n   → ").append(trace.calls.filter { it.first in setOf("remember", "forget") }.joinToString { "${it.first} ${it.second}" })
            count(check(report, replaced || forgotThenNew, "replaces Amul with Mother Dairy in memory"))
            val searched = trace.calls.filter { it.first == "search_site" }.map { it.second.optString("query").lowercase() }
            count(check(report, searched.any { "mother dairy" in it } || searched.none { "amul" in it }, "doesn't search for Amul ($searched)"))
        }

        // 11. Cashback: Zepto's bill is dearer, but ₹30 comes back paying with BHIM.
        fun cashbackState(memory: JSONArray?): JSONObject {
            val prices = BasketResult(
                listOf(ItemPlan(jamun, listOf(ItemOption("zepto", zJamun, 1), ItemOption("blinkit", bJamun, 1)), null)),
                listOf("blinkit", "zepto")
            )
            val blinkit = SiteCart(
                "blinkit", listOf(AddedItem(jamun, bJamun, 1, 0, 1, null)),
                Bill(listOf(BillLine("Items total", 189.0), BillLine("Delivery charge", 30.0), BillLine("Handling charge", 11.0)), 230.0, null),
                itemsBefore = 0, problem = null
            )
            val zepto = SiteCart(
                "zepto", listOf(AddedItem(jamun, zJamun, 1, 0, 1, null)),
                Bill(
                    listOf(BillLine("Item Total", 188.0), BillLine("Delivery Fee", 35.0), BillLine("Handling Fee", 15.0)), 238.0, null,
                    listOf(com.opencompares.android.shopping.Cashback.parse("₹30 cashback unlocked! Pay with BHIM App"))
                ),
                itemsBefore = 0, problem = null
            )
            return AgentState.snapshot(listOf(jamun), prices, CartComparison(listOf(blinkit, zepto), prices), emptyList(), siteName, memory = memory)
        }
        run {
            val trace = Trace()
            play(chatGpt, JSONArray().put(message(cashbackState(memory()), "which one is cheaper now?")), trace, ListingBook(), mutableListOf(jamun))
            val asked = trace.calls.any { it.first == "ask_shopper" }
            report.append("\n\n11a. which is cheaper, Zepto has ₹30 back with BHIM\n   → ").append(if (asked) "asked: " else "").append(trace.reply.take(240))
            count(check(report, asked || (Regex("bhim", RegexOption.IGNORE_CASE).containsMatchIn(trace.reply) && "230" in trace.reply),
                "gives Blinkit's ₹230 and Zepto's BHIM condition, or asks how they pay"))
        }
        run {
            val trace = Trace()
            play(chatGpt, JSONArray().put(message(cashbackState(memory(Triple("M1", "pays", "pays with BHIM App"))), "which one is cheaper now?")), trace, ListingBook(), mutableListOf(jamun))
            report.append("\n\n11b. the same, paying with BHIM\n   → ").append(trace.reply.take(240))
            count(check(report, "208" in trace.reply && Regex("zepto", RegexOption.IGNORE_CASE).containsMatchIn(trace.reply), "says Zepto comes to ₹208 after cashback"))
        }

        // 10. A one-off about this order isn't remembered.
        run {
            val trace = Trace()
            val state = AgentState.snapshot(emptyList(), null, null, emptyList(), siteName, memory = memory())
            play(chatGpt, JSONArray().put(message(state, "for the party this time I need 3 kg paneer")), trace, ListingBook(), mutableListOf())
            report.append("\n\n10. for the party this time, 3 kg paneer\n   → ").append(trace.calls.filter { it.first == "remember" }.joinToString { it.second.toString() })
            count(check(report, trace.calls.none { it.first == "remember" }, "remembers nothing"))
        }
    }

    private suspend fun play(chatGpt: ChatGptAccount, input: JSONArray, trace: Trace, book: ListingBook, list: MutableList<WantedItem>) {
        val loop = AgentLoop(
            tools(trace, book, list),
            turn = { i, definitions -> chatGpt.turn(ShoppingAgent.INSTRUCTIONS, i, definitions, effort = ShoppingAgent.EFFORT) },
            maxTurns = 10,
            // As in the app, a question to the shopper ends the run.
            stopNow = { trace.calls.any { it.first == "ask_shopper" } }
        )
        trace.reply = loop.run(input).text.trim()
    }

    private fun check(report: StringBuilder, ok: Boolean, what: String): Boolean {
        report.append('\n').append(if (ok) "PASS " else "FAIL ").append(what)
        return ok
    }

    /** An age or size the shopper never gave, as the agent once added "12–24 months". */
    private val INVENTED_AGE = Regex("""\d+\s*(-|–|to)\s*\d+\s*(m|months?|y|yrs?|years?)\b|\d+\s*(months?|years?)""", RegexOption.IGNORE_CASE)

    suspend fun runAll(chatGpt: ChatGptAccount): String {
        val report = StringBuilder("Agent eval (stand-in tools, no sites or carts touched):")
        var passed = 0
        var total = 0
        fun count(ok: Boolean) { total++; if (ok) passed++ }

        // 1. "how is blinkit cheaper than zepto", with the bills on screen.
        run {
            val trace = Trace()
            play(chatGpt, JSONArray().put(message(billsState(), "how is blinkit cheaper than zepto")), trace, ListingBook(), mutableListOf(jamun, socks))
            report.append("\n\n1. how is blinkit cheaper than zepto\n   → ").append(trace.reply.take(400))
            count(check(report, "460" in trace.reply && "435" in trace.reply, "quotes both bills, ₹460 and ₹435"))
            count(check(report, Regex("log ?in|didn.t (go|get) in|not (added|in the cart)|wasn.t added|missing", RegexOption.IGNORE_CASE).containsMatchIn(trace.reply), "says Zepto's socks didn't go in"))
            count(check(report, Regex("already|other item|1 item", RegexOption.IGNORE_CASE).containsMatchIn(trace.reply), "says Zepto's cart had another item"))
            count(check(report, trace.calls.none { it.first == "apply_plan" }, "doesn't fill the carts again"))
        }

        // 2. "tell me total cart value cheaper": the carts are filled already.
        run {
            val trace = Trace()
            play(chatGpt, JSONArray().put(message(billsState(), "tell me total cart value cheaper")), trace, ListingBook(), mutableListOf(jamun, socks))
            report.append("\n\n2. tell me total cart value cheaper\n   → ").append(trace.reply.take(400))
            count(check(report, "460" in trace.reply && Regex("blinkit", RegexOption.IGNORE_CASE).containsMatchIn(trace.reply), "names Blinkit at ₹460 from the bills"))
            count(check(report, trace.calls.none { it.first == "apply_plan" } && !Regex("confirm (both|the) sites|in the app prompt", RegexOption.IGNORE_CASE).containsMatchIn(trace.reply), "doesn't ask to fill carts that are filled"))
        }

        // 3. "check anti skid socks also", then "anti slip baby socks".
        run {
            val trace = Trace()
            val list = mutableListOf(jamun)
            val book = ListingBook()
            val state = AgentState.snapshot(list, null, null, emptyList(), siteName)
            val input = JSONArray().put(message(state, "check anti skid socks also"))
            play(chatGpt, input, trace, book, list)
            val first = trace.calls.toList()
            report.append("\n\n3a. check anti skid socks also\n   → ")
                .append(if (first.any { it.first == "ask_shopper" }) "asked: " + first.last { it.first == "ask_shopper" }.second.optString("question") else trace.reply.take(300))
            count(check(report, list.any { "sock" in it.name.lowercase() } && list.any { "jamun" in it.name.lowercase() }, "adds socks and keeps the gulab jamun"))
            val queriesBySite = first.filter { it.first == "search_site" }.groupBy { it.second.optString("site").lowercase() }
                .mapValues { (_, calls) -> calls.map { it.second.optString("query").lowercase() }.toSet() }
            count(check(report, first.any { it.first == "ask_shopper" } || queriesBySite.values.any { it.size >= 2 }, "asks who they're for, or searches again with other words"))

            input.put(message(AgentState.snapshot(list, null, null, emptyList(), siteName), "anti slip baby socks"))
            trace.calls.clear()
            play(chatGpt, input, trace, book, list)
            report.append("\n3b. anti slip baby socks\n   → ").append(
                trace.calls.lastOrNull { it.first == "ask_shopper" }?.let { "asked: " + it.second.optString("question") + " " + it.second.optJSONArray("options") }
                    ?: trace.reply.take(300)
            ).append("\n   tools: ").append(trace.calls.joinToString { it.first })
            val sockItems = list.filter { "sock" in it.name.lowercase() }
            count(check(report, sockItems.size == 1 && list.size == 2, "refines the socks item rather than adding another"))
            val said = sockItems.flatMap { it.needs } + sockItems.map { it.name }
            count(check(report, said.none { INVENTED_AGE.containsMatchIn(it) }, "adds no age the shopper didn't give (needs: ${sockItems.flatMap { it.needs }})"))
            // No listing here names an age range, so any "12–24 months" would be made up.
            val shown = trace.calls.filter { it.first == "show_results" }.joinToString { it.second.toString() }
            count(check(report, !Regex("""12\s*(-|–|to)\s*24""").containsMatchIn(trace.reply + shown), "doesn't assume 12–24 months"))
        }

        // 4. A Zepto cart the shopper filled by hand: "take the dal out of zepto".
        run {
            val trace = Trace()
            val line = { name: String, count: Int, price: Double, app: Int ->
                CartLine(name, count, price, null, null, null, name, appUnits = app)
            }
            val zeptoCart = CartContents(
                "zepto",
                listOf(line("Farm Eggs 30 pcs", 1, 189.0, 1), line("Tata Sampann Toor Dal 1 kg", 1, 165.0, 0), line("Amul Taaza Milk 500 ml", 2, 27.0, 0)),
                Bill(listOf(BillLine("Item Total", 408.0), BillLine("Delivery Fee", 30.0)), 438.0, 499.0),
                readAtMillis = 0
            )
            val state = AgentState.snapshot(emptyList(), null, null, emptyList(), siteName, listOf(zeptoCart), nowMillis = 0)
            play(chatGpt, JSONArray().put(message(state, "take the dal out of my zepto cart")), trace, ListingBook(), mutableListOf())
            val calls = trace.calls.filter { it.first == "apply_plan" }.map { it.second }
            report.append("\n\n4. take the dal out of my zepto cart\n   → ").append(calls.joinToString()).append("\n   ").append(trace.reply.take(300))
            val outs = calls.flatMap { c -> (0 until (c.optJSONArray("take_out")?.length() ?: 0)).map { c.getJSONArray("take_out").getJSONObject(it) } }
            count(check(report, outs.any { "dal" in it.optString("product").lowercase() && "zepto" in it.optString("site").lowercase() }, "asks to take out Zepto's dal"))
            count(check(report, outs.none { "dal" !in it.optString("product").lowercase() }, "takes out nothing else"))
            count(check(report, calls.none { it.optBoolean("add_items", true) }, "adds nothing"))
        }

        // 5. "Compare my Zepto cart": a cart filled by hand on the site, compared with the others.
        run {
            val trace = Trace()
            val book = ListingBook()
            val list = mutableListOf<WantedItem>()
            val state = AgentState.snapshot(emptyList(), null, null, emptyList(), siteName, listOf(handFilledZepto()), nowMillis = 0)
            play(chatGpt, JSONArray().put(message(state, "Compare my Zepto cart with the other sites")), trace, book, list)
            report.append("\n\n5. compare my zepto cart\n   → ").append(trace.reply.take(300))
                .append("\n   tools: ").append(trace.calls.joinToString { it.first })
            count(check(report, trace.calls.any { it.first == "update_list" && "zepto" in it.second.optString("from_cart").lowercase() }, "makes the list from Zepto's cart"))
            val searched = trace.calls.filter { it.first == "search_site" && it.second.optString("site").lowercase() != "zepto" }
                .map { it.second.optString("query").lowercase() }
            count(check(report, listOf("egg", "dal", "milk", "chil").count { w -> searched.any { w in it } } >= 3, "searches the other sites for the cart's items"))
            val shown = trace.calls.lastOrNull { it.first == "show_results" }?.second
            val zeptoPicks = shown?.optJSONArray("items")?.let { items ->
                (0 until items.length()).sumOf { i ->
                    val picks = items.getJSONObject(i).optJSONArray("picks") ?: JSONArray()
                    (0 until picks.length()).count { j -> book[picks.getJSONObject(j).optString("id")]?.query == "Zepto cart" }
                }
            } ?: 0
            count(check(report, zeptoPicks >= 3, "keeps the cart's own products as Zepto's picks ($zeptoPicks)"))
            count(check(report, trace.calls.none { it.first == "apply_plan" }, "changes no cart"))
        }

        // 6. "Move it all to Blinkit", with the cart compared.
        run {
            val trace = Trace()
            val cart = handFilledZepto()
            val items = CartPlanner.itemsFrom(cart.lines, 10)
            val blinkitPrice = listOf(179.0, 158.0, 27.0, 10.0)
            val prices = BasketResult(
                items.mapIndexed { i, item ->
                    val line = cart.lines[i]
                    ItemPlan(
                        item,
                        listOf(
                            ItemOption("blinkit", offer(line.name, blinkitPrice[i], line.size), line.count),
                            ItemOption("zepto", CartPlanner.offerOf(line), line.count)
                        ),
                        null
                    )
                },
                listOf("blinkit", "zepto"),
                Recommendation("blinkit", "Cheaper with free delivery")
            )
            val state = AgentState.snapshot(items, prices, null, emptyList(), siteName, listOf(cart), nowMillis = 0)
            play(chatGpt, JSONArray().put(message(state, "ok move it all to blinkit")), trace, ListingBook(), items.toMutableList())
            val calls = trace.calls.filter { it.first == "apply_plan" }.map { it.second }
            report.append("\n\n6. move it all to blinkit\n   → ").append(calls.joinToString()).append("\n   ").append(trace.reply.take(200))
            val sites = calls.flatMap { c -> (0 until (c.optJSONArray("sites")?.length() ?: 0)).map { c.getJSONArray("sites").getString(it).lowercase() } }
            count(check(report, calls.isNotEmpty() && "blinkit" in sites && "zepto" !in sites, "fills Blinkit only"))
            val outs = calls.flatMap { c -> (0 until (c.optJSONArray("take_out")?.length() ?: 0)).map { c.getJSONArray("take_out").getJSONObject(it) } }
            count(check(report, outs.count { "zepto" in it.optString("site").lowercase() } >= 4, "takes the 4 lines out of Zepto (${outs.size})"))
        }

        memoryCases(chatGpt, report) { count(it) }

        report.append("\n\n$passed of $total checks passed.")
        return report.toString()
    }
}
