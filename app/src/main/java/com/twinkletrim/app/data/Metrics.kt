package com.twinkletrim.app.data

import android.content.Context
import android.os.Bundle
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import java.time.LocalDate

/**
 * Product measurement: GA4 (Firebase Analytics) when app/google-services.json is configured, plus on-phone
 * funnel counters that work without it.
 *
 * Privacy rules: never send an address, coordinates, photo or API key. Events carry only catalog ids, look ids,
 * retailer names and planning-estimate amounts. No advertising ID (removed in the manifest).
 *
 * Funnel: house_built → view_item_list (shopping list) →
 * retailer_click. The `touch` user property counts distinct days with a real house built (1, 2, 3+).
 * Mark `retailer_click` as a key event in GA4 and import it into Google Ads as the app-campaign conversion.
 */
object Metrics {
    private const val PREFS = "twinkletrim_metrics"
    private var fa: FirebaseAnalytics? = null
    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val firebaseConfigured: Boolean get() = runCatching { FirebaseApp.getApps(app).isNotEmpty() }.getOrDefault(false)

    fun init(ctx: Context, enabled: Boolean) {
        app = ctx.applicationContext
        if (firebaseConfigured) fa = FirebaseAnalytics.getInstance(app)
        setEnabled(enabled)
        prefs.edit().putInt("sessions", prefs.getInt("sessions", 0) + 1).apply()
        Attribution.fetchOnce(app) { c -> fa?.setUserProperty("install_source", c.subId.take(36)) }
    }

    /** The "Usage stats" switch. Off stops collection and clears the analytics ID on the phone. */
    fun setEnabled(on: Boolean) {
        val a = fa ?: return
        a.setAnalyticsCollectionEnabled(on)
        val ads = FirebaseAnalytics.ConsentStatus.DENIED // no ad signals without an explicit consent flow
        a.setConsent(mapOf(
            FirebaseAnalytics.ConsentType.ANALYTICS_STORAGE to if (on) FirebaseAnalytics.ConsentStatus.GRANTED else FirebaseAnalytics.ConsentStatus.DENIED,
            FirebaseAnalytics.ConsentType.AD_STORAGE to ads,
            FirebaseAnalytics.ConsentType.AD_USER_DATA to ads,
            FirebaseAnalytics.ConsentType.AD_PERSONALIZATION to FirebaseAnalytics.ConsentStatus.DENIED,
        ))
        if (!on) a.resetAnalyticsData()
    }

    private val OPT_IN = setOf( // EEA + UK + Switzerland: analytics only after the person turns it on
        "at", "be", "bg", "hr", "cy", "cz", "dk", "ee", "fi", "fr", "de", "gr", "hu", "ie", "it", "lv", "lt", "lu", "mt", "nl",
        "pl", "pt", "ro", "sk", "si", "es", "se", "is", "li", "no", "gb", "uk", "ch")

    /** Whether usage stats need an opt-in here (SIM, then network, then locale country). */
    fun optInRegion(ctx: Context): Boolean {
        val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as? android.telephony.TelephonyManager
        val cc = listOfNotNull(tm?.simCountryIso, tm?.networkCountryIso, java.util.Locale.getDefault().country)
            .map { it.lowercase() }.firstOrNull { it.length == 2 } ?: return true
        return cc in OPT_IN
    }

    // ── local funnel counters (no network) ──
    val engagedDays: Int get() = prefs.getInt("days", 0)
    val retailerClicks: Int get() = prefs.getInt("clicks", 0)

    /** How often this phone picked each retailer (for [Affiliate.rank]). */
    fun retailerPicks(names: List<String>): Map<String, Int> = names.associateWith { prefs.getInt("pick:$it", 0) }

    private fun log(name: String, b: Bundle.() -> Unit = {}) { fa?.logEvent(name, Bundle().apply(b)) }

    /** A real (non-demo) house finished its first render. [kind]: "house" / "large". */
    fun houseBuilt(kind: String, sources: Int) {
        val today = LocalDate.now().toString()
        if (prefs.getString("lastDay", "") != today) {
            val days = engagedDays + 1
            prefs.edit().putString("lastDay", today).putInt("days", days).apply()
            fa?.setUserProperty("touch", if (days >= 3) "3+" else days.toString())
        }
        log("house_built") { putString("kind", kind); putLong("sources", sources.toLong()) }
    }

    fun lookSelected(lookId: String) = log("look_selected") { putString("look_id", lookId) }

    /** Shopping list opened: GA4 ecommerce `view_item_list`, value = planning estimate. */
    fun planOpened(lookId: String, total: Double, lines: Int) = log(FirebaseAnalytics.Event.VIEW_ITEM_LIST) {
        putString(FirebaseAnalytics.Param.ITEM_LIST_ID, lookId)
        putString(FirebaseAnalytics.Param.CURRENCY, "USD"); putDouble(FirebaseAnalytics.Param.VALUE, total)
        putLong("lines", lines.toLong())
    }

    /** Tapped a store for a shopping-list line: the revenue event. */
    fun retailerClick(itemId: String, itemName: String, category: String, retailer: String, lineCost: Double, affiliate: Boolean) {
        prefs.edit().putInt("clicks", retailerClicks + 1).putInt("pick:$retailer", prefs.getInt("pick:$retailer", 0) + 1)
            .putBoolean("returningFromStore", true).apply()
        val item = Bundle().apply {
            putString(FirebaseAnalytics.Param.ITEM_ID, itemId); putString(FirebaseAnalytics.Param.ITEM_NAME, itemName.take(100))
            putString(FirebaseAnalytics.Param.ITEM_CATEGORY, category); putString(FirebaseAnalytics.Param.AFFILIATION, retailer)
            putDouble(FirebaseAnalytics.Param.PRICE, lineCost)
        }
        log(FirebaseAnalytics.Event.SELECT_ITEM) { putParcelableArray(FirebaseAnalytics.Param.ITEMS, arrayOf(item)) }
        log("retailer_click") {
            putString("retailer", retailer); putString(FirebaseAnalytics.Param.ITEM_ID, itemId)
            putString(FirebaseAnalytics.Param.CURRENCY, "USD"); putDouble(FirebaseAnalytics.Param.VALUE, lineCost)
            putLong("affiliate", if (affiliate) 1 else 0)
        }
    }

    /** True once, the first time the app comes back to the front after a store tap. */
    fun consumeReturnFromStore(): Boolean = prefs.getBoolean("returningFromStore", false).also {
        if (it) prefs.edit().putBoolean("returningFromStore", false).apply()
    }

    fun shared() = log(FirebaseAnalytics.Event.SHARE) { putString(FirebaseAnalytics.Param.METHOD, "image"); putString(FirebaseAnalytics.Param.CONTENT_TYPE, "house_view") }
    fun photoMapped() = log("photo_mapped")
    fun reviewAsked() = log("review_prompt")
    fun reminderOpened(holiday: String) = log("season_reminder_open") { putString("holiday", holiday) }

    var lastReviewAskDay: String
        get() = prefs.getString("reviewDay", "") ?: ""
        set(v) = prefs.edit().putString("reviewDay", v).apply()
}
