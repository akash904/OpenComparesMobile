package com.opencompares.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.opencompares.android.shopping.ChatEntry
import com.opencompares.android.shopping.MemoryFact
import com.opencompares.android.shopping.MemoryKind
import com.opencompares.android.shopping.ShopperMemory

/** One line in the chat when the agent remembered or forgot something, with Undo. */
@Composable
fun MemoryNoteRow(note: ChatEntry.MemoryNote, onUndo: () -> Unit) {
    val words = when {
        note.forgot -> "Forgot: ${note.fact.text}"
        note.was != null -> "Remembered: ${note.fact.text} (was: ${note.was.text})"
        else -> "Remembered: ${note.fact.text}"
    }
    Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Lightbulb, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            if (note.undone) "$words · undone" else words,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textDecoration = if (note.undone) TextDecoration.LineThrough else null,
            modifier = Modifier.weight(1f)
        )
        if (!note.undone) TextButton(onClick = onUndo) { Text("Undo", style = MaterialTheme.typography.labelMedium) }
    }
}

/**
 * Everything the app remembers about the shopper: turn it off, add, edit or delete facts, or
 * forget them all. Kept on the phone; sent to ChatGPT with each message while on.
 */
@Composable
fun MemoryDialog(
    memory: ShopperMemory,
    onEnabled: (Boolean) -> Unit,
    onAdd: (MemoryKind, String) -> Unit,
    onEdit: (String, MemoryKind, String) -> Unit,
    onDelete: (String) -> Unit,
    onForgetAll: () -> Unit,
    onDismiss: () -> Unit
) {
    // The fact being edited (null id: a new one), while the editor is open.
    var editing by remember { mutableStateOf<MemoryFact?>(null) }
    var confirmForgetAll by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Memory") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Remember things about me", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(checked = memory.enabled, onCheckedChange = onEnabled)
                }
                Text(
                    if (memory.enabled) {
                        "Things you tell the chat that will matter next time, like your household or the brands you like. " +
                            "Kept on this phone only, and sent to ChatGPT with your messages so it can use them."
                    } else {
                        "Off: nothing new is remembered, and what is kept here isn't sent to ChatGPT."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (memory.facts.isEmpty()) {
                    Text("Nothing remembered yet.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(memory.facts.sortedBy { it.kind.ordinal }, key = { it.id }) { fact ->
                            Row(
                                Modifier.fillMaxWidth().clickable { editing = fact }.padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(fact.kind.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    Text(fact.text, style = MaterialTheme.typography.bodyMedium)
                                }
                                IconButton(onClick = { editing = fact }) { Icon(Icons.Outlined.Edit, contentDescription = "Edit") }
                                IconButton(onClick = { onDelete(fact.id) }) { Icon(Icons.Outlined.Delete, contentDescription = "Delete") }
                            }
                            HorizontalDivider()
                        }
                    }
                }
                Row {
                    TextButton(onClick = { editing = MemoryFact("", MemoryKind.Household, "", 0L) }) { Text("Add") }
                    if (memory.facts.isNotEmpty()) TextButton(onClick = { confirmForgetAll = true }) { Text("Forget everything") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
    editing?.let { fact ->
        MemoryEditor(
            fact = fact,
            onSave = { kind, text ->
                if (fact.id.isEmpty()) onAdd(kind, text) else onEdit(fact.id, kind, text)
                editing = null
            },
            onDismiss = { editing = null }
        )
    }
    if (confirmForgetAll) {
        AlertDialog(
            onDismissRequest = { confirmForgetAll = false },
            title = { Text("Forget everything?") },
            text = { Text("Everything remembered about you is deleted from this phone. Your chats stay.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmForgetAll = false
                    onForgetAll()
                }) { Text("Forget everything") }
            },
            dismissButton = { TextButton(onClick = { confirmForgetAll = false }) { Text("Cancel") } }
        )
    }
}

/** Adding a fact, or changing one: its kind and its words. */
@Composable
private fun MemoryEditor(fact: MemoryFact, onSave: (MemoryKind, String) -> Unit, onDismiss: () -> Unit) {
    var kind by remember { mutableStateOf(fact.kind) }
    var text by remember { mutableStateOf(fact.text) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (fact.id.isEmpty()) "Remember" else "Change what's remembered") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(ShopperMemory.MAX_CHARS) },
                    placeholder = { Text("Like \"4 people at home\" or \"always Amul butter\"") },
                    modifier = Modifier.fillMaxWidth()
                )
                Text("About", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                // Two rows of choices fit a phone's width.
                MemoryKind.entries.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { k -> FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k.label, maxLines = 1) }) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(kind, text) }, enabled = text.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
