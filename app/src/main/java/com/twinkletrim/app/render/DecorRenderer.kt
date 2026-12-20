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
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import com.twinkletrim.app.data.DecorItem
import com.twinkletrim.app.data.Ellipse
import com.twinkletrim.app.data.FacadeGeometry
import com.twinkletrim.app.data.P
import com.twinkletrim.app.data.Rect
import com.twinkletrim.app.domain.Surfaces
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class Ambience(val label: String, val glow: Float) { NIGHT("Night", 1f), DUSK("Dusk", 0.75f), DAY("Day", 0.28f) }

/** One look layer resolved against the catalog. */
data class ResolvedLayer(val item: DecorItem, val surface: String, val density: Float, val colors: List<Color>)

fun hex(s: String): Color = runCatching { Color(android.graphics.Color.parseColor(s)) }.getOrDefault(Color.White)

private fun hash(i: Int, salt: Int = 0): Float {
    var x = i * 374761393 + salt * 668265263
    x = (x xor (x ushr 13)) * 1274126177
    return ((x xor (x ushr 16)) and 0x7fffffff) / 2147483647f
}

/** Per-frame rendering context. */
class RC(
    val size: Size,
    val geometry: FacadeGeometry,
    val pxPerFt: Float,
    val ambience: Ambience,
    val t: Float,
) {
    val w = size.width; val h = size.height
    val glow = ambience.glow
    val night = ambience != Ambience.DAY
    val baseR = max(w * 0.0032f, min(pxPerFt * 0.13f, w * 0.009f))
    fun o(p: P) = Offset(p.x * w, p.y * h)
    fun rect(r: Rect) = androidx.compose.ui.geometry.Rect(r.l * w, r.t * h, r.r * w, r.b * h)
    fun ft(f: Float) = f * pxPerFt
    /** Wreath anchors placed this frame, by surface – bows attach to them. */
    val wreaths = HashMap<String, MutableList<Pair<Offset, Float>>>()
    val hangPoints = HashMap<String, MutableList<Offset>>()
}

object DecorRenderer {
    private val scratchPath = Path()
    private val greens = listOf(Color(0xFF0F3D22), Color(0xFF1E5631), Color(0xFF2E6B3F), Color(0xFF174A2B))
    private val haloCache = HashMap<Long, Brush>(64)
    private val PRIMITIVE_ORDER = listOf(
        "GARLAND", "SWAG", "WREATH", "COLUMN_WRAP", "DOOR_RIBBON", "CURTAIN", "SILHOUETTE", "NET",
        "WEB", "BAT", "BUNTING",
        "OUTLINE", "STRING", "GLOBE_STRING", "FAIRY", "ROPE", "RGB_CHASE", "ICICLE", "METEOR", "SNOWFLAKE", "STAR",
        "CANDLE", "SPHERE", "ORNAMENTS", "BOW", "PUMPKIN",
    ).withIndex().associate { (i, k) -> k to i }
    private val WASH_SURFACES = setOf("ROOFLINE", "EAVES")
    private val WASH_PRIMITIVES = setOf("STRING", "ICICLE", "RGB_CHASE", "ROPE", "FAIRY")
    private val ICICLE_PATTERN = floatArrayOf(0.45f, 0.9f, 0.65f, 1.2f, 0.55f, 1.0f, 0.75f)

    private fun haloBrush(color: Color, haloA: Float): Brush {
        val q = (haloA * 20f).toInt().coerceIn(1, 20)
        val key = (color.value.toLong() shl 5) xor q.toLong()
        return haloCache.getOrPut(key) {
            if (haloCache.size > 128) haloCache.clear()
            val a = q / 20f
            Brush.radialGradient(listOf(color.copy(alpha = a), color.copy(alpha = a * 0.25f), Color.Transparent), Offset.Zero, 100f)
        }
    }

    fun draw(ds: DrawScope, rc: RC, layers: List<ResolvedLayer>) {
        // Order: big greenery first, then lights, then bows/ornaments on top.
        if (rc.night) with(ds) { wash(rc, layers) }
        val sorted = layers.sortedBy { PRIMITIVE_ORDER[it.item.render.primitive] ?: 99 }
        for (l in sorted) with(ds) { drawLayer(rc, l) }
    }

    private fun DrawScope.drawLayer(rc: RC, l: ResolvedLayer) {
        val g = rc.geometry
        val spec = l.item.render
        val colors = l.colors.ifEmpty { listOf(Color(0xFFFFC46B)) }
        when (spec.primitive) {
            "STRING", "RGB_CHASE", "FAIRY", "ROPE", "GLOBE_STRING" -> {
                if (l.surface == "SHRUBS") { g.shrubs.forEachIndexed { i, e -> scatter(rc, e, colors, spec.bulbSize * 0.6f, i) }; return }
                if (l.surface == "WINDOWS" || l.surface == "DOOR") { outlines(rc, l, colors); return }
                val lines = Surfaces.lines(g, l.surface)
                lines.forEachIndexed { li, line ->
                    val pts = line.map(rc::o)
                    when (spec.primitive) {
                        "ROPE" -> rope(rc, pts, colors.first())
                        "GLOBE_STRING" -> globes(rc, pts, colors, spec, l.surface, li)
                        else -> string(rc, pts, colors, spec, li, chase = spec.primitive == "RGB_CHASE", fairy = spec.primitive == "FAIRY")
                    }
                }
            }
            "OUTLINE" -> outlines(rc, l, colors)
            "ICICLE" -> Surfaces.lines(g, l.surface).forEachIndexed { i, line -> icicles(rc, line.map(rc::o), colors, spec, l.density, i) }
            "METEOR" -> Surfaces.lines(g, l.surface).forEachIndexed { i, line -> meteors(rc, line.map(rc::o), colors, spec, l.density, i) }
            "NET" -> g.shrubs.forEachIndexed { i, e -> net(rc, e, colors, spec, i) }
            "CURTAIN" -> g.windows.forEachIndexed { i, wr -> curtain(rc, rc.rect(wr), colors, i) }
            "CANDLE" -> g.windows.forEachIndexed { i, wr -> candle(rc, rc.rect(wr), i) }
            "SILHOUETTE" -> g.windows.forEachIndexed { i, wr ->
                if (hash(i, 7) < l.density) { if (spec.pattern == "GHOST") ghost(rc, rc.rect(wr), colors.first(), i) else silhouette(rc, rc.rect(wr), i) }
            }
            "PUMPKIN" -> g.doors.firstOrNull()?.let { pumpkins(rc, rc.rect(it), colors) }
            "BAT" -> g.wallSpots.forEachIndexed { i, p -> bats(rc, rc.o(p), colors.first(), i) }
            "WEB" -> g.shrubs.forEachIndexed { i, e -> web(rc, e, colors.first(), i) }
            "BUNTING" -> Surfaces.lines(g, l.surface).forEachIndexed { i, line -> bunting(rc, line.map(rc::o), colors, i) }
            "WREATH" -> wreaths(rc, l, colors)
            "BOW" -> bows(rc, l, colors)
            "GARLAND" -> g.doors.firstOrNull()?.let { doorGarland(rc, rc.rect(it), colors) }
                ?: Surfaces.lines(g, l.surface).forEach { garlandAlong(rc, it.map(rc::o), colors, 0) }
            "SWAG" -> Surfaces.lines(g, l.surface).forEachIndexed { i, line -> swags(rc, line.map(rc::o), colors, l.surface, i) }
            "STAR" -> Surfaces.anchors(g, l.surface).take(1).forEach { star(rc, rc.o(it), colors.first(), spec) }
            "SNOWFLAKE" -> g.wallSpots.forEachIndexed { i, p -> snowflake(rc, rc.o(p), colors.first(), i) }
            "COLUMN_WRAP" -> g.columns.forEachIndexed { i, c -> columnWrap(rc, c.map(rc::o), colors, spec.pattern == "CANDY", i) }
            "DOOR_RIBBON" -> g.doors.firstOrNull()?.let { doorRibbon(rc, rc.rect(it), colors) }
            "ORNAMENTS" -> Surfaces.lines(g, l.surface).forEachIndexed { i, line -> ornaments(rc, line.map(rc::o), colors, i) }
            "SPHERE" -> Surfaces.lines(g, l.surface).forEachIndexed { i, line -> spheres(rc, line.map(rc::o), colors.first(), i) }
        }
    }

