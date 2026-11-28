package com.opencompares.android.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.formatRupees
import com.opencompares.android.shopping.BasketResult
import com.opencompares.android.shopping.CartComparison
import com.opencompares.android.shopping.QuickReplies
import com.opencompares.android.shopping.QuickReply
import com.opencompares.android.shopping.SiteCart
import com.opencompares.android.shopping.ChatEntry
import com.opencompares.android.shopping.ItemChange
import com.opencompares.android.shopping.ItemOption
import com.opencompares.android.shopping.ListDiff
import com.opencompares.android.shopping.ItemPlan
import com.opencompares.android.shopping.ShoppingSession
import com.opencompares.android.shopping.ShoppingWork
import com.opencompares.android.shopping.shortName
import com.opencompares.android.shopping.SiteActivity
import com.opencompares.android.shopping.WantedItem
import com.opencompares.android.shopping.describe

/**
 * The landing screen: a chat that asks what the shopper wants, then finds where to buy it.
 * It covers the marketplace panes, which keep loading underneath so they can be searched.
 */
@Composable
fun ShoppingChat(
    session: ShoppingSession,
    signedIn: Boolean,
    siteName: (String) -> String,
    onSignIn: () -> Unit,
    onFindPrices: () -> Unit,
    onOpenOffer: (providerKey: String, url: String) -> Unit,
    /** Reads a product's page for the product view. */
    onReadPage: (providerKey: String, offer: Offer) -> Unit,
    /** Fills these sites' carts with the result, emptying them first if asked. */
    onFillCarts: (BasketResult, List<String>, emptyFirst: Boolean) -> Unit,
    onOpenCart: (String) -> Unit,
    onEmptyAdded: (SiteCart) -> Unit,
    /** Leaves each cart with only its part of a split order. */
    onKeepPlan: (CartComparison) -> Unit,
    /** The sites that are on, for the examples offered before the first message. */
    siteKeys: List<String>,
    /** Asks to empty these sites' carts completely. */
    onEmptyCarts: (List<String>) -> Unit,
    cartCount: (String) -> Int?,
    onSend: (String) -> Unit,
    /** Auto mode: each changed list goes straight on to filled carts and real totals. */
    autoMode: Boolean,
    autoEmptyFirst: Boolean,
    onAutoMode: (on: Boolean, emptyFirst: Boolean) -> Unit,
    /** Whether the fill dialog starts with "Empty these carts first" ticked. */
    fillEmptyFirst: Boolean,
    /** A short panel under the live sites while the app works in them: the latest messages and progress only. */
    compact: Boolean = false,
    /** Opens the whole chat from the compact panel. */
    onShowChat: () -> Unit = {},
    /** Goes back to watching the sites while the app works in them; null when there is nothing to watch. */
    onWatch: (() -> Unit)? = null,
    /** Opens a site full screen for the shopper to log in or set the address, as Set up does. */
    onSetUpSite: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    /** Shown under the greeting: the shopper's sites and delivery location. */
    sitesCard: @Composable () -> Unit = {}
) {
    val listState = rememberLazyListState()
    val work = session.work
    val lastResultId = session.entries.lastOrNull { it is ChatEntry.ResultCard }?.id
    val lastCartId = session.entries.lastOrNull { it is ChatEntry.CartCard }?.id
    // The newest prices, if they are for the list as it is now and some site has items: only
    // those can go in the carts.
    val current = (session.entries.lastOrNull { it is ChatEntry.ResultCard } as? ChatEntry.ResultCard)?.result
        ?.takeIf { r -> session.list.isNotEmpty() && r.items.map { it.item } == session.list && r.sites.any { it.found.isNotEmpty() } }
    // The result whose carts the shopper is about to fill, while the confirm dialog is open.
    var confirming by remember { mutableStateOf<BasketResult?>(null) }
    // The product opened from a prices card, if any.
    var viewing by remember { mutableStateOf<Viewing?>(null) }
    viewing?.let { v ->
        val idle = work == ShoppingWork.Idle
        val link = v.option.offer.link
        ProductView(
            option = v.option,
            siteName = siteName(v.option.providerKey),
            itemName = v.plan.item.name,
            details = link?.let { session.productPages[it] },
            reading = link != null && session.readingPage == link,
            onRead = if (idle && link != null) { { onReadPage(v.option.providerKey, v.option.offer) } } else null,
            onOpenOnSite = if (idle && link != null) {
                {
                    viewing = null
                    onOpenOffer(v.option.providerKey, link)
                }
            } else null,
            // As the card is now: a product put in use since the view opened shows as in use.
            inUse = currentPlan(session, v)?.options?.contains(v.option) == true,
            onUse = if (v.entryId == lastResultId && idle) {
                {
                    viewing = null
                    session.usePick(v.entryId, v.plan, v.option, siteName(v.option.providerKey))
                }
            } else null,
            onFindElsewhere = if (idle && signedIn) {
                {
                    viewing = null
                    onSend(findElsewhereMessage(v.option, siteName))
                }
            } else null,
            onDismiss = { viewing = null }
        )
    }
    // The assistant was asked to open a cart: show it, as the cart card's button does.
    LaunchedEffect(session.openCartRequest) {
        session.openCartRequest?.let { key ->
            session.openCartRequestShown()
            onOpenCart(key)
        }
    }
    // The agent asked the shopper to log in or set the address on a site: open it, as Set up does.
    LaunchedEffect(session.setupRequest) {
        session.setupRequest?.let { key ->
            session.setupRequestShown()
            onSetUpSite(key)
        }
    }
    // The assistant was asked to fill the carts: ask which sites, as the button does.
    LaunchedEffect(session.fillRequest) {
        session.fillRequest?.let { result ->
            confirming = result
            session.fillRequestShown()
        }
    }
    confirming?.let { result ->
        CartConfirmDialog(
            result = result,
            emptyFirstAtStart = fillEmptyFirst,
            siteName = siteName,
            cartCount = cartCount,
            onConfirm = { keys, emptyFirst ->
                confirming = null
                onFillCarts(result, keys, emptyFirst)
            },
            onDismiss = {
                confirming = null
                // An agent waiting for this answer hears that no carts were filled.
                session.declineFill()
            }
        )
    }
    var autoSetup by remember { mutableStateOf(false) }
    if (autoSetup) {
        AutoModeDialog(
            on = autoMode,
            emptyFirst = autoEmptyFirst,
            onSave = { on, emptyFirst ->
                autoSetup = false
                onAutoMode(on, emptyFirst)
            },
            onDismiss = { autoSetup = false }
        )
    }

    LaunchedEffect(session.entries.size, work) {
        val count = listState.layoutInfo.totalItemsCount
        if (count > 0) listState.animateScrollToItem(count - 1)
    }
    // When the chat gets less room (the list bar or the keyboard opening), keep the newest
    // messages and quick replies in view, if they were in view before.
    LaunchedEffect(listState) {
        var lastHeight = 0
        var atEnd = true
        snapshotFlow { listState.layoutInfo.viewportSize.height to listState.canScrollForward }.collect { (height, canScrollForward) ->
            if (height < lastHeight && atEnd) {
                val count = listState.layoutInfo.totalItemsCount
                if (count > 0) listState.scrollToItem(count - 1)
            } else {
                atEnd = !canScrollForward
            }
            lastHeight = height
        }
    }

    // Surface also stops touches reaching the panes underneath.
    Surface(modifier = modifier, color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().imePadding()) {
            if (compact) {
                HorizontalDivider()
                val sites = session.siteActivity.values
                val done = sites.count { it.state != SiteActivity.State.Working }
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = onShowChat).padding(horizontal = 12.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Watching the sites" + if (sites.isNotEmpty()) " · $done of ${sites.size} done" else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    Text("Show the chat", style = MaterialTheme.typography.labelMedium)
                    Icon(Icons.Filled.ExpandLess, contentDescription = "Show the chat", modifier = Modifier.size(18.dp))
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // The greeting, then the sites card, then the conversation. The compact panel
                // keeps its little room for the conversation.
                if (!compact) {
                    items(session.entries.take(1), key = { it.id }) { entry ->
                        if (entry is ChatEntry.FromAssistant) Bubble(entry.text, fromUser = false)
                    }
                    item(key = "sites") { sitesCard() }
                }
                items(session.entries.drop(1), key = { it.id }) { entry ->
                    when (entry) {
                        is ChatEntry.FromUser -> Bubble(entry.text, fromUser = true)
                        is ChatEntry.FromAssistant ->
                            if (entry.usageLimit) UsageLimitCard() else Bubble(entry.text, fromUser = false, isError = entry.isError)
                        is ChatEntry.ListCard -> ListCard(entry.items, entry.diff, entry.full)
                        is ChatEntry.ResultCard -> ResultCard(
                            entry = entry,
                            siteName = siteName,
                            onView = { plan, option, similar -> viewing = Viewing(entry.id, plan, option, similar) },
                            // Choosing a product is a message to the assistant, so the chat shows what was asked.
                            // Use this puts a product in use on the card at once; only the newest
                            // prices, and not while the app works.
                            onChoose = if (entry.id == lastResultId && work == ShoppingWork.Idle) {
                                { plan, option, _ -> session.usePick(entry.id, plan, option, siteName(option.providerKey)) }
                            } else null,
                            // Only the newest prices can go in the carts; older ones may be stale.
                            onCheckTotals = if (entry.id == lastResultId && work == ShoppingWork.Idle) {
                                { confirming = entry.result }
                            } else null
                        )
                        is ChatEntry.CartCard -> CartCard(
                            comparison = entry.comparison,
                            siteName = siteName,
                            busy = work != ShoppingWork.Idle,
                            onOpenCart = onOpenCart,
                            onEmptyAdded = onEmptyAdded,
                            onEmptyCarts = onEmptyCarts,
                            takenOut = { it in session.takenOut },
                            // Only the newest bills can be split; older carts may have changed since.
                            onKeepPlan = if (entry.id == lastCartId && work == ShoppingWork.Idle) onKeepPlan else null
                        )
                    }
                }
                if (!signedIn) {
                    item(key = "sign-in") {
                        Column {
                            Bubble("Use your ChatGPT plan so I can read your list and find the best products across sites.", fromUser = false)
                            Spacer(Modifier.height(8.dp))
                            ContinueWithChatGptButton(onClick = onSignIn)
                        }
                    }
                }
                if (work != ShoppingWork.Idle) {
                    item(key = "work") { WorkRow(work, onStop = session::stop, compact = compact, onWatch = onWatch, steps = session.runSteps) }
                }
                // What to tap next, until the shopper writes again: examples, steps after prices or
                // bills, or the assistant's own suggestions.
                val replies = if (work == ShoppingWork.Idle && signedIn) QuickReplies.next(session.entries, siteKeys, current, siteName) else emptyList()
                if (replies.isNotEmpty()) {
                    item(key = "suggestions") {
                        QuickReplyRow(replies) { reply ->
                            when (reply) {
                                is QuickReply.Say -> onSend(reply.label)
                                QuickReply.CheckCharges -> current?.let { confirming = it }
                                is QuickReply.OpenCart -> onOpenCart(reply.providerKey)
                            }
                        }
                    }
                }
            }
            // Watching: the panel is only the latest messages and progress.
            if (compact) return@Column
            HorizontalDivider()
            if (session.list.isNotEmpty()) {
                // With current prices the bar offers Check extra charges, so it never scrolls out of reach.
                ListBar(
                    items = session.list,
                    isUpdate = session.hasResults,
                    canSearch = work == ShoppingWork.Idle,
                    onFindPrices = onFindPrices,
                    onCheckTotals = current?.let { result -> { confirming = result } }
                )
            }
            AutoModeRow(autoMode, autoEmptyFirst, onClick = { autoSetup = true })
            MessageInput(enabled = signedIn, canSend = work == ShoppingWork.Idle, autoMode = autoMode, onSend = onSend)
            // OpenAI asks for this near the message box while the ChatGPT plan pays for requests.
            if (signedIn) {
                Box(Modifier.fillMaxWidth().padding(bottom = 2.dp), contentAlignment = Alignment.Center) {
                    ChatGptPlanLine()
                }
            }
        }
    }
}

