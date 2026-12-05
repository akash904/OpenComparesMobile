package com.opencompares.android.ui

import android.graphics.Bitmap
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import android.os.SystemClock
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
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
import com.opencompares.android.shopping.FeeEstimate
import com.opencompares.android.shopping.FillMode
import com.opencompares.android.shopping.QuickReplies
import com.opencompares.android.shopping.QuickReply
import com.opencompares.android.shopping.SiteCart
import com.opencompares.android.shopping.SiteTotal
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
    /** Fills these sites' carts with the result; the mode says what happens to what they hold already. */
    onFillCarts: (BasketResult, List<String>, FillMode) -> Unit,
    onOpenCart: (String) -> Unit,
    onEmptyAdded: (SiteCart) -> Unit,
    /** Leaves each cart with only its part of a split order. */
    onKeepPlan: (CartComparison) -> Unit,
    /** Looks at one site's cart on a bills card again, as it is now; adds nothing. */
    onCheckCartAgain: (cardId: Long, SiteCart) -> Unit,
    /** Reads a site's cart line by line and shows it in the chat; adds nothing. */
    onShowCart: (String) -> Unit,
    /** Reads a site's bill again for today's fees; adds nothing. */
    onRecheckFees: (String) -> Unit,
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
    /** What the fill dialog starts with for what a cart holds already. */
    fillMode: FillMode,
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
    sitesCard: @Composable () -> Unit = {},
    /** A small picture of a site's page as it shows now, by site key, for the board of sites; null for none. */
    snapshot: ((key: String, widthPx: Int) -> Bitmap?)? = null
) {
    val listState = rememberLazyListState()
    val work = session.work
    // The sites' pictures on the board, kept here rather than in the board, which the list drops
    // while it is scrolled out of sight; they belong to the run, so they go when it ends.
    val siteShots = remember { mutableStateMapOf<String, ImageBitmap>() }
    LaunchedEffect(work == ShoppingWork.Idle) { if (work == ShoppingWork.Idle) siteShots.clear() }
    // A first look isn't checked: no buttons on it, and carts are never filled from it.
    val lastResultId = session.entries.lastOrNull { it is ChatEntry.ResultCard && !it.draft }?.id
    val lastCartId = session.entries.lastOrNull { it is ChatEntry.CartCard }?.id
    // The newest prices, if they are for the list as it is now and some site has items: only
    // those can go in the carts.
    val current = (session.entries.lastOrNull { it is ChatEntry.ResultCard && !it.draft } as? ChatEntry.ResultCard)?.result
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
            modeAtStart = fillMode,
            siteName = siteName,
            // The badge where a pane shows one, else what the app last read in the cart.
            cartCount = { site -> listOfNotNull(cartCount(site), session.cartContents[site]?.units).maxOrNull() },
            onConfirm = { keys, mode, fillWithoutAsking ->
                confirming = null
                if (fillWithoutAsking) onAutoMode(true, mode == FillMode.Empty)
                onFillCarts(result, keys, mode)
            },
            onDismiss = {
                confirming = null
                // An agent waiting for this answer hears that no carts were filled.
                session.declineFill()
            }
        )
    }

    // Before the carts change: what the shopper already has, and lines to take out.
    session.cartQuestion?.let { question ->
        CartQuestionDialog(
            question = question,
            siteName = siteName,
            onAnswer = { session.answerCartQuestion(it) }
        )
    }

    // Also when a reply starts to stream in, or another site starts: what is new is at the end.
    LaunchedEffect(session.entries.size, work, session.liveReply != null, session.siteActivity.size) {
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
                            onFillSite = if (entry.id == lastResultId && work == ShoppingWork.Idle) {
                                { key -> confirming = entry.result.onlySites(setOf(key)) }
                            } else null,
                            onCheckTotals = if (entry.id == lastResultId && work == ShoppingWork.Idle) {
                                { confirming = entry.result }
                            } else null,
                            charges = session::chargesFor,
                            onRecheckFees = if (entry.id == lastResultId && work == ShoppingWork.Idle) onRecheckFees else null,
                            busy = work != ShoppingWork.Idle
                        )
                        is ChatEntry.CartCard -> CartCard(
                            comparison = entry.comparison,
                            siteName = siteName,
                            busy = work != ShoppingWork.Idle,
                            onOpenCart = onOpenCart,
                            onEmptyAdded = onEmptyAdded,
                            onEmptyCarts = onEmptyCarts,
                            takenOut = session::wasTakenOut,
                            // Only the newest bills can be split; older carts may have changed since.
                            onKeepPlan = if (entry.id == lastCartId && work == ShoppingWork.Idle) onKeepPlan else null,
                            onCheckAgain = { cart -> onCheckCartAgain(entry.id, cart) }
                        )
                        is ChatEntry.CartChanged -> CartChangedCard(
                            change = entry,
                            siteName = siteName(entry.providerKey),
                            busy = work != ShoppingWork.Idle,
                            // Read already: open the bar at it. Not read: read it now.
                            onShowCart = { if (entry.read) session.focusCart(entry.providerKey) else onShowCart(entry.providerKey) },
                            onOpenCart = { onOpenCart(entry.providerKey) },
                            onCompare = { onSend("Compare my ${siteName(entry.providerKey)} cart with the other sites") }
                        )
                        is ChatEntry.SiteNeedsYou -> Column {
                            Hint("${siteName(entry.providerKey)} asked to log in, so its prices may be missing or not yours.")
                            OutlinedButton(onClick = { onSetUpSite(entry.providerKey) }, enabled = work == ShoppingWork.Idle) {
                                Text("Log in on ${siteName(entry.providerKey)}")
                            }
                        }
                        is ChatEntry.CartContentsCard -> CartContentsView(
                            contents = entry.contents,
                            siteName = siteName(entry.contents.providerKey),
                            onOpenCart = onOpenCart,
                            // Only a cart with something in it, and not while the app works.
                            onCompare = if (entry.contents.lines.isNotEmpty() && work == ShoppingWork.Idle) {
                                { onSend("Compare my ${siteName(entry.contents.providerKey)} cart with the other sites") }
                            } else null
                        )
                        is ChatEntry.MemoryNote -> MemoryNoteRow(entry, onUndo = { session.undoMemoryNote(entry.id) })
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
                // The reply as it is written, before it is a message.
                session.liveReply?.let { text ->
                    item(key = "live-reply") { Bubble(text, fromUser = false) }
                }
                if (work != ShoppingWork.Idle) {
                    item(key = "work") {
                        WorkRow(
                            work,
                            onStop = session::stop,
                            compact = compact,
                            onWatch = onWatch,
                            steps = session.runSteps,
                            since = session.busySince,
                            thought = session.liveThought,
                            // Each site's step, in the order of the panes; the panes show them when in sight.
                            sites = if (compact) emptyList() else session.siteActivity.entries
                                .sortedBy { (key, _) -> siteKeys.indexOf(key).let { if (it < 0) Int.MAX_VALUE else it } }
                                .map { (key, activity) -> BoardSite(key, siteName(key), activity) },
                            snapshot = snapshot,
                            shots = siteShots
                        )
                    }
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
            // Every cart the app has read, as it was then; cards in the chat no longer repeat them.
            if (session.cartContents.isNotEmpty() || session.changedCarts.isNotEmpty()) {
                CartsBar(
                    carts = session.cartContents.values.sortedBy { c -> siteKeys.indexOf(c.providerKey).let { if (it < 0) Int.MAX_VALUE else it } },
                    changed = session.changedCarts.toList(),
                    focus = session.cartFocus,
                    onFocusShown = session::cartFocusShown,
                    siteName = siteName,
                    busy = work != ShoppingWork.Idle,
                    onRecheck = onShowCart,
                    onOpenCart = onOpenCart,
                    onCompare = { site -> onSend("Compare my ${siteName(site)} cart with the other sites") }
                )
                HorizontalDivider()
            }
            if (session.list.isNotEmpty() || session.takenOff.isNotEmpty()) {
                // The cart buttons are on the prices card; the bar only searches, when prices are missing or old.
                ListBar(
                    items = session.list,
                    isUpdate = session.hasResults,
                    canSearch = work == ShoppingWork.Idle,
                    onFindPrices = onFindPrices.takeIf { current == null },
                    onRemove = session::removeFromList,
                    canEdit = work == ShoppingWork.Idle,
                    editBase = if (session.takenOff.isEmpty()) emptyList() else session.editBase,
                    onPutBack = session::putBack
                )
            }
            // Auto mode is set in the menu or the fill dialog; it shows here only while it is on,
            // because then sending does more than usual.
            if (autoMode) AutoModeOnRow(autoEmptyFirst, onTurnOff = { onAutoMode(false, autoEmptyFirst) })
            MessageInput(enabled = signedIn, canSend = work == ShoppingWork.Idle, autoMode = autoMode, onSend = onSend)
            // OpenAI asks for this near the message box while the ChatGPT plan pays for requests.
            if (signedIn) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    ChatGptPlanLine(compact = true)
                }
            }
        }
    }
}

