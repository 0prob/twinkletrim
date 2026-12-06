package com.twinkletrim.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.twinkletrim.app.render.Scene3D.hashF
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Brand palette, sampled from the TwinkleTrim logo. */
object Brand {
    val Night = Color(0xFF0B0E2A)   // deepest background
    val Indigo = Color(0xFF1C1F5C)  // logo tile top
    val Plum = Color(0xFF2B1D4E)    // logo tile bottom
    val Sheet = Color(0xFF14173F)
    val Snow = Color(0xFFF4F7FF)    // neon outline white
}
val TrimGreen = Color(0xFF3DDC6E)
val StarGold = Color(0xFFFFD34D)
private val BulbColors = listOf(Color(0xFFFF3B3B), Color(0xFF2EE06A), Color(0xFFFFC233), Color(0xFF3D8BFF), Color(0xFFFF3B3B), Color(0xFF2EE06A))

/** "Twinkle" white + "Trim" green, as in the logo. */
@Composable
fun Wordmark(size: TextUnit, modifier: Modifier = Modifier) {
    Text(buildAnnotatedString {
        withStyle(SpanStyle(color = Color.White)) { append("Twinkle") }
        withStyle(SpanStyle(color = TrimGreen)) { append("Trim") }
    }, style = TextStyle(fontSize = size, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp), modifier = modifier)
}

@Composable
internal fun clock(): androidx.compose.runtime.State<Float> {
    val t = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { val s = withFrameNanos { it }; while (true) withFrameNanos { t.floatValue = (it - s) / 1e9f } }
    return t
}

/**
 * The animated neon-house mark (loader + hero logo): bulbs twinkle, the star flares,
 * and a spark races along the dashed swoosh leaving glitter — a 3 s loop like the brand GIF.
 */
@Composable
fun AnimatedLogo(modifier: Modifier = Modifier, wordmark: Boolean = true) {
    val time = clock()
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(1.25f)) { drawNeonHouse(time.value) }
        if (wordmark) {
            Wordmark(34.sp, Modifier.offset(y = (-6).dp))
            Canvas(Modifier.fillMaxWidth(0.62f).aspectRatio(6f)) { drawSwoosh(time.value) }
        }
    }
}

