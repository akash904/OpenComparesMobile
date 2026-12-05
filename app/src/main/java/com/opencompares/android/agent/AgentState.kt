package com.opencompares.android.agent

import com.opencompares.android.shopping.BasketResult
import com.opencompares.android.shopping.CartComparison
import com.opencompares.android.shopping.BuyPlan
import com.opencompares.android.shopping.CartContents
import com.opencompares.android.shopping.PlanCalculator
import com.opencompares.android.shopping.PlanPart
import com.opencompares.android.shopping.SiteCart
import com.opencompares.android.shopping.WantedItem
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

/**
 * What the app knows about the chat right now, as the agent reads it with each message: the
 * list, the prices card in use, and the carts the app filled with their real bills. The app
 * keeps this, not the agent's memory of earlier tool results, so the agent answers about
 * totals and carts from the same numbers the shopper sees, even after buttons were tapped.
 */
object AgentState {

    /** Starts the snapshot inside the shopper's message, so older ones can be found and cut. */
    const val MARKER = "App state now:"

    fun snapshot(
        list: List<WantedItem>,
        prices: BasketResult?,
        carts: CartComparison?,
        /** Carts the app has since taken its own items back out of. */
        takenOut: List<SiteCart>,
        siteName: (String) -> String,
        /** What each site's cart held when the app last read its cart page, whoever filled it. */
        contents: List<CartContents> = emptyList(),
        nowMillis: Long = System.currentTimeMillis(),
        /** What the app remembers about the shopper ({id, kind, fact} each); null when memory is off. */
        memory: JSONArray? = null
    ): JSONObject = JSONObject()
        .putOpt("memory", memory)
        .put("list", JSONArray().apply { list.forEach { put(item(it)) } })
        .put("prices", prices?.let { prices(it, list, siteName) } ?: JSONObject.NULL)
        .put("carts", carts?.let { carts(it, list, takenOut, siteName) } ?: JSONObject.NULL)
        .put("cart_contents", JSONArray().apply {
            contents.forEach { c ->
                put(contents(c).put("site", siteName(c.providerKey)).put("read_minutes_ago", (nowMillis - c.readAtMillis) / 60_000))
            }
        })

    /**
     * Everything one site's cart held when read, line by line, with who put each unit in. A
     * unit price is null when the page's prices can't be told apart from line totals.
     */
    fun contents(c: CartContents): JSONObject {
        val known = c.pricesAreLineTotals != null || c.lines.all { it.count == 1 }
        return JSONObject()
            .put("empty", c.lines.isEmpty())
            .put("units", c.units)
            .put("lines", JSONArray().apply {
                c.lines.forEach { line ->
                    put(
                        JSONObject()
                            .put("product", line.name)
                            .put("pack", line.size ?: JSONObject.NULL)
                            .put("count", line.count)
                            .put("unit_price", (if (known) c.unitPrice(line) else null)?.let { rupees(it) } ?: JSONObject.NULL)
                            .put("price_shown", line.shownPrice?.let { rupees(it) } ?: JSONObject.NULL)
                            .put("added_by_app", line.appUnits)
                            .put("added_by_shopper", line.shopperUnits)
                    )
                }
            })
            .put("to_pay", c.bill?.let { rupees(it.toPay) } ?: JSONObject.NULL)
            .put("after_sure_cashback", c.bill?.let { rupees(it.afterCashback) } ?: JSONObject.NULL)
            .put("items_total", c.bill?.itemTotal?.let { rupees(it) } ?: JSONObject.NULL)
            .put("charges", JSONArray().apply {
                c.bill?.charges?.forEach { put(JSONObject().put("label", it.label).put("amount", rupees(it.amount))) }
            })
            .put("free_delivery_above", c.bill?.freeDeliveryAbove?.let { rupees(it) } ?: JSONObject.NULL)
            .put("short_of_free_delivery", c.bill?.freeDeliveryGap?.let { rupees(it) } ?: JSONObject.NULL)
            .put("cashback", cashback(c.bill))
    }

    /** A bill's cashback offers, apart from what it says to pay: each as the site said it, read. */
    fun cashback(bill: com.opencompares.android.shopping.Bill?): JSONArray = JSONArray().apply {
        bill?.cashback?.forEach { c ->
            put(
                JSONObject()
                    .put("offer", c.text)
                    .put("amount_back", c.amount?.let { rupees(it) } ?: JSONObject.NULL)
                    .put("up_to", c.upTo)
                    .put("unlocked", c.unlocked)
                    .put("pay_with", c.payWith ?: JSONObject.NULL)
                    .put("order_above", c.above?.let { rupees(it) } ?: JSONObject.NULL)
                    .put("sure", c.certain)
            )
        }
    }

