package com.opencompares.android.ui

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opencompares.android.shopping.ChatSummary

/**
 * Chats kept on the phone, newest first: tap one to open it again, or delete it. While a run is
 * working, chats can't be switched, only looked at.
 */
@Composable
fun PastChatsDialog(
    chats: List<ChatSummary>,
    openId: String?,
    busy: Boolean,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit,
    onNewList: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    var deleting by remember { mutableStateOf<ChatSummary?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Past chats") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when {
                        chats.isEmpty() -> "Your chats are kept here on this phone once you've said something in one. Nothing is sent anywhere."
                        busy -> "Stop the current search or cart fill to open another chat."
                        else -> "Kept on this phone only. The newest ${com.opencompares.android.shopping.ChatStore.MAX_CHATS} are kept."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (chats.isNotEmpty()) {
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(chats, key = { it.id }) { chat ->
                            val open = chat.id == openId
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = !open && !busy) { onOpen(chat.id) }
                                    .padding(start = 4.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        chat.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        listOfNotNull(
                                            if (open) "Open now" else whenText(chat.updatedMillis),
                                            itemsText(chat.items)
                                        ).joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(onClick = { deleting = chat }, enabled = !(open && busy)) {
                                    Icon(Icons.Outlined.Delete, contentDescription = "Delete this chat")
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = onNewList?.let { { TextButton(onClick = it, enabled = !busy) { Text("New list") } } }
    )
    deleting?.let { chat ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this chat?") },
            text = { Text("“${chat.title}” will be gone from this phone. Anything the app put in site carts stays there.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    onDelete(chat.id)
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }
        )
    }
}

/** "Just now", "5 min ago", "Yesterday", "12 Nov". */
private fun whenText(millis: Long): String {
    val now = System.currentTimeMillis()
    if (now - millis < DateUtils.MINUTE_IN_MILLIS) return "Just now"
    return DateUtils.getRelativeTimeSpanString(millis, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
}

/** "Atta, milk, eggs +2", or null for no list. */
private fun itemsText(items: List<String>): String? = when {
    items.isEmpty() -> null
    items.size <= 3 -> items.joinToString(", ")
    else -> items.take(3).joinToString(", ") + " +${items.size - 3}"
}
