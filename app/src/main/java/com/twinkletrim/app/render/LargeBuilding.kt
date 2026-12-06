package com.twinkletrim.app.render

import com.twinkletrim.app.data.BuildingKind
import com.twinkletrim.app.data.Geo
import com.twinkletrim.app.data.HouseProfile
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Apartments, offices, shops, civic and industrial buildings: the real footprint polygon extruded to
 * its storey count, with a flat roof and parapet. Decor anchors suit a big building: the parapet
 * roofline and front corners, the entrance, ground-floor windows, and a crown point for a star —
 * not hundreds of upper-floor windows.
 */
internal object LargeBuilding {
    private const val PARAPET = 1.4f
    /** Window grids / a centred entrance are style guesses, not data: off for real buildings. */
    private const val INVENTED_OPENINGS = false

    fun build(p: HouseProfile): House3D {
        val kind = p.kind
        val storyH = when (kind) { BuildingKind.OFFICE, BuildingKind.CIVIC -> 12.5f; BuildingKind.RETAIL, BuildingKind.INDUSTRIAL -> 15f; else -> 10f }
        val floors = p.stories.coerceIn(1, 80)
        val H = floors * storyH

        // ---- footprint in feet: x = viewer's right, z = toward the street (front at +z), centred
        var poly: List<Pair<Float, Float>> = if (p.footprint.size >= 3) {
            val c = Geo.centroid(p.footprint); val fd = p.facingDeg ?: 180.0
            val bv = Math.toRadians(fd); val bu = Math.toRadians(fd - 90.0)
            p.footprint.map { ll -> val (e, n) = Geo.enu(c, ll)
                Pair(((e * sin(bu) + n * cos(bu)) * Geo.M_TO_FT).toFloat(), ((e * sin(bv) + n * cos(bv)) * Geo.M_TO_FT).toFloat()) }
        } else {
            val w = p.frontWidthFt.toFloat().coerceAtLeast(30f) / 2; val d = p.depthFt.toFloat().coerceAtLeast(30f) / 2
            listOf(-w to d, w to d, w to -d, -w to -d)
        }
        poly = simplify(poly)
        val minX = poly.minOf { it.first }; val maxX = poly.maxOf { it.first }; val minZ = poly.minOf { it.second }; val maxZ = poly.maxOf { it.second }
        poly = poly.map { (x, z) -> (x - (minX + maxX) / 2) to (z - (minZ + maxZ) / 2) }
        // outward wall normals need clockwise order in (x, z) (see derivation in Face.normal / shoelace)
        val area2 = poly.indices.sumOf { i -> val a = poly[i]; val b = poly[(i + 1) % poly.size]; (a.first * b.second - b.first * a.second).toDouble() }
        if (area2 > 0) poly = poly.reversed()
        val W = maxX - minX; val D = maxZ - minZ

        val body = p.bodyColor; val trim = if (kind == BuildingKind.OFFICE) 0xFFDDE3EA.toInt() else 0xFFEDE6DA.toInt()
        val faces = ArrayList<Face>(); val eaves = ArrayList<Edge3>(); val rakes = ArrayList<Edge3>()
        val windows = ArrayList<Quad3>(); val doors = ArrayList<Quad3>(); val peaks = ArrayList<Anchor3>(); val wallSpots = ArrayList<Anchor3>()

        // the main entrance goes on the longest wall that faces the street
        val edges = poly.indices.map { i -> poly[i] to poly[(i + 1) % poly.size] }
        fun nrm(a: Pair<Float, Float>, b: Pair<Float, Float>): V3 { val ex = b.first - a.first; val ez = b.second - a.second; return V3(-ez, 0f, ex).norm() }
        fun len(a: Pair<Float, Float>, b: Pair<Float, Float>) = hypot(b.first - a.first, b.second - a.second)
        val entrance = edges.filter { (a, b) -> nrm(a, b).z > 0.6f }.maxByOrNull { (a, b) -> len(a, b) } ?: edges.maxBy { (a, b) -> nrm(a, b).z * len(a, b) }

        // window budget keeps towers drawable
        val totalLen = edges.sumOf { (a, b) -> len(a, b).toDouble() }.toFloat()
        val baseSp = if (kind == BuildingKind.OFFICE) 7f else 10f
        val sp = max(baseSp, totalLen * floors / 900f)

        for ((a, b) in edges) {
            val L = len(a, b); if (L < 0.5f) continue
            val n = nrm(a, b); val ex = (b.first - a.first) / L; val ez = (b.second - a.second) / L
            fun at(t: Float, y: Float, out: Float = 0.06f) = V3(a.first + ex * t + n.x * out, y, a.second + ez * t + n.z * out)
            val decals = ArrayList<Decal>()
            decals += Decal(DecalKind.FOUNDATION, listOf(at(0f, 0f), at(L, 0f), at(L, min(1.4f, H * 0.12f)), at(0f, min(1.4f, H * 0.12f))))
            val isEntrance = a == entrance.first && b == entrance.second
            val doorT = L / 2
            val cols = ((L - 3f) / sp).toInt()
            // No source reports where this building's windows or doors are, so none are drawn (nothing invented).
            if (INVENTED_OPENINGS && cols >= 1) {
                val ww = if (kind == BuildingKind.OFFICE) sp - 1.6f else min(4f, sp * .5f)
                for (f in 0 until floors) for (k in 0 until cols) {
                    val t = (L - cols * sp) / 2 + (k + .5f) * sp
                    if (isEntrance && f == 0 && abs(t - doorT) < 6f) continue
                    val ground = f == 0
                    val shop = ground && kind == BuildingKind.RETAIL
                    val y0 = f * storyH + if (shop) 1.2f else storyH * (if (kind == BuildingKind.OFFICE) .14f else .3f)
                    val y1 = f * storyH + if (shop) storyH * .72f else storyH * (if (kind == BuildingKind.OFFICE) .86f else .78f)
                    val q = listOf(at(t - ww / 2, y0), at(t + ww / 2, y0), at(t + ww / 2, y1), at(t - ww / 2, y1))
                    decals += Decal(DecalKind.WINDOW, q)
                    // decor: ground-floor street-facing windows only (a lit storefront/lobby line, not 400 window frames)
                    if (ground && n.z > 0.5f && windows.size < 24) windows += Quad3(q, n)
                }
            }
            if (isEntrance) {
                if (INVENTED_OPENINGS) { val dw = if (kind == BuildingKind.HOUSE) 3.2f else 7f
                val q = listOf(at(doorT - dw / 2, 0f), at(doorT + dw / 2, 0f), at(doorT + dw / 2, 8.5f), at(doorT - dw / 2, 8.5f))
                decals += Decal(DecalKind.DOOR, q); doors += Quad3(q, n) }
                peaks += Anchor3(at(doorT, H + PARAPET + 3.5f, .4f), n) // crown star over the entrance
                if (floors >= 2) for (t in listOf(L * .2f, L * .8f)) if (L > 30f) wallSpots += Anchor3(at(t, min(H - 4f, storyH * 1.5f), .2f), n)
            }
            faces += Face(listOf(V3(a.first, 0f, a.second), V3(b.first, 0f, b.second), V3(b.first, H, b.second), V3(a.first, H, a.second)),
                FaceKind.WALL, body, decals, siding = kind == BuildingKind.MULTI_FAMILY)
            // parapet band + roofline along its top
            faces += Face(listOf(V3(a.first, H, a.second), V3(b.first, H, b.second), V3(b.first, H + PARAPET, b.second), V3(a.first, H + PARAPET, a.second)), FaceKind.TRIM, trim)
            eaves += Edge3(listOf(at(0f, H + PARAPET, .12f), at(L, H + PARAPET, .12f)), n)
        }
        // vertical corner runs where a street-facing wall turns the corner (outlines the building's silhouette)
        for (i in edges.indices) {
            val (a0, b0) = edges[i]; val (a1, b1) = edges[(i + 1) % edges.size]
            val n0 = nrm(a0, b0); val n1 = nrm(a1, b1)
            val turn = n0.x * n1.z - n0.z * n1.x
            if ((n0.z > 0.5f || n1.z > 0.5f) && abs(n0.x * n1.x + n0.z * n1.z) < 0.5f && turn < 0f) { // convex corner
                val v = b0; val nn = (n0 + n1).norm()
                rakes += Edge3(listOf(V3(v.first + nn.x * .15f, 0.4f, v.second + nn.z * .15f), V3(v.first + nn.x * .15f, H + PARAPET, v.second + nn.z * .15f)), nn)
            }
        }
        // flat roof (clockwise order in x,z gives an upward normal)
        faces += Face(poly.map { (x, z) -> V3(x, H + .5f, z) }, FaceKind.ROOF, 0xFF4B5058.toInt())

        val height = H + PARAPET
        return House3D(faces, emptyList(), eaves, rakes, emptyList(), peaks, windows, doors, emptyList(), emptyList(), wallSpots,
            W, D, height, trim, false)
    }

    /** Drop near-duplicate and collinear vertices (OSM outlines often close on themselves and carry noise). */
    private fun simplify(src: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        var pts = src.toMutableList()
        if (pts.size > 3 && hypot(pts.first().first - pts.last().first, pts.first().second - pts.last().second) < 0.5f) pts.removeAt(pts.lastIndex)
        var changed = true
        while (changed && pts.size > 3) {
            changed = false
            for (i in pts.indices) {
                val a = pts[(i - 1 + pts.size) % pts.size]; val b = pts[i]; val c = pts[(i + 1) % pts.size]
                val abx = b.first - a.first; val abz = b.second - a.second; val bcx = c.first - b.first; val bcz = c.second - b.second
                val l1 = hypot(abx, abz); val l2 = hypot(bcx, bcz)
                val cross = abs(abx * bcz - abz * bcx) / max(1e-3f, l1 * l2)
                if (l1 < 1.5f || cross < 0.035f) { pts.removeAt(i); changed = true; break }
            }
        }
        return pts
    }
}
