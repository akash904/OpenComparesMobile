package com.opencompares.android.web

import java.net.URLDecoder

/**
 * Links in a site's page that another app would open: a payment app (UPI, Google Pay, PhonePe,
 * Paytm, BHIM) when the shopper pays on the site, or "open in app" links. A pane only lets the
 * shopper's own taps open them; the app's automated runs never do.
 */
object AppLinks {

    enum class Kind { Web, Payment, App }

    private val WEB_SCHEMES = setOf("http", "https", "about", "data", "blob", "javascript")

    /** UPI and the payment apps' own link schemes. */
    private val PAYMENT_SCHEMES = setOf("upi", "tez", "gpay", "phonepe", "paytmmp", "paytm", "bhim", "credpay")

    /** Payment apps an intent:// link can name. */
    private val PAYMENT_PACKAGES = setOf(
        "com.google.android.apps.nbu.paisa.user", // Google Pay
        "com.phonepe.app",
        "net.one97.paytm",
        "in.org.npci.upiapp", // BHIM
        "com.dreamplug.androidapp" // CRED
    )

    fun kind(url: String): Kind {
        val scheme = url.substringBefore(':', "").lowercase()
        return when {
            scheme.isEmpty() || scheme in WEB_SCHEMES -> Kind.Web
            scheme in PAYMENT_SCHEMES -> Kind.Payment
            scheme == "intent" -> {
                val parts = intentParts(url)
                if (parts["scheme"]?.lowercase() in PAYMENT_SCHEMES || parts["package"] in PAYMENT_PACKAGES) Kind.Payment else Kind.App
            }
            else -> Kind.App
        }
    }

    /**
     * Whether a link may open another app: a payment link when the shopper tapped it or touched
     * the page moments before (sites send the payment link from a script after the Pay tap); any
     * other app link only when tapped.
     */
    fun mayOpen(kind: Kind, tapped: Boolean, touchedJustNow: Boolean): Boolean = when (kind) {
        Kind.Web -> false
        Kind.Payment -> tapped || touchedJustNow
        Kind.App -> tapped
    }

    /** The web page an intent:// link offers for when no app can open it, if any. */
    fun fallbackUrl(url: String): String? {
        val fallback = intentParts(url)["S.browser_fallback_url"] ?: return null
        val decoded = runCatching { URLDecoder.decode(fallback, "UTF-8") }.getOrNull() ?: return null
        return decoded.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    }

    /** "intent://pay?x#Intent;scheme=upi;package=p;end" to its key=value parts. */
    private fun intentParts(url: String): Map<String, String> {
        val fragment = url.substringAfter("#Intent;", "")
        return fragment.split(';')
            .filter { '=' in it }
            .associate { it.substringBefore('=') to it.substringAfter('=') }
    }
}