    /** Light spill: lit rooflines softly illuminate the wall below them. */
    private fun DrawScope.wash(rc: RC, layers: List<ResolvedLayer>) {
        val roof = layers.firstOrNull { it.surface in WASH_SURFACES && it.item.render.primitive in WASH_PRIMITIVES } ?: return
        val c = roof.colors.first()
        val drop = max(rc.ft(5f), rc.h * 0.02f)
        for (line in rc.geometry.eaves) {
            val pts = line.map(rc::o); if (pts.size < 2) continue
            val top = pts.minOf { it.y }
            drawRect(Brush.verticalGradient(listOf(c.copy(alpha = 0.16f * rc.glow), Color.Transparent), top, top + drop * 1.6f),
                Offset(pts.minOf { it.x }, top), Size(pts.maxOf { it.x } - pts.minOf { it.x }, drop * 1.6f), blendMode = BlendMode.Plus)
        }
    }

    // ------------------------------------------------------------------ primitives

    fun DrawScope.bulb(rc: RC, c: Offset, r: Float, color: Color, glow: Float = 1f, alpha: Float = 1f) {
        val a = alpha.coerceIn(0f, 1f)
        val gR = r * (2.2f + 4.2f * rc.glow) * glow
        val haloA = (0.18f + 0.5f * rc.glow) * a
        if (gR > 0.5f && haloA > 0.02f) {
            val s = gR / 100f
            translate(c.x, c.y) {
                scale(s, s, Offset.Zero) {
                    drawCircle(brush = haloBrush(color, haloA), radius = 100f, center = Offset.Zero, blendMode = if (rc.night) BlendMode.Plus else BlendMode.SrcOver)
                }
            }
        }
        if (!rc.night) drawCircle(Color.Black.copy(alpha = 0.35f * a), r * 1.12f, c)
        drawCircle(color.copy(alpha = a), r, c)
        drawCircle(Color.White.copy(alpha = (0.35f + 0.5f * rc.glow) * a), r * 0.45f, c.copy(x = c.x - r * 0.15f, y = c.y - r * 0.15f))
    }

    private fun twinkle(rc: RC, i: Int, salt: Int, depth: Float = 0.35f, speed: Float = 2.2f): Float {
        val ph = hash(i, salt) * 6.283f
        return 1f - depth * (0.5f + 0.5f * sin(rc.t * speed * (0.6f + hash(i, salt + 1)) + ph))
    }

    /** Evenly spaced samples along a polyline: (position, unit tangent, distance). */
    fun sample(pts: List<Offset>, step: Float, phase: Float = 0f): List<Triple<Offset, Offset, Float>> {
        val out = ArrayList<Triple<Offset, Offset, Float>>()
        if (pts.size < 2 || step <= 0.5f) return out
        var carry = phase; var dist = 0f
        for ((a, b) in pts.zipWithNext()) {
            val seg = (b - a); val len = hypot(seg.x, seg.y)
            if (len < 0.01f) continue
            val tan = Offset(seg.x / len, seg.y / len)
            var d = carry
            while (d <= len) { out += Triple(a + tan * d, tan, dist + d); d += step }
            carry = d - len; dist += len
        }
        return out
    }

