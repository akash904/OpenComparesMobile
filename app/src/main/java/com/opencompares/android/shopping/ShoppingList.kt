package com.opencompares.android.shopping

import com.opencompares.android.prices.Quantity
import org.json.JSONObject

/**
 * One thing the shopper wants. [want] is the size of one unit ("1 l", "500 g") when they
 * said or it is obvious, and [count] how many of those, so "2 litres of milk" is 1 l × 2.
 */
data class WantedItem(
    val name: String,
    val search: String,
    val want: String?,
    val count: Int,
    /** Stays the same while the item is changed or replaced, so the app can tell edits from additions. */
    val id: Int = 0,
    /** What the shopper said it must be or have ("for a baby", "anti-slip"): only what they said. */
    val needs: List<String> = emptyList(),
    /** What they ruled out ("not mini", "no sugar added"). */
    val avoid: List<String> = emptyList(),
    /** What they haven't said that changes which product is right ("baby's age"). */
    val open: List<String> = emptyList()
) {
    /** The total amount wanted, when [want] is a size the app understands. */
    val wantedTotal: Quantity?
        get() = Quantity.parse(want)?.let { it.copy(amount = it.amount * count) }

    /** "1 l × 2", "500 g", "× 3" or "" for one of anything. */
    val amountText: String
        get() = when {
            want != null && count > 1 -> "$want × $count"
            want != null -> want
            count > 1 -> "× $count"
            else -> ""
        }
}

/** How an item differs from the list before the latest message. */
enum class ItemChange { Same, Added, Replaced, Changed }

/** What a message did to the list: each item's change, what replaced items were, what was removed. */
data class ListDiff(
    val changes: Map<Int, ItemChange>,
    val replaced: Map<Int, WantedItem>,
    val removed: List<WantedItem>
) {
    val isEmpty: Boolean get() = removed.isEmpty() && changes.values.all { it == ItemChange.Same }

    companion object {
        /**
         * Keeps ids ChatGPT carried over from [old] (each once) and numbers the rest from
         * [nextId]. Returns the list with ids, and the next free id.
         */
        fun assignIds(old: List<WantedItem>, new: List<WantedItem>, nextId: Int): Pair<List<WantedItem>, Int> {
            val known = old.map { it.id }.toSet()
            val used = HashSet<Int>()
            var next = nextId
            val withIds = new.map { item ->
                if (item.id in known && used.add(item.id)) item else item.copy(id = next++).also { used += it.id }
            }
            return withIds to next
        }

        fun between(old: List<WantedItem>, new: List<WantedItem>): ListDiff {
            val before = old.associateBy { it.id }
            val changes = HashMap<Int, ItemChange>()
            val replaced = HashMap<Int, WantedItem>()
            new.forEach { item ->
                val was = before[item.id]
                changes[item.id] = when {
                    was == null -> ItemChange.Added
                    was == item -> ItemChange.Same
                    // Another name is another product. The same name searched with other words
                    // ("eggs" made "white eggs 6 pc") is the item changed, not "Eggs → Eggs".
                    !was.name.equals(item.name, ignoreCase = true) -> {
                        replaced[item.id] = was
                        ItemChange.Replaced
                    }
                    else -> ItemChange.Changed
                }
            }
            val kept = new.map { it.id }.toSet()
            return ListDiff(changes, replaced, old.filter { it.id !in kept })
        }
    }
}

class ShoppingFormatException(message: String) : Exception(message)

/** Accepts a bare object, one wrapped in code fences, or one with stray text around it. */
internal fun extractJson(reply: String): JSONObject? {
    val start = reply.indexOf('{')
    val end = reply.lastIndexOf('}')
    if (start < 0 || end <= start) return null
    return runCatching { JSONObject(reply.substring(start, end + 1)) }.getOrNull()
}
