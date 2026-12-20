package com.twinkletrim.app.render

import com.twinkletrim.app.data.Architecture
import com.twinkletrim.app.data.HouseProfile
import com.twinkletrim.app.data.RoofType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// ============================================================ vector math (feet; x right, y up, z toward street)

data class V3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: V3) = V3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: V3) = V3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = V3(x * s, y * s, z * s)
    infix fun dot(o: V3) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: V3) = V3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun len() = sqrt(this dot this)
    fun norm(): V3 { val l = len(); return if (l < 1e-6f) this else this * (1f / l) }
}

enum class FaceKind { WALL, ROOF, TRIM, GROUND, PORCH, CHIMNEY }
enum class DecalKind { WINDOW, DOOR, GARAGE, SHUTTER, TIMBER, FOUNDATION, TRIM_BOARD }

data class Decal(val kind: DecalKind, val quad: List<V3>)

data class Face(val pts: List<V3>, val kind: FaceKind, val color: Int, val decals: List<Decal> = emptyList(), val siding: Boolean = false) {
    // Newell's method: correct for any planar polygon, including concave building footprints.
    val normal: V3 by lazy {
        var x = 0f; var y = 0f; var z = 0f
        for (i in pts.indices) { val a = pts[i]; val b = pts[(i + 1) % pts.size]
            x += (a.y - b.y) * (a.z + b.z); y += (a.z - b.z) * (a.x + b.x); z += (a.x - b.x) * (a.y + b.y) }
        V3(x, y, z).norm()
    }
    val center: V3 by lazy { pts.reduce { a, b -> a + b } * (1f / pts.size) }
}

/** A decoratable 3D line with an outward normal (used to hide edges facing away from the camera). */
data class Edge3(val pts: List<V3>, val normal: V3)
data class Quad3(val pts: List<V3>, val normal: V3)
data class Anchor3(val p: V3, val normal: V3)
data class Shrub3(val c: V3, val r: Float, val h: Float)
/** A mapped tree: base on the ground, total height, crown diameter (feet). */
data class Tree3(val base: V3, val h: Float, val crown: Float, val conifer: Boolean)

class House3D(
    val faces: List<Face>,
    val columns: List<Pair<V3, V3>>,
    val eaves: List<Edge3>,
    val rakes: List<Edge3>,
    val porchBeams: List<Edge3>,
    val peaks: List<Anchor3>,
    val windows: List<Quad3>,
    val doors: List<Quad3>,
    val garages: List<Quad3>,
    val shrubs: List<Shrub3>,
    val wallSpots: List<Anchor3>,
    val widthFt: Float,
    val depthFt: Float,
    val heightFt: Float,
    val trimColor: Int,
    val showcase: Boolean = false,
    /** Mapped driveways (ground polylines, feet). */
    val driveways: List<List<V3>> = emptyList(),
    /** Mapped trees (OSM natural=tree). */
    val trees: List<Tree3> = emptyList(),
)

private enum class Roof { SIDE_GABLE, FRONT_GABLE, HIP, FLAT, SHED, A_FRAME }

/** u0/u1: fraction of width; zf/zb: front/back offset (ft) relative to the main front/back wall. */
private data class Mass(
    val u0: Float, val u1: Float, val stories: Float, val roof: Roof, val pitch: Float,
    val wing: Float = 0f, val open: Boolean = false, val garage: Boolean = false,
)

object House3DBuilder {
    private const val STORY = 9.5f
    private const val OH = 1.2f // roof overhang

