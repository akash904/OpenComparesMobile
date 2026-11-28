package com.opencompares.android.shopping

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProductDetailsTest {

    @Test
    fun aProductPageReadsWithItsRating() {
        val d = ProductDetails.parse(
            JSONObject("""{"found":true,"title":"Daawat Super Pure Basmati Rice","rating":"4.3","ratings":"7,912","text":"Extra long grains, aged 2 years"}""")
        )!!
        assertEquals("Daawat Super Pure Basmati Rice", d.title)
        assertEquals("4.3 ★ from 7,912 ratings", d.ratingLine)
        assertEquals("Extra long grains, aged 2 years", d.text)
    }

    @Test
    fun longNamesAreCutAtAWord() {
        assertEquals("Pansari 2-Years Aged Premium Quality…", shortName("Pansari 2-Years Aged Premium Quality Tasty Biryani, Pulav Basmati Rice"))
        assertEquals("holygate Biryani Rice 1kg…", shortName("holygate Biryani Rice 1kg | 100% Pure & Natural Grains", 30))
        assertEquals("Daawat Delight", shortName("Daawat Delight"))
    }

    @Test
    fun noRatingOrNoProduct() {
        val d = ProductDetails.parse(JSONObject("""{"found":true,"title":"Milton Thermosteel Carafe","rating":null,"ratings":null,"text":""}"""))!!
        assertNull(d.ratingLine)
        assertNull(ProductDetails.parse(JSONObject("""{"found":false,"title":"","text":""}""")))
        assertNull(ProductDetails.parse(JSONObject("""{"found":true,"title":"  ","text":"x"}""")))
    }
}
