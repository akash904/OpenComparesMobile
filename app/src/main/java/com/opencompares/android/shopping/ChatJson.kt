package com.opencompares.android.shopping

import com.opencompares.android.agent.Listing
import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.Quantity
import org.json.JSONArray
import org.json.JSONObject

/**
 * The chat's cards and the things they hold, as JSON, so a chat can be kept on the phone and
 * opened again. Product photos are never in it: only their links on the sites.
 */
object ChatJson {

    // Entries

    fun entry(e: ChatEntry): JSONObject = when (e) {
        is ChatEntry.FromUser -> obj("user", e.id).put("text", e.text).apply { if (e.photo) put("photo", true) }
        is ChatEntry.FromAssistant -> obj("assistant", e.id).put("text", e.text)
            .put("isError", e.isError).put("suggestions", JSONArray(e.suggestions)).put("usageLimit", e.usageLimit)
        is ChatEntry.ListCard -> obj("list", e.id).put("items", arr(e.items, ::item))
            .putOpt("diff", e.diff?.let(::diff)).put("full", e.full)
        is ChatEntry.ResultCard -> obj("result", e.id).put("result", basket(e.result))
            .put("needLogin", JSONArray(e.needLogin)).put("noResults", JSONArray(e.noResults))
            .put("needLocation", JSONArray(e.needLocation)).put("warnings", JSONArray(e.warnings))
            .putOpt("reusedNote", e.reusedNote).put("draft", e.draft)
        is ChatEntry.CartCard -> obj("carts", e.id).put("comparison", comparison(e.comparison))
        is ChatEntry.CartChanged -> obj("cartChanged", e.id).put("site", e.providerKey)
            .put("before", e.before).put("now", e.now).put("read", e.read)
            .num("toPay", e.toPay).putOpt("units", e.units)
        is ChatEntry.CartContentsCard -> obj("cartContents", e.id).put("contents", contents(e.contents))
        is ChatEntry.SiteNeedsYou -> obj("siteNeedsYou", e.id).put("site", e.providerKey)
        is ChatEntry.MemoryNote -> obj("memory", e.id).put("fact", fact(e.fact)).put("forgot", e.forgot)
            .putOpt("was", e.was?.let(::fact)).put("undone", e.undone)
    }

    private fun fact(f: MemoryFact): JSONObject =
        JSONObject().put("id", f.id).put("kind", f.kind.code).put("text", f.text).put("created", f.createdAt).put("updated", f.updatedAt)

    private fun fact(o: JSONObject): MemoryFact =
        MemoryFact(o.getString("id"), MemoryKind.of(o.optString("kind")), o.getString("text"), o.optLong("created"), o.optLong("updated"))

    /** The entry, or null for one this version doesn't know. */
    fun entry(o: JSONObject): ChatEntry? = runCatching {
        val id = o.getLong("id")
        when (o.getString("type")) {
            "user" -> ChatEntry.FromUser(id, o.getString("text"), o.optBoolean("photo"))
            "assistant" -> ChatEntry.FromAssistant(
                id, o.getString("text"), o.optBoolean("isError"), strings(o.optJSONArray("suggestions")), o.optBoolean("usageLimit")
            )
            "list" -> ChatEntry.ListCard(id, list(o.optJSONArray("items"), ::item), o.optJSONObject("diff")?.let(::diff), o.optBoolean("full"))
            "result" -> ChatEntry.ResultCard(
                id, basket(o.getJSONObject("result")),
                needLogin = strings(o.optJSONArray("needLogin")),
                noResults = strings(o.optJSONArray("noResults")),
                needLocation = strings(o.optJSONArray("needLocation")),
                warnings = strings(o.optJSONArray("warnings")),
                reusedNote = o.str("reusedNote"),
                draft = o.optBoolean("draft")
            )
            "carts" -> ChatEntry.CartCard(id, comparison(o.getJSONObject("comparison")))
            "cartChanged" -> ChatEntry.CartChanged(
                id, o.getString("site"), o.optInt("before"), o.optInt("now"), o.optBoolean("read"), o.dbl("toPay"), o.int("units")
            )
            "cartContents" -> ChatEntry.CartContentsCard(id, contents(o.getJSONObject("contents")))
            "siteNeedsYou" -> ChatEntry.SiteNeedsYou(id, o.getString("site"))
            "memory" -> ChatEntry.MemoryNote(
                id, fact(o.getJSONObject("fact")), o.optBoolean("forgot"), o.optJSONObject("was")?.let(::fact), o.optBoolean("undone")
            )
            else -> null
        }
    }.getOrNull()

