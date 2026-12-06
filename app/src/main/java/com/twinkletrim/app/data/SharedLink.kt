package com.twinkletrim.app.data

import java.net.URLDecoder

/**
 * Turns whatever Google Maps (or any app) shares into something to decorate:
 * maps.app.goo.gl short links, full google.com/maps URLs, `geo:` URIs, or plain address text.
 * Exact coordinates win (a place's own pin or a dropped pin sits on the roof, so the right building is certain).
 */
object SharedLink {
    data class Target(val address: String?, val at: LatLng?)

    private val urlRx = Regex("""https?://\S+""")
    private val coordRx = Regex("""^\s*(-?\d{1,2}\.\d+)\s*,\s*(-?\d{1,3}\.\d+)\s*$""")

    suspend fun parse(raw: String): Target? {
        val text = raw.trim()
        if (text.startsWith("geo:", true)) return geo(text)
        val url = urlRx.find(text)?.value?.trimEnd('.', ',', ')')
        val other = (if (url != null) text.replace(url, " ") else text).lines().map { it.trim() }.filter { it.isNotBlank() }
        val label = other.firstOrNull { looksLikeAddress(it) } ?: other.joinToString(", ").takeIf { looksLikeAddress(it) }
        if (url == null) return label?.let { Target(it, null) } ?: other.joinToString(", ").takeIf { it.length >= 5 }?.let { Target(it, null) }
        val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull() ?: ""
        val full = if (host.endsWith("goo.gl") || host == "g.co") runCatching { Http.finalUrl(url) }.getOrDefault(url) else url
        return mapsUrl(unwrapConsent(full), label)
    }

    /** Pure URL parsing (no network): coordinates and/or place text from a Google Maps URL. */
    fun mapsUrl(u: String, label: String?): Target? {
        val d = decode(u)
        val pin = Regex("""!3d(-?\d+\.\d+)!4d(-?\d+\.\d+)""").find(d)?.let { LatLng(it.groupValues[1].toDouble(), it.groupValues[2].toDouble()) }
        val q = listOf("q", "query", "ll", "destination", "daddr").firstNotNullOfOrNull { param(u, it) }
        val qAt = q?.let { coordRx.find(it) }?.let { LatLng(it.groupValues[1].toDouble(), it.groupValues[2].toDouble()) }
        val place = Regex("""/maps/(?:place|search|dir/[^/]*)/([^/@?]+)""").find(u)?.groupValues?.get(1)?.let(::decode)
            ?.takeIf { coordRx.find(it) == null }
        val placeAt = Regex("""/maps/(?:place|search)/(-?\d+\.\d+),\s*\+?(-?\d+\.\d+)""").find(d)?.let { LatLng(it.groupValues[1].toDouble(), it.groupValues[2].toDouble()) }
        val view = Regex("""@(-?\d+\.\d+),(-?\d+\.\d+)""").find(d)?.let { LatLng(it.groupValues[1].toDouble(), it.groupValues[2].toDouble()) }
        val text = listOfNotNull(place, q?.takeIf { qAt == null }, label).firstOrNull { looksLikeAddress(it) }
            ?: place ?: q?.takeIf { qAt == null } ?: label
        val at = pin ?: qAt ?: placeAt ?: (if (text == null) view else null)
        return if (at == null && text == null) null else Target(text, at)
    }

    private fun geo(uri: String): Target? {
        val body = uri.substringAfter(':')
        val coords = coordRx.find(body.substringBefore('?').substringBefore(';'))
            ?.let { LatLng(it.groupValues[1].toDouble(), it.groupValues[2].toDouble()) }?.takeIf { it.lat != 0.0 || it.lng != 0.0 }
        val q = param("geo:x?" + body.substringAfter('?', ""), "q")
        val qAt = q?.let { Regex("""^(-?\d+\.\d+),(-?\d+\.\d+)""").find(it) }?.let { LatLng(it.groupValues[1].toDouble(), it.groupValues[2].toDouble()) }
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
    fun looksLikeAddress(s: String) = Regex("""^\s*\d+(?:-\d+)?[A-Za-z]?\s+\S+""").containsMatchIn(s)
}
