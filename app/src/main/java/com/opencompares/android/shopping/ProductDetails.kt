package com.opencompares.android.shopping

import org.json.JSONObject

/**
 * What a product's own page says, as product_details.js read it: its title, the rating and how
 * many rated it, and the page's text about the product (opening facts, highlights, description,
 * specifications).
 */
data class ProductDetails(
    val title: String,
    val rating: String?,
    val ratings: String?,
    val text: String
) {
    /** "4.3 ★ from 7,912 ratings", or null when the page shows no rating. */
    val ratingLine: String?
        get() = rating?.let { r -> "$r ★" + (ratings?.let { " from $it ratings" } ?: "") }

    companion object {
        /** Null when the script found no product on the page. */
        fun parse(json: JSONObject): ProductDetails? {
            if (!json.optBoolean("found")) return null
            fun text(key: String) = if (json.isNull(key)) null else json.optString(key).trim().ifEmpty { null }
            return ProductDetails(
                title = text("title") ?: return null,
                rating = text("rating"),
                ratings = text("ratings"),
                text = text("text").orEmpty()
            )
        }
    }
}
