package com.opencompares.android.shopping

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShopperPhotoTest {

    @Test
    fun aPackComesBackAsOneProduct() {
        val seen = ShopperPhoto.parse("Amul Salted Butter 500 g\n")
        assertEquals(listOf("Amul Salted Butter 500 g"), seen.items)
        assertNull(seen.otherwise)
    }

    @Test
    fun aListLosesItsBulletsAndNumbers() {
        val seen = ShopperPhoto.parse("1. Atta 5 kg\n- Toor dal 1 kg\n• Milk 2 L\n* Eggs 12\n\n2) Onions 1 kg\nAtta 5 kg")
        assertEquals(listOf("Atta 5 kg", "Toor dal 1 kg", "Milk 2 L", "Eggs 12", "Onions 1 kg"), seen.items)
    }

    @Test
    fun nothingToBuySaysWhatItShows() {
        val seen = ShopperPhoto.parse("NONE: a sunset over the sea.")
        assertTrue(seen.items.isEmpty())
        assertEquals("a sunset over the sea.", seen.otherwise)
        assertNull(ShopperPhoto.parse("none").otherwise)
    }

    @Test
    fun aLongListIsCut() {
        val seen = ShopperPhoto.parse((1..50).joinToString("\n") { "Item $it" })
        assertEquals(ShopperPhoto.MAX_ITEMS, seen.items.size)
    }

    @Test
    fun theNoteGoesWithTheQuestion() {
        assertTrue("\"only the 1 kg one\"" in ShopperPhoto.question(" only the 1 kg one "))
        assertTrue("note" !in ShopperPhoto.question(""))
    }
}
