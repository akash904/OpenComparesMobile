package com.opencompares.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.opencompares.android.prices.formatRupees
import com.opencompares.android.shopping.ItemOption
import com.opencompares.android.shopping.ProductDetails

/**
 * One product, opened from the prices card: its photo, name, size and price, what its card on
 * the site says (rating, reviews), why the agent picked it, and what its product page says once
 * read. From here it can be opened on the site or chosen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProductView(
    option: ItemOption,
    siteName: String,
    itemName: String,
    details: ProductDetails?,
    reading: Boolean,
    /** Reads the product page; null while the app is busy in the sites. */
    onRead: (() -> Unit)?,
    /** Shows the product on the site, full screen; null while the app is busy in the sites. */
    onOpenOnSite: (() -> Unit)?,
    /** It is already the pick on its site for this item. */
    inUse: Boolean,
    /** Makes it the pick on its site at once; null on older prices or while the app works. */
    onUse: (() -> Unit)?,
    /** Asks the agent to look for the same product on the other sites; null while the app works. */
    onFindElsewhere: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val offer = option.offer
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // The sheet opens full height: a plain way back to the chat.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
            offer.imageUrl?.let { url ->
                AsyncImage(
                    model = url,
                    contentDescription = offer.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surface)
                )
            }
            Text("$siteName · for $itemName", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            SelectionContainer {
                Text(details?.title?.takeIf { it.length > offer.name.length } ?: offer.name, style = MaterialTheme.typography.titleMedium)
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(formatRupees(offer.price), style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold))
                offer.mrp?.let { mrp ->
                    Spacer(Modifier.width(8.dp))
                    Text(
                        formatRupees(mrp),
                        style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.LineThrough),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val off = Math.round((1 - offer.price / mrp) * 100)
                    if (off > 0) {
                        Spacer(Modifier.width(6.dp))
                        Text("$off% off", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            val facts = listOfNotNull(
                offer.quantity?.toString() ?: offer.quantityText,
                option.amountText.takeIf { option.packs > 1 }?.let { "you'd buy $it" },
                offer.unitPrice?.toString(),
                "out of stock".takeIf { !offer.inStock }
            )
            if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            // The card's other words, unless they only repeat the size.
            offer.info?.takeIf { info -> facts.none { it.equals(info.trim(), ignoreCase = true) } }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            option.reason?.let {
                Text("Why it was picked: $it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
            // What can be done with it, before the long page text.
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                // Without a page of its own (Amazon Now), it opens over the site's search.
                OutlinedButton(onClick = { onOpenOnSite?.invoke() }, enabled = onOpenOnSite != null) { Text("Open on $siteName") }
                if (inUse) {
                    Text("In use for $itemName", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                } else if (onUse != null) {
                    Button(onClick = onUse) { Text("Use this") }
                }
            }
            if (onFindElsewhere != null) {
                TextButton(onClick = onFindElsewhere) { Text("Find on other sites") }
            }
            if (onOpenOnSite == null) {
                Text(
                    "Opening it on the site waits until the app has finished in the sites.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider()
            Text("From the product page", style = MaterialTheme.typography.titleSmall)
            when {
                details != null -> PageText(details)
                reading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Reading the page on $siteName…", style = MaterialTheme.typography.bodyMedium)
                }
                offer.link == null -> Text(
                    "$siteName has no page for it to read here. Open on $siteName shows its pictures and details there.",
                    style = MaterialTheme.typography.bodySmall
                )
                else -> Column {
                    OutlinedButton(onClick = { onRead?.invoke() }, enabled = onRead != null) { Text("Read the product page") }
                    Text(
                        if (onRead != null) "Opens it in $siteName's pane and reads the rating, highlights and description."
                        else "Available once the app has finished in the sites.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** The product page's rating and text; long text opens on a tap. */
@Composable
private fun PageText(details: ProductDetails) {
    var all by rememberSaveable(details.title) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        details.ratingLine?.let { Text(it, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)) }
        SelectionContainer {
            Text(
                // The script joins the page's opening and its sections with " … ". The opening is
                // mostly price and pack options, already shown above: the sections, one paragraph
                // each, unless the page had none.
                details.text.split(" … ").let { parts -> if (parts.size > 1) parts.drop(1) else parts }.joinToString("\n\n"),
                style = MaterialTheme.typography.bodySmall,
                maxLines = if (all) Int.MAX_VALUE else 10,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (details.text.length > 400) {
            TextButton(onClick = { all = !all }) { Text(if (all) "Show less" else "Show more") }
        }
    }
}