    private fun DrawScope.wire(rc: RC, pts: List<Offset>, color: Color = Color(0xFF1B3A1E)) {
        if (pts.size < 2) return
        scratchPath.apply { rewind(); moveTo(pts[0].x, pts[0].y); for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y) }
        drawPath(scratchPath, color.copy(alpha = if (rc.night) 0.18f else 0.65f), style = Stroke(width = max(1f, rc.baseR * 0.35f)))
    }

    private fun DrawScope.string(rc: RC, pts: List<Offset>, colors: List<Color>, spec: com.twinkletrim.app.data.RenderSpec, seed: Int, chase: Boolean, fairy: Boolean) {
        val r = rc.baseR * spec.bulbSize * (if (fairy) 0.55f else 1f)
        val step = max(rc.ft(spec.spacing), r * (if (fairy) 2.4f else 2.7f))
        if (fairy) drawPathLine(pts, Color(0xFFB87333).copy(alpha = if (rc.night) 0.2f else 0.6f), max(1f, r * 0.25f)) else wire(rc, pts)
        sample(pts, step, step / 2).forEachIndexed { i, (c, _, d) ->
            val col = if (chase) {
                val k = ((d / (step * 6f) - rc.t * 1.4f) % colors.size + colors.size) % colors.size
                lerpColor(colors[floor(k).toInt() % colors.size], colors[(floor(k).toInt() + 1) % colors.size], k - floor(k))
            } else colors[(i + seed) % colors.size]
            val a = if (fairy) twinkle(rc, i, seed * 31, 0.75f, 3.5f) else if (spec.twinkle) twinkle(rc, i, seed) else 0.92f + 0.08f * twinkle(rc, i, seed)
            bulb(rc, c, r, col, spec.glow, a)
        }
    }

    private fun DrawScope.drawPathLine(pts: List<Offset>, color: Color, width: Float) {
        if (pts.size < 2) return
        scratchPath.apply { rewind(); moveTo(pts[0].x, pts[0].y); for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y) }
        drawPath(scratchPath, color, style = Stroke(width = width, cap = StrokeCap.Round))
    }

    private fun DrawScope.rope(rc: RC, pts: List<Offset>, color: Color) {
        val r = rc.baseR
        val bm = if (rc.night) BlendMode.Plus else BlendMode.SrcOver
        if (pts.size < 2) return
        scratchPath.apply { rewind(); moveTo(pts[0].x, pts[0].y); for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y) }
        drawPath(scratchPath, color.copy(alpha = 0.12f * rc.glow), style = Stroke(width = r * 9f, cap = StrokeCap.Round), blendMode = bm)
        drawPath(scratchPath, color.copy(alpha = 0.3f * rc.glow + 0.05f), style = Stroke(width = r * 4f, cap = StrokeCap.Round), blendMode = bm)
        drawPath(scratchPath, color, style = Stroke(width = r * 1.3f, cap = StrokeCap.Round))
        drawPath(scratchPath, Color.White.copy(alpha = 0.6f * rc.glow), style = Stroke(width = r * 0.5f, cap = StrokeCap.Round))
    }

    private fun DrawScope.globes(rc: RC, pts: List<Offset>, colors: List<Color>, spec: com.twinkletrim.app.data.RenderSpec, surface: String, seed: Int) {
        val hang = sample(pts, max(rc.ft(6f), rc.w * 0.05f)).map { it.first } + listOfNotNull(pts.lastOrNull())
        rc.hangPoints.getOrPut(surface) { mutableListOf() }.addAll(hang)
        val r = rc.baseR * spec.bulbSize * 1.1f
        for ((a, b) in hang.zipWithNext()) {
            val sag = max(rc.ft(0.9f), r * 3)
            val curve = (0..24).map { k -> val t = k / 24f; Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t + sag * 4 * t * (1 - t)) }
            wire(rc, curve, Color(0xFF222222))
            sample(curve, max(rc.ft(spec.spacing), r * 3f), r).forEachIndexed { i, (c, _, _) ->
                bulb(rc, c + Offset(0f, r * 0.8f), r, colors[i % colors.size], spec.glow, 0.95f)
            }
        }
    }

    private fun DrawScope.outlines(rc: RC, l: ResolvedLayer, colors: List<Color>) {
        val rects = when (l.surface) { "DOOR" -> rc.geometry.doors.take(1); else -> rc.geometry.windows }
        val spec = l.item.render
        rects.forEachIndexed { i, wr ->
            val r = rc.rect(wr).inflate(rc.baseR * 1.5f)
            val pts = listOf(r.topLeft, r.topRight, r.bottomRight, r.bottomLeft, r.topLeft)
            string(rc, pts, colors, spec.copy(spacing = spec.spacing), i * 3, chase = l.item.render.primitive == "RGB_CHASE", fairy = spec.primitive == "FAIRY")
        }
    }

    private fun DrawScope.icicles(rc: RC, pts: List<Offset>, colors: List<Color>, spec: com.twinkletrim.app.data.RenderSpec, density: Float, seed: Int) {
        val r = rc.baseR * 0.55f * (spec.bulbSize / 0.35f).coerceIn(0.6f, 1.4f)
        val step = max(rc.ft(spec.spacing) / density.coerceAtLeast(0.2f), r * 3.2f)
        wire(rc, pts, Color(0xFFDDDDDD))
        sample(pts, step, step / 2).forEachIndexed { i, (top, _, _) ->
            val len = rc.ft(1.3f * spec.drop) * ICICLE_PATTERN[(i + seed) % ICICLE_PATTERN.size]
            val n = max(2, (len / (r * 2.6f)).toInt())
            if (!rc.night) drawLine(Color.White.copy(alpha = 0.5f), top, top + Offset(0f, len), max(1f, r * 0.3f))
            for (k in 0..n) {
                val c = top + Offset(0f, len * k / n)
                val a = if (spec.twinkle) twinkle(rc, i * 13 + k, seed + 5, 0.6f, 3f) else 0.85f + 0.15f * twinkle(rc, i * 13 + k, seed)
                bulb(rc, c, r * (1f - 0.25f * k / n), colors[(i + k) % colors.size], spec.glow * 0.9f, a)
            }
        }
    }

    private fun DrawScope.meteors(rc: RC, pts: List<Offset>, colors: List<Color>, spec: com.twinkletrim.app.data.RenderSpec, density: Float, seed: Int) {
        val step = max(rc.ft(spec.spacing * 2.2f) / density.coerceAtLeast(0.2f), rc.w * 0.045f)
        val len = max(rc.ft(1.7f), rc.h * 0.06f)
        val r = rc.baseR * 0.7f
        sample(pts, step, step * 0.35f).forEachIndexed { i, (top, _, _) ->
            val top2 = top + Offset(0f, r * 2)
            drawLine(Color.White.copy(alpha = if (rc.night) 0.12f else 0.45f), top2, top2 + Offset(0f, len), r * 1.4f, StrokeCap.Round)
            val ph = ((rc.t * 0.55f + hash(i, seed + 9)) % 1f)
            val head = ph * len * 1.35f
            val trail = len * 0.55f
            val bm = if (rc.night) BlendMode.Plus else BlendMode.SrcOver
            for (k in 0 until 10) {
                val y = head - trail * k / 10f
                if (y < 0 || y > len) continue
                val a = (1f - k / 10f) * (0.4f + 0.6f * rc.glow)
                drawCircle(colors.first().copy(alpha = a * 0.35f), r * 3f, top2 + Offset(0f, y), blendMode = bm)
                drawCircle(Color.White.copy(alpha = a), r * 0.9f, top2 + Offset(0f, y))
            }
        }
    }

    private fun DrawScope.net(rc: RC, e: Ellipse, colors: List<Color>, spec: com.twinkletrim.app.data.RenderSpec, seed: Int) {
        val cx = e.cx * rc.w; val cy = e.cy * rc.h; val rx = e.rx * rc.w; val ry = e.ry * rc.h
        val r = rc.baseR * 0.62f
        val step = max(rc.ft(spec.spacing), r * 3.3f)
        var i = 0
        var y = cy - ry
        while (y <= cy + ry * 0.75f) {
            val dy = (y - cy) / ry
            val half = rx * kotlin.math.sqrt(max(0f, 1f - dy * dy))
            var x = cx - half + ((i % 2) * step / 2)
            while (x <= cx + half) {
                bulb(rc, Offset(x, y), r, colors[(i + seed) % colors.size], spec.glow, 0.8f + 0.2f * twinkle(rc, i, seed + 77))
                x += step; i++
            }
            y += step * 0.86f; i++
        }
    }

    private fun DrawScope.scatter(rc: RC, e: Ellipse, colors: List<Color>, size: Float, seed: Int) {
        val n = (e.rx * rc.w * e.ry * rc.h / (rc.baseR * rc.baseR * 10f)).toInt().coerceIn(12, 160)
        for (i in 0 until n) {
            val a = hash(i, seed * 17) * 6.283f; val d = kotlin.math.sqrt(hash(i, seed * 17 + 3))
            val c = Offset(e.cx * rc.w + cos(a) * d * e.rx * rc.w, e.cy * rc.h + sin(a) * d * e.ry * rc.h * 0.9f - e.ry * rc.h * 0.1f)
            bulb(rc, c, rc.baseR * size * 0.7f, colors[i % colors.size], 0.7f, twinkle(rc, i, seed + 3, 0.8f, 3.2f))
        }
    }

    private fun DrawScope.curtain(rc: RC, r: androidx.compose.ui.geometry.Rect, colors: List<Color>, seed: Int) {
        val strands = max(3, (r.width / (rc.baseR * 3.2f)).toInt().coerceAtMost(9))
        val rows = max(4, (r.height / (rc.baseR * 3f)).toInt().coerceAtMost(14))
        val rad = min(r.width / strands, r.height / rows) * 0.18f
        for (s in 0 until strands) for (k in 0 until rows) {
            val c = Offset(r.left + r.width * (s + 0.5f) / strands, r.top + r.height * (k + 0.5f) / rows)
            val wave = 0.5f + 0.5f * sin(rc.t * 2.4f - k * 0.7f + s * 0.4f)
            bulb(rc, c, max(1.2f, rad), colors[(s + k + seed) % colors.size], 0.7f, 0.45f + 0.55f * wave)
        }
    }

    private fun DrawScope.candle(rc: RC, r: androidx.compose.ui.geometry.Rect, seed: Int) {
        val bw = max(2f, r.width * 0.07f); val bh = max(6f, r.height * 0.2f)
        val base = Offset(r.center.x, r.bottom - r.height * 0.06f)
        drawRect(Color(0xFFF7F1E3), topLeft = Offset(base.x - bw / 2, base.y - bh), size = Size(bw, bh))
        drawRect(Color(0xFFD4AF37), topLeft = Offset(base.x - bw, base.y - bw * 0.6f), size = Size(bw * 2, bw * 0.6f))
        val flick = 0.85f + 0.15f * sin(rc.t * 13f + seed * 2.1f) * sin(rc.t * 7.3f + seed)
        bulb(rc, Offset(base.x, base.y - bh - bw * 0.7f), bw * 0.55f * flick, Color(0xFFFFB347), 1.6f, 1f)
    }

    /** Backlit ghost cling: a rounded sheet with a wavy hem and two dark eyes. */
    private fun DrawScope.ghost(rc: RC, r: androidx.compose.ui.geometry.Rect, color: Color, seed: Int) {
        val cx = r.center.x + sin(rc.t * 0.9f + seed) * r.width * 0.03f
        val hw = r.width * 0.26f; val top = r.top + r.height * 0.18f; val bot = r.bottom - r.height * 0.14f
        scratchPath.apply {
            rewind()
            moveTo(cx - hw, bot); lineTo(cx - hw, top + hw)
            quadraticTo(cx - hw, top, cx, top); quadraticTo(cx + hw, top, cx + hw, top + hw); lineTo(cx + hw, bot)
            for (k in 0 until 4) { val x0 = cx + hw - k * hw / 2; quadraticTo(x0 - hw / 4, bot - hw * 0.25f, x0 - hw / 2, bot) }
            close()
        }
        drawPath(scratchPath, color.copy(alpha = 0.55f + 0.35f * rc.glow))
        val ey = top + hw * 0.9f; val er = hw * 0.16f
        drawCircle(Color(0xFF111111), er, Offset(cx - hw * 0.38f, ey)); drawCircle(Color(0xFF111111), er, Offset(cx + hw * 0.38f, ey))
    }

    /** Three glowing jack-o'-lanterns grouped at the foot of the front door. */
    private fun DrawScope.pumpkins(rc: RC, door: androidx.compose.ui.geometry.Rect, colors: List<Color>) {
        val base = max(rc.ft(0.9f), door.width * 0.22f)
        val spots = listOf(Offset(door.left - base * 0.9f, door.bottom) to 1f, Offset(door.left - base * 2.2f, door.bottom) to 0.75f,
            Offset(door.right + base * 1.0f, door.bottom) to 0.9f)
        val body = Color(0xFFE8731A); val glowC = colors.getOrElse(1) { Color(0xFFFFB347) }
        spots.forEachIndexed { i, (c0, k) ->
            val r = base * k; val c = Offset(c0.x, c0.y - r * 0.8f)
            for (lobe in -1..1) drawOval(if (rc.night) body.copy(red = body.red * 0.75f, green = body.green * 0.6f) else body,
                Offset(c.x - r * 0.55f + lobe * r * 0.42f, c.y - r * 0.8f), Size(r * 1.1f, r * 1.6f))
            drawRect(Color(0xFF3D5A1E), Offset(c.x - r * 0.08f, c.y - r * 1.05f), Size(r * 0.16f, r * 0.3f))
            val flick = 0.8f + 0.2f * sin(rc.t * 11f + i * 2.3f)
            val face = glowC.copy(alpha = (0.55f + 0.45f * rc.glow) * flick)
            for (sx in listOf(-1f, 1f)) {
                scratchPath.apply {
                    rewind()
                    moveTo(c.x + sx * r * 0.32f, c.y - r * 0.32f); lineTo(c.x + sx * r * 0.14f, c.y - r * 0.05f); lineTo(c.x + sx * r * 0.5f, c.y - r * 0.05f); close()
                }
                drawPath(scratchPath, face)
            }
            scratchPath.apply {
                rewind()
                moveTo(c.x - r * 0.48f, c.y + r * 0.15f); lineTo(c.x - r * 0.24f, c.y + r * 0.28f); lineTo(c.x, c.y + r * 0.18f)
                lineTo(c.x + r * 0.24f, c.y + r * 0.28f); lineTo(c.x + r * 0.48f, c.y + r * 0.15f); lineTo(c.x, c.y + r * 0.5f); close()
            }
            drawPath(scratchPath, face)
            if (rc.night) bulb(rc, c, r * 0.25f * flick, glowC, 1.2f, 0.5f)
        }
    }

    /** A small swarm of bat cut-outs around a blank stretch of wall. */
    private fun DrawScope.bats(rc: RC, c: Offset, color: Color, seed: Int) {
        val span = max(rc.ft(0.9f), rc.w * 0.022f)
        val col = color.copy(alpha = 0.9f)
        for (k in 0 until 4) {
            val p = c + Offset((hash(k, seed + 50) - 0.5f) * span * 5f, (hash(k, seed + 51) - 0.5f) * span * 3f)
            val s = span * (0.6f + 0.5f * hash(k, seed + 52))
            scratchPath.apply {
                rewind()
                moveTo(p.x - s, p.y - s * 0.35f); quadraticTo(p.x - s * 0.55f, p.y - s * 0.05f, p.x - s * 0.15f, p.y - s * 0.12f)
                lineTo(p.x, p.y - s * 0.3f); lineTo(p.x + s * 0.15f, p.y - s * 0.12f)
                quadraticTo(p.x + s * 0.55f, p.y - s * 0.05f, p.x + s, p.y - s * 0.35f)
                quadraticTo(p.x + s * 0.7f, p.y + s * 0.15f, p.x + s * 0.45f, p.y + s * 0.05f)
                quadraticTo(p.x + s * 0.2f, p.y + s * 0.3f, p.x, p.y + s * 0.15f)
                quadraticTo(p.x - s * 0.2f, p.y + s * 0.3f, p.x - s * 0.45f, p.y + s * 0.05f)
                quadraticTo(p.x - s * 0.7f, p.y + s * 0.15f, p.x - s, p.y - s * 0.35f); close()
            }
            drawPath(scratchPath, col)
        }
    }

    /** Stretched cobweb over a shrub: radial threads plus sagging rings. */
    private fun DrawScope.web(rc: RC, e: com.twinkletrim.app.data.Ellipse, color: Color, seed: Int) {
        val c = Offset(e.cx * rc.w, (e.cy - e.ry * 0.2f) * rc.h); val rx = e.rx * rc.w; val ry = e.ry * rc.h
        val a = if (rc.night) 0.35f else 0.7f
        val th = max(0.8f, rc.w * 0.0012f)
        val spokes = 9
        val ends = (0 until spokes).map { k -> val ang = k * 2 * PI.toFloat() / spokes + hash(seed, 60); Offset(cos(ang) * rx * 0.95f, sin(ang) * ry * 0.85f) }
        val lineCol = color.copy(alpha = a)
        val stroke = Stroke(th)
        for (v in ends) drawLine(lineCol, c, c + v, th)
        scratchPath.rewind()
        for (ring in 1..3) {
            val f = ring / 3.6f
            for (k in 0 until spokes) {
                val p0 = c + ends[k] * f; val p1 = c + ends[(k + 1) % spokes] * f; val m = (p0 + p1) / 2f
                val sag = (c - m) * 0.12f
                scratchPath.moveTo(p0.x, p0.y); scratchPath.quadraticTo(m.x + sag.x, m.y + sag.y, p1.x, p1.y)
            }
        }
        drawPath(scratchPath, lineCol, style = stroke)
        drawCircle(Color(0xFF111111), max(2f, rx * 0.06f), c + ends[seed % spokes] * 0.55f)
    }

    /** Half-round pleated flag fans hung at intervals along a rail or beam. */
    private fun DrawScope.bunting(rc: RC, pts: List<Offset>, colors: List<Color>, seed: Int) {
        val R = max(rc.ft(1.5f), rc.w * 0.03f)
        val red = colors.getOrElse(0) { Color(0xFFC8102E) }; val white = colors.getOrElse(1) { Color.White }; val blue = colors.getOrElse(2) { Color(0xFF0A3161) }
        val dim = if (rc.night) 0.55f else 1f
        fun d(c: Color) = Color(c.red * dim, c.green * dim, c.blue * dim)
        for ((p, _, _) in sample(pts, R * 3.2f, R * 1.6f)) {
            for (band in 0 until 5) {
                val rr = R * (1f - band * 0.16f)
                drawArc(d(if (band == 4) blue else if (band % 2 == 0) red else white), 0f, 180f, true, Offset(p.x - rr, p.y - rr), Size(rr * 2, rr * 2))
            }
            for (k in 1 until 6) { val ang = k * PI.toFloat() / 6; drawLine(Color.Black.copy(alpha = 0.12f), p, p + Offset(cos(ang) * R, sin(ang) * R), 1f) }
            drawCircle(d(white), R * 0.1f, p + Offset(0f, R * 0.18f))
        }
    }

    private fun DrawScope.silhouette(rc: RC, r: androidx.compose.ui.geometry.Rect, seed: Int) {
        val c = Color(0xFF0A0A0A).copy(alpha = 0.85f)
        val cx = r.center.x; val b = r.bottom - r.height * 0.05f; val hh = r.height * 0.75f; val ww = r.width * 0.55f
        for (k in 0 until 3) {
            val top = b - hh + hh * k * 0.28f; val half = ww * (0.35f + k * 0.22f) / 2
            scratchPath.apply { rewind(); moveTo(cx, top); lineTo(cx + half, top + hh * 0.4f); lineTo(cx - half, top + hh * 0.4f); close() }
            drawPath(scratchPath, c)
        }
        drawRect(c, Offset(cx - ww * 0.06f, b - hh * 0.1f), Size(ww * 0.12f, hh * 0.1f))
    }

    private fun DrawScope.wreathAt(rc: RC, c: Offset, R: Float, colors: List<Color>, seed: Int) {
        val band = R * 0.42f
        val n = (R * 2.2f).toInt().coerceIn(30, 180)
        val amb = if (rc.night) 0.45f else 1f
        for (i in 0 until n) {
            val a = i * 6.283f / n + hash(i, seed) * 0.2f
            val d = R - band / 2 + (hash(i, seed + 1) - 0.5f) * band
            val col = greens[i % greens.size]
            drawCircle(col.copy(red = col.red * amb, green = col.green * amb, blue = col.blue * amb), band * (0.22f + 0.18f * hash(i, seed + 2)), c + Offset(cos(a) * d, sin(a) * d))
        }
        val lights = max(10, (R / (rc.baseR * 1.8f)).toInt().coerceAtMost(28))
        val lc = colors.getOrNull(1) ?: Color(0xFFFFC46B)
        for (i in 0 until lights) {
            val a = i * 6.283f / lights + seed
            val d = R - band / 2 + (hash(i, seed + 5) - 0.5f) * band * 0.7f
            bulb(rc, c + Offset(cos(a) * d, sin(a) * d), max(1.2f, R * 0.045f), lc, 0.6f, twinkle(rc, i, seed + 11, 0.5f, 2.5f))
        }
    }

    private fun DrawScope.wreaths(rc: RC, l: ResolvedLayer, colors: List<Color>) {
        val g = rc.geometry
        val realR = rc.ft(1f) * l.item.render.bulbSize
        val list = rc.wreaths.getOrPut(l.surface) { mutableListOf() }
        when (l.surface) {
            "WINDOWS" -> g.windows.forEachIndexed { i, w ->
                if (hash(i, 3) > l.density + 0.001f) return@forEachIndexed
                val r = rc.rect(w); val R = min(realR, min(r.width * 0.42f, r.height * 0.36f))
                val c = Offset(r.center.x, r.top + r.height * 0.42f)
                wreathAt(rc, c, R, colors, i); list += c to R
            }
            "DOOR" -> g.doors.firstOrNull()?.let { d ->
                val r = rc.rect(d); val R = min(realR, r.width * 0.36f)
                val c = Offset(r.center.x, r.top + r.height * 0.27f)
                wreathAt(rc, c, R, colors, 99); list += c to R
            }
            else -> Surfaces.anchors(g, l.surface).take(1).forEach { p ->
                val c = rc.o(p); val R = max(realR, rc.w * 0.03f)
                wreathAt(rc, c, R, colors, 42); list += c to R
            }
        }
    }

    private fun DrawScope.bow(rc: RC, c: Offset, s: Float, colors: List<Color>, plaid: Boolean) {
        val col = colors.first()
        val dark = col.copy(red = col.red * 0.6f, green = col.green * 0.6f, blue = col.blue * 0.6f)
        val amb = if (rc.night) 0.55f else 1f
        fun shade(c0: Color) = c0.copy(red = c0.red * amb, green = c0.green * amb, blue = c0.blue * amb)
        // tails
        val darkShaded = shade(dark)
        for (sx in listOf(-1f, 1f)) {
            scratchPath.apply { rewind(); moveTo(c.x, c.y); lineTo(c.x + sx * s * 0.55f, c.y + s * 1.1f); lineTo(c.x + sx * s * 0.25f, c.y + s * 1.0f); close() }
            drawPath(scratchPath, darkShaded)
        }
        // loops
        for (sx in listOf(-1f, 1f)) {
            rotate(degrees = sx * 18f, pivot = c) {
                drawOval(shade(col), topLeft = Offset(c.x + (if (sx < 0) -s * 1.05f else s * 0.05f), c.y - s * 0.38f), size = Size(s, s * 0.76f))
                drawOval(shade(dark), topLeft = Offset(c.x + (if (sx < 0) -s * 0.7f else s * 0.25f), c.y - s * 0.15f), size = Size(s * 0.45f, s * 0.3f))
            }
        }
        if (plaid) {
            val k = colors.getOrNull(1) ?: Color.Black
            for (j in -2..2) {
                drawLine(shade(k).copy(alpha = 0.7f), Offset(c.x - s, c.y + j * s * 0.15f), Offset(c.x + s, c.y + j * s * 0.15f), s * 0.06f)
            }
        }
        drawCircle(shade(dark), s * 0.2f, c)
        drawCircle(Color.White.copy(alpha = 0.25f), s * 0.08f, c + Offset(-s * 0.05f, -s * 0.05f))
    }

    private fun DrawScope.bows(rc: RC, l: ResolvedLayer, colors: List<Color>) {
        val s = max(rc.ft(0.45f), rc.w * 0.012f)
        val plaid = l.item.render.pattern == "PLAID"
        val anchors = rc.wreaths[l.surface]
        if (!anchors.isNullOrEmpty()) {
            anchors.forEach { (c, R) -> bow(rc, c + Offset(0f, R * 0.78f), min(s, R * 0.55f), colors, plaid) }
            return
        }
        when (l.surface) {
            "WINDOWS" -> rc.geometry.windows.forEach { w -> val r = rc.rect(w); bow(rc, Offset(r.center.x, r.top - s * 0.3f), min(s, r.width * 0.3f), colors, plaid) }
            "DOOR" -> rc.geometry.doors.firstOrNull()?.let { val r = rc.rect(it); bow(rc, Offset(r.center.x, r.top - s * 0.2f), s, colors, plaid) }
            else -> {
                val hp = rc.hangPoints[l.surface]
                (hp ?: Surfaces.lines(rc.geometry, l.surface).flatMap { line -> sample(line.map(rc::o), rc.ft(4f)).map { it.first } })
                    .forEach { bow(rc, it, s * 0.8f, colors, plaid) }
            }
        }
    }

    private fun DrawScope.garlandBlobs(rc: RC, pts: List<Offset>, thick: Float, seed: Int, lights: Color?) {
        val amb = if (rc.night) 0.42f else 1f
        sample(pts, thick * 0.32f).forEachIndexed { i, (c, tan, _) ->
            val n = Offset(-tan.y, tan.x)
            val j = (hash(i, seed) - 0.5f) * thick * 0.6f
            val col = greens[i % greens.size]
            drawCircle(col.copy(red = col.red * amb, green = col.green * amb, blue = col.blue * amb), thick * (0.38f + 0.2f * hash(i, seed + 1)), c + n * j)
        }
        if (lights != null) sample(pts, max(thick * 1.1f, rc.baseR * 3f), thick * 0.5f).forEachIndexed { i, (c, tan, _) ->
            val n = Offset(-tan.y, tan.x)
            bulb(rc, c + n * ((hash(i, seed + 4) - 0.5f) * thick * 0.7f), max(1.3f, rc.baseR * 0.5f), lights, 0.7f, twinkle(rc, i, seed + 8, 0.55f, 2.8f))
        }
    }

    private fun DrawScope.doorGarland(rc: RC, r: androidx.compose.ui.geometry.Rect, colors: List<Color>) {
        val th = max(rc.ft(0.75f), r.width * 0.16f)
        val pad = th * 0.45f
        val pts = listOf(Offset(r.left - pad, r.bottom), Offset(r.left - pad, r.top - pad), Offset(r.right + pad, r.top - pad), Offset(r.right + pad, r.bottom))
        garlandBlobs(rc, pts, th, 5, colors.getOrNull(1) ?: Color(0xFFFFC46B))
    }

    private fun DrawScope.garlandAlong(rc: RC, pts: List<Offset>, colors: List<Color>, seed: Int) =
        garlandBlobs(rc, pts, max(rc.ft(0.6f), rc.w * 0.012f), seed, colors.getOrNull(1))

    private fun DrawScope.swags(rc: RC, pts: List<Offset>, colors: List<Color>, surface: String, seed: Int) {
        val hang = sample(pts, max(rc.ft(3.5f), rc.w * 0.04f)).map { it.first } + listOfNotNull(pts.lastOrNull())
        rc.hangPoints.getOrPut(surface) { mutableListOf() }.addAll(hang)
        val th = max(rc.ft(0.5f), rc.w * 0.01f)
        for ((a, b) in hang.zipWithNext()) {
            val sag = hypot(b.x - a.x, b.y - a.y) * 0.22f
            val curve = (0..16).map { k -> val t = k / 16f; Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t + sag * 4 * t * (1 - t)) }
            garlandBlobs(rc, curve, th, seed, Color(0xFFFFC970))
        }
    }

    private fun DrawScope.star(rc: RC, c: Offset, color: Color, spec: com.twinkletrim.app.data.RenderSpec) {
        val R = max(rc.ft(1.1f) * spec.bulbSize, rc.w * 0.028f)
        val pts = spec.points.coerceIn(5, 10)
        val bm = if (rc.night) BlendMode.Plus else BlendMode.SrcOver
        drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.45f * rc.glow), Color.Transparent), c, R * 2.6f), R * 2.6f, c, blendMode = bm)
        val poly = (0 until pts * 2).map { k ->
            val a = -PI.toFloat() / 2 + k * PI.toFloat() / pts
            val rr = if (k % 2 == 0) R else R * (if (pts > 6) 0.35f else 0.45f)
            c + Offset(cos(a) * rr, sin(a) * rr)
        }
        scratchPath.apply { rewind(); moveTo(poly[0].x, poly[0].y); for (i in 1 until poly.size) lineTo(poly[i].x, poly[i].y); close() }
        drawPath(scratchPath, color.copy(alpha = 0.25f + 0.25f * rc.glow))
        drawPath(scratchPath, Color(0xFFB8B8B8).copy(alpha = if (rc.night) 0.2f else 0.8f), style = Stroke(max(1f, R * 0.04f)))
        sample(poly + poly.first(), max(rc.baseR * 2.4f, R * 0.18f)).forEachIndexed { i, (p, _, _) ->
            bulb(rc, p, rc.baseR * 0.75f, color, 0.9f, 0.85f + 0.15f * twinkle(rc, i, 55))
        }
    }

    private fun DrawScope.snowflake(rc: RC, c: Offset, color: Color, seed: Int) {
        val R = max(rc.ft(1f), rc.w * 0.025f)
        val bm = if (rc.night) BlendMode.Plus else BlendMode.SrcOver
        val pulse = 0.8f + 0.2f * sin(rc.t * 1.3f + seed)
        val wide = max(2f, R * 0.09f)
        for (k in 0 until 6) {
            val a = k * PI.toFloat() / 3 + PI.toFloat() / 2
            val tip = c + Offset(cos(a) * R, sin(a) * R)
            drawLine(color.copy(alpha = 0.25f * rc.glow * pulse), c, tip, wide * 3, StrokeCap.Round, blendMode = bm)
            drawLine(color.copy(alpha = 0.6f + 0.4f * rc.glow), c, tip, wide, StrokeCap.Round)
            for (f in listOf(0.45f, 0.7f)) {
                val mid = c + Offset(cos(a) * R * f, sin(a) * R * f)
                for (s in listOf(-1f, 1f)) {
                    val b = a + s * 0.75f
                    drawLine(color.copy(alpha = 0.6f + 0.4f * rc.glow), mid, mid + Offset(cos(b) * R * 0.28f, sin(b) * R * 0.28f), wide * 0.8f, StrokeCap.Round)
                }
            }
            bulb(rc, tip, rc.baseR * 0.6f, color, 0.8f, pulse)
        }
    }

    private fun DrawScope.columnWrap(rc: RC, line: List<Offset>, colors: List<Color>, candy: Boolean, seed: Int) {
        if (line.size < 2) return
        val b = line.first(); val t = line.last()
        val len = hypot(t.x - b.x, t.y - b.y)
        val half = max(rc.ft(0.45f), rc.w * 0.006f)
        val turns = (len / (half * 5f)).coerceIn(3f, 9f)
        val n = 90
        val segs = ArrayList<List<Offset>>()
        var cur = ArrayList<Offset>()
        for (k in 0..n) {
            val u = k / n.toFloat()
            val ang = u * turns * 2 * PI.toFloat()
            if (cos(ang) > -0.2f) {
                cur += Offset(b.x + (t.x - b.x) * u + sin(ang) * half, b.y + (t.y - b.y) * u)
            } else if (cur.isNotEmpty()) {
                if (cur.size > 1) segs += cur
                cur = ArrayList()
            }
        }
        if (cur.size > 1) segs += cur
        if (candy) {
            segs.forEach { s -> drawPathLine(s, colors.first().let { if (rc.night) it.copy(red = it.red * 0.5f, green = it.green * 0.5f, blue = it.blue * 0.5f) else it }, half * 0.8f) }
            segs.forEachIndexed { si, s -> sample(s, rc.baseR * 3f).forEachIndexed { i, (p, _, _) -> bulb(rc, p, rc.baseR * 0.5f, colors.getOrNull(1) ?: Color.White, 0.7f, twinkle(rc, i + si * 50, seed)) } }
        } else {
            segs.forEach { s -> garlandBlobs(rc, s, half * 0.9f, seed, colors.getOrNull(1) ?: Color(0xFFFFC970)) }
        }
    }

    private fun DrawScope.doorRibbon(rc: RC, r: androidx.compose.ui.geometry.Rect, colors: List<Color>) {
        val col = colors.first().let { if (rc.night) it.copy(red = it.red * 0.6f, green = it.green * 0.5f, blue = it.blue * 0.5f) else it }
        val gold = colors.getOrNull(1) ?: Color(0xFFD4AF37)
        val bw = r.width * 0.17f
        val hy = r.top + r.height * 0.42f
        drawRect(col, Offset(r.center.x - bw / 2, r.top), Size(bw, r.height))
        drawRect(col, Offset(r.left, hy - bw / 2), Size(r.width, bw))
        listOf(r.center.x - bw / 2, r.center.x + bw / 2).forEach { x -> drawLine(gold, Offset(x, r.top), Offset(x, r.bottom), max(1f, bw * 0.08f)) }
        bow(rc, Offset(r.center.x, hy), r.width * 0.3f, listOf(colors.first()), false)
    }

    private fun DrawScope.ornaments(rc: RC, pts: List<Offset>, colors: List<Color>, seed: Int) {
        val step = max(rc.ft(2.2f), rc.w * 0.025f)
        val R = max(rc.ft(0.28f), rc.w * 0.008f)
        sample(pts, step, step * 0.5f).forEachIndexed { i, (top, _, _) ->
            val drop = R * (2.5f + 4f * hash(i, seed + 2))
            val c = top + Offset(0f, drop)
            val sway = sin(rc.t * 1.2f + i) * R * 0.15f
            drawLine(Color(0xFFCCCCCC).copy(alpha = 0.5f), top, c + Offset(sway, -R), 1f)
            val col = colors[i % colors.size]
            val amb = if (rc.night) 0.55f else 1f
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.8f * amb), col.copy(red = col.red * amb, green = col.green * amb, blue = col.blue * amb), col.copy(red = col.red * 0.4f * amb, green = col.green * 0.4f * amb, blue = col.blue * 0.4f * amb)), c + Offset(sway - R * 0.35f, -R * 0.35f), R * 1.4f), R, c + Offset(sway, 0f))
            drawRect(Color(0xFFBFA14A), Offset(c.x + sway - R * 0.25f, c.y - R * 1.15f), Size(R * 0.5f, R * 0.25f))
        }
    }

    private fun DrawScope.spheres(rc: RC, pts: List<Offset>, color: Color, seed: Int) {
        val step = max(rc.ft(5f), rc.w * 0.06f)
        val R = max(rc.ft(0.6f), rc.w * 0.014f)
        sample(pts, step, step * 0.5f).forEachIndexed { i, (top, _, _) ->
            val c = top + Offset(0f, R * (2f + 1.5f * hash(i, seed + 6)))
            drawLine(Color(0xFF333333).copy(alpha = 0.5f), top, c - Offset(0f, R), 1f)
            val bm = if (rc.night) BlendMode.Plus else BlendMode.SrcOver
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.5f * rc.glow), Color.Transparent), c, R * 2.2f), R * 2.2f, c, blendMode = bm)
            for (k in 0 until 26) {
                val a = hash(k, i + seed) * 6.283f; val d = kotlin.math.sqrt(hash(k, i + seed + 1)) * R
                bulb(rc, c + Offset(cos(a) * d, sin(a) * d), max(1f, R * 0.08f), color, 0.4f, twinkle(rc, k + i * 30, seed, 0.6f, 3f))
            }
        }
    }

    private fun lerpColor(a: Color, b: Color, t: Float) = Color(a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t, 1f)
}

