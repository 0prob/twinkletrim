package com.twinkletrim.app.data

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.tan

/** Small local-tangent-plane helpers (accurate to cm over a house-sized area). */
object Geo {
    private const val R = 6_378_137.0
    const val M_TO_FT = 3.28084

    /** Local east/north meters of [p] relative to [origin]. */
    fun enu(origin: LatLng, p: LatLng): Pair<Double, Double> {
        val dLat = Math.toRadians(p.lat - origin.lat)
        val dLng = Math.toRadians(p.lng - origin.lng)
        return Pair(dLng * R * cos(Math.toRadians(origin.lat)), dLat * R)
    }

    fun distanceM(a: LatLng, b: LatLng): Double { val (e, n) = enu(a, b); return hypot(e, n) }

    /** Compass bearing in degrees from [a] to [b]. */
    fun bearing(a: LatLng, b: LatLng): Double {
        val (e, n) = enu(a, b)
        return (Math.toDegrees(atan2(e, n)) + 360.0) % 360.0
    }

    /** Planar area of [poly] in square meters (shoelace in local ENU). */
    fun polygonAreaM2(poly: List<LatLng>): Double {
        if (poly.size < 3) return 0.0
        val o = poly[0]
        val cosLat = cos(Math.toRadians(o.lat))
        val rad = Math.PI / 180.0
        var sum = 0.0
        var ax = 0.0; var ay = 0.0
        for (i in 1 until poly.size) {
            val b = poly[i]
            val bx = (b.lng - o.lng) * rad * R * cosLat
            val by = (b.lat - o.lat) * rad * R
            sum += ax * by - bx * ay
            ax = bx; ay = by
        }
        return kotlin.math.abs(sum) / 2.0
    }

    /** Area-weighted centroid of [poly], falling back to deduplicated vertex average if degenerate. */
    fun centroid(poly: List<LatLng>): LatLng {
        if (poly.isEmpty()) return LatLng(0.0, 0.0)
        if (poly.size < 3) return LatLng(poly.map { it.lat }.average(), poly.map { it.lng }.average())
        val o = poly.first()
        val pts = poly.map { enu(o, it) }
        var area2 = 0.0; var cx = 0.0; var cy = 0.0
        for (i in pts.indices) {
            val a = pts[i]; val b = pts[(i + 1) % pts.size]
            val cross = a.first * b.second - b.first * a.second
            area2 += cross
            cx += (a.first + b.first) * cross
            cy += (a.second + b.second) * cross
        }
        if (kotlin.math.abs(area2) > 1e-6) {
            val mx = cx / (3.0 * area2); val my = cy / (3.0 * area2)
            val cosLat = cos(Math.toRadians(o.lat)).coerceAtLeast(1e-6)
            return LatLng(o.lat + Math.toDegrees(my / R), o.lng + Math.toDegrees(mx / (R * cosLat)))
        }
        val unique = if (poly.size > 1 && poly.first() == poly.last()) poly.dropLast(1) else poly
        return LatLng(unique.map { it.lat }.average(), unique.map { it.lng }.average())
    }

    fun mercX(lng: Double) = R * Math.toRadians(lng)
    fun mercY(lat: Double) = R * ln(tan(PI / 4 + Math.toRadians(lat.coerceIn(-85.05112878, 85.05112878)) / 2))

    /** Extent of [poly] (in meters) along a unit direction given by compass [bearingDeg]. */
    fun extentAlong(poly: List<LatLng>, origin: LatLng, bearingDeg: Double): Double {
        if (poly.isEmpty()) return 0.0
        val b = Math.toRadians(bearingDeg)
        val ux = sin(b); val uy = cos(b)
        val cosLat = cos(Math.toRadians(origin.lat))
        val rad = Math.PI / 180.0
        var minP = Double.POSITIVE_INFINITY; var maxP = Double.NEGATIVE_INFINITY
        for (p in poly) {
            val e = (p.lng - origin.lng) * rad * R * cosLat
            val n = (p.lat - origin.lat) * rad * R
            val v = e * ux + n * uy
            if (v < minP) minP = v
            if (v > maxP) maxP = v
        }
        return maxP - minP
    }

    fun pointInPolygon(p: LatLng, poly: List<LatLng>): Boolean {
        var inside = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val a = poly[i]; val b = poly[j]
            if ((a.lat > p.lat) != (b.lat > p.lat) &&
                p.lng < (b.lng - a.lng) * (p.lat - a.lat) / (b.lat - a.lat) + a.lng) inside = !inside
            j = i
        }
        return inside
    }

    /** Closest point on a polyline to [p]. */
    fun closestOnPolyline(p: LatLng, line: List<LatLng>): LatLng? {
        if (line.size == 1) return line[0]
        var best: LatLng? = null; var bestD = Double.MAX_VALUE
        for ((a, b) in line.zipWithNext()) {
            val (ax, ay) = enu(p, a); val (bx, by) = enu(p, b)
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val cx = ax + t * dx; val cy = ay + t * dy
            val d = hypot(cx, cy)
            if (d < bestD) {
                bestD = d
                val cosLat = cos(Math.toRadians(p.lat)).coerceAtLeast(1e-6)
                best = LatLng(p.lat + Math.toDegrees(cy / R), p.lng + Math.toDegrees(cx / (R * cosLat)))
            }
        }
        return best
    }
}
