package com.opencompares.android.shopping

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShopperMemoryTest {

    @Test
    fun factsAreKeptOnceAndComeBack() {
        val memory = ShopperMemory()
        val (household, _) = memory.remember(MemoryKind.Household, "  4 people   at home ", now = 1)!!
        assertEquals("M1", household.id)
        assertEquals("4 people at home", household.text)
        // The same fact again isn't kept twice.
        memory.remember(MemoryKind.Household, "4 people at home", now = 2)
        memory.remember(MemoryKind.AtHome, "salt and cooking oil", now = 3)
        assertEquals(2, memory.facts.size)

        val again = ShopperMemory(memory.toJson())
        assertEquals(listOf("4 people at home", "salt and cooking oil"), again.facts.map { it.text })
        assertEquals(MemoryKind.AtHome, again.facts[1].kind)
        // New facts keep numbering after the ones kept.
        assertEquals("M3", again.remember(MemoryKind.Prefers, "always Amul butter")!!.first.id)
    }

    @Test
    fun aChangedFactReplacesTheOldOneAndUndoPutsItBack() {
        val memory = ShopperMemory()
        val amul = memory.remember(MemoryKind.Prefers, "always Amul butter")!!.first
        val (now, was) = memory.remember(MemoryKind.Prefers, "Mother Dairy butter now", replaces = "m1")!!
        assertEquals(amul.id, now.id)
        assertEquals(amul, was)
        assertEquals(listOf("Mother Dairy butter now"), memory.facts.map { it.text })
        memory.restore(was!!)
        assertEquals(listOf("always Amul butter"), memory.facts.map { it.text })
    }

    @Test
    fun forgettingAndEditing() {
        val memory = ShopperMemory()
        val fact = memory.remember(MemoryKind.Avoids, "no onion")!!.first
        memory.edit(fact.id, MemoryKind.Avoids, "no onion or garlic")
        assertEquals("no onion or garlic", memory.facts.single().text)
        assertEquals(fact.copy(text = "no onion or garlic", updatedAt = memory.facts.single().updatedAt), memory.forget("M1"))
        assertTrue(memory.facts.isEmpty())
        assertNull(memory.forget("M1"))
        assertNull(memory.remember(MemoryKind.Other, "   "))
    }

    @Test
    fun turnedOffNothingGoesToTheAgent() {
        val memory = ShopperMemory()
        memory.remember(MemoryKind.Sites, "never uses Instamart")
        assertEquals("never uses Instamart", memory.forAgent()!!.getJSONObject(0).getString("fact"))
        assertEquals("sites", memory.forAgent()!!.getJSONObject(0).getString("kind"))
        memory.enabled = false
        assertNull(memory.forAgent())
        assertFalse(ShopperMemory(memory.toJson()).enabled)
    }

    @Test
    fun onlyTheNewestFactsAreKept() {
        val memory = ShopperMemory()
        repeat(ShopperMemory.MAX_FACTS + 2) { memory.remember(MemoryKind.Other, "fact $it", now = it.toLong()) }
        assertEquals(ShopperMemory.MAX_FACTS, memory.facts.size)
        assertFalse(memory.facts.any { it.text == "fact 0" || it.text == "fact 1" })
    }

    @Test
    fun aMemoryNoteInTheChatIsKeptWithTheChat() {
        val note = ChatEntry.MemoryNote(5, MemoryFact("M2", MemoryKind.Prefers, "Mother Dairy butter", 10, 20), forgot = false,
            was = MemoryFact("M2", MemoryKind.Prefers, "always Amul butter", 1, 1), undone = true)
        assertEquals(note, ChatJson.entry(JSONObject(ChatJson.entry(note).toString())))
    }
}
