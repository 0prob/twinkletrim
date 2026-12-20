package com.twinkletrim.app.render

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.twinkletrim.app.data.Ellipse
import com.twinkletrim.app.data.FacadeGeometry
import com.twinkletrim.app.data.P
import com.twinkletrim.app.data.Rect
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Orbit camera around the house. yaw/pitch in degrees, zoom multiplies focal length. */
data class Camera(val yaw: Float = 0f, val pitch: Float = 9f, val zoom: Float = 1f, val panX: Float = 0f, val panY: Float = 0f)

class Projector(val house: House3D, val cam: Camera, val size: Size, fixedFit: Pair<Float, Float>? = null) {
    private val target = V3(0f, house.heightFt * 0.42f, house.depthFt * 0.15f)
    private val fit: Pair<Float, Float> = fixedFit ?: fitFor(house, size)
    private val dist = max(house.widthFt, house.heightFt * 1.6f) * 1.75f + 12f
    val pos: V3
    private val r: V3; private val u: V3; private val f: V3
    private val focal: Float
    private val pxPerFtCached: Float
    init {
        val yw = Math.toRadians(cam.yaw.toDouble()).toFloat(); val pt = Math.toRadians(cam.pitch.toDouble()).toFloat()
        pos = target + V3(sin(yw) * cos(pt), sin(pt), cos(yw) * cos(pt)) * dist
        f = (target - pos).norm()
        r = (f cross V3(0f, 1f, 0f)).norm()
        u = r cross f
        focal = fit.first * cam.zoom
        pxPerFtCached = (project(target + r) - project(target)).getDistance()
    }
    fun depth(p: V3) = (p - pos) dot f
    fun visible(p: V3) = depth(p) > 2f
    fun project(p: V3): Offset {
        val d = p - pos
        val z = max(0.5f, d dot f)
        return Offset(size.width / 2 + cam.panX + focal * (d dot r) / z, size.height * fit.second + cam.panY - focal * (d dot u) / z)
    }

    companion object {
        private val cache = HashMap<Pair<House3D, Size>, Pair<Float, Float>>()
        /** Auto-frame: house fills ~92% of the width (or 46% of the height) and sits just above the dock. */
        fun fitFor(h: House3D, size: Size): Pair<Float, Float> = synchronized(cache) {
            if (size.width <= 0f || size.height <= 0f) return Pair(100f, 0.5f)
            cache.getOrPut(h to size) {
                if (cache.size > 8) cache.clear()
                val corners = listOf(-1f, 1f).flatMap { sx -> listOf(0f, h.heightFt).flatMap { y -> listOf(-1f, 1f).map { sz -> V3(sx * h.widthFt / 2, y, sz * h.depthFt / 2) } } }
                var worst = Pair(Float.MAX_VALUE, 0.45f)
                for (yaw in listOf(-18f, 0f, 18f)) {
                    val probe = Projector(h, Camera(yaw = yaw), size, Pair(1000f, 0.5f))
                    val pts = corners.map(probe::project)
                    val spanX = (pts.maxOf { it.x } - pts.minOf { it.x }).coerceAtLeast(1f)
                    val spanY = (pts.maxOf { it.y } - pts.minOf { it.y }).coerceAtLeast(1f)
                    val f = 1000f * min(size.width * 0.92f / spanX, size.height * 0.46f / spanY)
                    val cy = (pts.maxOf { it.y } + pts.minOf { it.y }) / 2 - size.height * 0.5f // offset at f=1000
                    val anchor = 0.44f - cy * (f / 1000f) / size.height
                    if (f < worst.first) worst = Pair(f, anchor)
                }
                worst
            }
        }
    }
    fun facing(n: V3, at: V3, threshold: Float = 0f) = (n dot (pos - at).norm()) > threshold
    fun pxPerFt(): Float = pxPerFtCached
}