    fun build(p: HouseProfile): House3D {
        if (p.kind != com.twinkletrim.app.data.BuildingKind.HOUSE) return LargeBuilding.build(p)
        // A real house shows only what a source reports; the illustrative demo house may show style-typical details.
        val real = !p.showcase
        val W = p.frontWidthFt.toFloat().coerceIn(18f, 140f)
        val D = p.depthFt.toFloat().coerceIn(16f, 90f)
        val st = p.stories.coerceIn(1, 3).toFloat()
        val pitch = p.roofPitch.toFloat().coerceIn(0.15f, 1.4f)
        val mainRoof = when (p.roofType) { RoofType.HIP -> Roof.HIP; RoofType.FLAT -> Roof.FLAT; else -> Roof.SIDE_GABLE }
        val g = p.hasGarage
        var porch: Pair<Float, Float>? = null
        var dormers = 0; var shutters = false; var timber = false
        val m = mutableListOf<Mass>()
        when (p.architecture) {
            Architecture.COLONIAL -> { m += Mass(0f, if (g) .72f else 1f, max(2f, st), mainRoof, pitch); if (g) m += Mass(.72f, 1f, 1f, Roof.SIDE_GABLE, pitch * .9f, garage = true); shutters = true }
            Architecture.CAPE_COD -> { m += Mass(0f, if (g) .74f else 1f, 1f, Roof.SIDE_GABLE, max(pitch, .95f)); dormers = 2; shutters = true; if (g) m += Mass(.74f, 1f, 1f, Roof.SIDE_GABLE, .6f, garage = true) }
            Architecture.CRAFTSMAN, Architecture.BUNGALOW -> { m += Mass(0f, if (g) .68f else 1f, min(st, 1.5f).coerceAtLeast(1f), Roof.SIDE_GABLE, min(pitch, .5f)); m += Mass(.06f, .54f, 1f, Roof.FRONT_GABLE, .45f, wing = 8f, open = true); if (g) m += Mass(.68f, 1f, 1f, Roof.FRONT_GABLE, .4f, garage = true) }
            Architecture.FARMHOUSE -> { m += Mass(0f, 1f, 2f, Roof.SIDE_GABLE, max(pitch, .75f)); m += Mass(.62f, .94f, 2f, Roof.FRONT_GABLE, max(pitch, .85f), wing = 4f); porch = 0f to .6f }
            Architecture.VICTORIAN -> { m += Mass(0f, 1f, 2f, Roof.HIP, .9f); m += Mass(.06f, .44f, 2.4f, Roof.FRONT_GABLE, 1.25f, wing = 4f); porch = .46f to 1f }
            Architecture.TUDOR -> { m += Mass(0f, 1f, 2f, Roof.SIDE_GABLE, 1.1f); m += Mass(.1f, .42f, 2f, Roof.FRONT_GABLE, 1.4f, wing = 3f); m += Mass(.55f, .74f, 1f, Roof.FRONT_GABLE, 1.3f, wing = 2.5f); timber = true }
            Architecture.MODERN -> { m += Mass(0f, .6f, max(2f, st), Roof.FLAT, 0f); m += Mass(.6f, 1f, 1f, Roof.FLAT, 0f, wing = 2f, garage = g) }
            Architecture.CONTEMPORARY -> { m += Mass(0f, .62f, max(2f, st), Roof.SHED, .25f); m += Mass(.62f, 1f, 1f, Roof.SHED, .2f, wing = 2f, garage = g) }
            Architecture.MEDITERRANEAN -> { m += Mass(0f, .66f, st, if (p.roofType == RoofType.FLAT) Roof.FLAT else Roof.HIP, .33f); m += Mass(.66f, 1f, 1f, if (p.roofType == RoofType.FLAT) Roof.FLAT else Roof.HIP, .33f, garage = g); porch = .2f to .48f }
            Architecture.SPLIT_LEVEL -> { m += Mass(0f, .5f, 2f, Roof.SIDE_GABLE, .45f); m += Mass(.5f, 1f, 1.3f, Roof.SIDE_GABLE, .45f, garage = g) }
            Architecture.TOWNHOUSE -> m += Mass(0f, 1f, max(2f, st) + .2f, Roof.FRONT_GABLE, .7f)
            Architecture.COTTAGE -> { m += Mass(0f, 1f, 1.2f, Roof.SIDE_GABLE, 1f); m += Mass(.33f, .63f, 1f, Roof.FRONT_GABLE, 1.2f, wing = 3f) }
            Architecture.A_FRAME -> m += Mass(0f, 1f, 1f, Roof.A_FRAME, 1.8f)
            Architecture.APARTMENT, Architecture.COMMERCIAL, Architecture.CIVIC -> m += Mass(0f, 1f, max(2f, st), Roof.FLAT, 0f)
            Architecture.RANCH -> { m += Mass(0f, 1f, st, mainRoof, min(pitch, .55f)); if (mainRoof == Roof.SIDE_GABLE) m += Mass(.62f, .96f, 1f, Roof.FRONT_GABLE, .5f, wing = 3f, garage = g) else if (g) { m[0] = m[0].copy(u1 = .7f); m += Mass(.7f, 1f, 1f, mainRoof, min(pitch, .5f), garage = true) } }
        }
        if (porch == null && p.hasPorch && m.none { it.open }) porch = .3f to .62f
        // A real house's measured wings are sized against its measured body, never against the style preset's
        // guessed masses (a guessed garage bay would make a wing one story; a guessed Modern style, flat-roofed).
        if (real) { m.clear(); m += Mass(0f, 1f, st, mainRoof, pitch) }

        val body = p.bodyColor; val trim = p.trimColor
        // Measured street-facing wings (from the real footprint) replace the style preset's guesses.
        if (p.frontWings.isNotEmpty() && (real || p.architecture !in setOf(Architecture.A_FRAME, Architecture.TOWNHOUSE))) {
            val flat = m.first().roof == Roof.FLAT || m.first().roof == Roof.SHED
            m.removeAll { it.wing > 0f && !it.open }
            for (fw in p.frontWings) {
                m.removeAll { it.open && it.u1 > fw.u0 && it.u0 < fw.u1 }
                val gIdx = m.indexOfFirst { it.garage && it.wing == 0f && minOf(it.u1, fw.u1) - maxOf(it.u0, fw.u0) > (fw.u1 - fw.u0) * .5f }
                if (gIdx >= 0) m[gIdx] = m[gIdx].copy(garage = false)
                val host = m.firstOrNull { it.wing == 0f && (it.u0 + it.u1) / 2 in 0f..1f && fw.u0 < it.u1 && fw.u1 > it.u0 } ?: m.first()
                val wst = if (gIdx >= 0) 1f else host.stories
                // A wing's ridge always sits below the main ridge, so the two roofs read as one house.
                val hostW = W * (host.u1 - host.u0)
                val hostRise = when (host.roof) {
                    Roof.FLAT -> 1.2f
                    Roof.FRONT_GABLE, Roof.A_FRAME -> host.pitch * hostW / 2
                    else -> host.pitch * D / 2
                }
                val hostTop = host.stories * STORY + hostRise
                val ww = W * (fw.u1 - fw.u0)
                val wp = pitch.coerceAtLeast(.25f).coerceAtMost(((hostTop - wst * STORY - 1f) * 2f / ww).coerceAtLeast(0f))
                val wroof = if (flat || wp < .22f) Roof.FLAT else Roof.FRONT_GABLE
                m += Mass(fw.u0, fw.u1, wst, wroof, if (wroof == Roof.FLAT) 0f else wp, wing = fw.depthFt.coerceIn(3f, 30f), garage = gIdx >= 0 && p.garageU == null)
            }
            porch = porch?.takeIf { pr -> p.frontWings.none { pr.second > it.u0 && pr.first < it.u1 } }
        }
        // A real house is the measured body + measured wings only. Style presets (porch gables, dormers, shutters,
        // timbering, guessed garage bays) are never applied; openings come from the photo or the map (below).
        if (real) {
            val keepWings = m.filter { it.wing > 0f && !it.open && p.frontWings.isNotEmpty() }.map { it.copy(garage = false) }
            m.clear()
            m += Mass(0f, 1f, st, mainRoof, pitch)
            m += keepWings
            dormers = 0; shutters = false; timber = false
            // a porch only where the photo saw its columns/beam
            porch = p.seen?.porch?.takeIf { p.hasPorch && it.second - it.first > .08f }
                ?.takeIf { pr -> m.none { it.wing > 0f && pr.second > it.u0 && pr.first < it.u1 } }
        }
        val roofCol = p.roofColor ?: when (p.architecture) {
            Architecture.MEDITERRANEAN -> 0xFFA04A2E.toInt(); Architecture.FARMHOUSE -> 0xFF3A3F44.toInt()
            else -> 0xFF5E6470.toInt()
        }
        val zf = D / 2f; val zb = -D / 2f
        fun X(u: Float) = -W / 2 + u * W

        val faces = ArrayList<Face>(); val eaves = ArrayList<Edge3>(); val rakes = ArrayList<Edge3>()
        val peaks = ArrayList<Anchor3>(); val windows = ArrayList<Quad3>(); val doors = ArrayList<Quad3>()
        val garages = ArrayList<Quad3>(); val cols = ArrayList<Pair<V3, V3>>(); val beams = ArrayList<Edge3>()
        val wallSpots = ArrayList<Anchor3>()
        val FRONT = V3(0f, 0f, 1f); val LEFT = V3(-1f, 0f, 0f); val RIGHT = V3(1f, 0f, 0f); val BACK = V3(0f, 0f, -1f)
        val wings = m.filter { it.wing > 0f }
        /** Highest point of a mass (eave + roof rise). */
        fun top(n: Mass): Float { val wn = W * (n.u1 - n.u0); val dn = if (n.wing > 0f) n.wing + 2f else D
            return n.stories * STORY + when (n.roof) { Roof.SIDE_GABLE, Roof.HIP -> n.pitch * dn / 2; Roof.FRONT_GABLE, Roof.A_FRAME -> n.pitch * wn / 2; Roof.FLAT -> 1.2f; Roof.SHED -> 1.2f + n.pitch * dn } }
        /** The main-body mass sharing [ms]'s left/right wall, if any (its gable end or eave there is hidden or partly hidden). */
        fun neighbor(ms: Mass, left: Boolean): Mass? = if (ms.wing > 0f) null else
            m.firstOrNull { it !== ms && it.wing == 0f && abs((if (left) it.u1 else it.u0) - (if (left) ms.u0 else ms.u1)) < 1e-3f }
        /** Keep only the parts of a polyline above height [y] (where a lower neighbour's roof would hide it). */
        fun clipAbove(pts: List<V3>, y: Float): List<List<V3>> {
            val runs = ArrayList<List<V3>>(); var cur = ArrayList<V3>()
            for ((i, q) in pts.withIndex()) {
                if (i > 0) { val a = pts[i - 1]
                    if ((a.y >= y) != (q.y >= y)) { val t = (y - a.y) / (q.y - a.y); val cp = a + (q - a) * t
                        cur += cp; if (q.y < y) { if (cur.size >= 2) runs += cur; cur = ArrayList() } } }
                if (q.y >= y) cur += q
            }
            if (cur.size >= 2) runs += cur
            return runs
        }
        fun addRake(pts: List<V3>, nrm: V3, nb: Mass?) {
            if (nb == null) { rakes += Edge3(pts, nrm); return }
            clipAbove(pts, top(nb) + .3f).forEach { rakes += Edge3(it, nrm) }
        }

        // ---------------- verified openings (real house): photo-seen windows/doors/garage doors, else mapped door/garage
        val Hm = m.first().stories * STORY
        class Op(val kind: DecalKind, val x0: Float, val x1: Float, val y0: Float, val y1: Float)
        val wallOps = java.util.IdentityHashMap<Mass, MutableList<Op>>(); val gableOps = java.util.IdentityHashMap<Mass, MutableList<Op>>()
        if (real) {
            val seen = p.seen
            val ops = ArrayList<Op>()
            fun sb(k: DecalKind, b: com.twinkletrim.app.data.SeenBox, minH: Float = 0f) =
                Op(k, X(b.u0), X(b.u1), if (k == DecalKind.WINDOW) b.v0 * Hm else 0f, max(b.v1 * Hm, minH))
            seen?.windows?.forEach { ops += sb(DecalKind.WINDOW, it) }
            val seenGarages = seen?.garageDoors.orEmpty()
            if (seenGarages.isNotEmpty()) seenGarages.forEach { ops += sb(DecalKind.GARAGE, it, 6.5f) }
            else p.garageU?.let { u -> val gw = min(if (W > 40f) 16f else 9f, W * .4f); ops += Op(DecalKind.GARAGE, X(u) - gw / 2, X(u) + gw / 2, 0f, 7.5f) }
            val mappedDoor = p.doorU?.let { u -> Op(DecalKind.DOOR, X(u) - 1.6f, X(u) + 1.6f, 0f, 7f) }
            (mappedDoor ?: seen?.doors?.firstOrNull()?.let { sb(DecalKind.DOOR, it, 6.5f) })?.let { d ->
                if (ops.none { it.kind == DecalKind.GARAGE && d.x1 > it.x0 && d.x0 < it.x1 }) ops += d }
            fun rise(n: Mass) = if (n.roof == Roof.FRONT_GABLE) n.pitch * W * (n.u1 - n.u0) / 2 else 0f
            for (o in ops) {
                val xc = (o.x0 + o.x1) / 2
                val within = { n: Mass -> !n.open && xc in X(n.u0)..X(n.u1) }
                val top = { n: Mass -> n.stories * STORY + rise(n) * .75f }
                // the frontmost wall that reaches the opening's height
                val host = m.filter { it.wing > 0f && within(it) && o.y1 <= top(it) + .5f }.maxByOrNull { it.wing }
                    ?: m.firstOrNull { it.wing == 0f && within(it) } ?: continue
                if (o.y1 > top(host) + .5f) continue // above this wall's roofline: not placeable on the model
                val y1 = min(o.y1, top(host)); val y0 = min(o.y0, y1 - 1f).coerceAtLeast(0f)
                val clipped = Op(o.kind, o.x0.coerceAtLeast(X(host.u0) + .2f), o.x1.coerceAtMost(X(host.u1) - .2f), y0, y1)
                if (clipped.x1 - clipped.x0 < .8f) continue
                val H = host.stories * STORY
                (if (clipped.y0 >= H - .3f && host.roof == Roof.FRONT_GABLE) gableOps else wallOps).getOrPut(host) { ArrayList() } += clipped
            }
        }

        for (ms in m) {
            val x0 = X(ms.u0); val x1 = X(ms.u1); val w = x1 - x0
            val nL = neighbor(ms, true); val nR = neighbor(ms, false)
            val ohL = if (nL != null) 0f else OH; val ohR = if (nR != null) 0f else OH
            val f = if (ms.wing > 0f) zf + ms.wing else zf
            val b = if (ms.wing > 0f) zf - 2f else zb
            val d = f - b
            val H = ms.stories * STORY
            val frontDecals = ArrayList<Decal>()
            // Real-life construction: masonry foundation stem wall + corner/frieze trim boards (drawn behind doors/garages).
            if (!ms.open && ms.roof != Roof.A_FRAME) {
                frontDecals += Decal(DecalKind.FOUNDATION, quad(x0, 0f, x1, min(1.25f, H * 0.2f), f))
                if (w > 4f) {
                    if (nL == null) frontDecals += Decal(DecalKind.TRIM_BOARD, quad(x0, 0f, x0 + 0.45f, H, f))
                    if (nR == null) frontDecals += Decal(DecalKind.TRIM_BOARD, quad(x1 - 0.45f, 0f, x1, H, f))
                    if (ms.roof == Roof.SIDE_GABLE || ms.roof == Roof.HIP) frontDecals += Decal(DecalKind.TRIM_BOARD, quad(x0, H - 0.55f, x1, H, f))
                }
            }

            // ---------------- walls + openings on the front face
            if (!ms.open && ms.roof != Roof.A_FRAME) {
                if (ms.garage) {
                    val gw = if (w > 20f) 16f else min(9f, w * .8f); val cx = (x0 + x1) / 2
                    val q = quad(cx - gw / 2, 0f, cx + gw / 2, 7f, f)
                    garages += Quad3(q, FRONT); frontDecals += Decal(DecalKind.GARAGE, q)
                } else if (real) {
                    for (o in wallOps[ms].orEmpty()) {
                        val q = quad(o.x0, o.y0, o.x1, min(o.y1, H - .2f), f)
                        frontDecals += Decal(o.kind, q)
                        when (o.kind) { DecalKind.WINDOW -> windows += Quad3(q, FRONT); DecalKind.DOOR -> doors += Quad3(q, FRONT); else -> garages += Quad3(q, FRONT) }
                    }
                } else {
                    // mapped garage door (where the driveway meets the façade) and mapped front door (OSM entrance)
                    fun onThis(x: Float) = x in x0..x1 && (ms.wing > 0f || wings.none { wg -> x in X(wg.u0)..X(wg.u1) })
                    val gw = min(if (W > 40f) 16f else 9f, (w - 1f).coerceAtLeast(4f))
                    val gx = if (w > gw + 0.6f) p.garageU?.let { X(it) }?.takeIf(::onThis)?.coerceIn(x0 + gw / 2 + .3f, x1 - gw / 2 - .3f) else null
                    val dx = p.doorU?.let { X(it) }?.takeIf { onThis(it) && (gx == null || abs(it - gx) > gw / 2 + 2f) }
                    if (gx != null) {
                        val q = quad(gx - gw / 2, 0f, gx + gw / 2, 7.5f, f)
                        garages += Quad3(q, FRONT); frontDecals += Decal(DecalKind.GARAGE, q)
                    }
                    if (dx != null && doors.isEmpty()) {
                        val q = quad(dx - 1.6f, 0f, dx + 1.6f, 7f, f); doors += Quad3(q, FRONT); frontDecals += Decal(DecalKind.DOOR, q)
                    }
                    val floors = max(1, ms.stories.toInt())
                    for (s in 0 until floors) {
                        val y0 = s * STORY
                        val n = ((w / 11f).toInt()).coerceIn(1, 6)
                        for (i in 0 until n) {
                            val cx = x0 + w * (i + .5f) / n
                            if (ms.wing == 0f && wings.any { wg -> cx > X(wg.u0) - 1.5f && cx < X(wg.u1) + 1.5f && (s == 0 || wg.stories >= s + 1) }) continue
                            if (s == 0 && gx != null && abs(cx - gx) < gw / 2 + 2f) continue
                            if (s == 0 && dx != null && abs(cx - dx) < 3.5f) continue
                            val isDoor = s == 0 && doors.isEmpty() && p.doorU == null && ms.wing == 0f && (i == n / 2 || p.architecture == Architecture.TOWNHOUSE && i == 0)
                            if (isDoor) {
                                val q = quad(cx - 1.6f, 0f, cx + 1.6f, 7f, f); doors += Quad3(q, FRONT); frontDecals += Decal(DecalKind.DOOR, q)
                                continue
                            }
                            val ww = if (p.architecture == Architecture.MODERN || p.architecture == Architecture.CONTEMPORARY) 5.5f else 3f
                            val q = quad(cx - ww / 2, y0 + 3f, cx + ww / 2, y0 + 7.6f, f)
                            windows += Quad3(q, FRONT); frontDecals += Decal(DecalKind.WINDOW, q)
                            if (shutters) {
                                frontDecals += Decal(DecalKind.SHUTTER, quad(cx - ww / 2 - 1.2f, y0 + 3f, cx - ww / 2 - .15f, y0 + 7.6f, f))
                                frontDecals += Decal(DecalKind.SHUTTER, quad(cx + ww / 2 + .15f, y0 + 3f, cx + ww / 2 + 1.2f, y0 + 7.6f, f))
                            }
                        }
                    }
                    if (timber && ms.stories >= 2f) for (k in 0..4) {
                        val x = x0 + w * k / 4f
                        frontDecals += Decal(DecalKind.TIMBER, quad(x - .35f, STORY + .3f, x + .35f, H - .2f, f))
                    }
                }
                faces += Face(quad(x0, 0f, x1, H, f), FaceKind.WALL, body, frontDecals, siding = true)
                // side + back walls
                val sideWin = if (!real && ms.wing == 0f && !ms.garage && d > 18f) listOf(b + d * .62f) else emptyList()
                val leftDecals = buildList {
                    add(Decal(DecalKind.FOUNDATION, sideQuad(x0, b, 0f, f, min(1.25f, H * 0.2f))))
                    if (d > 4f) {
                        add(Decal(DecalKind.TRIM_BOARD, sideQuad(x0, b, 0f, b + 0.45f, H)))
                        add(Decal(DecalKind.TRIM_BOARD, sideQuad(x0, f - 0.45f, 0f, f, H)))
                    }
                    sideWin.forEach { z -> add(Decal(DecalKind.WINDOW, sideQuad(x0, z - 1.5f, 3f, z + 1.5f, 7.6f))) }
                }
                val rightDecals = buildList {
                    add(Decal(DecalKind.FOUNDATION, sideQuad(x1, f, 0f, b, min(1.25f, H * 0.2f))))
                    if (d > 4f) {
                        add(Decal(DecalKind.TRIM_BOARD, sideQuad(x1, f, 0f, f - 0.45f, H)))
                        add(Decal(DecalKind.TRIM_BOARD, sideQuad(x1, b + 0.45f, 0f, b, H)))
                    }
                    sideWin.forEach { z -> add(Decal(DecalKind.WINDOW, sideQuad(x1, z + 1.5f, 3f, z - 1.5f, 7.6f))) }
                }
                leftDecals.filter { it.kind == DecalKind.WINDOW }.forEach { windows += Quad3(it.quad, LEFT) }
                rightDecals.filter { it.kind == DecalKind.WINDOW }.forEach { windows += Quad3(it.quad, RIGHT) }
                val backDecals = listOf(Decal(DecalKind.FOUNDATION, listOf(V3(x1, 0f, b - .02f), V3(x0, 0f, b - .02f), V3(x0, min(1.25f, H * 0.2f), b - .02f), V3(x1, min(1.25f, H * 0.2f), b - .02f))))
                faces += Face(listOf(V3(x0, 0f, b), V3(x0, 0f, f), V3(x0, H, f), V3(x0, H, b)), FaceKind.WALL, body, leftDecals, siding = true)
                faces += Face(listOf(V3(x1, 0f, f), V3(x1, 0f, b), V3(x1, H, b), V3(x1, H, f)), FaceKind.WALL, body, rightDecals, siding = true)
                faces += Face(listOf(V3(x1, 0f, b), V3(x0, 0f, b), V3(x0, H, b), V3(x1, H, b)), FaceKind.WALL, body, backDecals, siding = true)
            }
            if (ms.open) {
                // open gable porch: floor slab + columns at the front
                faces += Face(listOf(V3(x0, .9f, f), V3(x1, .9f, f), V3(x1, .9f, zf), V3(x0, .9f, zf)), FaceKind.PORCH, 0xFF8A7B6A.toInt())
                faces += Face(listOf(V3(x0, 0f, f), V3(x1, 0f, f), V3(x1, .9f, f), V3(x0, .9f, f)), FaceKind.PORCH, 0xFF6E6257.toInt())
                val n = max(2, (w / 9f).toInt() + 1)
                for (i in 0 until n) { val x = x0 + .6f + (w - 1.2f) * i / (n - 1); cols += V3(x, .9f, f - .6f) to V3(x, H - .3f, f - .6f) }
                beams += Edge3(listOf(V3(x0, H - .2f, f - .3f), V3(x1, H - .2f, f - .3f)), FRONT)
            }

            // ---------------- roof
            when (ms.roof) {
                Roof.SIDE_GABLE -> {
                    val rise = ms.pitch * d / 2; val zc = (f + b) / 2; val R = H + rise
                    val a = V3(x0 - ohL, H - .25f, f + OH); val bb = V3(x1 + ohR, H - .25f, f + OH)
                    val c = V3(x1 + ohR, R, zc); val dd = V3(x0 - ohL, R, zc)
                    faces += Face(listOf(a, bb, c, dd), FaceKind.ROOF, roofCol)
                    faces += Face(listOf(V3(x1 + ohR, H - .25f, b - OH), V3(x0 - ohL, H - .25f, b - OH), dd, c), FaceKind.ROOF, roofCol)
                    // gable-end walls: skip an end fully buried in a taller neighbour
                    if (nL == null || nL.stories * STORY < R) faces += Face(listOf(V3(x0, H, b), V3(x0, H, f), V3(x0, R - .3f, zc)), FaceKind.WALL, body, siding = true)
                    if (nR == null || nR.stories * STORY < R) faces += Face(listOf(V3(x1, H, f), V3(x1, H, b), V3(x1, R - .3f, zc)), FaceKind.WALL, body, siding = true)
                    eaves += Edge3(listOf(a, bb), FRONT)
                    addRake(listOf(a, dd, V3(x0 - ohL, H - .25f, b - OH)), LEFT, nL)
                    addRake(listOf(bb, c, V3(x1 + ohR, H - .25f, b - OH)), RIGHT, nR)
                    if (ms.u0 == 0f && wings.none { it.roof == Roof.FRONT_GABLE }) peaks += Anchor3(V3((x0 + x1) / 2, R - rise * .45f, zc + d * .25f), FRONT)
                    if (dormers > 0 && ms.u0 == 0f) repeat(dormers) { k ->
                        val cx = x0 + w * (if (k == 0) .28f else .72f); val dw = 5f
                        val zFace = f - d * .2f; val yb = H + rise * .25f; val yt = yb + 4.5f
                        val wq = quad(cx - 1.3f, yb + .6f, cx + 1.3f, yt - .4f, zFace)
                        windows += Quad3(wq, FRONT)
                        faces += Face(quad(cx - dw / 2, yb, cx + dw / 2, yt, zFace), FaceKind.WALL, body, listOf(Decal(DecalKind.WINDOW, wq)))
                        val ap = V3(cx, yt + 2.3f, zFace + .5f)
                        faces += Face(listOf(V3(cx - dw / 2 - .5f, yt - .2f, zFace + .6f), V3(cx + dw / 2 + .5f, yt - .2f, zFace + .6f), ap), FaceKind.ROOF, roofCol)
                        rakes += Edge3(listOf(V3(cx - dw / 2 - .5f, yt - .2f, zFace + .6f), ap, V3(cx + dw / 2 + .5f, yt - .2f, zFace + .6f)), FRONT)
                        peaks += Anchor3(V3(cx, yt + .9f, zFace + .7f), FRONT)
                    }
                }
                Roof.FRONT_GABLE -> {
                    val rise = ms.pitch * w / 2; val xc = (x0 + x1) / 2; val R = H + rise
                    val ap = V3(xc, R, f + OH); val apB = V3(xc, R, b - OH)
                    faces += Face(listOf(V3(x0 - ohL, H - .25f, b - OH), V3(x0 - ohL, H - .25f, f + OH), ap, apB), FaceKind.ROOF, roofCol)
                    faces += Face(listOf(V3(x1 + ohR, H - .25f, f + OH), V3(x1 + ohR, H - .25f, b - OH), apB, ap), FaceKind.ROOF, roofCol)
                    val gd = ArrayList<Decal>()
                    if (!real && rise > 5f) { val q = quad(xc - 1.2f, H + rise * .2f, xc + 1.2f, H + rise * .55f, f); gd += Decal(DecalKind.WINDOW, q); windows += Quad3(q, FRONT) }
                    for (o in gableOps[ms].orEmpty()) {
                        // keep the window inside the gable triangle
                        val yTop = min(o.y1, R - 1f); val half = (R - yTop) / rise * (w / 2)
                        val a0 = max(o.x0, xc - half + .3f); val a1 = min(o.x1, xc + half - .3f)
                        if (a1 - a0 > .8f && yTop - o.y0 > .8f) { val q = quad(a0, o.y0, a1, yTop, f); gd += Decal(DecalKind.WINDOW, q); windows += Quad3(q, FRONT) }
                    }
                    if (!ms.open) faces += Face(listOf(V3(x0, H, f), V3(x1, H, f), V3(xc, R - .3f, f)), FaceKind.WALL, body, gd, siding = true)
                    else faces += Face(listOf(V3(x0 - .3f, H - .3f, f), V3(x1 + .3f, H - .3f, f), V3(xc, R - .3f, f)), FaceKind.WALL, trim, gd)
                    rakes += Edge3(listOf(V3(x0 - OH, H - .25f, f + OH), ap, V3(x1 + OH, H - .25f, f + OH)), FRONT)
                    // side eaves: a wing's run stops where it meets the main wall; a side buried in a taller neighbour gets none
                    val zBack = if (ms.wing > 0f) zf + .2f else b - OH
                    if (nL == null || nL.stories * STORY < H) eaves += Edge3(listOf(V3(x0 - ohL, H - .25f, f + OH), V3(x0 - ohL, H - .25f, zBack)), LEFT)
                    if (nR == null || nR.stories * STORY < H) eaves += Edge3(listOf(V3(x1 + ohR, H - .25f, zBack), V3(x1 + ohR, H - .25f, f + OH)), RIGHT)
                    peaks += Anchor3(V3(xc, R - rise * .3f, f + .4f), FRONT)
                    if (!ms.open && rise > 5f) wallSpots += Anchor3(V3(xc, H + rise * .72f, f + .2f), FRONT)
                }
                Roof.HIP -> {
                    val rise = ms.pitch * d / 2; val R = H + rise
                    val inset = min(d / 2, w / 2 - .5f)
                    val a = V3(x0 - ohL, H - .25f, f + OH); val bb = V3(x1 + ohR, H - .25f, f + OH)
                    val c = V3(x1 + ohR, H - .25f, b - OH); val e = V3(x0 - ohL, H - .25f, b - OH)
                    val zc = (f + b) / 2; val r0 = V3(x0 + inset, R, zc); val r1 = V3(x1 - inset, R, zc)
                    faces += Face(listOf(a, bb, r1, r0), FaceKind.ROOF, roofCol)
                    faces += Face(listOf(c, e, r0, r1), FaceKind.ROOF, roofCol)
                    faces += Face(listOf(e, a, r0), FaceKind.ROOF, roofCol)
                    faces += Face(listOf(bb, c, r1), FaceKind.ROOF, roofCol)
                    eaves += Edge3(listOf(a, bb), FRONT)
                    if (nL == null || nL.stories * STORY < H) eaves += Edge3(listOf(e, a), LEFT)
                    if (nR == null || nR.stories * STORY < H) eaves += Edge3(listOf(bb, c), RIGHT)
                    addRake(listOf(a, r0), LEFT, nL); addRake(listOf(bb, r1), RIGHT, nR)
                    if (ms.u0 == 0f && wings.isEmpty()) peaks += Anchor3(V3((x0 + x1) / 2, H + rise * .5f, f - d * .2f), FRONT)
                }
                Roof.FLAT, Roof.SHED -> {
                    val hiB = if (ms.roof == Roof.SHED) ms.pitch * d else 0f
                    val Hf = H + 1.2f; val Hb = H + 1.2f + hiB
                    faces += Face(listOf(V3(x0 - .3f, Hf, f + .3f), V3(x1 + .3f, Hf, f + .3f), V3(x1 + .3f, Hb, b - .3f), V3(x0 - .3f, Hb, b - .3f)), FaceKind.ROOF, if (ms.roof == Roof.FLAT) 0xFF5A5A5A.toInt() else roofCol)
                    faces += Face(quad(x0 - .3f, H, x1 + .3f, Hf, f + .3f), FaceKind.TRIM, trim)
                    faces += Face(listOf(V3(x0 - .3f, H, b - .3f), V3(x0 - .3f, H, f + .3f), V3(x0 - .3f, Hf, f + .3f), V3(x0 - .3f, Hb, b - .3f)), FaceKind.TRIM, trim)
                    faces += Face(listOf(V3(x1 + .3f, H, f + .3f), V3(x1 + .3f, H, b - .3f), V3(x1 + .3f, Hb, b - .3f), V3(x1 + .3f, Hf, f + .3f)), FaceKind.TRIM, trim)
                    eaves += Edge3(listOf(V3(x0 - .3f, Hf, f + .35f), V3(x1 + .3f, Hf, f + .35f)), FRONT)
                    if (ms.roof == Roof.SHED) {
                        rakes += Edge3(listOf(V3(x0 - .3f, Hf, f + .3f), V3(x0 - .3f, Hb, b - .3f)), LEFT)
                        rakes += Edge3(listOf(V3(x1 + .3f, Hf, f + .3f), V3(x1 + .3f, Hb, b - .3f)), RIGHT)
                    }
                    wallSpots += Anchor3(V3(x0 + w * .5f, H * .62f, f + .2f), FRONT)
                }
                Roof.A_FRAME -> {
                    val R = ms.pitch * w / 2
                    val ap = V3(0f, R, f + OH); val apB = V3(0f, R, b - OH)
                    faces += Face(listOf(V3(x0 - OH, 0f, b - OH), V3(x0 - OH, 0f, f + OH), ap, apB), FaceKind.ROOF, roofCol)
                    faces += Face(listOf(V3(x1 + OH, 0f, f + OH), V3(x1 + OH, 0f, b - OH), apB, ap), FaceKind.ROOF, roofCol)
                    val dq = quad(-1.6f, 0f, 1.6f, 7f, f); doors += Quad3(dq, FRONT)
                    val wq1 = quad(-w * .3f, 2.5f, -3f, 8f, f); val wq2 = quad(3f, 2.5f, w * .3f, 8f, f)
                    val wq3 = listOf(V3(-w * .22f, 10f, f), V3(w * .22f, 10f, f), V3(0f, R * .8f, f))
                    windows += Quad3(wq1, FRONT); windows += Quad3(wq2, FRONT)
                    windows += Quad3(listOf(wq3[0], wq3[1], wq3[2], wq3[2]), FRONT)
                    faces += Face(listOf(V3(x0, 0f, f), V3(x1, 0f, f), V3(0f, R - .5f, f)), FaceKind.WALL, body,
                        listOf(Decal(DecalKind.DOOR, dq), Decal(DecalKind.WINDOW, wq1), Decal(DecalKind.WINDOW, wq2), Decal(DecalKind.WINDOW, listOf(wq3[0], wq3[1], wq3[2], wq3[2]))), siding = true)
                    rakes += Edge3(listOf(V3(x0 - OH, .3f, f + OH), ap, V3(x1 + OH, .3f, f + OH)), FRONT)
                    peaks += Anchor3(V3(0f, R * .86f, f + .4f), FRONT)
                }
            }
        }
        // ---------------- door fallback (e.g. all-wing fronts)
        if (doors.isEmpty() && !real) {
            // keep clear of a garage door
            val gq = garages.firstOrNull { it.pts[0].z > zf - .5f }
            val x = gq?.let { val c = (it.pts[0].x + it.pts[1].x) / 2; val half = abs(it.pts[1].x - it.pts[0].x) / 2
                if (abs(c) < half + 3f) (if (c > 0) c - half - 5f else c + half + 5f) else 0f }?.coerceIn(-W / 2 + 3f, W / 2 - 3f) ?: 0f
            val q = quad(x - 1.6f, 0f, x + 1.6f, 7f, zf + .02f); doors += Quad3(q, FRONT)
            faces += Face(quad(x - 2.2f, 0f, x + 2.2f, 7.6f, zf + .01f), FaceKind.TRIM, trim, listOf(Decal(DecalKind.DOOR, q)))
        }
        // ---------------- mapped outbuildings (detached garages, carports, sheds): real outlines, door toward their driveway
        for (ob in p.outbuildings) {
            var poly = ob.outline
            if (poly.size < 3) continue
            val a2 = poly.indices.sumOf { i -> val a = poly[i]; val b = poly[(i + 1) % poly.size]; (a.first * b.second - b.first * a.second).toDouble() }
            if (a2 > 0) poly = poly.reversed()
            val oh = 9f
            for (i in poly.indices) {
                val a = poly[i]; val b = poly[(i + 1) % poly.size]
                val ex = b.first - a.first; val ez = b.second - a.second; val l = kotlin.math.hypot(ex, ez); if (l < .5f) continue
                val n = V3(-ez / l, 0f, ex / l)
                val decals = ArrayList<Decal>()
                // garage door on the wall nearest the driveway end (or the street-facing one)
                val mid = (a.first + b.first) / 2 to (a.second + b.second) / 2
                val faceDoor = ob.garage && l > 8f && (ob.doorToward?.let { t -> poly.indices.minBy { k -> val pa = poly[k]; val pb = poly[(k + 1) % poly.size]
                    kotlin.math.hypot((pa.first + pb.first) / 2 - t.first, (pa.second + pb.second) / 2 - t.second) } == i } ?: (n.z > .7f))
                if (faceDoor) {
                    val dw = min(16f, l - 2f) / 2; val ux = ex / l; val uz = ez / l
                    val q = listOf(V3(mid.first - ux * dw + n.x * .05f, 0f, mid.second - uz * dw + n.z * .05f), V3(mid.first + ux * dw + n.x * .05f, 0f, mid.second + uz * dw + n.z * .05f),
                        V3(mid.first + ux * dw + n.x * .05f, 7f, mid.second + uz * dw + n.z * .05f), V3(mid.first - ux * dw + n.x * .05f, 7f, mid.second - uz * dw + n.z * .05f))
                    decals += Decal(DecalKind.GARAGE, q); garages += Quad3(q, n)
                }
                faces += Face(listOf(V3(a.first, 0f, a.second), V3(b.first, 0f, b.second), V3(b.first, oh, b.second), V3(a.first, oh, a.second)), FaceKind.WALL, body, decals, siding = true)
                eaves += Edge3(listOf(V3(a.first + n.x * .3f, oh + .2f, a.second + n.z * .3f), V3(b.first + n.x * .3f, oh + .2f, b.second + n.z * .3f)), n)
            }
            faces += Face(poly.map { (x, z) -> V3(x, oh + .3f, z) }, FaceKind.ROOF, roofCol)
        }
        // ---------------- attached porch with shed roof
        porch?.let { (u0, u1) ->
            val x0 = X(u0) + .2f; val x1 = X(u1) - .2f; val depth = 7f; val beamH = 8.8f
            val zo = zf + depth
            faces += Face(listOf(V3(x0, .9f, zo), V3(x1, .9f, zo), V3(x1, .9f, zf), V3(x0, .9f, zf)), FaceKind.PORCH, 0xFF8A7B6A.toInt())
            faces += Face(quad(x0, 0f, x1, .9f, zo), FaceKind.PORCH, 0xFF6E6257.toInt())
            val a = V3(x0 - .6f, beamH, zo + .6f); val b = V3(x1 + .6f, beamH, zo + .6f)
            faces += Face(listOf(a, b, V3(x1 + .6f, beamH + 2.2f, zf), V3(x0 - .6f, beamH + 2.2f, zf)), FaceKind.ROOF, roofCol)
            faces += Face(quad(x0 - .6f, beamH - .7f, x1 + .6f, beamH, zo + .6f), FaceKind.TRIM, trim)
            eaves += Edge3(listOf(a, b), FRONT)
            beams += Edge3(listOf(V3(x0, beamH - .8f, zo + .3f), V3(x1, beamH - .8f, zo + .3f)), FRONT)
            val n = ((x1 - x0) / 8f).toInt().coerceIn(2, 7)
            for (i in 0 until n) { val x = x0 + .4f + (x1 - x0 - .8f) * i / (n - 1); cols += V3(x, .9f, zo - .3f) to V3(x, beamH - .7f, zo - .3f) }
        }
        // ---------------- chimney
        val main = m.first()
        if (p.showcase && main.roof == Roof.SIDE_GABLE && p.architecture in setOf(Architecture.COLONIAL, Architecture.CAPE_COD, Architecture.TUDOR, Architecture.CRAFTSMAN, Architecture.COTTAGE, Architecture.RANCH, Architecture.FARMHOUSE)) {
            val H = main.stories * STORY; val rise = main.pitch * D / 2
            val cx = X(main.u0) + 3.5f; val top = H + rise + 3f
            val col = 0xFF8B4A3C.toInt()
            faces += Face(quad(cx - 1.5f, H, cx + 1.5f, top, -1.5f), FaceKind.CHIMNEY, col)
            faces += Face(listOf(V3(cx - 1.5f, H, -4.5f), V3(cx - 1.5f, H, -1.5f), V3(cx - 1.5f, top, -1.5f), V3(cx - 1.5f, top, -4.5f)), FaceKind.CHIMNEY, col)
            faces += Face(listOf(V3(cx - 1.5f, top, -1.5f), V3(cx + 1.5f, top, -1.5f), V3(cx + 1.5f, top, -4.5f), V3(cx - 1.5f, top, -4.5f)), FaceKind.CHIMNEY, 0xFF3A2A25.toInt())
        }
        // ---------------- shrubs along the front, avoiding the door, garage, and porch steps
        val frontZ = { x: Float -> zf + (porch?.let { pr -> if (x > X(pr.first) && x < X(pr.second)) 7f else 0f } ?: 0f) + (wings.firstOrNull { x > X(it.u0) && x < X(it.u1) }?.wing ?: 0f) + 2.3f }
        val shrubs = ArrayList<Shrub3>()
        if (p.showcase) {
            // the illustrative demo house is landscaped
            val door = doors.firstOrNull(); val dcx = door?.let { (it.pts[0].x + it.pts[1].x) / 2 }
            val blocked = garages.map { (it.pts[0].x - 2f)..(it.pts[1].x + 2f) } + listOfNotNull(dcx?.let { (it - 3.5f)..(it + 3.5f) })
            var x = -W / 2 + 2.5f
            while (x < W / 2 - 2f) {
                if (blocked.none { x in it }) { shrubs += Shrub3(V3(x, 1.4f, frontZ(x)), 2.4f, 3f); x += 7.5f } else x += 1f
            }
            if (shrubs.size > 6) { val keep = shrubs.filterIndexed { i, _ -> i % ((shrubs.size + 5) / 6) == 0 }; shrubs.clear(); shrubs += keep }
        } else p.seen?.shrubs?.forEach { s ->
            // only bushes the photo actually showed, where it showed them
            val x = X(s.u); val r = (s.ru * W).coerceIn(1f, 8f); val h = (s.hv * Hm).coerceIn(1.5f, 8f)
            shrubs += Shrub3(V3(x, h * .45f, frontZ(x) - 2.3f + r * .8f), r, h)
        }
        // ---------------- wall spots on blank main façade areas (upper story corners)
        if (main.stories >= 2f && main.roof != Roof.A_FRAME) {
            listOf(X(main.u0) + 2.5f, X(main.u1) - 2.5f).forEach { sx ->
                if (windows.none { q -> sx > q.pts[0].x - 2f && sx < q.pts[1].x + 2f && q.normal.z > .5f }) wallSpots += Anchor3(V3(sx, STORY * 1.55f, zf + .2f), FRONT)
            }
        }
        val height = faces.maxOf { f -> f.pts.maxOf { it.y } }
        return House3D(faces, cols, eaves, rakes, beams, peaks.sortedByDescending { it.p.y }, windows, doors, garages,
            shrubs, wallSpots, W, D, height, trim, p.showcase,
            driveways = p.driveways.map { d -> d.map { (x, z) -> V3(x, 0f, z) } },
            trees = p.trees.map { Tree3(V3(it.x, 0f, it.z), it.heightFt, it.crownFt, it.conifer) })
    }

    /** Front-facing quad at depth z (counter-clockwise when seen from +z). */
    private fun quad(x0: Float, y0: Float, x1: Float, y1: Float, z: Float) =
        listOf(V3(x0, y0, z + .02f), V3(x1, y0, z + .02f), V3(x1, y1, z + .02f), V3(x0, y1, z + .02f))

    /** Side-wall quad at x (z0→z1 orders the winding). */
    private fun sideQuad(x: Float, z0: Float, y0: Float, z1: Float, y1: Float): List<V3> {
        val off = if (z1 > z0) -.02f else .02f
        return listOf(V3(x + off, y0, z0), V3(x + off, y0, z1), V3(x + off, y1, z1), V3(x + off, y1, z0))
    }

    @Suppress("unused") private fun abs0(f: Float) = abs(f)
}