    private fun item(item: WantedItem): JSONObject = JSONObject()
        .put("item", item.name)
        .put("amount", item.amountText.ifEmpty { JSONObject.NULL })
        .put("needs", JSONArray(item.needs))
        .put("avoid", JSONArray(item.avoid))
        .put("open", JSONArray(item.open))

    /** The prices card in use: each item's pick per site, and each site's total before charges. */
    private fun prices(result: BasketResult, list: List<WantedItem>, siteName: (String) -> String): JSONObject = JSONObject()
        .put("about", "Item prices only, before delivery and other charges. Each item's pick on each site, as on the prices card.")
        .put("for_current_list", result.items.map { it.item } == list)
        .put("items", JSONArray().apply {
            result.items.forEach { plan ->
                put(
                    JSONObject()
                        .put("item", plan.item.name)
                        .put("picks", JSONArray().apply {
                            plan.options.forEach { o ->
                                put(
                                    JSONObject()
                                        .put("site", siteName(o.providerKey))
                                        .put("product", o.offer.name)
                                        .put("packs", o.packs)
                                        .put("cost", rupees(o.cost))
                                        .put("checked", o.checked?.name?.lowercase() ?: JSONObject.NULL)
                                        .put("unconfirmed", o.unconfirmed ?: JSONObject.NULL)
                                )
                            }
                        })
                )
            }
        })
        .put("recommended", result.recommended?.let { r ->
            JSONObject().put("site", r.providerKey?.let(siteName) ?: "split the order").put("reason", r.reason)
        } ?: JSONObject.NULL)
        .put("site_totals", JSONArray().apply {
            result.sites.filter { it.found.isNotEmpty() }.forEach { s ->
                put(
                    JSONObject()
                        .put("site", siteName(s.providerKey))
                        .put("items_cost", rupees(s.subtotal))
                        .put("missing", JSONArray(s.missing.map { it.name }))
                )
            }
        })

    /**
     * The carts the app filled last, with each site's bill as its cart page showed it. A bill
     * compares only when its cart holds every listed item and nothing else; the agent is told
     * which do and why the others don't.
     */
    fun carts(
        comparison: CartComparison,
        list: List<WantedItem>,
        takenOut: List<SiteCart>,
        siteName: (String) -> String
    ): JSONObject {
        val out = JSONObject()
            .put(
                "about",
                "Each site's real bill, read from its cart after the app filled it. Only bills marked comparable compare: " +
                    "their cart holds every item on the list and nothing else."
            )
            .put("for_current_list", comparison.result.items.map { it.item } == list)
            .put("sites", JSONArray().apply {
                comparison.carts.forEach { cart -> put(cart(cart, comparison, takenOut, siteName)) }
            })
        out.put("cheapest_comparable", comparison.best?.let { best ->
            JSONObject().put("site", siteName(best.providerKey)).put("to_pay", rupees(best.bill!!.toPay))
                .put("after_sure_cashback", rupees(best.bill.afterCashback))
        } ?: JSONObject.NULL)
        out.put("cheapest_plan", comparison.plan?.let { plan ->
            JSONObject()
                .put("about", "The cheapest way to buy what the carts took, each site's charges included; split only when it saves enough.")
                .put("total", rupees(plan.total))
                .put("parts", JSONArray().apply {
                    plan.parts.forEach { part ->
                        put(
                            JSONObject()
                                .put("site", siteName(part.providerKey))
                                .put("items", JSONArray(part.lines.map { it.item.name }))
                                .put("items_cost", rupees(part.items))
                                .put("charges", rupees(part.charges))
                                .put("cashback", rupees(part.cashback))
                        )
                    }
                })
                .put("leaves_out", JSONArray(comparison.notInPlan.map { it.name }))
        } ?: JSONObject.NULL)
        return out
    }