object Scene3D {
    private val LIGHT = V3(-0.45f, 0.75f, 0.55f).norm()
    private val scratchPath = Path()
    private val daySky = listOf(Color(0xFF7FB4E6), Color(0xFFC9E2F5), Color(0xFFEFF6FB))
    private val duskSky = listOf(Color(0xFF1C1F5C), Color(0xFF5A3A7E), Color(0xFFE0896A))
    private val nightSky = listOf(Color(0xFF0B0E2A), Color(0xFF1C1F5C), Color(0xFF2B1D4E))
    private val shrubGreens = listOf(0xFF1F4D2B.toInt(), 0xFF2D6A3A.toInt(), 0xFF173D22.toInt())
    private val fireworkPalette = listOf(Color(0xFFFF3B3B), Color(0xFFFFFFFF), Color(0xFF4D7BFF), Color(0xFFFFD34D))

    fun shade(c: Int, k: Float, a: Ambience): Color {
        val base = Color(c)
        val (mr, mg, mb) = when (a) { Ambience.DAY -> Triple(1f, 1f, 1f); Ambience.DUSK -> Triple(.5f, .46f, .62f); Ambience.NIGHT -> Triple(.27f, .29f, .45f) }
        return Color((base.red * k * mr).coerceIn(0f, 1f), (base.green * k * mg).coerceIn(0f, 1f), (base.blue * k * mb).coerceIn(0f, 1f))
    }

    fun drawSky(ds: DrawScope, a: Ambience, t: Float) = with(ds) {
        val sky = when (a) {
            Ambience.DAY -> daySky
            Ambience.DUSK -> duskSky
            Ambience.NIGHT -> nightSky
        }
        drawRect(Brush.verticalGradient(sky, 0f, size.height * 0.62f))
        if (a != Ambience.DAY) {
            for (i in 0 until 90) {
                val x = hashF(i, 1) * size.width; val y = hashF(i, 2) * size.height * 0.5f
                val tw = 0.5f + 0.5f * sin(t * (1f + hashF(i, 3) * 2f) + i)
                drawCircle(Color.White.copy(alpha = (if (a == Ambience.NIGHT) 0.75f else 0.35f) * tw * hashF(i, 4)), 0.6f + hashF(i, 5) * 1.3f, Offset(x, y))
            }
            if (a == Ambience.NIGHT) {
                val m = Offset(size.width * 0.82f, size.height * 0.11f)
                drawCircle(Brush.radialGradient(listOf(Color(0x55BFD4FF), Color.Transparent), m, size.width * 0.16f), size.width * 0.16f, m)
                drawCircle(Color(0xFFF2F4FF), size.width * 0.028f, m)
            }
        }
    }

