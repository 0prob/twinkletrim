package com.twinkletrim.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedLinkTest {
    @Test
    fun `mapsUrl extracts pin coordinates and place name`() {
        val url = "https://www.google.com/maps/place/123+Main+St,+Springfield/@39.7817,-89.6501,17z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!8m2!3d39.78172!4d-89.65012"
        val t = SharedLink.mapsUrl(url, null)
        assertNotNull(t)
        assertEquals("123 Main St, Springfield", t!!.address)
        val at = t.at!!
        assertEquals(39.78172, at.lat, 1e-6)
        assertEquals(-89.65012, at.lng, 1e-6)
    }

    @Test
    fun `mapsUrl unwraps query parameter coordinates`() {
        val t = SharedLink.mapsUrl("https://maps.google.com/?q=37.421998,-122.084", null)
        assertNotNull(t)
        assertNull(t!!.address)
        val at = t.at!!
        assertEquals(37.421998, at.lat, 1e-6)
        assertEquals(-122.084, at.lng, 1e-6)
    }

    @Test
    fun `looksLikeAddress matches street numbers`() {
        assertTrue(SharedLink.looksLikeAddress("4200 Example Ave, Anytown, CA"))
        assertTrue(SharedLink.looksLikeAddress("12B Baker St"))
        assertTrue(SharedLink.looksLikeAddress("123-45 Queens Blvd, NY"))
        assertFalse(SharedLink.looksLikeAddress("Dropped pin"))
        assertFalse(SharedLink.looksLikeAddress("37.4219, -122.084"))
    }

    @Test
    fun `invalid out-of-range coordinates are rejected`() {
        assertNull(SharedLink.designLink("https://twinkletrim.app/h?ll=99.0,500.0&look=classic"))
        assertNull(SharedLink.mapsUrl("https://maps.google.com/?q=95.5,-200.5", null))
    }
}
