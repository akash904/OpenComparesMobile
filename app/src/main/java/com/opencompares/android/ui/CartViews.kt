package com.opencompares.android.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opencompares.android.prices.formatRupees
import com.opencompares.android.shopping.BasketResult
import com.opencompares.android.shopping.CartComparison
import com.opencompares.android.shopping.CartContents
import com.opencompares.android.shopping.CartDecision
import com.opencompares.android.shopping.ChatEntry
import com.opencompares.android.shopping.FillMode
import com.opencompares.android.shopping.ChargeKind
import com.opencompares.android.shopping.ShoppingSession
import com.opencompares.android.shopping.shortName
import com.opencompares.android.shopping.SiteCart

/**
 * Asks which sites' carts the app may fill, and what to do with what they hold already: make
 * each just the list, add to it, or empty it first. Every site with items starts ticked; the
 * shopper sees exactly what goes where, and that nothing is ordered. The choice starts as the
 * shopper last made it ([modeAtStart]).
 */
@Composable
fun CartConfirmDialog(
    result: BasketResult,
    modeAtStart: FillMode,
    siteName: (String) -> String,
    cartCount: (String) -> Int?,
    /**
     * [fillWithoutAsking]: the shopper ticked "Don't ask me again", which turns auto mode on,
     * emptying first when that was the choice.
     */
    onConfirm: (siteKeys: List<String>, mode: FillMode, fillWithoutAsking: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sites = result.sites.filter { it.found.isNotEmpty() }
    val chosen = remember { mutableStateListOf<String>().apply { addAll(sites.map { it.providerKey }) } }
    var mode by remember { mutableStateOf(modeAtStart) }
    val emptyFirst = mode == FillMode.Empty
    var dontAsk by remember { mutableStateOf(false) }
    val one = sites.size == 1
    // The choice matters only for a cart that holds something already, or may: a cart not read
    // yet whose site shows no count could be full, and the fill uses the choice either way.
    val anyFull = sites.any { (cartCount(it.providerKey) ?: 1) > 0 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (one) "Add to ${siteName(sites[0].providerKey)} cart?" else "Add to carts and compare bills?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    (if (one) "The app adds these items to the cart and reads the bill" else "The app adds these items to each site's cart and reads its bill") +
                        ", with delivery and other charges. Nothing is ordered; the items stay in the cart until you order or remove them.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(12.dp))
                Text(if (one) "Cart" else "Carts to fill", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                sites.forEach { site ->
                    val key = site.providerKey
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth().clickable { if (key in chosen) chosen.remove(key) else chosen.add(key) },
                        verticalAlignment = Alignment.Top
                    ) {
                        Checkbox(checked = key in chosen, onCheckedChange = { if (it) chosen.add(key) else chosen.remove(key) })
                        Column(Modifier.weight(1f).padding(top = 12.dp)) {
                            Text(
                                "${siteName(key)}: ${site.found.size} item${if (site.found.size == 1) "" else "s"}, ${formatRupees(site.subtotal)}",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                            )
                            Text(
                                result.items.mapNotNull { plan ->
                                    plan.options.firstOrNull { it.providerKey == key }?.let { o ->
                                        plan.item.name + (o.amountText.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: "")
                                    }
                                }.joinToString(", "),
                                style = MaterialTheme.typography.bodySmall
                            )
                            cartCount(key)?.takeIf { it > 0 }?.let { n ->
                                val items = "$n item${if (n == 1) "" else "s"}"
                                Text(
                                    when {
                                        key !in chosen -> "Its cart has $items."
                                        mode == FillMode.Empty -> "Its cart has $items; they'll be taken out first."
                                        mode == FillMode.Match -> "Its cart has $items: what's on your list stays, the rest you can take out."
                                        else -> "Its cart has $items. They stay, and anything on your list already there isn't added again."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
                // What happens to what the carts hold already, for the whole run.
                if (anyFull) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        if (one) "What's in the cart already" else "What's in the carts already",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(vertical = 4.dp)
                    ) {
                        FillModeOption(
                            FillMode.Match, mode, "Match my list (recommended)",
                            "Adds what's missing, sets each item to the amount on your list, and takes out what isn't on it. " +
                                "You tick what comes out first, so the bill shows just your list."
                        ) { mode = it }
                        FillModeOption(
                            FillMode.Add, mode, "Add to what's there",
                            "Adds only what's missing; everything else stays and is in the bill too."
                        ) { mode = it }
                        FillModeOption(
                            FillMode.Empty, mode, if (one) "Empty the cart first" else "Empty the carts first",
                            "Takes everything out, items you added yourself too, without asking about each."
                        ) { mode = it }
                    }
                }
                // Auto mode, offered where its question comes up; it can be turned off in the menu.
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier.fillMaxWidth().clickable { dontAsk = !dontAsk },
                    verticalAlignment = Alignment.Top
                ) {
                    Checkbox(checked = dontAsk, onCheckedChange = { dontAsk = it })
                    Column(Modifier.weight(1f).padding(top = 12.dp)) {
                        Text("Don't ask me again", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Auto mode: after each search, every site's cart is filled and its bill read without asking. Turn it off in the ⋮ menu.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            // Without the choice shown (carts known to be empty) the last choice stays: for an empty
            // cart every mode adds the same, and saving another would overwrite the shopper's pick.
            TextButton(onClick = { onConfirm(sites.map { it.providerKey }.filter { it in chosen }, mode, dontAsk) }, enabled = chosen.isNotEmpty()) {
                Text(
                    when {
                        anyFull && emptyFirst -> "Empty and add"
                        anyFull && mode == FillMode.Match -> if (one) "Update cart" else "Update carts"
                        one -> "Add to cart"
                        else -> "Add to carts"
                    }
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** One choice of what filling does with what a cart holds already. */
@Composable
private fun FillModeOption(value: FillMode, selected: FillMode, title: String, detail: String, onSelect: (FillMode) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onSelect(value) }.padding(end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        RadioButton(selected = value == selected, onClick = { onSelect(value) })
        Column(Modifier.weight(1f).padding(top = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (value == selected) FontWeight.SemiBold else FontWeight.Normal))
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Before the carts change: products the shopper already put in a cart that are list items (the
 * app adds nothing for them unless ticked), and lines to take out, each ticked for the shopper
 * to untick. Cancel leaves every cart as it is.
 */
@Composable
fun CartQuestionDialog(
    question: ShoppingSession.CartQuestion,
    siteName: (String) -> String,
    onAnswer: (CartDecision?) -> Unit
) {
    val addAnyway = remember { mutableStateListOf<Pair<String, Int>>() }
    // Ticked to begin with: lines the shopper asked to take out (a move), and units the app put in
    // itself. The shopper's own lines that only don't match the list start unticked: they tick
    // the ones to take out, so a quick Continue never removes something they chose.
    val takeOut = remember {
        mutableStateListOf<Pair<String, String>>().apply {
            question.plans.forEach { p ->
                p.takeOut.forEach { (line, units) ->
                    if (line.name !in p.matching || units <= line.appUnits) add(p.providerKey to line.name)
                }
            }
        }
    }
    val anyTakeOut = question.plans.any { it.takeOut.isNotEmpty() }
    AlertDialog(
        onDismissRequest = { onAnswer(null) },
        title = { Text(if (anyTakeOut) "Change your carts?" else "Already in your cart") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                question.plans.forEach { plan ->
                    val site = plan.providerKey
                    val name = siteName(site)
                    plan.lookalikes.distinctBy { it.item.id }.forEach { look ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "$name: you have ${look.line.name}" + (if (look.line.count > 1) " × ${look.line.count}" else "") + " for ${look.item.name}.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        val key = site to look.item.id
                        Row(
                            Modifier.fillMaxWidth().clickable { if (key in addAnyway) addAnyway.remove(key) else addAnyway.add(key) },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = key in addAnyway, onCheckedChange = { if (it) addAnyway.add(key) else addAnyway.remove(key) })
                            Text(
                                "Add ${shortName(look.option.offer.name, 50)} too (${formatRupees(look.option.cost)})",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    if (plan.takeOut.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("Take out of $name", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        plan.takeOut.forEach { (line, units) ->
                            val key = site to line.name
                            Row(
                                Modifier.fillMaxWidth().clickable { if (key in takeOut) takeOut.remove(key) else takeOut.add(key) },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(checked = key in takeOut, onCheckedChange = { if (it) takeOut.add(key) else takeOut.remove(key) })
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        line.name + when {
                                            units < line.count -> " ($units of ${line.count})"
                                            units > 1 -> " × $units"
                                            else -> ""
                                        },
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Hint(
                                        when {
                                            line.shopperUnits == 0 -> "The app added this"
                                            line.name !in plan.matching -> if (line.appUnits == 0) "You added this" else "Part added by you"
                                            line.appUnits == 0 -> "You added this; tick to take it out"
                                            else -> "Part added by you; tick to take it out"
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Hint("Nothing else in your carts is touched, and nothing is ordered.")
            }
        },
        confirmButton = {
            TextButton(onClick = { onAnswer(CartDecision(addAnyway.toSet(), takeOut.toSet())) }) { Text("Continue") }
        },
        dismissButton = { TextButton(onClick = { onAnswer(null) }) { Text("Leave carts as they are") } }
    )
}

/**
 * Asks which sites' carts to empty. Every site starts ticked; emptying takes out everything,
 * items the shopper added on the site too, so the dialog says so.
 */
@Composable
fun EmptyCartsDialog(
    siteKeys: List<String>,
    siteName: (String) -> String,
    cartCount: (String) -> Int?,
    onConfirm: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val chosen = remember { mutableStateListOf<String>().apply { addAll(siteKeys) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Empty carts") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "The app opens each site's cart and takes everything out, including items you added on the site yourself.",
                    style = MaterialTheme.typography.bodySmall
                )
                siteKeys.forEach { key ->
                    Row(
                        Modifier.fillMaxWidth().clickable { if (key in chosen) chosen.remove(key) else chosen.add(key) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = key in chosen, onCheckedChange = { if (it) chosen.add(key) else chosen.remove(key) })
                        Text(siteName(key), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        cartCount(key)?.let { n ->
                            Text(
                                if (n == 0) "empty" else "$n item${if (n == 1) "" else "s"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(siteKeys.filter { it in chosen }) }, enabled = chosen.isNotEmpty()) {
                Text("Empty carts")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/**
 * Each filled cart's real bill, answer first: the cheapest cart, how much it saves, and a
 * button to order there. Every site's bill opens on a tap.
 */
@Composable
fun CartCard(
    comparison: CartComparison,
    siteName: (String) -> String,
    busy: Boolean,
    onOpenCart: (String) -> Unit,
    onEmptyAdded: (SiteCart) -> Unit,
    onEmptyCarts: (List<String>) -> Unit,
    takenOut: (SiteCart) -> Boolean = { false },
    /** Leaves each cart with only its part of a split order; null on older cards, whose carts may have changed. */
    onKeepPlan: ((CartComparison) -> Unit)? = null,
    /** Looks at a cart again whose bill couldn't be read or whose items didn't all show as added. */
    onCheckAgain: ((SiteCart) -> Unit)? = null
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(12.dp)
    ) {
        Text("Price in cart, with all charges", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(4.dp))
        val best = comparison.best
        val plan = comparison.plan
        if (plan != null && plan.split) {
            // Splitting the order beats any one cart, or no one cart has everything.
            Text("Cheapest: split the order, about ${formatRupees(plan.total)}", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
            Text(
                comparison.splitSaving?.let { saving ->
                    "About ${formatRupees(saving)} less than " + (best?.let { "everything on ${siteName(it.providerKey)} (${formatRupees(it.bill!!.afterCashback)})" } ?: "buying it all on one site")
                } ?: "No one site had everything, so each item comes from where it costs least with charges.",
                style = MaterialTheme.typography.bodyMedium
            )
            plan.parts.forEach { part ->
                Spacer(Modifier.height(6.dp))
                Text(
                    "${siteName(part.providerKey)}: ${part.lines.joinToString { it.item.name }}",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                )
                Hint(
                    (if (part.charges >= 0.5) "${formatRupees(part.items)} + ${formatRupees(part.charges)} charges"
                    else "${formatRupees(part.items)}, no charges") +
                        (if (part.cashback >= 0.5) ", ${formatRupees(part.cashback)} cashback back" else "")
                )
            }
            if (comparison.notInPlan.isNotEmpty()) Hint("Not in any cart: ${comparison.notInPlan.joinToString { it.name }}.")
            if (onKeepPlan != null) {
                Spacer(Modifier.height(8.dp))
                Button(onClick = { onKeepPlan(comparison) }, enabled = !busy) { Text("Keep only each site's part") }
            }
            Hint(
                "Each cart still holds the whole list. Keeping each site's part takes out what's bought elsewhere and reads the bills again. " +
                    "The charges here are from the full carts, and a smaller order can pay more."
            )
        } else if (best != null) {
            val name = siteName(best.providerKey)
            val bill = best.bill!!
            // What each order really costs: cashback that comes back for sure is taken off.
            val pay = bill.afterCashback
            Text("Cheapest: $name, ${formatRupees(pay)}", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
            if (bill.certainCashback >= 0.5) {
                Hint("${formatRupees(bill.toPay)} to pay, then ${formatRupees(bill.certainCashback)} cashback comes back.")
            }
            comparison.runnerUp?.let { next ->
                val more = next.bill!!.afterCashback - pay
                Text(
                    if (more >= 0.5) "${formatRupees(more)} less than ${siteName(next.providerKey)} (${formatRupees(next.bill.afterCashback)})"
                    else "The same as ${siteName(next.providerKey)}",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            // Why the cheapest items aren't the cheapest order.
            comparison.cheaperItems?.let { other ->
                val less = (bill.goods ?: 0.0) - (other.bill!!.goods ?: 0.0)
                val moreCharges = (other.bill.extra ?: 0.0) - (bill.extra ?: 0.0)
                if (less >= 0.5 && moreCharges >= 0.5) {
                    Hint("${siteName(other.providerKey)}'s items cost ${formatRupees(less)} less, but its charges are ${formatRupees(moreCharges)} more.")
                }
            }
            bill.freeDeliveryGap?.takeIf { it <= TOP_UP_SHOWN }?.let { gap ->
                Hint("Add ${formatRupees(gap)} more on $name and its ${formatRupees(bill.deliveryFee)} delivery fee goes away.")
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = { onOpenCart(best.providerKey) }) { Text("Open $name cart to order") }
            Hint("You check out on $name yourself; the app never orders or pays.")
            if (comparison.splitNotWorthIt) Hint("Splitting the order costs more once each site's charges are added.")
        } else if (comparison.billed.isNotEmpty()) {
            Text(
                "No cart has the whole list and nothing else, so none is called cheapest. Each bill is below.",
                style = MaterialTheme.typography.bodyMedium
            )
        }
        comparison.mixedCheaper?.let { (cart, estimate) ->
            val other = siteName(cart.providerKey)
            Hint(
                "$other may be cheaper: for your list alone its cart comes to about ${formatRupees(estimate)} with its charges" +
                    (best?.let { " (${formatRupees(it.bill!!.afterCashback - estimate)} less)" } ?: "") +
                    ". Its cart holds other items too; empty it first for an exact bill."
            )
        }
        Spacer(Modifier.height(6.dp))
        if (comparison.mixed.isNotEmpty()) {
            val names = comparison.mixed.joinToString(" and ") { siteName(it.providerKey) }
            Hint(
                "$names had other items in the cart too, so " +
                    (if (comparison.mixed.size == 1) "its bill isn't" else "their bills aren't") +
                    " compared. Empty those carts first for a fair comparison."
            )
        }
        comparison.carts.forEach { cart ->
            Spacer(Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(Modifier.height(6.dp))
            SiteBill(
                cart, siteName(cart.providerKey), isBest = cart == best, busy = busy, takenOut = takenOut(cart),
                onOpenCart = onOpenCart, onEmptyAdded = onEmptyAdded, onCheckAgain = onCheckAgain
            )
        }
        Spacer(Modifier.height(6.dp))
        HorizontalDivider()
        TextButton(onClick = { onEmptyCarts(comparison.carts.map { it.providerKey }) }, enabled = !busy) {
            Text("Empty all these carts")
        }
    }
}

/** One site's bill: a line with what to pay, which opens to the bill's lines and the cart buttons. */
@Composable
private fun SiteBill(
    cart: SiteCart,
    name: String,
    isBest: Boolean,
    busy: Boolean,
    takenOut: Boolean,
    onOpenCart: (String) -> Unit,
    onEmptyAdded: (SiteCart) -> Unit,
    onCheckAgain: ((SiteCart) -> Unit)?
) {
    var open by rememberSaveable(cart.providerKey) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { open = !open },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            if (isBest) "$name · Cheapest" else name,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = if (isBest) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        cart.bill?.let {
            Text("${formatRupees(it.toPay)} to pay", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold))
        }
        Icon(
            if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
            contentDescription = if (open) "Hide the bill" else "Show the bill",
            modifier = Modifier.padding(start = 4.dp)
        )
    }
    // Problems show even with the bill folded away.
    cart.otherItems.takeIf { it > 0 }?.let {
        Text(
            "The cart already had $it other item${if (it == 1) "" else "s"}; they're in this bill too.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    }
    cart.items.filter { it.problem != null }.forEach {
        Text("${it.item.name}: ${it.problem}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    cart.items.filter { it.yours }.forEach {
        Hint("${it.item.name}: your ${shortName(it.offer.name, 50)} in the cart counts for it, so nothing was added.")
    }
    cart.problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    // A fill while the app was out of sight often adds the items but can't read them back: then
    // it stands out. Otherwise it's there for a cart changed on the site since.
    if (onCheckAgain != null) {
        if (cart.bill == null || cart.items.any { !it.complete }) {
            OutlinedButton(onClick = { onCheckAgain(cart) }, enabled = !busy, modifier = Modifier.padding(top = 4.dp)) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Check again")
            }
        } else {
            TextButton(onClick = { onCheckAgain(cart) }, enabled = !busy, contentPadding = PaddingValues(horizontal = 4.dp)) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Read again", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
    if (!open) return
    val bill = cart.bill
    if (bill != null) {
        bill.lines.forEach { line ->
            Row(Modifier.fillMaxWidth()) {
                Text(line.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Text(
                    when {
                        line.amount == 0.0 && line.kind != ChargeKind.Items -> "Free"
                        line.amount < 0 -> "−" + formatRupees(-line.amount)
                        else -> formatRupees(line.amount)
                    },
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        bill.extra?.takeIf { it > 0.5 }?.let { Hint("Charges add ${formatRupees(it)} on top of the items.") }
        CashbackHints(bill)
        bill.freeDeliveryGap?.let { gap ->
            Hint("Free delivery above ${formatRupees(bill.freeDeliveryAbove!!)}: add ${formatRupees(gap)} more to save the ${formatRupees(bill.deliveryFee)} fee.")
        } ?: bill.freeDeliveryAbove?.let { Hint("Free delivery above ${formatRupees(it)}.") }
    }
    Row {
        TextButton(onClick = { onOpenCart(cart.providerKey) }) { Text("Open cart to order") }
        if (!takenOut && cart.items.any { it.addedByApp > 0 }) {
            TextButton(onClick = { onEmptyAdded(cart) }, enabled = !busy) { Text("Remove what was added") }
        }
    }
}

/**
 * The shopper changed a site's cart on the site while away from the chat. The app reads it at
 * once; the card stands out, says what the cart holds and costs now, and opens it in one tap.
 */
@Composable
fun CartChangedCard(
    change: ChatEntry.CartChanged,
    siteName: String,
    busy: Boolean,
    onShowCart: () -> Unit,
    onOpenCart: () -> Unit,
    onCompare: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.tertiaryContainer)
            .padding(12.dp)
    ) {
        val units = change.units ?: change.now
        Text(
            "Your $siteName cart changed",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer
        )
        Text(
            "$units item${if (units == 1) "" else "s"}" + (change.toPay?.let { " · ${formatRupees(it)} to pay now" } ?: "") +
                " (was ${change.before})",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onTertiaryContainer
        )
        Text(
            when {
                change.read -> "Read just now. Your cart stays as you left it."
                busy -> "Reading it now…"
                else -> "You changed it on $siteName. Your cart stays as you left it."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer
        )
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onShowCart, enabled = change.read || !busy) { Text(if (change.read) "See what's in it" else "Read it") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = onOpenCart) { Text("Open cart") }
        }
        TextButton(onClick = onCompare, enabled = !busy) { Text("Compare this cart on other sites") }
    }
}

/** What a site's cart holds, line by line, with who put each line in and its bill. */
@Composable
fun CartContentsView(contents: CartContents, siteName: String, onOpenCart: (String) -> Unit, onCompare: (() -> Unit)? = null) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(12.dp)
    ) {
        Text("Your $siteName cart", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(4.dp))
        if (contents.lines.isEmpty()) {
            Text("It's empty.", style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        val bill = contents.bill
        Text(
            "${contents.units} item${if (contents.units == 1) "" else "s"}" + (bill?.let { " · ${formatRupees(it.toPay)} to pay" } ?: ""),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
        )
        bill?.freeDeliveryGap?.let { gap ->
            Hint("${formatRupees(gap)} more for free delivery (above ${formatRupees(bill.freeDeliveryAbove!!)}); delivery is ${formatRupees(bill.deliveryFee)} now.")
        }
        bill?.extra?.takeIf { it > 0.5 }?.let { Hint("Charges add ${formatRupees(it)} on top of the items.") }
        CashbackHints(bill)
        if (bill == null) Hint("Its bill couldn't be read; open the cart to see it.")
        contents.lines.forEach { line ->
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(
                        (if (line.count > 1) "${line.count} × " else "") + line.name,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    val who = when {
                        line.appUnits == 0 -> "you added"
                        line.shopperUnits == 0 -> "the app added"
                        else -> "the app added ${line.appUnits}, you ${line.shopperUnits}"
                    }
                    Hint(listOfNotNull(line.size, who).joinToString(" · "))
                }
                contents.lineTotal(line)?.takeIf { contents.pricesAreLineTotals != null || line.count == 1 }?.let {
                    Text(formatRupees(it), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
        if (onCompare != null) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onCompare) { Text("Compare this cart on other sites") }
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Hint("Read at ${timeOfDay(contents.readAtMillis)}")
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { onOpenCart(contents.providerKey) }) { Text("Open cart") }
        }
    }
}

/**
 * Every cart the app has read, pinned above the list: one line ("Your carts · Blinkit ₹266 ·
 * Zepto ₹262"), which opens to each site's total and when it was read, and one site at a time
 * to its lines and buttons. Carts changed on the site since they were read say so.
 */
@Composable
fun CartsBar(
    /** In the sites' order. */
    carts: List<CartContents>,
    /** Sites whose cart was changed on the site since it was read (or never read). */
    changed: List<String>,
    /** A site whose cart was just read: the bar opens at it, then calls [onFocusShown]. */
    focus: String?,
    onFocusShown: () -> Unit,
    siteName: (String) -> String,
    busy: Boolean,
    onRecheck: (String) -> Unit,
    onOpenCart: (String) -> Unit,
    onCompare: (String) -> Unit
) {
    var open by rememberSaveable { mutableStateOf(false) }
    var openSite by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(focus) {
        if (focus != null) {
            open = true
            openSite = focus
            onFocusShown()
        }
    }
    val unread = changed.filter { site -> carts.none { it.providerKey == site } }
    // Empty carts say little: one mention at the end, after the carts with something in them.
    val empty = carts.filter { it.lines.isEmpty() && it.providerKey !in changed }
    val filled = carts - empty.toSet()
    val emptyNote = if (empty.isEmpty()) null else empty.joinToString(", ") { siteName(it.providerKey) } + " empty"
    fun summary(c: CartContents): String =
        siteName(c.providerKey) + " " + (c.bill?.let { formatRupees(it.toPay) } ?: "${c.units} item${if (c.units == 1) "" else "s"}") +
            if (c.providerKey in changed) " (changed)" else ""
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .animateContentSize()
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = if (open) "Hide the carts" else "Show the carts",
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Text("Your carts", style = MaterialTheme.typography.labelLarge)
                if (!open && filled.isEmpty() && unread.isEmpty()) {
                    emptyNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
        // Folded: one chip per cart, which opens the bar right at that cart's lines. A cart
        // changed on its site stands out.
        if (!open && (filled.isNotEmpty() || unread.isNotEmpty())) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 34.dp, end = 12.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                (filled.map { it.providerKey to summary(it) } + unread.map { it to "${siteName(it)} changed" }).forEach { (site, label) ->
                    val hot = site in changed
                    AssistChip(
                        onClick = {
                            open = true
                            openSite = site
                        },
                        label = { Text(label, maxLines = 1) },
                        colors = if (hot) AssistChipDefaults.assistChipColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            labelColor = MaterialTheme.colorScheme.onTertiaryContainer
                        ) else AssistChipDefaults.assistChipColors()
                    )
                    Spacer(Modifier.width(6.dp))
                }
                emptyNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        if (!open) return@Column
        Column(Modifier.padding(start = 34.dp, end = 12.dp, bottom = 8.dp)) {
            filled.forEach { c ->
                val site = c.providerKey
                val name = siteName(site)
                val bill = c.bill
                Row(
                    Modifier.fillMaxWidth().clickable { openSite = if (openSite == site) null else site }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(name, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                        Text(
                            "${c.units} item${if (c.units == 1) "" else "s"} · read at ${timeOfDay(c.readAtMillis)}" +
                                if (site in changed) " · changed on $name since" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (site in changed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        bill?.let { "${formatRupees(it.toPay)} to pay" } ?: if (c.lines.isEmpty()) "empty" else "bill not read",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
                    )
                    Icon(
                        if (openSite == site) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.padding(start = 4.dp).size(18.dp)
                    )
                }
                if (openSite == site) {
                    c.lines.forEach { line ->
                        Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 2.dp)) {
                            Text(
                                (if (line.count > 1) "${line.count} × " else "") + line.name +
                                    if (line.appUnits > 0) " · app added" else "",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            c.lineTotal(line)?.takeIf { c.pricesAreLineTotals != null || line.count == 1 }?.let {
                                Text(formatRupees(it), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                    bill?.extra?.takeIf { it > 0.5 }?.let { Hint("Charges add ${formatRupees(it)} on top of the items.") }
                    CashbackHints(bill)
                    bill?.freeDeliveryGap?.let { Hint("${formatRupees(it)} more for free delivery.") }
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton(onClick = { onRecheck(site) }, enabled = !busy) { Text("Read again") }
                        TextButton(onClick = { onOpenCart(site) }) { Text("Open cart") }
                        if (c.lines.isNotEmpty()) TextButton(onClick = { onCompare(site) }, enabled = !busy) { Text("Compare on other sites") }
                    }
                }
            }
            unread.forEach { site ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${siteName(site)}: changed on the site, not read yet",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { onRecheck(site) }, enabled = !busy) { Text("Read it") }
                }
            }
            emptyNote?.let { Hint("$it, as last read.") }
        }
    }
}

/**
 * A bill's cashback offers, in the site's own words, apart from what it says to pay: money back
 * after paying, often only when paying a certain way.
 */
@Composable
private fun CashbackHints(bill: com.opencompares.android.shopping.Bill?) {
    val offers = bill?.cashback.orEmpty()
    if (offers.isEmpty()) return
    offers.forEach { Hint("Cashback: ${it.text}") }
    val sure = bill!!.certainCashback
    Hint(
        if (sure >= 0.5) "${formatRupees(sure)} comes back to your wallet after you pay; the comparison counts it."
        else "Paid back only if you pay that way; not taken off the total above."
    )
}

private fun timeOfDay(millis: Long): String =
    java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(millis))

/** A free-delivery top-up this small or less is worth pointing out on the card itself. */
private const val TOP_UP_SHOWN = 150.0

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