    private fun obj(type: String, id: Long) = JSONObject().put("type", type).put("id", id)

    // The list

    fun item(i: WantedItem): JSONObject = JSONObject().put("name", i.name).put("search", i.search).putOpt("want", i.want)
        .put("count", i.count).put("id", i.id)
        .put("needs", JSONArray(i.needs)).put("avoid", JSONArray(i.avoid)).put("open", JSONArray(i.open))

    fun item(o: JSONObject): WantedItem = WantedItem(
        name = o.getString("name"),
        search = o.optString("search", o.getString("name")),
        want = o.str("want"),
        count = o.optInt("count", 1),
        id = o.optInt("id"),
        needs = strings(o.optJSONArray("needs")),
        avoid = strings(o.optJSONArray("avoid")),
        open = strings(o.optJSONArray("open"))
    )

    private fun diff(d: ListDiff): JSONObject = JSONObject()
        .put("changes", JSONObject().apply { d.changes.forEach { (k, v) -> put(k.toString(), v.name) } })
        .put("replaced", JSONObject().apply { d.replaced.forEach { (k, v) -> put(k.toString(), item(v)) } })
        .put("removed", arr(d.removed, ::item))

    private fun diff(o: JSONObject): ListDiff {
        val changes = o.optJSONObject("changes")
        val replaced = o.optJSONObject("replaced")
        return ListDiff(
            changes = changes?.keys()?.asSequence()?.mapNotNull { k ->
                val change = ItemChange.entries.firstOrNull { it.name == changes.optString(k) } ?: return@mapNotNull null
                k.toIntOrNull()?.let { it to change }
            }?.toMap().orEmpty(),
            replaced = replaced?.keys()?.asSequence()?.mapNotNull { k ->
                k.toIntOrNull()?.let { it to item(replaced.getJSONObject(k)) }
            }?.toMap().orEmpty(),
            removed = list(o.optJSONArray("removed"), ::item)
        )
    }

    // Prices

    fun offer(f: Offer): JSONObject = JSONObject().put("name", f.name).num("price", f.price).num("mrp", f.mrp)
        .putOpt("discountText", f.discountText)
        .putOpt("quantity", f.quantity?.let { q -> JSONObject().num("amount", q.amount).put("unit", q.unit.name) })
        .putOpt("quantityText", f.quantityText).putOpt("etaText", f.etaText)
        .put("inStock", f.inStock).put("canAdd", f.canAdd)
        .putOpt("link", f.link).putOpt("imageUrl", f.imageUrl).putOpt("info", f.info)

    fun offer(o: JSONObject): Offer = Offer(
        name = o.getString("name"),
        price = o.getDouble("price"),
        mrp = o.dbl("mrp"),
        discountText = o.str("discountText"),
        quantity = o.optJSONObject("quantity")?.let { q ->
            val unit = Quantity.BaseUnit.entries.firstOrNull { it.name == q.optString("unit") }
            val amount = q.optDouble("amount")
            if (unit == null || amount.isNaN()) null else Quantity(amount, unit)
        },
        quantityText = o.str("quantityText"),
        etaText = o.str("etaText"),
        inStock = o.optBoolean("inStock", true),
        canAdd = o.optBoolean("canAdd", true),
        link = o.str("link"),
        imageUrl = o.str("imageUrl"),
        info = o.str("info")
    )

