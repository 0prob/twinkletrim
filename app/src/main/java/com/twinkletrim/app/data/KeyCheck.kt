package com.twinkletrim.app.data

import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder

/** One service a key unlocks: where to get it, what the person must do there, and a free test call. */
data class KeySpec(
    val id: String,
    val title: String,
    val unlocks: String,
    val cost: String,
    val url: String,
    val steps: List<String>,
    /** Recognises the key on the clipboard. */
    val pattern: Regex,
    /** Free call that proves the key works; null when every call would use paid/limited quota. */
    val check: (suspend (String) -> Boolean)?,
)

object KeyCheck {
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    val specs = listOf(
        KeySpec("gemini", "✨  Gemini AI", "Reads your house photo: windows, doors, roofline, stories", "Free · no card",
            "https://aistudio.google.com/api-keys",
            listOf("Sign in with any Google account", "Tap “Create API key” (accept the terms if asked)", "Tap the copy icon next to the key, then come back"),
            Regex("""AQ\.[0-9A-Za-z_\-]{30,}|AIza[0-9A-Za-z_\-]{35}""")) { k -> Gemini.flashModels(k).isSuccess }, // AI Studio keys: new AQ.… or legacy AIza…
        KeySpec("mapillary", "📷  Mapillary", "Street photo of the house when Street View is off", "Free · no card",
            "https://www.mapillary.com/dashboard/developers",
            listOf("Sign up or log in", "Tap “Register application” — any name and website, tick “Read”", "Copy the “Client Token” (starts with MLY|), then come back"),
            Regex("""MLY\|\d+\|[0-9a-fA-F]{20,}""")) { k ->
            Http.call("https://graph.mapillary.com/images?access_token=${enc(k)}&fields=id&limit=1&bbox=-0.0005,-0.0005,0.0005,0.0005").first == 200
        },
        KeySpec("google", "🛰  Google Maps", "Street View, satellite, Solar roof pitch", "Free monthly allowance · needs a card on file",
            "https://console.cloud.google.com/google/maps-apis/credentials",
            listOf("Create a project and add a billing account (card required)", "Enable Street View Static, Maps Static, Geocoding and Solar APIs",
                "Create credentials → API key, copy it, then come back", "Optional: set per-API daily quotas so it can never charge"),
            Regex("""AIza[0-9A-Za-z_\-]{35}""")) { k ->
            // Street View metadata requests are free.
            val (code, body) = Http.call("https://maps.googleapis.com/maps/api/streetview/metadata?location=0,0&key=${enc(k)}")
            code == 200 && runCatching { Http.json.parseToJsonElement(body).jsonObject["status"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                .let { it == "OK" || it == "ZERO_RESULTS" || it == "NOT_FOUND" }
        },
        KeySpec("rentcast", "🏠  RentCast", "Property record: sq ft, floors, year built", "Free · 50 lookups a month",
            "https://app.rentcast.io/app/api",
            listOf("Sign up or log in", "Choose the free “Developer” plan", "Create an API key, copy it, then come back"),
            Regex("""\b[0-9a-f]{32}\b"""), null),
        KeySpec("anthropic", "🤖  Claude AI", "Alternative photo reader (used when there's no Gemini key)", "Paid · prepaid credits",
            "https://console.anthropic.com/settings/keys",
            listOf("Sign up or log in", "Add credits under Billing", "Create a key, copy it, then come back"),
            Regex("""sk-ant-[A-Za-z0-9_\-]{20,}""")) { k ->
            Http.call("https://api.anthropic.com/v1/models?limit=1", headers = mapOf("x-api-key" to k, "anthropic-version" to "2023-06-01")).first == 200
        },
    )

    fun get(s: Settings, id: String) = when (id) {
        "gemini" -> s.geminiKey; "mapillary" -> s.mapillaryToken; "google" -> s.googleKey
        "rentcast" -> s.rentcastKey; "anthropic" -> s.anthropicKey; else -> ""
    }

    fun set(s: Settings, id: String, v: String) = when (id) {
        "gemini" -> { s.geminiKey = v; s.geminiModel = ""; Gemini.retired.clear() }
        "mapillary" -> s.mapillaryToken = v; "google" -> s.googleKey = v
        "rentcast" -> s.rentcastKey = v; "anthropic" -> s.anthropicKey = v; else -> Unit
    }
}
