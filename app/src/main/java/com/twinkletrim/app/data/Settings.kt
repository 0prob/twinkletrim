package com.twinkletrim.app.data

import android.content.Context
import com.twinkletrim.app.BuildConfig

/** API keys entered by the user (fall back to keys baked in from local.properties). */
class Settings(private val context: Context) {
    private val prefs = context.getSharedPreferences("twinkletrim", Context.MODE_PRIVATE)

    var googleKey: String
        get() = prefs.getString("google", null)?.takeIf { it.isNotBlank() } ?: BuildConfig.GOOGLE_MAPS_API_KEY
        set(v) = prefs.edit().putString("google", v.trim()).apply()
    var anthropicKey: String
        get() = prefs.getString("anthropic", null)?.takeIf { it.isNotBlank() } ?: BuildConfig.ANTHROPIC_API_KEY
        set(v) = prefs.edit().putString("anthropic", v.trim()).apply()
    var rentcastKey: String
        get() = prefs.getString("rentcast", null)?.takeIf { it.isNotBlank() } ?: BuildConfig.RENTCAST_API_KEY
        set(v) = prefs.edit().putString("rentcast", v.trim()).apply()
    var mapillaryToken: String
        get() = prefs.getString("mapillary", null)?.takeIf { it.isNotBlank() } ?: BuildConfig.MAPILLARY_TOKEN
        set(v) = prefs.edit().putString("mapillary", v.trim()).apply()
    var geminiKey: String
        get() = prefs.getString("gemini", null)?.takeIf { it.isNotBlank() } ?: BuildConfig.GEMINI_API_KEY
        set(v) = prefs.edit().putString("gemini", v.trim()).apply()
    /** Last Gemini model that answered (skips the model search next time). */
    var geminiModel: String
        get() = prefs.getString("geminiModel", "") ?: ""
        set(v) = prefs.edit().putString("geminiModel", v).apply()

    /** The façade reader to use: the free Gemini tier first, Claude if that's the only key. */
    fun reader(): FacadeReader? = when {
        !useAi || !aiNoticeSeen -> null
        geminiKey.isNotBlank() -> GeminiFacadeAnalyzer(geminiKey, this)
        anthropicKey.isNotBlank() -> FacadeAnalyzer(anthropicKey)
        else -> null
    }

    /** Anonymous usage stats (GA4). No addresses, locations or photos are ever sent. */
    var usageStats: Boolean
        get() = prefs.getBoolean("usageStats", !Metrics.optInRegion(context))
        set(v) { prefs.edit().putBoolean("usageStats", v).apply(); Metrics.setEnabled(v) }

    /** The one-time notice that photos go to an AI provider was shown and accepted. */
    var aiNoticeSeen: Boolean
        get() = prefs.getBoolean("aiNotice", false)
        set(v) = prefs.edit().putBoolean("aiNotice", v).apply()
    val hasAiKey: Boolean get() = geminiKey.isNotBlank() || anthropicKey.isNotBlank()
    val aiProvider: String get() = if (geminiKey.isNotBlank()) "Google Gemini" else "Anthropic Claude"

    var useAi: Boolean
        get() = prefs.getBoolean("useAi", true)
        set(v) = prefs.edit().putBoolean("useAi", v).apply()

    var recent: List<String>
        get() = (prefs.getString("recent", "") ?: "").split("\n").filter { it.isNotBlank() }
        set(v) = prefs.edit().putString("recent", v.take(8).joinToString("\n")).apply()

    /** Houses the user picked by hand, remembered per address. */
    fun fix(address: String): HomeFix? = prefs.getString("fix:" + address.trim().lowercase(), null)?.let { s ->
        runCatching {
            val parts = s.split("|"); val poly = parts[0]; val st = parts.getOrNull(1)
            val tags = parts.getOrNull(2)?.split(";")
            fun ll(t: String) = t.split(",").let { LatLng(it[0].toDouble(), it[1].toDouble()) }
            HomeFix(poly.split(";").map(::ll), st?.takeIf { it.isNotBlank() }?.let(::ll),
                tags?.getOrNull(0)?.toIntOrNull(), tags?.getOrNull(1)?.toDoubleOrNull(), tags?.getOrNull(2)?.ifBlank { null }, tags?.getOrNull(3)?.ifBlank { null })
        }.getOrNull()
    }
    fun saveFix(address: String, f: HomeFix) = prefs.edit().putString("fix:" + address.trim().lowercase(),
        f.outline.joinToString(";") { "${it.lat},${it.lng}" } + "|" + (f.street?.let { "${it.lat},${it.lng}" } ?: "") +
            "|" + listOf(f.levels?.toString() ?: "", f.heightM?.toString() ?: "", f.type ?: "", f.roof ?: "").joinToString(";")).apply()

    /** Story count the user set by hand (tapping the house label), remembered per address. */
    fun stories(address: String): Int? = prefs.getInt("stories:" + address.trim().lowercase(), 0).takeIf { it > 0 }
    fun saveStories(address: String, n: Int) = prefs.edit().putInt("stories:" + address.trim().lowercase(), n).apply()

    fun remember(address: String) { recent = (listOf(address) + recent.filter { !it.equals(address, true) }) }
}
