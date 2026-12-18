package com.twinkletrim.app.domain

import com.twinkletrim.app.data.DecorCatalog
import com.twinkletrim.app.data.HomeFix
import com.twinkletrim.app.data.LatLng
import com.twinkletrim.app.data.SharedLink
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class HolidayAndPlanTest {
    private val catalog: DecorCatalog = listOf(File("src/main/assets/decor_catalog.json"), File("app/src/main/assets/decor_catalog.json"))
        .first { it.exists() }.readText().let { Json { ignoreUnknownKeys = true }.decodeFromString(DecorCatalog.serializer(), it) }
    private val hs = catalog.holidays
    private fun on(m: Int, d: Int) = Holidays.forDate(LocalDate.of(2027, m, d), hs).id

    @Test
    fun `date picks the season in progress, else the next one`() {
        assertEquals("christmas", on(12, 17))
        assertEquals("christmas", on(1, 3)) // window wraps the new year
        assertEquals("july4", on(1, 20)) // nothing running: next to start
        assertEquals("july4", on(7, 4))
        assertEquals("halloween", on(8, 1))
        assertEquals("halloween", on(10, 31))
        assertEquals("christmas", on(11, 1))
    }

    @Test
    fun `every holiday has looks and every look's holiday exists`() {
        val ids = hs.map { it.id }.toSet()
        assertEquals(setOf("christmas", "halloween", "july4"), ids)
        for (l in catalog.looks) assertTrue(l.id, l.holiday in ids)
        for (h in ids) assertTrue(h, catalog.looks.count { it.holiday == h } >= 4)
    }

    @Test
    fun `ranking only returns the chosen holiday's looks`() {
        val m = Measured(60.0, 40.0, 20.0, listOf(14.0, 14.0), 20.0, listOf(4.0), 2, 1, 1, true, true)
        val p = com.twinkletrim.app.data.HouseProfile(address = "1 Farm Rd", location = null,
            architecture = com.twinkletrim.app.data.Architecture.FARMHOUSE, colorFamily = com.twinkletrim.app.data.ColorFamily.WHITE, hasPorch = true)
        for (h in hs) {
            val r = LookEngine.rank(catalog.looks, p, m, h.id)
            assertTrue(r.isNotEmpty() && r.all { it.look.holiday == h.id })
        }
    }

    @Test
    fun `power plan sizes circuits at 80 percent of a 15 A circuit`() {
        assertEquals(67, PowerPlan.seasonNights(hs.first { it.id == "christmas" }))
        assertEquals(47, PowerPlan.seasonNights(hs.first { it.id == "halloween" }))
        val m = Measured(60.0, 40.0, 20.0, listOf(14.0, 14.0, 14.0), 20.0, listOf(4.0, 5.0), 2, 1, 1, true, true)
        for (look in catalog.looks) {
            val est = LookEngine.estimate({ id -> catalog.items.firstOrNull { it.id == id } }, look, m)
            val plan = PowerPlan.of(est, hs.first { it.id == look.holiday })
            assertEquals(look.id, maxOf(1, kotlin.math.ceil(est.watts / 1440.0).toInt()), plan.circuits)
            val steps = InstallGuide.steps(est, plan)
            assertEquals("Test on the ground", steps.first().title)
            assertTrue(look.id, steps.last().title in setOf("Timer", "Schedule"))
            // high work before ground work
            val titles = steps.map { it.title.lowercase() }
            val roof = titles.indexOfFirst { it.startsWith("roofline") || it.startsWith("eaves") || it.startsWith("rakes") }
            val shrubs = titles.indexOfFirst { it.startsWith("shrubs") }
            if (roof >= 0 && shrubs >= 0) assertTrue(look.id, roof < shrubs)
        }
    }

    @Test
    fun `home fix reads the legacy format and round-trips as JSON`() {
        val legacy = HomeFix.decode("40.1,-75.2;40.1001,-75.2;40.1001,-75.2001|40.0999,-75.2|2;7.5;house;gabled")
        assertNotNull(legacy)
        assertEquals(3, legacy!!.outline.size)
        assertEquals(LatLng(40.0999, -75.2), legacy.street)
        assertEquals(2, legacy.levels); assertEquals(7.5, legacy.heightM!!, 1e-9); assertEquals("gabled", legacy.roof)
        assertEquals(legacy, HomeFix.decode(HomeFix.encode(legacy)))
        val point = HomeFix(listOf(LatLng(1.0, 2.0)), null)
        assertEquals(point, HomeFix.decode(HomeFix.encode(point)))
        assertNull(HomeFix.decode("garbage"))
    }

    @Test
    fun `design links round-trip and other urls are not mistaken for them`() {
        val url = SharedLink.build("twinkletrim.app", LatLng(40.123456, -75.5), "12 Elm St, Springfield, PA", "haunted_glow", "halloween")!!
        val t = SharedLink.designLink(url)!!
        assertEquals(LatLng(40.123456, -75.5), t.at)
        assertEquals("12 Elm St, Springfield, PA", t.address)
        assertEquals("haunted_glow", t.look); assertEquals("halloween", t.holiday)
        assertNull(SharedLink.designLink("https://www.google.com/maps/place/12+Elm+St"))
        assertNull(SharedLink.build("", null, "12 Elm St", "x", "christmas"))
    }
}
