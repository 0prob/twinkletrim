package com.twinkletrim.app.data

import com.twinkletrim.app.BuildConfig
import java.net.URLEncoder

/**
 * Outbound store links with affiliate attribution. With nothing configured, links are returned unchanged.
 *
 * - Amazon Associates: `AMAZON_ASSOCIATE_TAG=yourtag-20` adds `tag=` to amazon.com links.
 * - Other networks (Impact, CJ, Rakuten…): `AFFILIATE_TEMPLATES=Walmart=https://goto.walmart.com/c/A/B/C?u={url}&subId1={sub}|…`
 *   where `{url}` is the URL-encoded store link and `{sub}` the install campaign ([Attribution.Campaign.subId]).
 *
 * Any affiliate link needs the disclosure shown in the store picker ([disclosure]); FTC rules and the
 * Amazon Associates agreement both require it.
 */
object Affiliate {
    data class Config(val amazonTag: String, val templates: Map<String, String>)

    val config: Config by lazy { parseConfig(BuildConfig.AMAZON_ASSOCIATE_TAG, BuildConfig.AFFILIATE_TEMPLATES) }

    fun parseConfig(amazonTag: String, templates: String): Config = Config(
        amazonTag.trim(),
        templates.split("|").mapNotNull { e ->
            val i = e.indexOf('='); if (i <= 0) null else e.substring(0, i).trim().lowercase() to e.substring(i + 1).trim()
        }.filter { (_, t) -> t.startsWith("https://") && "{url}" in t }.toMap(),
    )

    fun isAffiliate(s: BuySource, c: Config = config): Boolean =
        (c.amazonTag.isNotBlank() && isAmazon(s.url)) || c.templates.containsKey(s.retailer.lowercase())

    fun link(s: BuySource, sub: String, c: Config = config): String {
        c.templates[s.retailer.lowercase()]?.let { t ->
            return t.replace("{url}", enc(s.url)).replace("{sub}", enc(sub))
        }
        if (c.amazonTag.isNotBlank() && isAmazon(s.url)) {
            val base = s.url.substringBefore('#'); val frag = s.url.substringAfter('#', "")
            val path = base.substringBefore('?')
            val query = base.substringAfter('?', "").split('&').filter { it.isNotBlank() && !it.startsWith("tag=") }
            return path + "?" + (query + ("tag=" + enc(c.amazonTag))).joinToString("&") + (if (frag.isNotEmpty()) "#$frag" else "")
        }
        return s.url
    }

    /** Disclosure line for the store picker, or null when no shown link earns a commission. */
    fun disclosure(sources: List<BuySource>, c: Config = config): String? {
        val any = sources.any { isAffiliate(it, c) }
        if (!any) return null
        val amazon = c.amazonTag.isNotBlank() && sources.any { isAmazon(it.url) }
        // Amazon Associates requires this exact sentence; FTC requires a clear notice before the links.
        return (if (amazon) "As an Amazon Associate I earn from qualifying purchases. " else "") +
            "Some store links earn TwinkleTrim a commission, at no extra cost to you."
    }

    /**
     * Order of stores in the picker. Gets the catalog order plus whether each link earns a commission and
     * how often this phone's user has picked each retailer before ([picks], retailer → count).
     */
    fun rank(sources: List<BuySource>, picks: Map<String, Int>, c: Config = config): List<BuySource> {
        // TODO(user): store-ordering policy — see the request in chat.
        return sources
    }

    private fun isAmazon(url: String) = runCatching { java.net.URI(url).host.orEmpty().lowercase() }.getOrDefault("")
        .let { it == "amazon.com" || it.endsWith(".amazon.com") }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
