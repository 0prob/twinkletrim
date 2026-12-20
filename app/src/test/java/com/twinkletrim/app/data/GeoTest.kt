package com.twinkletrim.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoTest {
    @Test
    fun `bearing returns cardinal directions`() {
        val origin = LatLng(37.0, -122.0)
        assertEquals(0.0, Geo.bearing(origin, LatLng(37.001, -122.0)), 0.5)
        assertEquals(90.0, Geo.bearing(origin, LatLng(37.0, -121.999)), 0.5)
        assertEquals(180.0, Geo.bearing(origin, LatLng(36.999, -122.0)), 0.5)
        assertEquals(270.0, Geo.bearing(origin, LatLng(37.0, -122.001)), 0.5)
    }

    @Test
    fun `centroid handles empty and non-empty polygons`() {
        val empty = Geo.centroid(emptyList())
        assertEquals(0.0, empty.lat, 1e-9)
        assertEquals(0.0, empty.lng, 1e-9)

        val sq = listOf(LatLng(0.0, 0.0), LatLng(0.0, 2.0), LatLng(2.0, 2.0), LatLng(2.0, 0.0))
        val c = Geo.centroid(sq)
        assertEquals(1.0, c.lat, 1e-3)
        assertEquals(1.0, c.lng, 1e-3)

        // Closed polygon with extra vertices on one edge still has area-weighted centroid at center.
        val closedBiased = listOf(
            LatLng(37.0, -122.0), LatLng(37.0, -121.9999), LatLng(37.0, -121.9998),
            LatLng(37.0, -121.9997), LatLng(37.0002, -121.9997), LatLng(37.0002, -122.0), LatLng(37.0, -122.0),
        )
        val c2 = Geo.centroid(closedBiased)
        assertEquals(37.0001, c2.lat, 1e-6)
        assertEquals(-121.99985, c2.lng, 1e-6)
    }

    @Test
    fun `polygonAreaM2 handles unclosed and closed polygons identically`() {
        val unclosed = listOf(LatLng(37.0, -122.0), LatLng(37.0, -121.999), LatLng(37.001, -121.999), LatLng(37.001, -122.0))
        val closed = unclosed + unclosed.first()
        val a1 = Geo.polygonAreaM2(unclosed)
        val a2 = Geo.polygonAreaM2(closed)
        assertTrue(a1 > 5000.0)
        assertEquals(a1, a2, 1e-3)
    }

    @Test
    fun `pointInPolygon and closestOnPolyline work on simple shapes`() {
        val sq = listOf(LatLng(0.0, 0.0), LatLng(0.0, 0.001), LatLng(0.001, 0.001), LatLng(0.001, 0.0))
        assertTrue(Geo.pointInPolygon(LatLng(0.0005, 0.0005), sq))
        assertFalse(Geo.pointInPolygon(LatLng(0.002, 0.0005), sq))

        val line = listOf(LatLng(0.0, 0.0), LatLng(0.0, 0.002))
        val closest = Geo.closestOnPolyline(LatLng(0.001, 0.001), line)
        assertNotNull(closest)
        assertEquals(0.0, closest!!.lat, 1e-5)
        assertEquals(0.001, closest.lng, 1e-5)
    }

    @Test
    fun `Geocoder parses and matches house numbers and street words`() {
        assertEquals("123-45", Geocoder.houseNumber("123-45 Queens Blvd"))
        assertEquals("12b", Geocoder.houseNumber("12B Baker St"))
        assertTrue(Geocoder.matchesHouseNumber("101;103", "103"))
        assertTrue(Geocoder.matchesHouseNumber("101-105", "103"))
        assertFalse(Geocoder.matchesHouseNumber("101-105", "102"))
        assertFalse(Geocoder.matchesHouseNumber("4202", "4200"))
        assertEquals(listOf("example"), Geocoder.streetWords("4200 Example Ave, Anytown, CA"))
        assertEquals(listOf("oak"), Geocoder.streetWords("100 N Oak Pkwy, Austin, TX"))
    }

    @Test
    fun `mercY clamps polar latitudes and closestOnPolyline handles single point`() {
        assertTrue(Geo.mercY(90.0).isFinite())
        assertTrue(Geo.mercY(-90.0).isFinite())
        val pt = LatLng(37.0, -122.0)
        assertEquals(pt, Geo.closestOnPolyline(LatLng(37.1, -122.1), listOf(pt)))
        assertEquals(0.0, Geo.extentAlong(emptyList(), pt, 0.0), 1e-9)
    }
}