/** Lighting the house itself: night filter for photos, interior window glow. */
object Ambient {
    fun matrix(a: Ambience): androidx.compose.ui.graphics.ColorMatrix? = when (a) {
        Ambience.DAY -> null
        Ambience.DUSK -> androidx.compose.ui.graphics.ColorMatrix(floatArrayOf(
            0.52f, 0.03f, 0f, 0f, 0f, 0f, 0.48f, 0.03f, 0f, 0f, 0.02f, 0.05f, 0.62f, 0f, 10f, 0f, 0f, 0f, 1f, 0f))
        Ambience.NIGHT -> androidx.compose.ui.graphics.ColorMatrix(floatArrayOf(
            0.19f, 0.02f, 0f, 0f, 0f, 0f, 0.21f, 0.02f, 0f, 2f, 0.02f, 0.04f, 0.33f, 0f, 9f, 0f, 0f, 0f, 1f, 0f))
    }

    fun DrawScope.windowGlow(rc: RC) {
        if (!rc.night) return
        rc.geometry.windows.forEachIndexed { i, w ->
            val r = rc.rect(w)
            val warm = if (i % 3 == 1) Color(0xFFFFB86B) else Color(0xFFFFD48A)
            val a = 0.55f * rc.glow
            drawRect(Brush.verticalGradient(listOf(warm.copy(alpha = a * 0.75f), warm.copy(alpha = a)), r.top, r.bottom), r.topLeft, r.size, blendMode = BlendMode.Plus)
        }
        rc.geometry.doors.forEach { d ->
            val r = rc.rect(d)
            drawCircle(Brush.radialGradient(listOf(Color(0xFFFFC46B).copy(alpha = 0.35f * rc.glow), Color.Transparent), Offset(r.center.x, r.top), r.width), r.width, Offset(r.center.x, r.top), blendMode = BlendMode.Plus)
        }
    }

    fun DrawScope.vignette(rc: RC) {
        if (!rc.night) return
        drawRect(Brush.radialGradient(listOf(Color.Transparent, Color(0xFF02040C).copy(alpha = 0.55f * rc.glow)), Offset(rc.w / 2, rc.h * 0.55f), max(rc.w, rc.h) * 0.75f))
    }
}
