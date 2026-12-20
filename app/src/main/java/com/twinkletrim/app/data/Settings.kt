package com.twinkletrim.app.data

import android.content.Context
import com.twinkletrim.app.BuildConfig

/**
 * Settings and provider keys. Debug builds take keys typed into Settings or baked from local.properties.
 * Release builds never take a key from the person (plain SharedPreferences is no place for secrets):
 * model calls and property records go through the TwinkleTrim backend instead.
 */
class Settings(private val context: Context) {
    private val prefs = context.getSharedPreferences("twinkletrim", Context.MODE_PRIVATE)
    /** Whether keys can be entered in Settings (debug builds only). */
    val byoKeys: Boolean get() = BuildConfig.DEBUG
    private fun key(id: String, baked: String) = if (byoKeys) prefs.getString(id, null)?.takeIf { it.isNotBlank() } ?: baked else baked
    val backend: Backend? by lazy { BuildConfig.BACKEND_URL.takeIf { it.isNotBlank() }?.let { Backend(context, it) } }

    var googleKey: String
        get() = key("google", BuildConfig.GOOGLE_MAPS_API_KEY)
        set(v) = prefs.edit().putString("google", v.trim()).apply()
    var anthropicKey: String
        get() = key("anthropic", BuildConfig.ANTHROPIC_API_KEY)
        set(v) = prefs.edit().putString("anthropic", v.trim()).apply()
    var rentcastKey: String
        get() = key("rentcast", BuildConfig.RENTCAST_API_KEY)
        set(v) = prefs.edit().putString("rentcast", v.trim()).apply()
    var mapillaryToken: String
        get() = key("mapillary", BuildConfig.MAPILLARY_TOKEN)
        set(v) = prefs.edit().putString("mapillary", v.trim()).apply()
    var geminiKey: String
        get() = key("gemini", BuildConfig.GEMINI_API_KEY)
        set(v) = prefs.edit().putString("gemini", v.trim()).apply()
    /** Last Gemini model that answered (skips the model search next time). */
    var geminiModel: String
        get() = prefs.getString("geminiModel", "") ?: ""
        set(v) = prefs.edit().putString("geminiModel", v).apply()

    /** The façade reader to use: a developer's own key (debug), else the backend. */
    fun reader(): FacadeReader? = when {
        !useAi || !aiNoticeSeen -> null
        geminiKey.isNotBlank() -> GeminiFacadeAnalyzer(geminiKey, this)
        anthropicKey.isNotBlank() -> Variant.claude(anthropicKey) ?: backend?.Reader()
        else -> backend?.Reader()
    }

    /** Property record: a developer's own RentCast key, else the backend (which keeps the key). */
    suspend fun propertyRecord(address: String): PropertyRecord? =
        if (rentcastKey.isNotBlank()) RentCast.lookup(address, rentcastKey) else backend?.record(address)

    /** Anonymous usage stats (GA4). No addresses, locations or photos are ever sent. */
    var usageStats: Boolean
        get() = prefs.getBoolean("usageStats", !Metrics.optInRegion(context))
        set(v) { prefs.edit().putBoolean("usageStats", v).apply(); Metrics.setEnabled(v) }

    /** The one-time notice that photos go to an AI provider was shown and accepted. */
    var aiNoticeSeen: Boolean
        get() = prefs.getBoolean("aiNotice", false)
        set(v) = prefs.edit().putBoolean("aiNotice", v).apply()
    val hasAiKey: Boolean get() = geminiKey.isNotBlank() || anthropicKey.isNotBlank() || backend != null
    val aiProvider: String get() = when {
        geminiKey.isNotBlank() -> "Google Gemini"
        anthropicKey.isNotBlank() -> "Anthropic Claude"
        else -> "TwinkleTrim's AI service (Google Gemini or Anthropic Claude)"
    }

    var useAi: Boolean
        get() = prefs.getBoolean("useAi", true)
        set(v) = prefs.edit().putBoolean("useAi", v).apply()

    var recent: List<String>
        get() = (prefs.getString("recent", "") ?: "").split("\n").filter { it.isNotBlank() }
        set(v) = prefs.edit().putString("recent", v.take(8).joinToString("\n")).apply()

    /** Houses the user picked by hand, remembered per address. */
    fun fix(address: String): HomeFix? = prefs.getString("fix:" + address.trim().lowercase(), null)?.let(HomeFix::decode)
    fun saveFix(address: String, f: HomeFix) = prefs.edit().putString("fix:" + address.trim().lowercase(), HomeFix.encode(f)).apply()

    /** Story count the user set by hand (tapping the house label), remembered per address. */
    fun stories(address: String): Int? = prefs.getInt("stories:" + address.trim().lowercase(), 0).takeIf { it > 0 }
    fun saveStories(address: String, n: Int) = prefs.edit().putInt("stories:" + address.trim().lowercase(), n).apply()

    /** "<holiday id>-<year>" of the last season-start reminder posted, so a season is announced once. */
    var remindedSeason: String?
        get() = prefs.getString("remindedSeason", null)
        set(v) = prefs.edit().putString("remindedSeason", v).apply()
    /** The notification permission is asked for once, after the person's first own house. */
    var notifAsked: Boolean
        get() = prefs.getBoolean("notifAsked", false)
        set(v) = prefs.edit().putBoolean("notifAsked", v).apply()

    fun remember(address: String) { recent = (listOf(address) + recent.filter { !it.equals(address, true) }) }
}