    /** The season's ambient effect over the whole frame: falling snow, flitting bats, or fireworks bursts. */
    fun drawWeather(ds: DrawScope, a: Ambience, t: Float, sky: String) = with(ds) {
        when (sky) {
            "SNOW" -> {
                if (a == Ambience.DAY) return@with
                for (i in 0 until 110) {
                    val sp = 0.035f + hashF(i, 9) * 0.05f
                    val y = ((hashF(i, 7) + t * sp) % 1f) * size.height
                    val x = (hashF(i, 8) * size.width + sin(t * 0.8f + i) * 14f + size.width) % size.width
                    drawCircle(Color.White.copy(alpha = 0.25f + 0.45f * hashF(i, 10)), 0.8f + hashF(i, 11) * 2.2f, Offset(x, y))
                }
            }
            "BATS" -> {
                val c = if (a == Ambience.DAY) Color(0xFF2A2A2A) else Color(0xFF07070C)
                for (i in 0 until 7) {
                    val sp = 0.03f + hashF(i, 21) * 0.03f
                    val x = ((hashF(i, 22) + t * sp) % 1.2f - 0.1f) * size.width
                    val y = (0.06f + hashF(i, 23) * 0.3f) * size.height + sin(t * 1.7f + i * 2f) * size.height * 0.02f
                    val span = size.width * (0.018f + hashF(i, 24) * 0.012f)
                    val flap = sin(t * 9f + i * 1.3f) * span * 0.45f
                    scratchPath.rewind()
                    scratchPath.moveTo(x - span, y - flap); scratchPath.quadraticTo(x - span * 0.5f, y + span * 0.1f, x, y)
                    scratchPath.quadraticTo(x + span * 0.5f, y + span * 0.1f, x + span, y - flap)
                    scratchPath.quadraticTo(x + span * 0.45f, y + span * 0.35f, x, y + span * 0.18f)
                    scratchPath.quadraticTo(x - span * 0.45f, y + span * 0.35f, x - span, y - flap)
                    drawPath(scratchPath, c)
                }
            }
            "FIREWORKS" -> {
                if (a == Ambience.DAY) return@with
                for (i in 0 until 4) {
                    val period = 3.2f + hashF(i, 31) * 1.6f
                    val cycle = floor((t + hashF(i, 32) * period) / period).toInt()
                    val k = ((t + hashF(i, 32) * period) % period) / period // 0..1 through one burst
                    if (k > 0.55f) continue
                    val cx = (0.12f + hashF(cycle * 7 + i, 33) * 0.76f) * size.width
                    val cy = (0.07f + hashF(cycle * 7 + i, 34) * 0.2f) * size.height
                    val r = size.width * 0.11f * kotlin.math.sqrt(k / 0.55f)
                    val col = fireworkPalette[(cycle + i) % fireworkPalette.size]
                    val alpha = (1f - k / 0.55f).coerceIn(0f, 1f)
                    for (s in 0 until 22) {
                        val ang = s * 6.283f / 22 + hashF(i, 35)
                        val p = Offset(cx + cos(ang) * r, cy + sin(ang) * r + k * k * size.height * 0.03f)
                        drawCircle(col.copy(alpha = alpha), max(1.2f, size.width * 0.0035f), p, blendMode = BlendMode.Plus)
                        drawCircle(col.copy(alpha = alpha * 0.25f), size.width * 0.01f, p, blendMode = BlendMode.Plus)
                    }
                }
            }
        }
    }