    private fun option(p: ItemOption): JSONObject = JSONObject().put("site", p.providerKey).put("offer", offer(p.offer))
        .put("packs", p.packs).put("moreThanWanted", p.moreThanWanted).putOpt("reason", p.reason)
        .putOpt("checked", p.checked?.name).putOpt("unconfirmed", p.unconfirmed)

    private fun option(o: JSONObject): ItemOption = ItemOption(
        providerKey = o.getString("site"),
        offer = offer(o.getJSONObject("offer")),
        packs = o.optInt("packs", 1),
        moreThanWanted = o.optBoolean("moreThanWanted"),
        reason = o.str("reason"),
        checked = ItemOption.Checked.entries.firstOrNull { it.name == o.str("checked") },
        unconfirmed = o.str("unconfirmed")
    )

    fun plan(p: ItemPlan): JSONObject = JSONObject().put("item", item(p.item)).put("options", arr(p.options, ::option))
        .putOpt("note", p.note).put("loginNeeded", JSONArray(p.loginNeeded))
        .put("similar", arr(p.similar, ::option)).put("alternatives", arr(p.alternatives, ::option))
        .put("changes", arr(p.changes) { c -> JSONObject().putOpt("original", c.original?.let(::option)).put("now", option(c.now)) })

    fun plan(o: JSONObject): ItemPlan = ItemPlan(
        item = item(o.getJSONObject("item")),
        options = list(o.optJSONArray("options"), ::option),
        note = o.str("note"),
        loginNeeded = strings(o.optJSONArray("loginNeeded")),
        similar = list(o.optJSONArray("similar"), ::option),
        alternatives = list(o.optJSONArray("alternatives"), ::option),
        changes = list(o.optJSONArray("changes")) { c -> PickChange(c.optJSONObject("original")?.let(::option), option(c.getJSONObject("now"))) }
    )

    fun basket(r: BasketResult): JSONObject = JSONObject().put("items", arr(r.items, ::plan))
        .put("sites", JSONArray(r.sites.map { it.providerKey }))
        .putOpt("recommended", r.recommended?.let { JSONObject().putOpt("site", it.providerKey).put("reason", it.reason) })

    fun basket(o: JSONObject): BasketResult = BasketResult(
        list(o.optJSONArray("items"), ::plan),
        strings(o.optJSONArray("sites")),
        o.optJSONObject("recommended")?.let { Recommendation(it.str("site"), it.optString("reason")) }
    )

    // Carts

    private fun bill(b: Bill): JSONObject = JSONObject()
        .put("lines", arr(b.lines) { JSONObject().put("label", it.label).num("amount", it.amount) })
        .num("toPay", b.toPay).num("freeDeliveryAbove", b.freeDeliveryAbove)
        .put("cashback", JSONArray(b.cashback.map { it.text }))

    private fun bill(o: JSONObject): Bill = Bill(
        list(o.optJSONArray("lines")) { BillLine(it.getString("label"), it.getDouble("amount")) },
        o.getDouble("toPay"),
        o.dbl("freeDeliveryAbove"),
        strings(o.optJSONArray("cashback")).map(Cashback::parse)
    )

    private fun added(a: AddedItem): JSONObject = JSONObject().put("item", item(a.item)).put("offer", offer(a.offer))
        .put("wanted", a.wanted).put("before", a.before).put("inCart", a.inCart).putOpt("problem", a.problem).put("yours", a.yours)

    private fun added(o: JSONObject): AddedItem = AddedItem(
        item = item(o.getJSONObject("item")),
        offer = offer(o.getJSONObject("offer")),
        wanted = o.optInt("wanted"),
        before = o.optInt("before"),
        inCart = o.optInt("inCart"),
        problem = o.str("problem"),
        yours = o.optBoolean("yours")
    )