fun DrawScope.drawNeonHouse(t: Float) {
    val w = size.width; val h = size.height
    val u = minOf(w, h * 1.25f) // unit
    val ox = (w - u) / 2; val oy = (h - u / 1.25f) / 2
    fun p(x: Float, y: Float) = Offset(ox + x * u, oy + y * u)
    val loop = (t % 3f) / 3f
    val white = Color(0xFFF4F7FF)
    val neon = Stroke(width = u * 0.018f, cap = StrokeCap.Round)
    val halo = Stroke(width = u * 0.045f, cap = StrokeCap.Round)

    fun glowPath(path: Path, c: Color) {
        drawPath(path, c.copy(alpha = 0.10f), style = halo, blendMode = BlendMode.Plus)
        drawPath(path, c, style = neon)
    }
    // ---- house outline
    val apex = p(.5f, .2f); val le = p(.2f, .52f); val re = p(.8f, .52f)
    glowPath(Path().apply { moveTo(le.x, le.y); lineTo(apex.x, apex.y); lineTo(re.x, re.y) }, white)
    glowPath(Path().apply { moveTo(p(.27f, .47f).x, p(.27f, .47f).y); lineTo(p(.27f, .76f).x, p(.27f, .76f).y) }, white)
    glowPath(Path().apply { moveTo(p(.73f, .47f).x, p(.73f, .47f).y); lineTo(p(.73f, .76f).x, p(.73f, .76f).y) }, white)
    glowPath(Path().apply { moveTo(p(.44f, .76f).x, p(.44f, .76f).y); lineTo(p(.44f, .58f).x, p(.44f, .58f).y); lineTo(p(.56f, .58f).x, p(.56f, .58f).y); lineTo(p(.56f, .76f).x, p(.56f, .76f).y) }, white)
    glowPath(Path().apply { moveTo(p(.635f, .325f).x, p(.635f, .325f).y); lineTo(p(.635f, .25f).x, p(.635f, .25f).y); lineTo(p(.68f, .25f).x, p(.68f, .25f).y); lineTo(p(.68f, .375f).x, p(.68f, .375f).y) }, white)

    // ---- two sagging bulb strands under each roof slope
    for (side in listOf(-1f, 1f)) {
        val a = Offset(apex.x + side * u * 0.01f, apex.y + u * 0.02f)
        val b = if (side < 0) Offset(le.x + u * 0.015f, le.y + u * 0.05f) else Offset(re.x - u * 0.015f, re.y + u * 0.05f)
        val scallops = 3
        val wire = Path(); wire.moveTo(a.x, a.y)
        val pts = ArrayList<Offset>()
        for (k in 0..60) {
            val f = k / 60f
            val sag = sin(f * scallops * PI.toFloat()).let { kotlin.math.abs(it) } * u * 0.045f
            val q = Offset(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f + sag)
            pts += q; wire.lineTo(q.x, q.y)
        }
        drawPath(wire, Color(0xFF1E6B3A), style = Stroke(u * 0.008f))
        val n = 9
        for (i in 0 until n) {
            val f = (i + 0.5f) / n
            val idx = (f * 60).toInt().coerceIn(1, 59)
            val c = pts[idx]; val tan = pts[idx + 1] - pts[idx - 1]
            val ang = atan2(tan.y, tan.x) * 180f / PI.toFloat() + 90f
            val col = BulbColors[(i + if (side > 0) 3 else 0) % BulbColors.size]
            val tw = 0.7f + 0.3f * sin(t * 3.2f + i * 1.7f + side)
            val r = u * 0.022f
            val bc = c + Offset(0f, r * 0.6f)
            drawCircle(Brush.radialGradient(listOf(col.copy(alpha = 0.55f * tw), Color.Transparent), bc, r * 3.2f), r * 3.2f, bc, blendMode = BlendMode.Plus)
            rotate(ang, bc) {
                drawOval(col.copy(alpha = 0.6f + 0.4f * tw), Offset(bc.x - r * 0.62f, bc.y - r), androidx.compose.ui.geometry.Size(r * 1.24f, r * 2f))
                drawOval(Color.White.copy(alpha = 0.55f * tw), Offset(bc.x - r * 0.22f, bc.y - r * 0.55f), androidx.compose.ui.geometry.Size(r * 0.44f, r * 0.8f))
            }
        }
    }
    // ---- star with a flare at loop start
    val flare = max(0f, 1f - kotlin.math.abs(loop - 0.22f) / 0.18f)
    val sc = p(.5f, .125f); val R = u * 0.055f
    drawCircle(Brush.radialGradient(listOf(StarGold.copy(alpha = 0.35f + 0.5f * flare), Color.Transparent), sc, R * (2.2f + 3f * flare)), R * (2.2f + 3f * flare), sc, blendMode = BlendMode.Plus)
    if (flare > 0.05f) for (k in 0 until 8) {
        val ang = k * PI.toFloat() / 4 + t * 0.4f
        val len = R * (1.6f + 2.2f * flare) * (if (k % 2 == 0) 1f else 0.6f)
        drawLine(StarGold.copy(alpha = 0.5f * flare), sc, sc + Offset(cos(ang), sin(ang)) * len, u * 0.006f, StrokeCap.Round, blendMode = BlendMode.Plus)
    }
    val star = Path().apply {
        for (k in 0 until 10) {
            val ang = -PI.toFloat() / 2 + k * PI.toFloat() / 5
            val rr = if (k % 2 == 0) R else R * 0.45f
            val q = sc + Offset(cos(ang) * rr, sin(ang) * rr)
            if (k == 0) moveTo(q.x, q.y) else lineTo(q.x, q.y)
        }
        close()
    }
    drawPath(star, StarGold.copy(alpha = 0.25f))
    drawPath(star, StarGold, style = Stroke(u * 0.014f, join = androidx.compose.ui.graphics.StrokeJoin.Round))

    // ---- background stars
    for (i in 0 until 26) {
        val q = Offset(ox + hashF(i, 21) * u, oy + hashF(i, 22) * u * 0.7f)
        val tw = 0.3f + 0.7f * (0.5f + 0.5f * sin(t * (1.2f + hashF(i, 23) * 2) + i))
        drawCircle(Color.White.copy(alpha = 0.5f * tw), u * 0.003f + hashF(i, 24) * u * 0.003f, q)
    }
}

fun DrawScope.drawSwoosh(t: Float) {
    val w = size.width; val h = size.height
    val path = Path().apply {
        moveTo(w * 0.02f, h * 0.85f)
        cubicTo(w * 0.2f, h * 0.0f, w * 0.45f, h * 0.15f, w * 0.65f, h * 0.55f)
        cubicTo(w * 0.8f, h * 0.85f, w * 0.95f, h * 0.65f, w * 0.98f, h * 0.05f)
    }
    drawPath(path, Color.White.copy(alpha = 0.85f), style = Stroke(h * 0.07f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(h * 0.18f, h * 0.16f))))
    val loop = (t % 3f) / 3f
    val pr = ((loop - 0.3f) / 0.6f)
    if (pr in 0f..1f) {
        val pm = PathMeasure().apply { setPath(path, false) }
        val head = pm.getPosition(pm.length * pr)
        for (k in 0 until 14) {
            val back = pm.getPosition((pm.length * (pr - k * 0.02f)).coerceAtLeast(0f))
            val j = Offset((hashF(k, (t * 10).toInt()) - 0.5f) * h * 0.5f, (hashF(k + 9, (t * 10).toInt()) - 0.5f) * h * 0.5f)
            drawCircle(StarGold.copy(alpha = (1f - k / 14f) * 0.8f), h * 0.05f * (1f - k / 14f) + 1f, back + j, blendMode = BlendMode.Plus)
        }
        drawCircle(Brush.radialGradient(listOf(Color.White, StarGold.copy(alpha = 0.6f), Color.Transparent), head, h * 0.6f), h * 0.6f, head, blendMode = BlendMode.Plus)
    }
}
