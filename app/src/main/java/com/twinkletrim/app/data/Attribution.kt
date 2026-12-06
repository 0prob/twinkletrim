package com.twinkletrim.app.data

import android.content.Context
import java.net.URLDecoder
import com.android.installreferrer.api.InstallReferrerClient
import com.android.installreferrer.api.InstallReferrerStateListener

/**
 * First-touch install attribution from the Google Play Install Referrer
 * (`utm_source`, `utm_medium`, `utm_campaign`, `gclid` on Play Store links / Google Ads app campaigns).
 *
 * Read once per install and kept on the phone. GA4 reads the same referrer on its own for `first_open`;
 * this copy feeds affiliate sub-IDs so network commission reports can be split by acquisition campaign.
 */
object Attribution {
    private const val PREFS = "twinkletrim_attr"

    data class Campaign(val source: String, val medium: String, val campaign: String, val viaGoogleAds: Boolean) {
        /** Short, non-identifying label for affiliate sub-IDs: "google_cpc_xmas24", "organic". */
        val subId: String get() = listOf(source, medium, campaign).filter { it.isNotBlank() }
            .joinToString("_").lowercase().replace(Regex("[^a-z0-9_-]"), "").take(48).ifBlank { "organic" }
    }

    /** Parses a referrer string ("utm_source=google&utm_medium=cpc&gclid=..."). Unknown values stay blank. */
    fun parse(referrer: String?): Campaign {
        val q = (referrer ?: "").split('&').mapNotNull { kv ->
            val i = kv.indexOf('='); if (i <= 0) null
            else kv.substring(0, i) to runCatching { URLDecoder.decode(kv.substring(i + 1), "UTF-8") }.getOrDefault("")
        }.toMap()
        fun p(k: String) = q[k]?.trim().orEmpty()
        val gclid = p("gclid").isNotBlank()
        // Play reports organic store installs as utm_source=google-play&utm_medium=organic.
        return Campaign(p("utm_source").ifBlank { if (gclid) "google" else "" }, p("utm_medium").ifBlank { if (gclid) "cpc" else "" }, p("utm_campaign"), gclid)
    }

    fun current(ctx: Context): Campaign {
        val s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Campaign(s.getString("src", "") ?: "", s.getString("med", "") ?: "", s.getString("cmp", "") ?: "", s.getBoolean("gads", false))
    }

    /** One connection per install; retries next launch if Play is unavailable. [done] gets the stored campaign. */
    fun fetchOnce(ctx: Context, done: (Campaign) -> Unit = {}) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean("read", false)) return
        val client = runCatching { InstallReferrerClient.newBuilder(ctx.applicationContext).build() }.getOrNull() ?: return
        runCatching {
            client.startConnection(object : InstallReferrerStateListener {
                override fun onInstallReferrerSetupFinished(code: Int) {
                    when (code) {
                        InstallReferrerClient.InstallReferrerResponse.OK -> {
                            val c = parse(runCatching { client.installReferrer.installReferrer }.getOrNull())
                            prefs.edit().putString("src", c.source).putString("med", c.medium).putString("cmp", c.campaign)
                                .putBoolean("gads", c.viaGoogleAds).putBoolean("read", true).apply()
                            done(c)
                        }
                        // Sideloaded / no Play Store: nothing will ever come; stop asking.
                        InstallReferrerClient.InstallReferrerResponse.FEATURE_NOT_SUPPORTED ->
                            prefs.edit().putBoolean("read", true).apply()
                        else -> Unit // SERVICE_UNAVAILABLE etc.: try again next launch
                    }
                    runCatching { client.endConnection() }
                }
                override fun onInstallReferrerServiceDisconnected() = Unit
            })
        }
    }
}