    /** Draw ground + house; returns projected decor geometry for this frame. */
    fun drawHouse(ds: DrawScope, h: House3D, pj: Projector, a: Ambience, t: Float, snow: Boolean = true): FacadeGeometry = with(ds) {
        // ---- ground (snowy lawn or grass), driveway, walk
        val (far, near) = if (snow) 0xFFE4ECF4.toInt() to 0xFFF7FAFD.toInt() else 0xFF4E7A3A.toInt() to 0xFF5F8F45.toInt()
        val (lawnFar, lawnNear) = if (snow) 0xFFDCE6F0.toInt() to 0xFFF4F8FC.toInt() else 0xFF557F3C.toInt() to 0xFF6A9A4C.toInt()
        val gz = pj.pos.z - 6f
        val ground = listOf(V3(-h.widthFt * 4, 0f, -h.depthFt * 3), V3(h.widthFt * 4, 0f, -h.depthFt * 3), V3(h.widthFt * 4, 0f, gz), V3(-h.widthFt * 4, 0f, gz))
        val gTop = pj.project(V3(0f, 0f, -h.depthFt * 3)).y
        drawRect(Brush.verticalGradient(listOf(shade(far, 1f, a), shade(near, 1f, a)), gTop, size.height), Offset(0f, gTop), Size(size.width, size.height - gTop))
        poly(this, ground.map(pj::project), Brush.verticalGradient(listOf(shade(lawnFar, 1f, a), shade(lawnNear, 1f, a)), gTop, size.height))
        // mapped driveways (10 ft wide strips)
        for (d in h.driveways) for ((q0, q1) in d.zipWithNext()) {
            // clip to the near plane: a segment running behind the camera would project inside-out
            val d0 = pj.depth(q0); val d1 = pj.depth(q1)
            if (d0 < 3f && d1 < 3f) continue
            val p0 = if (d0 < 3f) q0 + (q1 - q0) * ((3f - d0) / (d1 - d0)) else q0
            val p1 = if (d1 < 3f) q1 + (q0 - q1) * ((3f - d1) / (d0 - d1)) else q1
            val dx = p1.x - p0.x; val dz = p1.z - p0.z; val l = kotlin.math.hypot(dx, dz); if (l < .1f) continue
            val nx = -dz / l * 5f; val nz = dx / l * 5f
            poly(this, listOf(V3(p0.x - nx, .01f, p0.z - nz), V3(p0.x + nx, .01f, p0.z + nz), V3(p1.x + nx, .01f, p1.z + nz), V3(p1.x - nx, .01f, p1.z - nz)).map(pj::project), shade(0xFF9BA3AB.toInt(), 1f, a))
        }
        if (h.showcase) h.garages.firstOrNull()?.let { g ->
            val x0 = g.pts[0].x; val x1 = g.pts[1].x; val z = g.pts[0].z
            poly(this, listOf(V3(x0, 0.01f, z), V3(x1, 0.01f, z), V3(x1 + 1, 0.01f, z + 22f), V3(x0 - 1, 0.01f, z + 22f)).map(pj::project), shade(0xFF9BA3AB.toInt(), 1f, a))
        }
        if (h.showcase) h.doors.firstOrNull()?.let { d ->
            val cx = (d.pts[0].x + d.pts[1].x) / 2; val z = d.pts[0].z
            poly(this, listOf(V3(cx - 1.8f, 0.02f, z), V3(cx + 1.8f, 0.02f, z), V3(cx + 1.8f, 0.02f, z + 20f), V3(cx - 1.8f, 0.02f, z + 20f)).map(pj::project), shade(0xFFB8B2A8.toInt(), 1f, a))
        }
        // soft contact shadow
        val sc = pj.project(V3(0f, 0f, 0f))
        drawOval(Color.Black.copy(alpha = if (a == Ambience.DAY) 0.12f else 0.25f), Offset(sc.x - pj.pxPerFt() * h.widthFt * 0.62f, sc.y - pj.pxPerFt() * 3f), Size(pj.pxPerFt() * h.widthFt * 1.24f, pj.pxPerFt() * 8f))

        // ---- mapped trees behind the house (the rest are drawn after it)
        val houseDepth = pj.depth(V3(0f, 0f, 0f))
        val (treesBack, treesFront) = h.trees.filter { pj.depth(it.base) > 3f }.sortedByDescending { pj.depth(it.base) }.partition { pj.depth(it.base) > houseDepth }
        treesBack.forEach { tree(this, it, pj, a, snow) }

        // ---- faces, back-to-front, back-face culled
        val vis = h.faces.filter { f -> f.kind == FaceKind.ROOF || pj.facing(f.normal, f.center, -0.02f) }
            .sortedByDescending { pj.depth(it.center) }
        for (f in vis) {
            val lit = 0.62f + 0.38f * max(0f, f.normal dot LIGHT)
            val col = shade(f.color, lit, a)
            val pts = f.pts.map(pj::project)
            poly(this, pts, col)
            if (f.siding && pts.size == 4) texture(this, f, pj, col, 0.65f, horizontal = true)
            if (f.kind == FaceKind.ROOF && f.pts.size == 4) texture(this, f, pj, col, 1.1f, horizontal = false)
            if (f.kind == FaceKind.ROOF || f.kind == FaceKind.TRIM) outline(this, pts, shade(h.trimColor, 0.85f, a).copy(alpha = 0.55f), max(1f, pj.pxPerFt() * 0.12f))
            for (d in f.decals) decal(this, d, pj, a, h.trimColor, t)
        }
        // ---- columns
        val px = pj.pxPerFt()
        for ((b, top) in h.columns) {
            if (!pj.visible(b)) continue
            drawLine(shade(h.trimColor, 0.95f, a), pj.project(b), pj.project(top), max(2f, px * 0.75f), StrokeCap.Butt)
        }
        // ---- shrubs
        val shrubs = h.shrubs.map { s ->
            val c = pj.project(s.c); val rx = (pj.project(s.c + V3(s.r, 0f, 0f)) - c).getDistance(); val ry = (pj.project(s.c + V3(0f, s.h * 0.55f, 0f)) - c).getDistance()
            Triple(c, rx, ry)
        }
        shrubs.forEachIndexed { i, (c, rx, ry) ->
            for (k in 0 until 14) {
                val ang = hashF(k, i) * 6.283f; val d = hashF(k, i + 40)
                val col = shade(shrubGreens[k % 3], 0.9f + 0.2f * hashF(k, 3), a)
                drawCircle(col, max(rx, ry) * (0.38f + 0.22f * hashF(k, i + 9)), c + Offset(cos(ang) * rx * 0.55f * d, sin(ang) * ry * 0.45f * d - ry * 0.1f))
            }
            if (snow) drawOval(Color.White.copy(alpha = if (a == Ambience.DAY) 0.75f else 0.25f), Offset(c.x - rx * 0.6f, c.y - ry * 0.95f), Size(rx * 1.2f, ry * 0.4f))
        }

        treesFront.forEach { tree(this, it, pj, a, snow) }

        // ---- projected decor geometry (normalized)
        val W = size.width; val H = size.height
        fun n(o: Offset) = P(o.x / W, o.y / H)
        fun line(e: Edge3) = e.pts.map { n(pj.project(it)) }
        fun rect(q: Quad3): Rect { val o = q.pts.map(pj::project); return Rect(o.minOf { it.x } / W, o.minOf { it.y } / H, o.maxOf { it.x } / W, o.maxOf { it.y } / H) }
        val edgeOk = { e: Edge3 -> val mid = e.pts[e.pts.size / 2]; pj.visible(mid) && pj.facing(e.normal, mid, -0.45f) }
        val left = pj.project(V3(-h.widthFt / 2, 0f, h.depthFt / 2)).x / W; val right = pj.project(V3(h.widthFt / 2, 0f, h.depthFt / 2)).x / W
        return FacadeGeometry(
            eaves = h.eaves.filter(edgeOk).map(::line),
            rakes = h.rakes.filter(edgeOk).map(::line),
            peaks = h.peaks.filter { pj.facing(it.normal, it.p, -0.2f) }.map { n(pj.project(it.p)) },
            windows = h.windows.filter { pj.facing(it.normal, it.pts[0], 0.08f) }.map(::rect),
            doors = h.doors.filter { pj.facing(it.normal, it.pts[0], 0.05f) }.map(::rect),
            garageDoors = h.garages.map(::rect),
            columns = h.columns.map { (b, tp) -> listOf(n(pj.project(b)), n(pj.project(tp))) },
            porchBeams = h.porchBeams.filter(edgeOk).map(::line),
            shrubs = shrubs.map { (c, rx, ry) -> Ellipse(c.x / W, c.y / H, rx / W, ry / H) },
            wallSpots = h.wallSpots.filter { pj.facing(it.normal, it.p, 0.1f) }.map { n(pj.project(it.p)) },
            houseLeft = min(left, right), houseRight = max(left, right), aspect = W / H, source = "3d",
        )
    }