/** The auto mode switch above the message box, saying what sending will do. */
@Composable
private fun AutoModeRow(on: Boolean, emptyFirst: Boolean, onClick: () -> Unit) {
    // One line: what auto mode does is explained in its dialog.
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Auto mode", style = MaterialTheme.typography.labelLarge)
        Text(
            when {
                !on -> " · off: you confirm before carts are filled"
                emptyFirst -> " · on: straight to carts, emptied first"
                else -> " · on: straight to carts"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 40.dp) {
            Switch(checked = on, onCheckedChange = { onClick() }, modifier = Modifier.scale(0.8f))
        }
    }
}

/** Explains auto mode and asks what to do with carts that already have items. */
@Composable
private fun AutoModeDialog(on: Boolean, emptyFirst: Boolean, onSave: (on: Boolean, emptyFirst: Boolean) -> Unit, onDismiss: () -> Unit) {
    var empty by remember { mutableStateOf(emptyFirst) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Auto mode") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Send your list and the app does the rest: it searches every site, puts the items in each site's cart " +
                        "and reads the real bills with all charges, without asking in between. Nothing is ordered; you check out yourself.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(10.dp))
                Text("If a site's cart already has other items:", style = MaterialTheme.typography.labelLarge)
                ChoiceRow(
                    selected = !empty,
                    title = "Add to them",
                    detail = "Your items stay. That site's bill includes them, so it isn't compared."
                ) { empty = false }
                ChoiceRow(
                    selected = empty,
                    title = "Empty the cart first",
                    detail = "Takes everything out, including items you added on the site yourself."
                ) { empty = true }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(true, empty) }) { Text(if (on) "Save" else "Turn on") }
        },
        dismissButton = {
            if (on) TextButton(onClick = { onSave(false, empty) }) { Text("Turn off") }
            else TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun ChoiceRow(selected: Boolean, title: String, detail: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        RadioButton(selected = selected, onClick = onClick)
        Column(Modifier.weight(1f).padding(top = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Bubble(text: String, fromUser: Boolean, isError: Boolean = false) {
    Box(Modifier.fillMaxWidth(), contentAlignment = if (fromUser) Alignment.CenterEnd else Alignment.CenterStart) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = when {
                isError -> MaterialTheme.colorScheme.onErrorContainer
                fromUser -> MaterialTheme.colorScheme.onPrimaryContainer
                else -> MaterialTheme.colorScheme.onSurface
            },
            modifier = Modifier
                .widthIn(max = 320.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(
                    when {
                        isError -> MaterialTheme.colorScheme.errorContainer
                        fromUser -> MaterialTheme.colorScheme.primaryContainer
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    }
                )
                .padding(horizontal = 12.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun ChatCard(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(12.dp)
    ) { content() }
}

/**
 * What a message did to the list. The whole list is always in the bar above the message box,
 * so the chat only notes the change, unless the shopper asked to see the list ([full]).
 */
@Composable
private fun ListCard(items: List<WantedItem>, diff: ListDiff?, full: Boolean) {
    if (!full) {
        ChatCard {
            Text(if (diff == null) "Your list" else "List updated", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(changeNote(items, diff), style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    ChatCard {
        Text("Your list", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(4.dp))
        items.forEach { item ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(item.name, style = MaterialTheme.typography.bodyMedium)
                    // Say what this message did, so a wrong guess (added vs replaced) is easy to spot.
                    val change = diff?.changes?.get(item.id)
                    val label = when (change) {
                        ItemChange.Added -> "new"
                        ItemChange.Replaced -> "replaces ${diff.replaced[item.id]?.name}"
                        ItemChange.Changed -> "changed"
                        else -> null
                    }
                    label?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
                }
                if (item.amountText.isNotEmpty()) {
                    Text(item.amountText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        diff?.removed?.forEach { gone ->
            Text(
                gone.name,
                style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.LineThrough),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 2.dp)
            )
        }
    }
}

/** "+ Bread · Milk (2 l) · Idli batter → MTR idli mix · − Papaya", or the items of a first list. */
private fun changeNote(items: List<WantedItem>, diff: ListDiff?): String {
    fun withAmount(item: WantedItem) = item.name + (item.amountText.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: "")
    if (diff == null) return items.joinToString(", ") { withAmount(it) }
    val parts = items.mapNotNull { item ->
        when (diff.changes[item.id]) {
            ItemChange.Added -> "+ ${withAmount(item)}"
            ItemChange.Replaced -> "${diff.replaced[item.id]?.name} → ${withAmount(item)}"
            ItemChange.Changed -> withAmount(item)
            else -> null
        }
    } + diff.removed.map { "− ${it.name}" }
    return parts.joinToString(" · ")
}

/**
 * The shopping list, pinned above the message box: one line with the next step, which opens
 * to show every item. With prices for the list as it is, the step is [onCheckTotals];
 * otherwise it is finding prices.
 */
@Composable
private fun ListBar(
    items: List<WantedItem>,
    isUpdate: Boolean,
    canSearch: Boolean,
    onFindPrices: () -> Unit,
    onCheckTotals: (() -> Unit)?
) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .animateContentSize()
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = if (open) "Hide the list" else "Show the list",
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Your list · ${items.size} item${if (items.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelLarge
                )
                if (!open) {
                    Text(
                        items.joinToString(", ") { it.name },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (onCheckTotals != null) {
                TextButton(onClick = onCheckTotals, enabled = canSearch) { Text("Check extra charges") }
            } else {
                TextButton(onClick = onFindPrices, enabled = canSearch) {
                    Text(if (isUpdate) "Update prices" else "Find prices")
                }
            }
        }
        if (open) {
            Column(Modifier.padding(start = 34.dp, end = 16.dp, bottom = 8.dp)) {
                items.forEach { item ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                        Text(item.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        if (item.amountText.isNotEmpty()) {
                            Text(item.amountText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (onCheckTotals != null) {
                    Hint("Check extra charges adds the items to each site's cart, after you confirm, and reads the bill. Nothing is ordered.")
                    TextButton(onClick = onFindPrices, enabled = canSearch, contentPadding = PaddingValues(0.dp)) {
                        Text("Update prices")
                    }
                } else {
                    Hint(
                        if (isUpdate) "Update prices searches again only for new or changed items."
                        else "Find prices searches each site for every item, with your logins and location."
                    )
                }
            }
        }
    }
}

/** Quick replies under the chat; a tap sends one, or takes the step it names. */
@Composable
private fun QuickReplyRow(replies: List<QuickReply>, onTap: (QuickReply) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        replies.forEach { reply ->
            SuggestionChip(onClick = { onTap(reply) }, label = { Text(reply.label) })
            Spacer(Modifier.width(8.dp))
        }
    }
}

/** The card's item as it is now, after any Use this, for the product view. */
private fun currentPlan(session: ShoppingSession, v: Viewing): ItemPlan? =
    (session.entries.firstOrNull { it.id == v.entryId } as? ChatEntry.ResultCard)?.result?.items
        ?.firstOrNull { it.item.id == v.plan.item.id && it.item.name == v.plan.item.name }

/** What Find on other sites asks the agent. */
private fun findElsewhereMessage(option: ItemOption, siteName: (String) -> String): String =
    "Find \"${option.offer.name}\" (${formatRupees(option.offer.price)} on ${siteName(option.providerKey)}) on the other sites too"

/**
 * What the app is doing, with Stop. [compact] leaves out each site's step, which its pane
 * shows; [onWatch] offers to show the sites working.
 */
@Composable
private fun WorkRow(
    work: ShoppingWork,
    onStop: () -> Unit,
    compact: Boolean = false,
    onWatch: (() -> Unit)? = null,
    /** What the agent has done so far in this run, newest last. */
    steps: List<String> = emptyList()
) {
    Column {
        WorkLine(work, onStop, compact, onWatch)
        steps.takeLast(if (compact) 2 else MAX_STEPS_SHOWN).forEach { step ->
            Text(
                "✓ $step",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 28.dp, top = 2.dp)
            )
        }
    }
}

/** Steps listed under the progress line, newest last. */
private const val MAX_STEPS_SHOWN = 6

@Composable
private fun WorkLine(work: ShoppingWork, onStop: () -> Unit, compact: Boolean, onWatch: (() -> Unit)?) {
    val text = work.describe(withSteps = !compact)
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        onWatch?.let {
            Button(
                onClick = it,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.height(32.dp)
            ) {
                Icon(Icons.Filled.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Watch", style = MaterialTheme.typography.labelLarge)
            }
        }
        if (work is ShoppingWork.Searching || work == ShoppingWork.Matching || work is ShoppingWork.Carting || work is ShoppingWork.Acting) {
            TextButton(onClick = onStop) { Text("Stop") }
        }
    }
}

@Composable
private fun ResultCard(
    entry: ChatEntry.ResultCard,
    siteName: (String) -> String,
    /** Opens a product in the product view. */
    onView: (ItemPlan, ItemOption, similar: Boolean) -> Unit,
    /** Chooses a product for an item; null on older prices, or while busy. */
    onChoose: ((ItemPlan, ItemOption, similar: Boolean) -> Unit)?,
    onCheckTotals: (() -> Unit)?
) {
    val result = entry.result
    ChatCard {
        Text("Prices for your list", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Hint("Item prices only. Delivery, handling and other charges show up in each site's cart.")
        Spacer(Modifier.height(8.dp))
        Summary(result, siteName)
        if (onCheckTotals != null && result.sites.any { it.found.isNotEmpty() }) {
            Spacer(Modifier.height(8.dp))
            Button(onClick = onCheckTotals) { Text("Check extra charges") }
            Hint("Adds the items to each site's cart, after you confirm, and reads the bill. Nothing is ordered.")
        }
        if (entry.needLogin.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Hint("${entry.needLogin.joinToString()} asked you to log in, so it was left out. Log in in its pane and search again.")
        }
        if (entry.needLocation.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Hint("${entry.needLocation.joinToString()} asked for a delivery address, so it was left out. Use Set up in Your sites, then search again.")
        }
        if (entry.noResults.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Hint("${entry.noResults.joinToString()} showed no products, so it was left out.")
        }
        entry.reusedNote?.let {
            Spacer(Modifier.height(6.dp))
            Hint(it)
        }
        entry.warnings.forEach {
            Spacer(Modifier.height(6.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        result.items.forEach { plan ->
            Spacer(Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(Modifier.height(6.dp))
            ItemRows(plan, result, siteName, onView, onChoose)
        }
    }
}

@Composable
private fun Summary(result: BasketResult, siteName: (String) -> String) {
    val single = result.bestSingleSite
    // The agent's suggestion leads, the same one its reply makes; the cheapest site follows when
    // it is another one, so the shopper sees why they differ.
    val recommended = result.recommended
    if (recommended != null) {
        val site = recommended.providerKey?.let { key -> result.sites.firstOrNull { it.providerKey == key } }
        Text(
            if (site != null) "Suggested: ${siteName(site.providerKey)}, ${formatRupees(site.subtotal)}" else "Suggested: split the order",
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.primary
        )
        if (recommended.reason.isNotEmpty()) Text(recommended.reason, style = MaterialTheme.typography.bodySmall)
        if (single != null && single.providerKey != recommended.providerKey) {
            Text(
                "Cheapest for everything: ${siteName(single.providerKey)}, ${formatRupees(single.subtotal)}",
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
            )
        }
        Spacer(Modifier.height(4.dp))
    } else if (single != null) {
        val everything = if (result.unavailable.isEmpty()) "Everything" else "Everything that was found"
        Text(
            "$everything on ${siteName(single.providerKey)}: ${formatRupees(single.subtotal)}",
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
        )
    } else if (result.items.isNotEmpty()) {
        Text("No single site has everything.", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
    }
    result.sites.forEach { site ->
        val total = site.found.size + site.missing.size
        val coverage = when {
            !site.complete -> "${site.found.size} of $total items"
            result.unavailable.isEmpty() -> "all $total items"
            else -> "all $total found items"
        }
        val walled = result.items.filter { site.providerKey in it.loginNeeded }.map { it.item }
        val notThere = site.missing - walled.toSet()
        val missing = listOfNotNull(
            notThere.takeIf { it.isNotEmpty() && it.size <= 3 }?.let { "no ${it.joinToString { w -> w.name }}" },
            walled.takeIf { it.isNotEmpty() }?.let { "asked to log in for ${it.joinToString { w -> w.name }}" }
        ).joinToString("; ").let { if (it.isEmpty()) "" else " ($it)" }
        Text(
            "${siteName(site.providerKey)}: $coverage, ${formatRupees(site.subtotal)}$missing",
            style = MaterialTheme.typography.bodySmall
        )
    }
    val split = result.cheapestSplit
    val saving = single?.let { it.subtotal - result.cheapestSplitTotal }
    // Only worth a line when splitting costs less than one site, or no site has everything.
    if (split.size > 1 && (saving == null || saving >= 0.5)) {
        val sites = split.keys.joinToString(" and ") { siteName(it) }
        Spacer(Modifier.height(4.dp))
        Text(
            "Cheapest by item: ${formatRupees(result.cheapestSplitTotal)} across $sites" +
                (saving?.takeIf { it >= 0.5 }?.let { ", ${formatRupees(it)} less before charges" } ?: ""),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary
        )
    }
    if (result.unavailable.isNotEmpty()) {
        Text(
            "Not found anywhere: ${result.unavailable.joinToString { it.name }}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    }
}

@Composable
private fun ItemRows(
    plan: ItemPlan,
    result: BasketResult,
    siteName: (String) -> String,
    onView: (ItemPlan, ItemOption, similar: Boolean) -> Unit,
    onChoose: ((ItemPlan, ItemOption, similar: Boolean) -> Unit)?
) {
    // Choosing between sites' listings only makes sense when there is more than one.
    Row(Modifier.fillMaxWidth()) {
        Text(plan.item.name, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
        if (plan.item.amountText.isNotEmpty()) {
            Text(plan.item.amountText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    plan.options.forEach { option ->
        OptionRow(
            option, isCheapest = plan.hasClearCheapest && option == plan.cheapest, siteName(option.providerKey), { onView(plan, option, false) },
            chooseLabel = "", onChoose = null, yourPick = plan.isYourPick(option)
        )
    }
    // What the shopper changed with Use this, so the agent's note and reply aren't taken as current.
    plan.changes.forEach { change ->
        val now = change.now
        Text(
            "You changed the ${siteName(now.providerKey)} pick to ${shortName(now.offer.name)}, ${formatRupees(now.cost)}" +
                (change.original?.let { " (was ${shortName(it.offer.name)}, ${formatRupees(it.cost)})" } ?: ""),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 2.dp)
        )
    }
    if (plan.options.size > 1 && !plan.hasClearCheapest) Hint("Same price on more than one site.")
    val missingOn = result.sites.map { it.providerKey }
        .filter { key -> key !in plan.loginNeeded && plan.options.none { it.providerKey == key } }
    if (plan.loginNeeded.isNotEmpty()) {
        Hint("${plan.loginNeeded.joinToString { siteName(it) }} asked you to log in for this search.")
    }
    if (missingOn.isNotEmpty() && plan.options.isNotEmpty()) {
        Hint("Not found on ${missingOn.joinToString { siteName(it) }}")
    }
    if (plan.options.isEmpty() && plan.loginNeeded.isEmpty()) Hint("Not found on any site.")
    // The agent's shortlist: other good choices, from any site. Choosing one makes it that site's pick.
    if (plan.alternatives.isNotEmpty()) {
        Text("Also good:", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
        plan.alternatives.forEach { option ->
            OptionRow(
                option, isCheapest = false, siteName(option.providerKey), { onView(plan, option, false) },
                chooseLabel = "Use this", onChoose = onChoose?.let { { it(plan, option, false) } }
            )
        }
        Hint("Not counted in the totals until you use one.")
    }
    if (plan.similar.isNotEmpty()) {
        Text(
            if (plan.options.isEmpty()) "Similar, not exactly what you asked for:" else "Similar on other sites:",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(top = 4.dp)
        )
        plan.similar.forEach { option ->
            OptionRow(
                option, isCheapest = false, siteName(option.providerKey), { onView(plan, option, true) },
                chooseLabel = "Use this", onChoose = onChoose?.let { { it(plan, option, true) } }
            )
        }
        Hint("Not counted in the totals until you use one.")
    }
    plan.note?.let { Hint(if (plan.changes.isEmpty()) it else "The agent's note, from before your change: $it") }
}

/** A product opened from a prices card: which card, which item, and whether it is a similar one. */
private class Viewing(val entryId: Long, val plan: ItemPlan, val option: ItemOption, val similar: Boolean)

/** One site's listing: photo, site, name and size, price, and a button to choose it. Tapping opens the product view. */
@Composable
private fun OptionRow(
    option: ItemOption,
    isCheapest: Boolean,
    siteName: String,
    onView: () -> Unit,
    chooseLabel: String = "",
    onChoose: (() -> Unit)? = null,
    /** In use because the shopper chose it with Use this. */
    yourPick: Boolean = false
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "View this product", onClick = onView)
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.Top
    ) {
        option.offer.imageUrl?.let { url ->
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surface)
            )
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                listOfNotNull(siteName, "Your pick".takeIf { yourPick }, "Cheapest".takeIf { isCheapest }).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = if (isCheapest || yourPick) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            Text(
                listOf(option.offer.name, option.amountText, if (option.moreThanWanted) "more than you asked for" else "")
                    .filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            // Why the shopping agent picked it, where it checked, and what it couldn't confirm.
            option.reason?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            when (option.checked) {
                ItemOption.Checked.Photo -> "Checked in its photo"
                ItemOption.Checked.Page -> "Checked on its product page"
                else -> null
            }?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            option.unconfirmed?.let {
                Text("Not confirmed: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                formatRupees(option.cost),
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (isCheapest) FontWeight.Bold else FontWeight.Normal)
            )
            if (onChoose != null) {
                OutlinedButton(
                    onClick = onChoose,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(30.dp)
                ) { Text(chooseLabel, style = MaterialTheme.typography.labelMedium) }
            }
        }
    }
}

/**
 * The message box. It stays usable while the assistant works, so it keeps its focus and the
 * keyboard keeps its room; only sending waits until [canSend].
 */
@Composable
private fun MessageInput(enabled: Boolean, canSend: Boolean, autoMode: Boolean, onSend: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val send = {
        if (canSend && text.isNotBlank()) {
            onSend(text)
            text = ""
        }
    }
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.weight(1f),
            placeholder = { Text(if (autoMode) "Your list, to fill carts with" else "What do you want to buy?") },
            enabled = enabled,
            maxLines = 4,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() })
        )
        IconButton(onClick = send, enabled = enabled && canSend && text.isNotBlank()) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
