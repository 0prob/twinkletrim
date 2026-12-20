package com.twinkletrim.app.data

import java.net.URLDecoder

/**
 * Turns whatever Google Maps (or any app) shares into something to decorate:
 * maps.app.goo.gl short links, full google.com/maps URLs, `geo:` URIs, or plain address text.
 * Exact coordinates win (a place's own pin or a dropped pin sits on the roof, so the right building is certain).
 */
object SharedLink {
    data class Target(val address: String?, val at: LatLng?, val look: String? = null, val holiday: String? = null)

    /**
     * A TwinkleTrim design link: https://<host>/h?ll=lat,lng&a=<address>&look=<id>&hol=<id>.
     * Opening it rebuilds the same house with the same look; anyone without the app lands on the
     * host's web page for /h, which can point to the store.
     */
    fun build(host: String, at: LatLng?, address: String?, look: String, holiday: String): String? {
        if (host.isBlank() || (at == null && address.isNullOrBlank())) return null
        fun e(v: String) = java.net.URLEncoder.encode(v, "UTF-8")
        val q = buildList {
            at?.let { add("ll=" + "%.6f,%.6f".format(java.util.Locale.US, it.lat, it.lng)) }
            address?.takeIf { it.isNotBlank() }?.let { add("a=" + e(it)) }
            add("look=" + e(look)); add("hol=" + e(holiday))
        }
        return "https://$host/h?" + q.joinToString("&")
    }

    /** Our own design link, or null when [u] is some other URL. */
    fun designLink(u: String): Target? {
        val path = runCatching { java.net.URI(u).path }.getOrNull() ?: return null
        if (path != "/h" || param(u, "look") == null) return null
        val at = param(u, "ll")?.let { coordRx.find(it) }?.let { validLatLng(it.groupValues[1], it.groupValues[2]) }
        val a = param(u, "a")
        if (at == null && a.isNullOrBlank()) return null
        return Target(a, at, param(u, "look"), param(u, "hol"))
    }

    private val urlRx = Regex("""https?://\S+""")
    private val coordRx = Regex("""^\s*(-?\d{1,2}\.\d+)\s*,\s*(-?\d{1,3}\.\d+)\s*$""")
    private val pinRx = Regex("""!3d(-?\d+\.\d+)!4d(-?\d+\.\d+)""")
    private val placeRx = Regex("""/maps/(?:place|search|dir/[^/]*)/([^/@?]+)""")
    private val placeAtRx = Regex("""/maps/(?:place|search)/(-?\d+\.\d+),\s*\+?(-?\d+\.\d+)""")
    private val viewRx = Regex("""@(-?\d+\.\d+),(-?\d+\.\d+)""")
    private val geoQAtRx = Regex("""^(-?\d+\.\d+),(-?\d+\.\d+)""")
    private val addrRx = Regex("""^\s*\d+(?:-\d+)?[A-Za-z]?\s+\S+""")

    private fun validLatLng(latS: String, lngS: String): LatLng? {
        val lat = latS.toDoubleOrNull() ?: return null
        val lng = lngS.toDoubleOrNull() ?: return null
        return if (lat in -90.0..90.0 && lng in -180.0..180.0) LatLng(lat, lng) else null
    }

    suspend fun parse(raw: String): Target? {
        val text = raw.trim()
        if (text.startsWith("geo:", true)) return geo(text)
        val url = urlRx.find(text)?.value?.trimEnd('.', ',', ')')
        val other = (if (url != null) text.replace(url, " ") else text).lines().map { it.trim() }.filter { it.isNotBlank() }
        val label = other.firstOrNull { looksLikeAddress(it) } ?: other.joinToString(", ").takeIf { looksLikeAddress(it) }
        if (url == null) return label?.let { Target(it, null) } ?: other.joinToString(", ").takeIf { it.length >= 5 }?.let { Target(it, null) }
        designLink(url)?.let { return it }
        val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull() ?: ""
        val full = if (host.endsWith("goo.gl") || host == "g.co") runCatching { Http.finalUrl(url) }.getOrDefault(url) else url
        return mapsUrl(unwrapConsent(full), label)
    }

    /** Pure URL parsing (no network): coordinates and/or place text from a Google Maps URL. */
    fun mapsUrl(u: String, label: String?): Target? {
        val d = decode(u)
        val pin = pinRx.find(d)?.let { validLatLng(it.groupValues[1], it.groupValues[2]) }
        val q = listOf("q", "query", "ll", "destination", "daddr").firstNotNullOfOrNull { param(u, it) }
        val qCoordMatch = q?.let { coordRx.find(it) }
        val qAt = qCoordMatch?.let { validLatLng(it.groupValues[1], it.groupValues[2]) }
        val qText = q?.takeIf { qCoordMatch == null }
        val place = placeRx.find(u)?.groupValues?.get(1)?.let(::decode)
            ?.takeIf { coordRx.find(it) == null }
        val placeAt = placeAtRx.find(d)?.let { validLatLng(it.groupValues[1], it.groupValues[2]) }
        val view = viewRx.find(d)?.let { validLatLng(it.groupValues[1], it.groupValues[2]) }
        val text = listOfNotNull(place, qText, label).firstOrNull { looksLikeAddress(it) }
            ?: place ?: qText ?: label
        val at = pin ?: qAt ?: placeAt ?: (if (text == null) view else null)
        return if (at == null && text == null) null else Target(text, at)
    }

    private fun geo(uri: String): Target? {
        val body = uri.substringAfter(':')
        val coords = coordRx.find(body.substringBefore('?').substringBefore(';'))
            ?.let { validLatLng(it.groupValues[1], it.groupValues[2]) }?.takeIf { it.lat != 0.0 || it.lng != 0.0 }
        val q = param("geo:x?" + body.substringAfter('?', ""), "q")
        val qAt = q?.let { geoQAtRx.find(it) }?.let { validLatLng(it.groupValues[1], it.groupValues[2]) }
        val qText = q?.takeIf { qAt == null } ?: q?.substringAfter('(', "")?.substringBefore(')')?.takeIf { it.isNotBlank() }
        val at = qAt ?: coords
        return if (at == null && qText == null) null else Target(qText, at)
    }

    private fun unwrapConsent(u: String): String =
        if (u.contains("consent.google.") ) param(u, "continue") ?: u else u

    private fun param(u: String, k: String): String? =
        Regex("""[?&]${Regex.escape(k)}=([^&#]*)""").find(u)?.groupValues?.get(1)?.let(::decode)?.takeIf { it.isNotBlank() }

    private fun decode(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    /** "4200 Example Ave, …" or "123-45 Queens Blvd, …" style: starts with a house number followed by a word. */
    fun looksLikeAddress(s: String) = addrRx.containsMatchIn(s)
}
