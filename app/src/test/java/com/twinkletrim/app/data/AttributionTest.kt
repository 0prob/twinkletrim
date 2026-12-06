package com.twinkletrim.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttributionTest {
    @Test fun parsesUtm() {
        val c = Attribution.parse("utm_source=reddit&utm_medium=social&utm_campaign=Xmas%2024")
        assertEquals("reddit", c.source); assertEquals("Xmas 24", c.campaign); assertFalse(c.viaGoogleAds)
        assertEquals("reddit_social_xmas24", c.subId)
    }
    @Test fun gclidMeansGoogleAds() {
        val c = Attribution.parse("gclid=abc123")
        assertTrue(c.viaGoogleAds); assertEquals("google_cpc", c.subId)
    }
    @Test fun emptyIsOrganic() = assertEquals("organic", Attribution.parse(null).subId)
}

class AffiliateTest {
    private val amazon = BuySource("Amazon", "https://www.amazon.com/s?k=C9+lights&tag=someoneelse-20")
    private val walmart = BuySource("Walmart", "https://www.walmart.com/search?q=c9")
    private val lowes = BuySource("Lowe's", "https://www.lowes.com/search?searchTerm=c9")
    private val cfg = Affiliate.parseConfig("twinkle-20", "Walmart=https://goto.walmart.com/c/1/2/3?u={url}&subId1={sub}|Bad=http://x?u={url}")

    @Test fun unconfiguredLeavesLinksAlone() {
        val none = Affiliate.parseConfig("", "")
        assertEquals(amazon.url, Affiliate.link(amazon, "organic", none))
        assertNull(Affiliate.disclosure(listOf(amazon, walmart), none))
    }
    @Test fun amazonTagReplacesExisting() =
        assertEquals("https://www.amazon.com/s?k=C9+lights&tag=twinkle-20", Affiliate.link(amazon, "organic", cfg))
    @Test fun templateWrapsAndEncodes() = assertEquals(
        "https://goto.walmart.com/c/1/2/3?u=https%3A%2F%2Fwww.walmart.com%2Fsearch%3Fq%3Dc9&subId1=google_cpc",
        Affiliate.link(walmart, "google_cpc", cfg))
    @Test fun rejectsNonHttpsTemplates() = assertFalse(cfg.templates.containsKey("bad"))
    @Test fun disclosureOnlyWhenEarning() {
        assertNull(Affiliate.disclosure(listOf(lowes), cfg))
        assertTrue(Affiliate.disclosure(listOf(amazon, lowes), cfg)!!.startsWith("As an Amazon Associate I earn from qualifying purchases."))
    }
    @Test fun lookalikeHostIsNotAmazon() =
        assertFalse(Affiliate.isAffiliate(BuySource("Other", "https://amazon.com.evil.example/s"), cfg))
}
