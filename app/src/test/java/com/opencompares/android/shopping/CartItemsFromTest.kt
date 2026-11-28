package com.opencompares.android.shopping

import org.junit.Assert.assertEquals
import org.junit.Test

class CartItemsFromTest {

    private fun line(name: String, count: Int, size: String?) = CartLine(name, count, 100.0, null, size, null, name)

    @Test
    fun aCartsLinesBecomeItemsAShopperWouldSearchFor() {
        val items = CartPlanner.itemsFrom(
            listOf(
                line("Aashirvaad Shudh Chakki Atta | No Maida", 1, "1 pack (5 kg)"),
                line("Aashirvaad Shudh Chakki Atta (100% Atta, 0% Maida, 5 Kg)", 2, "5 kg"),
                line("Amul Taaza Toned Milk, 500 ml", 2, null),
                line("Coriander Leaves", 1, null)
            ),
            firstId = 7
        )
        // The two attas are one item.
        assertEquals(listOf("Aashirvaad Shudh Chakki Atta", "Amul Taaza Toned Milk", "Coriander Leaves"), items.map { it.name })
        assertEquals(listOf("5 kg", "500 ml", null), items.map { it.want })
        assertEquals(listOf(1, 2, 1), items.map { it.count })
        assertEquals(7, items.first().id)
    }
}
