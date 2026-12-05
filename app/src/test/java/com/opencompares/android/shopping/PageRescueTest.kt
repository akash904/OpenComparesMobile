package com.opencompares.android.shopping

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PageRescueTest {

    @Test
    fun theRepliesLineNumbersAreKeptWhenTheyAreLinesThereAre() {
        val reply = """Here you go: {"products": [
            {"name": 12, "price": 11, "mrp": null, "size": 13},
            {"name": 22, "price": 18, "mrp": 19, "size": 23},
            {"name": 99, "price": 28},
            {"name": 30, "price": 30},
            {"price": 40}
        ]}"""
        val labels = PageRescue.parse(reply, lineCount = 50)
        assertEquals(2, labels.length())
        assertEquals(12, labels.getJSONObject(0).getInt("name"))
        assertFalse(labels.getJSONObject(0).has("mrp"))
        assertEquals(19, labels.getJSONObject(1).getInt("mrp"))
    }

    @Test
    fun aReplyThatIsntJsonNamesNothing() {
        assertEquals(0, PageRescue.parse("Sorry, I can't tell.", 50).length())
    }

    @Test
    fun theInputNumbersEachLine() {
        assertEquals("Site: Zepto\nSearched for: milk\n\n0 ADD\n1 ₹33", PageRescue.input("Zepto", "milk", listOf("ADD", "₹33")))
    }
}