    /** A mapped tree: trunk + crown (cone tiers for conifers, a rounded canopy otherwise), dusted with snow. */
    private fun tree(ds: DrawScope, tr: Tree3, pj: Projector, a: Ambience, snow: Boolean) = with(ds) {
        val b = pj.project(tr.base); val top = pj.project(tr.base + V3(0f, tr.h, 0f))
        val rpx = (pj.project(tr.base + V3(tr.crown / 2, 0f, 0f)) - b).getDistance()
        if (rpx < .5f) return@with
        val trunkTop = pj.project(tr.base + V3(0f, tr.h * if (tr.conifer) .22f else .45f, 0f))
        drawLine(shade(0xFF5A4232.toInt(), 1f, a), b, trunkTop, max(1.5f, rpx * .14f), StrokeCap.Butt)
        if (tr.conifer) {
            for (k in 0 until 3) {
                val y0 = .18f + k * .26f; val y1 = y0 + .42f
                val w = rpx * (1f - k * .27f)
                val base = pj.project(tr.base + V3(0f, tr.h * y0, 0f)); val apex = if (k == 2) top else pj.project(tr.base + V3(0f, tr.h * min(1f, y1), 0f))
                scratchPath.rewind(); scratchPath.moveTo(base.x - w, base.y); scratchPath.lineTo(base.x + w, base.y); scratchPath.lineTo(apex.x, apex.y); scratchPath.close()
                drawPath(scratchPath, shade(0xFF1E4A2E.toInt(), .9f + .08f * k, a))
                if (snow) drawLine(Color.White.copy(alpha = if (a == Ambience.DAY) .7f else .25f), Offset(base.x - w * .8f, base.y - 1f), Offset(base.x + w * .8f, base.y - 1f), max(1f, rpx * .06f))
            }
        } else {
            val c = pj.project(tr.base + V3(0f, tr.h * .68f, 0f))
            val ry = ((top - c).getDistance()).coerceAtLeast(rpx * .6f)
            for (k in 0 until 9) {
                val ang = hashF(k, 77) * 6.283f; val d = hashF(k, 78)
                drawCircle(shade(0xFF3E5A34.toInt(), .85f + .2f * hashF(k, 79), a), max(rpx, ry) * (.42f + .18f * hashF(k, 80)),
                    c + Offset(cos(ang) * rpx * .5f * d, sin(ang) * ry * .45f * d))
            }
            if (snow) drawOval(Color.White.copy(alpha = if (a == Ambience.DAY) .6f else .2f), Offset(c.x - rpx * .55f, c.y - ry * .95f), Size(rpx * 1.1f, ry * .35f))
        }
    }