    fun cart(c: SiteCart): JSONObject = JSONObject().put("site", c.providerKey).put("items", arr(c.items, ::added))
        .putOpt("bill", c.bill?.let(::bill)).putOpt("itemsBefore", c.itemsBefore).putOpt("problem", c.problem)

    fun cart(o: JSONObject): SiteCart = SiteCart(
        providerKey = o.getString("site"),
        items = list(o.optJSONArray("items"), ::added),
        bill = o.optJSONObject("bill")?.let(::bill),
        itemsBefore = o.int("itemsBefore"),
        problem = o.str("problem")
    )

    fun comparison(c: CartComparison): JSONObject = JSONObject().put("carts", arr(c.carts, ::cart)).put("result", basket(c.result))

    fun comparison(o: JSONObject): CartComparison =
        CartComparison(list(o.optJSONArray("carts"), ::cart), basket(o.getJSONObject("result")))

    private fun line(l: CartLine): JSONObject = JSONObject().put("name", l.name).put("count", l.count)
        .num("shownPrice", l.shownPrice).num("mrp", l.mrp).putOpt("size", l.size).putOpt("link", l.link)
        .put("text", l.text).put("appUnits", l.appUnits)

    private fun line(o: JSONObject): CartLine = CartLine(
        name = o.getString("name"),
        count = o.optInt("count", 1),
        shownPrice = o.dbl("shownPrice"),
        mrp = o.dbl("mrp"),
        size = o.str("size"),
        link = o.str("link"),
        text = o.optString("text"),
        appUnits = o.optInt("appUnits")
    )

    fun contents(c: CartContents): JSONObject = JSONObject().put("site", c.providerKey).put("lines", arr(c.lines, ::line))
        .putOpt("bill", c.bill?.let(::bill)).put("readAt", c.readAtMillis)

    fun contents(o: JSONObject): CartContents = CartContents(
        providerKey = o.getString("site"),
        lines = list(o.optJSONArray("lines"), ::line),
        bill = o.optJSONObject("bill")?.let(::bill),
        readAtMillis = o.optLong("readAt")
    )

    fun owned(u: OwnedUnits): JSONObject =
        JSONObject().put("site", u.providerKey).put("itemId", u.itemId).put("offer", offer(u.offer)).put("units", u.units)

    fun owned(o: JSONObject): OwnedUnits =
        OwnedUnits(o.getString("site"), o.getInt("itemId"), offer(o.getJSONObject("offer")), o.getInt("units"))

    fun listing(l: Listing): JSONObject =
        JSONObject().put("id", l.id).put("site", l.site).put("offer", offer(l.offer)).put("query", l.query)

    fun listing(o: JSONObject): Listing =
        Listing(o.getString("id"), o.getString("site"), offer(o.getJSONObject("offer")), o.optString("query"))

    // Helpers

    fun <T> arr(items: List<T>, f: (T) -> JSONObject): JSONArray = JSONArray().apply { items.forEach { put(f(it)) } }

    /** Every element [f] can read; one it can't is left out rather than losing the rest. */
    fun <T> list(a: JSONArray?, f: (JSONObject) -> T?): List<T> =
        (0 until (a?.length() ?: 0)).mapNotNull { i -> a!!.optJSONObject(i)?.let { runCatching { f(it) }.getOrNull() } }

    fun strings(a: JSONArray?): List<String> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optString(it).takeIf { s -> s.isNotEmpty() } }

    private fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key)
    private fun JSONObject.dbl(key: String): Double? = if (isNull(key)) null else optDouble(key).takeIf { !it.isNaN() }
    private fun JSONObject.int(key: String): Int? = if (isNull(key)) null else optInt(key)

    /** Puts [value] when it is a real number; JSON can't hold NaN or infinity. */
    private fun JSONObject.num(key: String, value: Double?): JSONObject =
        if (value == null || value.isNaN() || value.isInfinite()) this else put(key, value)
}