    private fun cart(cart: SiteCart, comparison: CartComparison, takenOut: List<SiteCart>, siteName: (String) -> String): JSONObject {
        val bill = cart.bill
        val comparable = cart in comparison.comparable
        // Every reason, not just the first: a cart can miss an item and hold others too.
        val why = if (comparable) null else buildList {
            if (bill == null) add("The bill couldn't be read.")
            val short = cart.items.filter { !it.complete }.map { it.item.name }
            if (short.isNotEmpty()) add("Not all of ${short.joinToString()} went in; see lines.")
            val notOnSite = comparison.result.items
                .filter { plan -> plan.options.isNotEmpty() && cart.items.none { it.item.id == plan.item.id && it.item.name == plan.item.name } }
                .map { it.item.name }
            if (notOnSite.isNotEmpty()) add("Not picked on this site, so not in this cart: ${notOnSite.joinToString()}.")
            if (cart.otherItems > 0) add("The cart also holds ${cart.otherItems} item${if (cart.otherItems == 1) "" else "s"} the shopper had in it before; they're in this bill.")
            cart.problem?.let { add(it) }
        }.joinToString(" ").ifEmpty { "Its cart doesn't hold exactly the list." }
        return JSONObject()
            .put("site", siteName(cart.providerKey))
            .put("to_pay", bill?.let { rupees(it.toPay) } ?: JSONObject.NULL)
            .put("after_sure_cashback", bill?.let { rupees(it.afterCashback) } ?: JSONObject.NULL)
            .put("items_total", bill?.itemTotal?.let { rupees(it) } ?: JSONObject.NULL)
            .put("charges", JSONArray().apply {
                bill?.charges?.forEach { put(JSONObject().put("label", it.label).put("amount", rupees(it.amount))) }
            })
            .put("free_delivery_above", bill?.freeDeliveryAbove?.let { rupees(it) } ?: JSONObject.NULL)
            .put("cashback", cashback(bill))
            .put("comparable", comparable)
            .put("why_not_comparable", why ?: JSONObject.NULL)
            .put("lines", JSONArray().apply {
                cart.items.forEach { a ->
                    put(
                        JSONObject()
                            .put("item", a.item.name)
                            .put("product", a.offer.name)
                            .put("wanted", a.wanted)
                            .put("in_cart", a.inCart)
                            .put("added_by_app", a.addedByApp)
                            .put("shoppers_own_product", a.yours)
                            .put("problem", a.problem ?: JSONObject.NULL)
                    )
                }
            })
            .put("other_items_in_cart", cart.otherItems)
            .put("problem", cart.problem ?: JSONObject.NULL)
            .put("app_items_taken_out_since", takenOut.any { it === cart })
    }

    /** compare_plans: ways to buy the list, cheapest first, with each site's charges as far as they are known. */
    fun plans(plans: List<BuyPlan>, siteName: (String) -> String, nowMillis: Long): JSONObject = JSONObject()
        .put(
            "about",
            "Ways to buy the prices card's items, cheapest first, item prices plus each site's charges estimated from " +
                "bills it showed lately. charges_known false: no bill from that site yet, so its charges count as 0 and " +
                "the total is too low. sure false: partly a guess. Fees change by the hour: fees_fresh false means the " +
                "bill they come from is over an hour old, so say when it was read. Only a filled cart's bill is exact."
        )
        .put("plans", JSONArray().apply {
            plans.take(MAX_PLANS).forEach { plan ->
                put(
                    JSONObject()
                        .put("how", if (plan.split) "Split: " + PlanCalculator.describe(plan, siteName) else "All on " + siteName(plan.parts.single().providerKey))
                        .put("total", rupees(plan.total))
                        .put("missing", JSONArray(plan.missing.map { it.name }))
                        .put("parts", JSONArray().apply { plan.parts.forEach { put(part(it, siteName, nowMillis)) } })
                )
            }
        })

    fun part(p: PlanPart, siteName: (String) -> String, nowMillis: Long): JSONObject {
        val f = p.fees
        return JSONObject()
            .put("site", siteName(p.providerKey))
            .put("items", JSONArray(p.lines.map { (item, o) -> "${item.name}: ${o.offer.name} ×${o.packs}" }))
            .put("items_cost", rupees(p.goods))
            .put("charges_known", f != null)
            .put("charges", f?.let { rupees(it.charges) } ?: JSONObject.NULL)
            .put("delivery", f?.let { rupees(it.delivery) } ?: JSONObject.NULL)
            .put("sure", f?.sure ?: false)
            .put("free_delivery_above", f?.freeDeliveryAbove?.let { rupees(it) } ?: JSONObject.NULL)
            .put("short_of_free_delivery", f?.shortOfFreeDelivery?.let { rupees(it) } ?: JSONObject.NULL)
            .put("cashback", f?.cashback?.takeIf { it >= 0.5 }?.let { rupees(it) } ?: JSONObject.NULL)
            .put("cashback_offer", f?.cashbackAbove?.let { "${rupees(f.cashbackOffered ?: 0.0)} back on orders of ${rupees(it)} or more" } ?: JSONObject.NULL)
            .put("short_of_cashback", f?.shortOfCashback?.let { rupees(it) } ?: JSONObject.NULL)
            .put("fees_from_bill_minutes_ago", f?.let { (nowMillis - it.fromMillis) / 60_000 } ?: JSONObject.NULL)
            .put("fees_fresh", f?.fresh ?: false)
    }

    private const val MAX_PLANS = 6

    /** Whole rupees when there are no paise, so the agent reads 460, not 460.0. */
    fun rupees(amount: Double): Any {
        val paise = (amount * 100).roundToLong()
        return if (paise % 100 == 0L) paise / 100 else paise / 100.0
    }
}