    private fun decal(ds: DrawScope, d: Decal, pj: Projector, a: Ambience, trim: Int, t: Float) = with(ds) {
        val pts = d.quad.map(pj::project)
        val px = pj.pxPerFt()
        fun lerp(p: Offset, q: Offset, k: Float) = Offset(p.x + (q.x - p.x) * k, p.y + (q.y - p.y) * k)
        fun subQuad(u0: Float, v0: Float, u1: Float, v1: Float): List<Offset> {
            val b0 = lerp(pts[0], pts[1], u0); val b1 = lerp(pts[0], pts[1], u1)
            val t0 = lerp(pts[3], pts[2], u0); val t1 = lerp(pts[3], pts[2], u1)
            return listOf(lerp(b0, t0, v0), lerp(b1, t1, v0), lerp(b1, t1, v1), lerp(b0, t0, v1))
        }
        when (d.kind) {
            DecalKind.FOUNDATION -> {
                poly(this, pts, shade(0xFF7D8085.toInt(), 0.92f, a))
                drawLine(shade(0xFF5A5D62.toInt(), 0.9f, a), pts[3], pts[2], max(1f, px * 0.1f))
            }
            DecalKind.TRIM_BOARD -> poly(this, pts, shade(trim, 0.95f, a))
            DecalKind.WINDOW -> {
                val top = pts.minOf { it.y }; val bot = pts.maxOf { it.y }
                val glass = if (a == Ambience.DAY) Brush.verticalGradient(listOf(Color(0xFF6F8FAE), Color(0xFF2B3E52)), top, bot)
                else Brush.verticalGradient(listOf(Color(0xFFFFC77A).copy(alpha = if (a == Ambience.NIGHT) 0.95f else 0.75f), Color(0xFFFF9F45)), top, bot)
                poly(this, pts, glass)
                if (a == Ambience.DAY && pts.size == 4) {
                    drawLine(Color.White.copy(alpha = 0.18f), lerp(pts[3], pts[2], 0.18f), lerp(pts[0], pts[1], 0.75f), max(1f, px * 0.12f))
                }
                // Recessed inner sash shadow + outer trim casing
                outline(this, pts, Color.Black.copy(alpha = 0.28f), max(1.8f, px * 0.36f))
                outline(this, pts, shade(trim, 1f, a), max(1.4f, px * 0.26f))
                if (pts.size == 4 && pts[2] != pts[3]) {
                    val mt = shade(trim, 0.95f, a).copy(alpha = 0.92f)
                    // Meeting rail (slightly heavier) + vertical muntin
                    drawLine(mt, mid(pts[0], pts[1]), mid(pts[3], pts[2]), max(1f, px * 0.1f))
                    drawLine(mt, mid(pts[0], pts[3]), mid(pts[1], pts[2]), max(1.2f, px * 0.14f))
                    // Projecting window sill + header lintel
                    val sillL = lerp(pts[0], pts[1], -0.09f); val sillR = lerp(pts[0], pts[1], 1.09f)
                    drawLine(shade(trim, 0.9f, a), sillL, sillR, max(1.8f, px * 0.24f), StrokeCap.Butt)
                    val hdrL = lerp(pts[3], pts[2], -0.06f); val hdrR = lerp(pts[3], pts[2], 1.06f)
                    drawLine(shade(trim, 1.02f, a), hdrL, hdrR, max(1.5f, px * 0.22f), StrokeCap.Butt)
                }
                if (a != Ambience.DAY) {
                    var sx = 0f; var sy = 0f; for (pt in pts) { sx += pt.x; sy += pt.y }
                    val c = Offset(sx / pts.size, sy / pts.size)
                    val r = (pts[0] - pts[2]).getDistance() * 1.1f
                    drawCircle(Brush.radialGradient(listOf(Color(0xFFFFB866).copy(alpha = 0.22f), Color.Transparent), c, r), r, c, blendMode = BlendMode.Plus)
                }
            }
            DecalKind.DOOR -> {
                val wPx = (pts[1] - pts[0]).getDistance(); val hPx = (pts[3] - pts[0]).getDistance().coerceAtLeast(1f)
                val isDouble = wPx / hPx > 0.65f
                poly(this, pts, shade(if (isDouble) 0xFF343B44.toInt() else 0xFF7A1F24.toInt(), 1f, a))
                // Door jamb casing (3 sides) + header cap + stone threshold
                val jamb = shade(trim, 1f, a)
                val jw = max(1.6f, px * 0.3f)
                drawLine(jamb, pts[0], pts[3], jw); drawLine(jamb, pts[1], pts[2], jw)
                drawLine(jamb, lerp(pts[3], pts[2], -0.08f), lerp(pts[3], pts[2], 1.08f), max(2f, px * 0.38f), StrokeCap.Butt)
                drawLine(shade(0xFF9A9EA4.toInt(), 0.9f, a), pts[0], pts[1], max(1.5f, px * 0.2f), StrokeCap.Butt)
                // Upper glass lite(s) + recessed lower panels
                val liteCol = if (a == Ambience.DAY) Color(0xFF567391) else Color(0xFFFFC978).copy(alpha = if (a == Ambience.NIGHT) 0.9f else 0.7f)
                if (isDouble) {
                    poly(this, subQuad(0.1f, 0.25f, 0.46f, 0.88f), liteCol)
                    poly(this, subQuad(0.54f, 0.25f, 0.9f, 0.88f), liteCol)
                    drawLine(jamb, mid(pts[0], pts[1]), mid(pts[3], pts[2]), max(1.2f, px * 0.16f))
                } else {
                    val lite = subQuad(0.22f, 0.56f, 0.78f, 0.88f)
                    poly(this, lite, liteCol)
                    outline(this, lite, jamb, max(0.8f, px * 0.08f))
                    outline(this, subQuad(0.22f, 0.12f, 0.46f, 0.46f), Color.Black.copy(alpha = 0.28f), max(0.8f, px * 0.08f))
                    outline(this, subQuad(0.54f, 0.12f, 0.78f, 0.46f), Color.Black.copy(alpha = 0.28f), max(0.8f, px * 0.08f))
                    val k = pts[1] + (pts[2] - pts[1]) * 0.45f + (pts[0] - pts[1]) * 0.15f
                    drawCircle(Color(0xFFD4AF37), max(1.2f, px * 0.15f), k)
                }
            }
            DecalKind.GARAGE -> {
                poly(this, pts, shade(0xFFE9E6E0.toInt(), 0.95f, a))
                val wPx = (pts[1] - pts[0]).getDistance(); val hPx = (pts[3] - pts[0]).getDistance().coerceAtLeast(1f)
                val cols = if (wPx / hPx > 1.55f) 4 else 2
                // Top carriage-style window row
                val paneCol = if (a == Ambience.DAY) Color(0xFF4F667E) else Color(0xFFFFCE85).copy(alpha = 0.55f)
                val paneBorder = shade(0xFFB0ABA0.toInt(), 1f, a)
                val paneStroke = max(0.7f, px * 0.07f)
                for (c in 0 until cols) {
                    val u0 = (c + 0.16f) / cols; val u1 = (c + 0.84f) / cols
                    val pane = subQuad(u0, 0.79f, u1, 0.92f)
                    poly(this, pane, paneCol)
                    outline(this, pane, paneBorder, paneStroke)
                }
                // Raised panels on lower 3 sections
                val panelEdge = shade(0xFFC5C0B6.toInt(), 1f, a)
                for (r in 0 until 3) {
                    val v0 = r * 0.25f + 0.04f; val v1 = (r + 1) * 0.25f - 0.04f
                    for (c in 0 until cols) outline(this, subQuad((c + 0.12f) / cols, v0, (c + 0.88f) / cols, v1), panelEdge, max(0.7f, px * 0.07f))
                }
                // Horizontal section seams + 3-sided trim frame
                for (i in 1..3) drawLine(shade(0xFFB0ABA0.toInt(), 1f, a), pts[0] + (pts[3] - pts[0]) * (i / 4f), pts[1] + (pts[2] - pts[1]) * (i / 4f), max(1f, px * 0.11f))
                val jamb = shade(trim, 0.92f, a); val jw = max(1.5f, px * 0.26f)
                drawLine(jamb, pts[0], pts[3], jw); drawLine(jamb, pts[1], pts[2], jw); drawLine(jamb, pts[3], pts[2], jw)
            }
            DecalKind.SHUTTER -> {
                poly(this, pts, shade(0xFF1F2B24.toInt(), 1f, a))
                val slat = Color.Black.copy(alpha = 0.28f)
                for (i in 1..6) {
                    val k = i / 7f
                    drawLine(slat, lerp(pts[0], pts[3], k), lerp(pts[1], pts[2], k), max(0.6f, px * 0.06f))
                }
            }
            DecalKind.TIMBER -> poly(this, pts, shade(0xFF3B2A1E.toInt(), 1f, a))
        }
    }