/** Above the message box while auto mode is on: sending fills carts, so it says so, with Turn off. */
@Composable
private fun AutoModeOnRow(emptyFirst: Boolean, onTurnOff: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "Auto mode on: carts fill without asking" + if (emptyFirst) ", emptied first" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 32.dp) {
            TextButton(onClick = onTurnOff, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Turn off") }
        }
    }
}

/** Explains auto mode and asks what to do with carts that already have items. */
@Composable
internal fun AutoModeDialog(on: Boolean, emptyFirst: Boolean, onSave: (on: Boolean, emptyFirst: Boolean) -> Unit, onDismiss: () -> Unit) {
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
 * The shopping list, pinned above the message box: one line, which opens to show every item.
 * It offers to search ([onFindPrices]) only while the prices are missing or older than the list;
 * what to do with prices is on the prices card.
 */
@Composable
private fun ListBar(
    items: List<WantedItem>,
    isUpdate: Boolean,
    canSearch: Boolean,
    onFindPrices: (() -> Unit)?,
    /** Takes an item off the list, and off the prices card; null hides the buttons. */
    onRemove: ((WantedItem) -> Unit)? = null,
    canEdit: Boolean = true,
    /** The list before anything was taken off since the last message; taken-off rows stay in it, with Put back. */
    editBase: List<WantedItem> = emptyList(),
    onPutBack: ((WantedItem) -> Unit)? = null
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
            if (onFindPrices != null) {
                TextButton(onClick = onFindPrices, enabled = canSearch) {
                    Text(if (isUpdate) "Update prices" else "Find prices")
                }
            } else {
                // Keeps the row the height it has with a button.
                Spacer(Modifier.height(40.dp))
            }
        }
        if (open) {
            Column(Modifier.padding(start = 34.dp, end = 4.dp, bottom = 8.dp)) {
                // A taken-off item keeps its row, struck through, so the rows don't shift under the
                // finger between taps (the bar grows upwards), and it can be put back.
                fun same(a: WantedItem, b: WantedItem) = a.id == b.id && a.name == b.name
                val rows = if (editBase.isEmpty()) items.map { it to false }
                else editBase.map { row -> row to items.none { same(it, row) } } +
                    items.filter { item -> editBase.none { same(it, item) } }.map { it to false }
                rows.forEach { (item, gone) ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                        val color = if (gone) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                        val style = if (gone) MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.LineThrough)
                        else MaterialTheme.typography.bodyMedium
                        Text(item.name, style = style, color = color, modifier = Modifier.weight(1f))
                        if (item.amountText.isNotEmpty()) {
                            Text(item.amountText, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (gone) {
                            TextButton(onClick = { onPutBack?.invoke(item) }, enabled = canEdit && onPutBack != null) { Text("Put back") }
                        } else if (onRemove != null) {
                            IconButton(onClick = { onRemove(item) }, enabled = canEdit, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Filled.Close, contentDescription = "Take ${item.name} off the list", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
                if (onRemove != null) Hint("Have some of these already? Tap × to take them off. To change an amount, say it in the chat.")
                if (onFindPrices != null) {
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
    steps: List<String> = emptyList(),
    /** When the run started, as SystemClock.elapsedRealtime; 0 to show no time. */
    since: Long = 0L,
    /** What the agent is thinking about now, in a few words; null when unknown. */
    thought: String? = null,
    /** Each site's step in this run. */
    sites: List<BoardSite> = emptyList(),
    /** A small picture of a site's page as it shows now; null shows the sites without pictures. */
    snapshot: ((key: String, widthPx: Int) -> Bitmap?)? = null,
    /** The sites' latest pictures, by site key, kept by the chat for the whole run. */
    shots: SnapshotStateMap<String, ImageBitmap> = remember { mutableStateMapOf() }
) {
    Column(Modifier.animateContentSize()) {
        WorkLine(work, onStop, compact, onWatch, since)
        thought?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 28.dp, top = 2.dp)
            )
        }
        if (sites.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            if (snapshot != null) SiteTiles(sites, snapshot, shots) else SiteBoard(sites)
        }
        // With the sites' own steps above, fewer of the agent's steps are needed.
        steps.takeLast(if (compact) 2 else if (sites.isNotEmpty()) MAX_STEPS_WITH_SITES else MAX_STEPS_SHOWN).forEach { step ->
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

/** Steps listed under the sites' board. */
private const val MAX_STEPS_WITH_SITES = 3

/** The sites' board's column of names: room for "Amazon Now", so the steps line up. */
private val SITE_NAME_WIDTH = 104.dp

/**
 * Every site the run is working in, one line each, as it happens: searching, what it found, or
 * that it needs the shopper. The same words the panes show, for when the chat covers them.
 */
@Composable
private fun SiteBoard(sites: List<BoardSite>) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Sites all searching for the same words: the progress line above says them once.
        val same = sameSearch(sites)
        sites.forEach { (_, name, activity) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                StateIcon(activity.state)
                Spacer(Modifier.width(8.dp))
                Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1, modifier = Modifier.width(SITE_NAME_WIDTH))
                Spacer(Modifier.width(8.dp))
                Text(
                    if (same != null && activity.text == same) "Searching…" else activity.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (activity.state == SiteActivity.State.NeedsYou) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/** A site on the board of sites: its key, name and step in the run. */
internal data class BoardSite(val key: String, val name: String, val activity: SiteActivity)

/** The words every site is searching for, when they all search the same: the progress line says them once. */
private fun sameSearch(sites: List<BoardSite>): String? =
    sites.filter { it.activity.state == SiteActivity.State.Working }.map { it.activity.text }
        .takeIf { it.size > 1 }?.distinct()?.singleOrNull()?.takeIf { it.startsWith("Searching") }

@Composable
internal fun StateIcon(state: SiteActivity.State) {
    Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
        when (state) {
            SiteActivity.State.Working -> CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp)
            SiteActivity.State.Done -> Icon(Icons.Filled.CheckCircle, contentDescription = "Done", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            SiteActivity.State.NeedsYou -> Icon(Icons.Filled.Warning, contentDescription = "Needs you", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
        }
    }
}

/**
 * Every site the run works in as a tile: a live picture of its page, its name and its step.
 * Pictures are taken one site at a time in turn, so drawing them never holds the screen up;
 * a site still working is taken more often than one that's done. A tap shows the site big.
 */
@Composable
private fun SiteTiles(sites: List<BoardSite>, snapshot: (key: String, widthPx: Int) -> Bitmap?, shots: SnapshotStateMap<String, ImageBitmap>) {
    val current by rememberUpdatedState(sites)
    var opened by remember { mutableStateOf<String?>(null) }
    val widthPx = with(LocalDensity.current) { TILE_PICTURE_WIDTH.roundToPx() }
    LaunchedEffect(Unit) {
        var turn = 0
        while (true) {
            val now = current
            // Working sites every turn; done ones every few turns, and at once when first seen.
            // Sites with no picture yet first, so no tile waits a whole turn for its first one.
            val due = now.filter { it.activity.state == SiteActivity.State.Working || it.key !in shots || turn % DONE_EVERY == 0 }
                .sortedBy { it.key in shots }
            for (site in due) {
                snapshot(site.key, widthPx)?.let { shots[site.key] = it.asImageBitmap() }
                delay(SNAPSHOT_GAP_MS)
            }
            turn++
            if (due.isEmpty()) delay(SNAPSHOT_GAP_MS)
        }
    }
    val same = sameSearch(sites)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        sites.chunked(TILE_COLUMNS).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { site ->
                    SiteTile(site, shots[site.key], same, Modifier.weight(1f)) { opened = site.key }
                }
                repeat(TILE_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    opened?.let { key ->
        val site = sites.firstOrNull { it.key == key }
        if (site == null) opened = null else SiteLook(site, snapshot, widthPx * BIG_TIMES) { opened = null }
    }
}

@Composable
private fun SiteTile(site: BoardSite, shot: ImageBitmap?, sameSearch: String?, modifier: Modifier, onOpen: () -> Unit) {
    val activity = site.activity
    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .border(
                width = if (activity.state == SiteActivity.State.Working) 2.dp else 1.dp,
                color = when (activity.state) {
                    SiteActivity.State.Working -> MaterialTheme.colorScheme.primary
                    SiteActivity.State.Done -> MaterialTheme.colorScheme.outlineVariant
                    SiteActivity.State.NeedsYou -> MaterialTheme.colorScheme.error
                },
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClickLabel = "Show ${site.name} big", onClick = onOpen)
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(TILE_SHAPE).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            if (shot != null) {
                // The top of the page: the search and the first results.
                Image(shot, contentDescription = "${site.name} now", contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.matchParentSize())
            } else {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            }
        }
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StateIcon(activity.state)
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Text(site.name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    tileStep(activity, sameSearch),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (activity.state == SiteActivity.State.NeedsYou) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** A site's step in the few words a tile has room for: "32 found" rather than "Found 32 products". */
private fun tileStep(activity: SiteActivity, sameSearch: String?): String {
    val text = activity.text
    FOUND.matchEntire(text)?.let { return "${it.groupValues[1]} found" }
    return if (sameSearch != null && text == sameSearch) "Searching…" else text
}

private val FOUND = Regex("""Found (\d+) products?""")

/** One site big, its picture kept fresh, while the run carries on; nothing on the site can be pressed. */
@Composable
private fun SiteLook(site: BoardSite, snapshot: (key: String, widthPx: Int) -> Bitmap?, widthPx: Int, onClose: () -> Unit) {
    var shot by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(site.key) {
        while (true) {
            snapshot(site.key, widthPx)?.let { shot = it.asImageBitmap() }
            delay(BIG_REFRESH_MS)
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StateIcon(site.activity.state)
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(site.name, style = MaterialTheme.typography.titleMedium)
                    Text(site.activity.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        text = {
            Box(Modifier.fillMaxWidth().heightIn(max = 520.dp), contentAlignment = Alignment.TopCenter) {
                shot?.let { Image(it, contentDescription = "${site.name} now", contentScale = ContentScale.FillWidth, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))) }
                    ?: CircularProgressIndicator(Modifier.size(24.dp))
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } }
    )
}

/** Tiles in a row on the board of sites. */
private const val TILE_COLUMNS = 3

/** A tile's picture, width over height: square, so two rows of sites leave room for the chat. */
private const val TILE_SHAPE = 1f

/** The width a tile's picture is taken at; the big view takes it this many times wider. */
private val TILE_PICTURE_WIDTH = 120.dp
private const val BIG_TIMES = 3

/** Time between two sites' pictures, so drawing them never holds the screen up. */
private const val SNAPSHOT_GAP_MS = 350L

/** A done site's picture is taken again only every this many turns. */
private const val DONE_EVERY = 6

/** How often the big view's picture is taken. */
private const val BIG_REFRESH_MS = 700L

/** Seconds since [since] (SystemClock.elapsedRealtime), going up once a second; null for 0. */
@Composable
private fun secondsSince(since: Long): Int? {
    if (since == 0L) return null
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(since) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }
    return ((now - since) / 1_000).toInt().coerceAtLeast(0)
}

@Composable
private fun WorkLine(work: ShoppingWork, onStop: () -> Unit, compact: Boolean, onWatch: (() -> Unit)?, since: Long = 0L) {
    val text = work.describe(withSteps = !compact)
    val seconds = secondsSince(since)
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        seconds?.let {
            Text(
                if (it < 60) "${it}s" else "${it / 60}m ${it % 60}s",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
        }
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
    /** Asks to fill one site's cart; null on older prices, or while busy. */
    onFillSite: ((String) -> Unit)?,
    /** Asks to fill every site's cart, to compare the bills; null on older prices, or while busy. */
    onCheckTotals: (() -> Unit)?,
    /** A site's likely charges on an order of so much, from its recent bills; null if none is known. */
    charges: (String, Double) -> FeeEstimate? = { _, _ -> null },
    /** Reads a site's bill again for today's fees; null on older prices, or while busy. */
    onRecheckFees: ((String) -> Unit)? = null,
    /** The app is working, as the agent checking a first look. */
    busy: Boolean = false
) {
    val result = entry.result
    // One decision first: where to buy, what it costs, why, what goes in, and one button. The
    // other sites and every option fold away underneath.
    val pick = headlineSite(result)
    val withItems = result.sites.count { it.found.isNotEmpty() }
    var open by rememberSaveable(entry.id) { mutableStateOf(false) }
    ChatCard {
        if (entry.draft) {
            Text(
                "First look · " + if (busy) "still checking these" else "not checked",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Hint("The cheapest listing on each site by name and size, straight from the searches. The checked prices replace this.")
            Spacer(Modifier.height(6.dp))
            // No "Buy on" headline: a name match can be the wrong product (sugar-free pellets for sugar).
            pick?.let { Text("Cheapest found so far: ${siteName(it.providerKey)}, ${formatRupees(it.subtotal)}${coverage(it, result)}", style = MaterialTheme.typography.bodyMedium) }
        } else {
            Headline(result, pick, siteName, charges, onRecheckFees)
        }
        entry.warnings.forEach {
            Spacer(Modifier.height(4.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(6.dp))
        result.items.forEach { plan -> PickLine(plan, pick, siteName, onView) }
        if (pick != null && onFillSite != null) {
            Spacer(Modifier.height(8.dp))
            Button(onClick = { onFillSite(pick.providerKey) }) { Text("Add to ${siteName(pick.providerKey)} cart and see the bill") }
            if (onCheckTotals != null && withItems > 1) {
                TextButton(onClick = onCheckTotals, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text("Or compare final bills on all $withItems sites")
                }
            }
        } else if (onCheckTotals != null && withItems > 0) {
            Spacer(Modifier.height(8.dp))
            Button(onClick = onCheckTotals) { Text(if (withItems == 1) "Add to cart and see the bill" else "Add to carts and compare bills") }
        }
        Hint("Prices are for the items; delivery and other charges show in the bill. Nothing is ordered.")
        if (entry.needLogin.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Hint("${entry.needLogin.joinToString()} asked you to log in, so it was left out. Log in in its pane and search again.")
        }
        if (entry.needLocation.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Hint("${entry.needLocation.joinToString()} asked for a delivery address, so it was left out. Use Set up in Your sites, then search again.")
        }
        if (entry.noResults.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Hint("${entry.noResults.joinToString()} showed no products, so it was left out.")
        }
        Spacer(Modifier.height(4.dp))
        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                when {
                    open -> "Hide the comparison"
                    result.sites.size > 1 -> "Compare all ${result.sites.size} sites and options"
                    else -> "See every option"
                },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null, modifier = Modifier.size(20.dp))
        }
        if (open) {
            SiteLines(result, siteName)
            entry.reusedNote?.let {
                Spacer(Modifier.height(4.dp))
                Hint(it)
            }
            result.items.forEach { plan ->
                Spacer(Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(Modifier.height(6.dp))
                ItemRows(plan, result, siteName, onView, onChoose)
            }
        }
    }
}

/**
 * The site the card leads with: the agent's suggestion, the same one its reply makes, or without
 * one the cheapest site with everything. Null when the order is best split, or no site has everything.
 */
private fun headlineSite(result: BasketResult): SiteTotal? {
    val recommended = result.recommended
    if (recommended != null) {
        return recommended.providerKey?.let { key -> result.sites.firstOrNull { it.providerKey == key && it.found.isNotEmpty() } }
    }
    return result.bestSingleSite
}

/**
 * What the headline site's order would come to with its charges, from its recent bills: the
 * estimate, how far from free delivery, and another complete site that is cheaper once both
 * sites' charges are counted. Nothing when no bill from that site is known.
 */
@Composable
private fun WithCharges(
    result: BasketResult,
    pick: SiteTotal,
    siteName: (String) -> String,
    charges: (String, Double) -> FeeEstimate?,
    onRecheckFees: ((String) -> Unit)?
) {
    val name = siteName(pick.providerKey)
    val fee = charges(pick.providerKey, pick.subtotal)
    if (fee == null) {
        // No bill read from this site yet: say so, with the best total whose charges are known.
        val known = result.sites.filter { it.complete && it.found.isNotEmpty() && it.providerKey != pick.providerKey }
            .mapNotNull { s -> charges(s.providerKey, s.subtotal)?.let { s to it } }
            .minByOrNull { it.second.total }
        Text(
            "$name's delivery and other charges aren't known yet: no bill of it read lately." +
                (known?.let { (s, f) ->
                    " ${siteName(s.providerKey)} comes to about ${formatRupees(f.total)} with its charges (bill read ${readWhen(f.fromMillis)}" +
                        (if (f.fresh) ")." else "; fees change by the hour, so it may differ now).")
                } ?: ""),
            style = MaterialTheme.typography.bodySmall
        )
        if (known != null && onRecheckFees != null) {
            TextButton(onClick = { onRecheckFees(known.first.providerKey) }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                Text("Recheck ${siteName(known.first.providerKey)}'s fees")
            }
        }
        return
    }
    Text(
        "About ${formatRupees(fee.total)} with ${if (fee.charges < 0.5) "no charges" else "${formatRupees(fee.charges)} in charges"}" +
            (if (fee.cashback >= 0.5) " and ${formatRupees(fee.cashback)} cashback back" else "") + ", " +
            "going by your $name bill read ${readWhen(fee.fromMillis)}" +
            when {
                !fee.fresh -> ". Fees change by the hour, so it may differ now."
                !fee.sure -> " (partly a guess)."
                else -> "."
            },
        style = MaterialTheme.typography.bodySmall
    )
    if (onRecheckFees != null) {
        TextButton(onClick = { onRecheckFees(pick.providerKey) }, contentPadding = PaddingValues(horizontal = 4.dp)) {
            Text("Recheck $name's fees")
        }
    }
    fee.shortOfFreeDelivery?.let { gap ->
        Text("${formatRupees(gap)} more on $name for free delivery (saves ${formatRupees(fee.delivery)}).", style = MaterialTheme.typography.bodySmall)
    }
    fee.shortOfCashback?.takeIf { gap -> gap <= (fee.cashbackOffered ?: 0.0) * 3 }?.let { gap ->
        Text("${formatRupees(gap)} more on $name and ${formatRupees(fee.cashbackOffered ?: 0.0)} cashback comes back.", style = MaterialTheme.typography.bodySmall)
    }
    val cheaper = result.sites.filter { it.complete && it.found.isNotEmpty() && it.providerKey != pick.providerKey }
        .mapNotNull { s -> charges(s.providerKey, s.subtotal)?.let { s to it } }
        .minByOrNull { it.second.total }
        ?.takeIf { it.second.total < fee.total - 0.5 }
    cheaper?.let { (s, f) ->
        Text(
            "With charges, ${siteName(s.providerKey)} comes to about ${formatRupees(f.total)}: ${formatRupees(fee.total - f.total)} less.",
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
        )
    }
}

/** "at 3:25 pm" today, "yesterday at 3:25 pm", or "on 26 Nov at 3:25 pm". */
private fun readWhen(millis: Long): String {
    val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(millis))
    val then = java.util.Calendar.getInstance().apply { timeInMillis = millis }
    val today = java.util.Calendar.getInstance()
    val days = (today.get(java.util.Calendar.DAY_OF_YEAR) - then.get(java.util.Calendar.DAY_OF_YEAR) + 365) % 365
    return when (days) {
        0 -> "at $time"
        1 -> "yesterday at $time"
        else -> "on " + java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(millis)) + " at $time"
    }
}

/** "Buy on Blinkit: ₹320 for both items", why, and the cheapest site when it is another one. */
@Composable
private fun Headline(
    result: BasketResult,
    pick: SiteTotal?,
    siteName: (String) -> String,
    charges: (String, Double) -> FeeEstimate?,
    onRecheckFees: ((String) -> Unit)?
) {
    val recommended = result.recommended
    val bold = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
    when {
        pick != null -> {
            Text("Buy on ${siteName(pick.providerKey)}: ${formatRupees(pick.subtotal)}${coverage(pick, result)}", style = bold, color = MaterialTheme.colorScheme.primary)
            val reason = recommended?.reason?.takeIf { it.isNotEmpty() }
                ?: "The cheapest site with everything on your list.".takeIf { pick == result.bestSingleSite }
            reason?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            // When the suggestion isn't the cheapest, the cheaper one shows, so the reason can be weighed.
            val cheaper = result.bestSingleSite?.takeIf { it.providerKey != pick.providerKey && it.subtotal < pick.subtotal - 0.005 }
            cheaper?.let {
                Text(
                    "Cheapest: ${siteName(it.providerKey)}, ${formatRupees(it.subtotal)}",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                )
            }
            WithCharges(result, pick, siteName, charges, onRecheckFees)
        }
        recommended != null -> {
            Text("Split the order: ${formatRupees(result.cheapestSplitTotal)}", style = bold, color = MaterialTheme.colorScheme.primary)
            if (recommended.reason.isNotEmpty()) Text(recommended.reason, style = MaterialTheme.typography.bodySmall)
        }
        result.items.none { it.options.isNotEmpty() } ->
            Text("Nothing on your list was found", style = bold)
        else -> {
            Text("No single site has everything", style = bold)
            Text(
                "Cheapest by item: ${formatRupees(result.cheapestSplitTotal)} across ${result.cheapestSplit.keys.joinToString(" and ") { siteName(it) }}",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
    if (result.unavailable.isNotEmpty()) {
        Text("Not found anywhere: ${result.unavailable.joinToString { it.name }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

/** " for both items", " for all 3 items", " for 2 of 3 items"; nothing for a one-item list. */
private fun coverage(site: SiteTotal, result: BasketResult): String {
    val found = site.found.size
    if (!site.complete) return " for $found of ${found + site.missing.size} items"
    return when {
        result.unavailable.isNotEmpty() -> " for the $found item${if (found == 1) "" else "s"} found"
        found == 1 -> ""
        found == 2 -> " for both items"
        else -> " for all $found items"
    }
}

/**
 * One item as the headline buys it: its pick on [pick]'s site, or with no headline site, its
 * cheapest pick and where. An item the site lacks says where else it is.
 */
@Composable
private fun PickLine(plan: ItemPlan, pick: SiteTotal?, siteName: (String) -> String, onView: (ItemPlan, ItemOption, similar: Boolean) -> Unit) {
    val option = if (pick != null) plan.options.firstOrNull { it.providerKey == pick.providerKey } else plan.cheapest
    if (option == null) {
        if (plan.options.isEmpty()) return
        val elsewhere = plan.cheapest
        Text(
            "${plan.item.name}: not on ${pick?.let { siteName(it.providerKey) }}" +
                (elsewhere?.let { ", ${siteName(it.providerKey)} has it for ${formatRupees(it.cost)}" } ?: ""),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(vertical = 3.dp)
        )
        return
    }
    OptionRow(
        option,
        isCheapest = plan.hasClearCheapest && option == plan.cheapest,
        // The item leads; the site is the headline's, unless the order is split.
        siteName = if (pick != null) plan.item.name else "${plan.item.name} · ${siteName(option.providerKey)}",
        onView = { onView(plan, option, false) },
        yourPick = plan.isYourPick(option)
    )
}

/** Every site's item total, and the cheapest split when it saves enough to be worth two orders. */
@Composable
private fun SiteLines(result: BasketResult, siteName: (String) -> String) {
    val single = result.bestSingleSite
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
    // Only worth a line when no site has everything, or splitting saves enough to pay for a second
    // order's delivery: a few rupees less isn't.
    if (split.size > 1 && (single == null || saving != null && saving >= splitWorthIt(single.subtotal))) {
        val sites = split.keys.joinToString(" and ") { siteName(it) }
        Spacer(Modifier.height(4.dp))
        Text(
            "Cheapest by item: ${formatRupees(result.cheapestSplitTotal)} across $sites" +
                (saving?.let { ", ${formatRupees(it)} less before charges" } ?: ""),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

/** The least a split must save over one site to be shown: ₹30, or a tenth of the bill when that is more. */
internal fun splitWorthIt(singleSiteTotal: Double): Double = maxOf(SPLIT_MIN_SAVING, singleSiteTotal * 0.1)

private const val SPLIT_MIN_SAVING = 30.0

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
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val send = {
        if (canSend && text.isNotBlank()) {
            onSend(text)
            text = ""
            // The run's progress and the sites' pictures need the room the keyboard takes.
            keyboard?.hide()
            focus.clearFocus()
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
