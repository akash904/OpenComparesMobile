package com.opencompares.android.shopping

import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.PageOffers
import com.opencompares.android.prices.Quantity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CartTest {

    // Bills read from the Note10 Lite on 2026-11-22.
    private val blinkitJson = """{"found":true,"rows":[{"label":"Items total","amount":37},{"label":"Delivery charge","amount":35},
        {"label":"Handling charge","amount":10},{"label":"Small cart charge","amount":25}],"toPay":107,"freeDeliveryAbove":null}"""
    private val zeptoJson = """{"found":true,"rows":[{"label":"Item Total","amount":100},{"label":"Delivery Fee","amount":30},
        {"label":"Handling Fee","amount":13}],"toPay":143,"freeDeliveryAbove":199}"""

    @Test
    fun billsParseWithTheirCharges() {
        val b = BillParser.parse(JSONObject(blinkitJson))!!
        assertEquals(37.0, b.itemTotal!!, 0.0)
        assertEquals(107.0, b.toPay, 0.0)
        assertEquals(70.0, b.extra!!, 0.0)
        assertEquals(
            listOf(ChargeKind.Delivery, ChargeKind.Handling, ChargeKind.SmallCart),
            b.charges.map { it.kind }
        )
        val z = BillParser.parse(JSONObject(zeptoJson))!!
        assertEquals(199.0, z.freeDeliveryAbove!!, 0.0)
        assertEquals(43.0, z.extra!!, 0.0)
    }

    @Test
    fun amazonAndFlipkartBillsParse() {
        // Read from Amazon Now and Flipkart Minutes on 2026-11-23.
        val amazon = BillParser.parse(JSONObject("""{"found":true,"rows":[{"label":"Items total","amount":26},
            {"label":"Handling fee","amount":0},{"label":"Delivery fee","amount":30}],"toPay":56,"freeDeliveryAbove":99}"""))!!
        assertEquals(26.0, amazon.itemTotal!!, 0.0)
        assertEquals(30.0, amazon.extra!!, 0.0)
        assertEquals(99.0, amazon.freeDeliveryAbove!!, 0.0)

        val flipkart = BillParser.parse(JSONObject("""{"found":true,"rows":[{"label":"Price (1 item)","amount":102},
            {"label":"Discount","amount":-44},{"label":"Handling fee","amount":30}],"toPay":88,"freeDeliveryAbove":null}"""))!!
        assertEquals(ChargeKind.Items, flipkart.lines[0].kind)
        assertEquals(ChargeKind.Discount, flipkart.lines[1].kind)
        assertEquals(88.0, flipkart.toPay, 0.0)
        // ₹102 list price less ₹44 off is ₹58 of items; the ₹30 handling fee is the charge, not ₹-14.
        assertEquals(-44.0, flipkart.discounts, 0.0)
        assertEquals(30.0, flipkart.extra!!, 0.0)
    }

    @Test
    fun marketplaceBills() {
        // Amazon.in's cart, and Flipkart's price details after "View price details".
        val amazon = BillParser.parse(JSONObject("""{"found":true,"rows":[{"label":"Items","amount":1349},
            {"label":"Delivery","amount":0},{"label":"Marketplace Fee","amount":5}],"toPay":1354,"freeDeliveryAbove":null}"""))!!
        assertEquals(1349.0, amazon.itemTotal!!, 0.0)
        assertEquals(ChargeKind.Platform, amazon.lines[2].kind)
        assertEquals(5.0, amazon.extra!!, 0.0)

        val flipkart = BillParser.parse(JSONObject("""{"found":true,"rows":[{"label":"Selling Price","amount":1862},
            {"label":"Fees","amount":41},{"label":"Discounts","amount":-219}],"toPay":1684,"freeDeliveryAbove":null}"""))!!
        assertEquals(1862.0, flipkart.itemTotal!!, 0.0)
        assertEquals(41.0, flipkart.extra!!, 0.0)
    }

    @Test
    fun flipkartMinutesProductsOpenTheMinutesTab() {
        val cart = "https://www.flipkart.com/viewcart?marketplace=FLIPKART"
        val minutes = "https://www.flipkart.com/x/p/itm1?pid=A&marketplace=HYPERLOCAL&q=trimmer"
        val main = "https://www.flipkart.com/y/p/itm2?pid=B&marketplace=FLIPKART"
        assertEquals("https://www.flipkart.com/viewcart?marketplace=HYPERLOCAL", cartTab(cart, listOf(minutes)))
        assertEquals(cart, cartTab(cart, listOf(main)))
        // Mixed, unknown or nothing added: the site's own cart page.
        assertEquals(cart, cartTab(cart, listOf(minutes, main)))
        assertEquals(cart, cartTab(cart, listOf(minutes, "https://www.flipkart.com/z/p/itm3")))
        assertEquals(cart, cartTab(cart, emptyList()))
        // A cart page without tabs stays as it is.
        assertEquals("https://www.amazon.in/gp/cart/view.html", cartTab("https://www.amazon.in/gp/cart/view.html", listOf(minutes)))
    }

    @Test
    fun noBillOnThePageIsNull() {
        assertNull(BillParser.parse(JSONObject("""{"found":false,"rows":[],"toPay":null}""")))
    }

    @Test
    fun chargeKindsFromLabels() {
        assertEquals(ChargeKind.Items, BillLine("Sub Total", 200.0).kind)
        assertEquals(ChargeKind.Platform, BillLine("Platform fee", 2.0).kind)
        assertEquals(ChargeKind.Surge, BillLine("Rain fee", 20.0).kind)
        assertEquals(ChargeKind.Discount, BillLine("Coupon discount", -30.0).kind)
        assertEquals(ChargeKind.Discount, BillLine("Something", -5.0).kind)
        assertEquals(ChargeKind.SmallCart, BillLine("Small order fee", 15.0).kind)
    }

    @Test
    fun cardStateParses() {
        val s = CardState.parse(JSONObject("""{"found":true,"count":2,"canAdd":false,"canPlus":true,"outOfStock":false}"""))
        assertTrue(s.found)
        assertEquals(2, s.count)
        assertTrue(s.canPlus)
        assertFalse(s.nowOnly)
        // An Amazon.in product page that only Amazon Now delivers.
        assertTrue(CardState.parse(JSONObject("""{"found":false,"count":0,"canAdd":false,"nowOnly":true}""")).nowOnly)
    }

    @Test
    fun cartLinesParse() {
        val lines = CartLines.parse(JSONObject("""{"lines":2,"units":3,"pressed":true}"""))
        assertEquals(CartLines(2, 3, true), lines)
        assertEquals(CartLines(0, 0, false), CartLines.parse(JSONObject("{}")))
    }

    @Test
    fun emptiedCartsDescribeThemselves() {
        assertEquals("Zepto: emptied, took out 3 items.", EmptiedCart("zepto", removed = 3, left = 0).describe("Zepto"))
        assertEquals("Blinkit: already empty.", EmptiedCart("blinkit", 0, 0, wasEmpty = true).describe("Blinkit"))
        assertEquals(
            "Amazon Now: took out 1 item, 2 items still there. Open its cart to remove the rest.",
            EmptiedCart("amazon", removed = 1, left = 2).describe("Amazon Now")
        )
        assertEquals("Instamart: no cart.", EmptiedCart("instamart", 0, 0, problem = "no cart.").describe("Instamart"))
    }

    private fun offer(name: String, price: Double, qty: String) = Offer(
        name = name, price = price, mrp = null, discountText = null, quantity = Quantity.parse(qty),
        quantityText = qty, etaText = null, inStock = true, canAdd = true, link = null
    )

    private fun page(key: String, vararg offers: Offer) = PageOffers(key, "", "", offers.toList(), offers.size, false, 0)

    private fun added(item: WantedItem, offer: Offer, wanted: Int = 1, inCart: Int = wanted) =
        AddedItem(item, offer, wanted, before = 0, inCart = inCart, problem = null)

    @Test
    fun theCheapestBillWinsAndAPricierSplitIsCalledOut() {
        val milk = WantedItem("Milk", "milk", "1 l", 1)
        val eggs = WantedItem("Eggs", "eggs", "6 pcs", 1)
        val bMilk = offer("Milk", 60.0, "1 l")
        val zMilk = offer("Milk", 56.0, "1 l")
        val bEggs = offer("Eggs", 50.0, "6 pcs")
        val zEggs = offer("Eggs", 55.0, "6 pcs")
        val searches = listOf(
            ItemSearch(milk, listOf(page("blinkit", bMilk), page("zepto", zMilk))),
            ItemSearch(eggs, listOf(page("blinkit", bEggs), page("zepto", zEggs)))
        )
        val p = MatchPrompts.build(searches) { it }
        val m = MatchParser.parse("""{"items":[{"item":1,"ids":["1a1","1b1"]},{"item":2,"ids":["2a1","2b1"]}]}""", p)
        val result = BasketResult.from(searches, m, listOf("blinkit", "zepto"))
        // By item price alone, the split (Zepto milk 56 + Blinkit eggs 50 = 106) looks best.
        assertEquals(106.0, result.cheapestSplitTotal, 0.0)

        val blinkit = SiteCart(
            "blinkit", listOf(added(milk, bMilk), added(eggs, bEggs)),
            Bill(listOf(BillLine("Items total", 110.0), BillLine("Delivery charge", 30.0)), 140.0, null), 0, null
        )
        val zepto = SiteCart(
            "zepto", listOf(added(milk, zMilk), added(eggs, zEggs)),
            Bill(listOf(BillLine("Item Total", 111.0), BillLine("Delivery Fee", 0.0), BillLine("Handling Fee", 13.0)), 124.0, 199.0), 0, null
        )
        val c = CartComparison(listOf(blinkit, zepto), result)
        assertEquals("zepto", c.best!!.providerKey)
        // The card says how much the best one saves against the next.
        assertEquals("blinkit", c.runnerUp!!.providerKey)
        // Split: 56 + 13 (Zepto's charges) + 50 + 30 (Blinkit's) = 149, so all on Zepto (124) is the plan.
        assertEquals(listOf("zepto"), c.plan!!.parts.map { it.providerKey })
        assertEquals(124.0, c.plan!!.total, 0.0)
        assertNull(c.splitSaving)
        assertTrue(c.splitNotWorthIt)
        // Blinkit's items cost less (110 against 111), but its charges make the order dearer.
        assertEquals("blinkit", c.cheaperItems!!.providerKey)
        // Nothing to take out when the plan is one cart: the other cart loses all it was given.
        assertEquals(mapOf("blinkit" to listOf(bMilk to 1, bEggs to 1)), c.removalsForPlan())
    }

    @Test
    fun aSplitThatSavesEnoughIsThePlan() {
        val milk = WantedItem("Milk", "milk", "1 l", 1, id = 1)
        val eggs = WantedItem("Eggs", "eggs", "6 pcs", 1, id = 2)
        val bMilk = offer("Milk", 40.0, "1 l")
        val zMilk = offer("Milk", 70.0, "1 l")
        val bEggs = offer("Eggs", 80.0, "6 pcs")
        val zEggs = offer("Eggs", 45.0, "6 pcs")
        val searches = listOf(
            ItemSearch(milk, listOf(page("blinkit", bMilk), page("zepto", zMilk))),
            ItemSearch(eggs, listOf(page("blinkit", bEggs), page("zepto", zEggs)))
        )
        val p = MatchPrompts.build(searches) { it }
        val m = MatchParser.parse("""{"items":[{"item":1,"ids":["1a1","1b1"]},{"item":2,"ids":["2a1","2b1"]}]}""", p)
        val result = BasketResult.from(searches, m, listOf("blinkit", "zepto"))
        val blinkit = SiteCart(
            "blinkit", listOf(added(milk, bMilk), added(eggs, bEggs)),
            Bill(listOf(BillLine("Items total", 120.0), BillLine("Delivery charge", 0.0)), 120.0, null), 0, null
        )
        val zepto = SiteCart(
            "zepto", listOf(added(milk, zMilk), added(eggs, zEggs)),
            Bill(listOf(BillLine("Item Total", 115.0), BillLine("Handling Fee", 5.0)), 120.0, null), 0, null
        )
        val c = CartComparison(listOf(blinkit, zepto), result)
        // Milk on Blinkit (40, no charges) and eggs on Zepto (45 + 5) is 90, against 120 on either.
        val plan = c.plan!!
        assertTrue(plan.split)
        assertEquals(90.0, plan.total, 0.0)
        assertEquals(listOf(milk), plan.parts.first { it.providerKey == "blinkit" }.lines.map { it.item })
        assertEquals(30.0, c.splitSaving!!, 0.0)
        assertFalse(c.splitNotWorthIt)
        // Each cart keeps only its part.
        assertEquals(mapOf("blinkit" to listOf(bEggs to 1), "zepto" to listOf(zMilk to 1)), c.removalsForPlan())
    }

    @Test
    fun withoutOneSiteForEverythingThePlanSplits() {
        val trimmer = WantedItem("Trimmer", "trimmer", null, 1, id = 1)
        val earbuds = WantedItem("Earbuds", "earbuds", null, 1, id = 2)
        val aTrimmer = offer("Philips trimmer", 1499.0, "1 pc")
        val fEarbuds = offer("boAt earbuds", 999.0, "1 pc")
        val searches = listOf(
            ItemSearch(trimmer, listOf(page("amazon", aTrimmer))),
            ItemSearch(earbuds, listOf(page("flipkart", fEarbuds)))
        )
        val p = MatchPrompts.build(searches) { it }
        val m = MatchParser.parse("""{"items":[{"item":1,"ids":["1a1"]},{"item":2,"ids":["2b1"]}]}""", p)
        val result = BasketResult.from(searches, m, listOf("amazon", "flipkart"))
        val amazon = SiteCart("amazon", listOf(added(trimmer, aTrimmer)), Bill(listOf(BillLine("Items", 1499.0), BillLine("Marketplace Fee", 5.0)), 1504.0, null), 0, null)
        val flipkart = SiteCart("flipkart", listOf(added(earbuds, fEarbuds)), Bill(listOf(BillLine("Selling Price", 999.0)), 999.0, null), 0, null)
        val c = CartComparison(listOf(amazon, flipkart), result)
        assertNull(c.best)
        assertEquals(2503.0, c.plan!!.total, 0.0)
        assertEquals(setOf("amazon", "flipkart"), c.plan!!.parts.map { it.providerKey }.toSet())
        // There's no one-site order to compare with.
        assertNull(c.splitSaving)
        assertTrue(c.notInPlan.isEmpty())
        assertTrue(c.removalsForPlan().isEmpty())
    }

    @Test
    fun aCartWithOtherItemsCanStillBeTheCheaperPlace() {
        // The phone test: Flipkart's Minutes cart also held the shopper's atta (₹244).
        val trimmer = WantedItem("Trimmer", "trimmer", null, 1, id = 1)
        val cable = WantedItem("Cable", "cable", null, 1, id = 2)
        val aTrimmer = offer("Philips OneBlade", 1678.0, "1 pc")
        val fTrimmer = offer("PHILIPS OneBlade", 1599.0, "1 pc")
        val aCable = offer("Portronics cable", 202.0, "1 pc")
        val fCable = offer("boAt cable", 199.0, "1 pc")
        val searches = listOf(
            ItemSearch(trimmer, listOf(page("amazon", aTrimmer), page("flipkart", fTrimmer))),
            ItemSearch(cable, listOf(page("amazon", aCable), page("flipkart", fCable)))
        )
        val p = MatchPrompts.build(searches) { it }
        val m = MatchParser.parse("""{"items":[{"item":1,"ids":["1a1","1b1"]},{"item":2,"ids":["2a1","2b1"]}]}""", p)
        val result = BasketResult.from(searches, m, listOf("amazon", "flipkart"))
        val amazon = SiteCart(
            "amazon", listOf(added(trimmer, aTrimmer), added(cable, aCable)),
            Bill(listOf(BillLine("Items", 1880.0), BillLine("Delivery", 0.0), BillLine("Marketplace Fee", 5.0)), 1885.0, null), 0, null
        )
        val flipkart = SiteCart(
            "flipkart", listOf(added(trimmer, fTrimmer), added(cable, fCable)),
            Bill(listOf(BillLine("Selling Price", 3365.0), BillLine("Fees", 55.0), BillLine("Discounts", -1323.0)), 2097.0, null), 1, null
        )
        val c = CartComparison(listOf(amazon, flipkart), result)
        assertEquals("amazon", c.best!!.providerKey)
        assertEquals(listOf(flipkart), c.mixed)
        // The list alone on Flipkart: 1,599 + 199 + its ₹55 fees.
        assertEquals("flipkart", c.mixedCheaper!!.first.providerKey)
        assertEquals(1853.0, c.mixedCheaper!!.second, 0.0)
    }

    @Test
    fun whatTheCartHeldBeforeIsNotCountedAsAdded() {
        val cable = WantedItem("Cable", "cable", null, 2, id = 1)
        val o = offer("Portronics cable", 202.0, "1 pc")
        // Already there as many as wanted: nothing added, nothing for the app to take out later.
        val there = AddedItem.alreadyThere(cable, o, wanted = 2, have = 2)
        assertTrue(there.complete)
        assertEquals(0, there.addedByApp)
        // A product page counts from 0 and added one; the cart page had one before.
        val fromPage = AddedItem(cable, o, 2, before = 0, inCart = 1, problem = null).withCartBefore(1)
        assertEquals(1, fromPage.before)
        assertEquals(2, fromPage.inCart)
        assertEquals(1, fromPage.addedByApp)
        assertTrue(fromPage.complete)
        // A search card that showed the count already is left as it was.
        val fromCard = AddedItem(cable, o, 2, before = 1, inCart = 2, problem = null)
        assertEquals(fromCard, fromCard.withCartBefore(1))
        // Owned units after the fill: only what the app put in.
        val cart = SiteCart("amazon", listOf(there, fromPage), null, 3, null)
        assertEquals(listOf(1), CartSync.afterFill(emptyList(), listOf(cart)).map { it.units })
    }

    @Test
    fun flipkartSearchLeavesOutFlipkartMinutes() {
        val minutes = offer("PHILIPS BT3101/15", 1299.0, "1 pc").copy(link = "https://www.flipkart.com/philips/p/itm1?pid=A&marketplace=HYPERLOCAL")
        val main = offer("PHILIPS QP1424", 1499.0, "1 pc").copy(link = "https://www.flipkart.com/philips/p/itm2?pid=B&marketplace=FLIPKART")
        val advert = offer("PHILIPS advert", 999.0, "1 pc")
        val kept = withoutOtherStore(page("flipkart", minutes, main, advert))
        assertEquals(listOf("PHILIPS QP1424", "PHILIPS advert"), kept.offers.map { it.name })
        // Flipkart Minutes' own site keeps them, and other sites are left as they are.
        assertEquals(3, withoutOtherStore(page("flipkart_minutes", minutes, main, advert)).offers.size)
        assertEquals(1, withoutOtherStore(page("amazon", minutes)).offers.size)

        // Reads further down the list add what they newly show, after what was seen before.
        val more = offer("PHILIPS BT3201", 1199.0, "1 pc").copy(link = "https://www.flipkart.com/p/itm3?marketplace=FLIPKART")
        val merged = mergedPages(page("flipkart", main), page("flipkart", main, more))
        assertEquals(listOf("PHILIPS QP1424", "PHILIPS BT3201"), merged.offers.map { it.name })
        assertEquals(merged, mergedPages(merged, page("flipkart", more)))
    }

    @Test
    fun flipkartsPhonePageIsToldFromItsDesktopPage() {
        val o = offer("Nihvi Baby Boys & Baby Girls Ankle Length", 328.0, "1 pc")
        // Desktop results mark each card with an id; the phone page marks none.
        assertFalse(isPhonePage(PageOffers("flipkart", "", "", listOf(o), 1, false, 0, idCards = 40)))
        assertTrue(isPhonePage(PageOffers("flipkart", "", "", listOf(o), 1, false, 0, idCards = 0)))
        // No products, or another site: nothing to tell.
        assertFalse(isPhonePage(PageOffers("flipkart", "", "", emptyList(), 0, false, 0)))
        assertFalse(isPhonePage(PageOffers("amazon", "", "", listOf(o), 1, false, 0)))
    }

    @Test
    fun freeDeliveryGapIsWhatIsLeftToBuy() {
        val paying = Bill(listOf(BillLine("Item Total", 180.0), BillLine("Discount", -20.0), BillLine("Delivery Fee", 30.0)), 190.0, 199.0)
        // Items at 160 after the discount, so 39 more for free delivery.
        assertEquals(39.0, paying.freeDeliveryGap!!, 0.001)
        val free = Bill(listOf(BillLine("Item Total", 180.0), BillLine("Delivery Fee", 0.0)), 180.0, 199.0)
        assertNull(free.freeDeliveryGap)
        val above = Bill(listOf(BillLine("Item Total", 250.0), BillLine("Delivery Fee", 30.0)), 280.0, 199.0)
        assertNull(above.freeDeliveryGap)
    }

    @Test
    fun aCartMissingItemsCannotBeTheBest() {
        val milk = WantedItem("Milk", "milk", "1 l", 1)
        val o = offer("Milk", 60.0, "1 l")
        val searches = listOf(ItemSearch(milk, listOf(page("blinkit", o))))
        val p = MatchPrompts.build(searches) { it }
        val result = BasketResult.from(searches, MatchParser.parse("""{"items":[{"item":1,"ids":["1a1"]}]}""", p), listOf("blinkit"))
        val short = SiteCart("blinkit", listOf(added(milk, o, wanted = 2, inCart = 1)), Bill(emptyList(), 90.0, null), 0, null)
        val c = CartComparison(listOf(short), result)
        assertNull(c.best)
        assertFalse(short.complete)
        assertEquals(1, short.items[0].addedByApp)
    }

    @Test
    fun aCartWithOtherItemsIsNotCompared() {
        val milk = WantedItem("Milk", "milk", "1 l", 1, id = 1)
        val bMilk = offer("Milk", 60.0, "1 l")
        val zMilk = offer("Milk", 56.0, "1 l")
        val searches = listOf(ItemSearch(milk, listOf(page("blinkit", bMilk), page("zepto", zMilk))))
        val p = MatchPrompts.build(searches) { it }
        val result = BasketResult.from(searches, MatchParser.parse("""{"items":[{"item":1,"ids":["1a1","1b1"]}]}""", p), listOf("blinkit", "zepto"))
        // Zepto's bill is lower, but its cart holds 3 items that aren't on the list.
        val blinkit = SiteCart("blinkit", listOf(added(milk, bMilk)), Bill(emptyList(), 95.0, null), 0, null)
        val zepto = SiteCart("zepto", listOf(added(milk, zMilk)), Bill(emptyList(), 90.0, null), 3, null)
        val c = CartComparison(listOf(blinkit, zepto), result)
        assertEquals(3, zepto.otherItems)
        assertEquals(listOf(zepto), c.mixed)
        assertEquals("blinkit", c.best!!.providerKey)
        // A mixed cart isn't compared, so it isn't the one the best is measured against either.
        assertNull(c.runnerUp)

        // Units of a listed product that were already there aren't "other" items.
        val again = SiteCart("zepto", listOf(AddedItem(milk, zMilk, 2, before = 1, inCart = 2, problem = null)), null, 1, null)
        assertEquals(0, again.otherItems)
    }

    @Test
    fun autoModeTakesOutOnlyWhatLeftTheList() {
        val milk = WantedItem("Milk", "milk", "1 l", 1, id = 1)
        val eggs = WantedItem("Eggs", "eggs", "6 pcs", 1, id = 2)
        val bMilk = offer("Amul Milk", 60.0, "1 l")
        val bEggs = offer("Farm Eggs", 50.0, "6 pcs")
        val first = SiteCart("blinkit", listOf(added(milk, bMilk, wanted = 2), added(eggs, bEggs)), null, 0, null)
        var owned = CartSync.afterFill(emptyList(), listOf(first))
        assertEquals(listOf(2, 1), owned.map { it.units })

        // Eggs are dropped and only one milk is wanted now.
        val oneMilk = milk.copy(count = 1)
        val searches = listOf(ItemSearch(oneMilk, listOf(page("blinkit", bMilk))))
        val p = MatchPrompts.build(searches) { it }
        val result = BasketResult.from(searches, MatchParser.parse("""{"items":[{"item":1,"ids":["1a1"]}]}""", p), listOf("blinkit"))
        val out = CartSync.removals(owned, result)
        assertEquals(listOf("Amul Milk" to 1, "Farm Eggs" to 1), out.getValue("blinkit").map { it.first.name to it.second })

        owned = CartSync.afterRemoval(owned, "blinkit", "Farm Eggs", 1)
        owned = CartSync.afterRemoval(owned, "blinkit", "Amul Milk", 1)
        assertEquals(listOf(1), owned.map { it.units })
        assertTrue(CartSync.removals(owned, result).isEmpty())

        // A second fill that adds one more on top counts toward the same listing.
        val second = SiteCart("blinkit", listOf(AddedItem(oneMilk, bMilk, 2, before = 1, inCart = 2, problem = null)), null, 1, null)
        assertEquals(listOf(2), CartSync.afterFill(owned, listOf(second)).map { it.units })
    }
}
