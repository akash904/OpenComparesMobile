package com.opencompares.android.shopping

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/**
 * A product shared to the app from a shopping app's Share button: its link, the site the link
 * is on (a provider key, when the app knows that site), and the product's name as far as the
 * shared text or the link's words say it.
 */
data class SharedProduct(
    val url: String?,
    val site: String?,
    val name: String?,
    /** The shared text as it came, to show the agent. */
    val text: String
) {
    companion object {
        private val URL = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

        /** Words around the name in a shared text, which aren't the product. */
        private val NOISE = listOf(
            // Whole words only: "Himalaya" and "Getz" are names.
            Regex("""^(?:hey|hi)\b[!,.]?\s*""", RegexOption.IGNORE_CASE),
            Regex("""^(?:check (?:this|it) out|check out|look at this|look at|i found|found|have a look at|buy|get|shop)\b\s*[:!,-]?\s*""", RegexOption.IGNORE_CASE),
            Regex("""\s*(?:only\s+)?(?:at|for|@)\s*(?:₹|rs\.?|inr)\s?[\d,.]+.*$""", RegexOption.IGNORE_CASE),
            Regex("""\s*(?:on|at|from|via)\s+(?:the\s+)?(?:blinkit|zepto|swiggy instamart|instamart|swiggy|amazon(?:\.in)?(?: now)?|flipkart(?: minutes)?|bigbasket|jiomart)\b.*$""", RegexOption.IGNORE_CASE),
            Regex("""\s*(?:shop now|order now|buy now|download the app|get it delivered|delivered in).*$""", RegexOption.IGNORE_CASE)
        )

        /**
         * Reads a share: [text] is what the app sent (often "name + link", sometimes just a link),
         * [subject] the title some apps send apart from it.
         */
        fun parse(text: String?, subject: String? = null): SharedProduct? {
            val all = listOfNotNull(subject?.trim(), text?.trim()).filter { it.isNotEmpty() }.distinct().joinToString("\n")
            if (all.isBlank()) return null
            val url = URL.find(all)?.value?.trimEnd('.', ',', ')', '!', ']')
            val site = url?.let(::siteOf)
            val fromText = nameIn(all.replace(URL, " "))
            val name = fromText ?: url?.let(::nameInLink)
            if (url == null && name == null) return null
            return SharedProduct(url, site, name, all.take(400))
        }

        /** The name in the text around the link: its first line that isn't only the site's words. */
        private fun nameIn(rest: String): String? =
            rest.lines().asSequence().map { line ->
                var s = line.replace(Regex("\\s+"), " ").trim().trim('"', '\'', '“', '”', '-', ':', '|')
                NOISE.forEach { s = s.replace(it, "").trim() }
                s.trim().trimEnd('!', '.', ',', ':', '-', '|').trim().trim('"', '\'', '“', '”')
            }.firstOrNull { it.length >= 3 && it.any(Char::isLetter) }

        /**
         * The provider whose pages a link is on, by its host: short links (amzn.in, fkrt.it)
         * included. Amazon Now's pages are under amazon.in/tez; Flipkart Minutes' are marked HYPERLOCAL.
         */
        fun siteOf(url: String): String? {
            val uri = runCatching { URI(url) }.getOrNull() ?: return null
            val host = (uri.host ?: return null).lowercase(Locale.ROOT).removePrefix("www.").removePrefix("m.")
            val whole = url.lowercase(Locale.ROOT)
            return when {
                host == "blinkit.com" || host.endsWith(".blinkit.com") -> "blinkit"
                host.startsWith("zepto") || host.endsWith(".zepto.com") || host.endsWith(".zeptonow.com") -> "zepto"
                host.endsWith("swiggy.com") || host.startsWith("swiggy.") -> if ("instamart" in whole) "instamart" else "swiggy"
                host.startsWith("amazon.") || host.startsWith("amzn.") || host.endsWith(".amazon.in") ->
                    if ("/tez/" in whole) "amazon_now" else "amazon"
                host.endsWith("flipkart.com") || host.startsWith("fkrt.") -> if ("hyperlocal" in whole) "flipkart_minutes" else "flipkart"
                host.endsWith("bigbasket.com") -> "bigbasket"
                host.endsWith("jiomart.com") -> "jiomart"
                else -> null
            }
        }

        /**
         * The product's words in its link, for a share that is only a link: Blinkit's
         * /prn/amul-salted-butter/prid/…, Zepto's /pn/…/pvid/…, Amazon's /Amul-Butter-500g/dp/…,
         * Flipkart's /…/p/itm…, BigBasket's /pd/123/amul-butter-500-g/. Null for short links.
         */
        fun nameInLink(url: String): String? {
            val path = runCatching { URI(url).rawPath }.getOrNull() ?: return null
            val parts = path.split('/').filter { it.isNotEmpty() }.map { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
            val slug = when {
                parts.size >= 2 && parts[0] in setOf("prn", "pn") -> parts[1]
                parts.size >= 3 && parts[0] == "pd" -> parts[2]
                parts.indexOf("dp") > 0 -> parts[parts.indexOf("dp") - 1]
                parts.indexOf("p") > 0 -> parts[parts.indexOf("p") - 1]
                else -> null
            } ?: return null
            val words = slug.replace(Regex("[-_+]+"), " ").trim()
            return words.takeIf { w -> w.length >= 4 && w.count(Char::isLetter) >= 3 && !w.matches(Regex("[A-Za-z0-9]{8,12}")) }
                ?.replaceFirstChar { it.titlecase(Locale.ROOT) }
        }
    }
}