    private fun texture(ds: DrawScope, f: Face, pj: Projector, base: Color, spacingFt: Float, horizontal: Boolean) = with(ds) {
        val p = f.pts
        // interpolate between edge p0→p3 and p1→p2 (siding) or p0→p3 / p1→p2 (roof courses) — same edges
        val len = (p[3] - p[0]).len()
        val n = (len / spacingFt).toInt().coerceIn(2, 40)
        val c = base.copy(red = base.red * 0.82f, green = base.green * 0.82f, blue = base.blue * 0.82f, alpha = if (horizontal) 0.55f else 0.5f)
        val w = max(0.6f, pj.pxPerFt() * 0.05f)
        for (i in 1 until n) {
            val tt = i / n.toFloat()
            drawLine(c, pj.project(p[0] + (p[3] - p[0]) * tt), pj.project(p[1] + (p[2] - p[1]) * tt), w)
        }
    }

    private fun poly(ds: DrawScope, pts: List<Offset>, color: Color) {
        if (pts.size < 3) return
        scratchPath.apply { rewind(); moveTo(pts[0].x, pts[0].y); for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y); close() }
        ds.drawPath(scratchPath, color)
    }
    private fun poly(ds: DrawScope, pts: List<Offset>, brush: Brush) {
        if (pts.size < 3) return
        scratchPath.apply { rewind(); moveTo(pts[0].x, pts[0].y); for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y); close() }
        ds.drawPath(scratchPath, brush)
    }
    private fun outline(ds: DrawScope, pts: List<Offset>, color: Color, w: Float) {
        if (pts.size < 2) return
        scratchPath.apply { rewind(); moveTo(pts[0].x, pts[0].y); for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y); close() }
        ds.drawPath(scratchPath, color, style = Stroke(w))
    }
    private fun mid(a: Offset, b: Offset) = Offset((a.x + b.x) / 2, (a.y + b.y) / 2)

    fun hashF(i: Int, s: Int): Float {
        var x = i * 73856093 xor s * 19349663
        x = (x xor (x ushr 13)) * 1274126177
        return ((x xor (x ushr 16)) and 0x7fffffff) / 2147483647f
    }
}
