package com.twinkletrim.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.twinkletrim.app.data.Geo
import com.twinkletrim.app.data.Http
import com.twinkletrim.app.data.LatLng
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan

/** Camera of the satellite map: centre in normalised Web-Mercator (0..1) and a fractional zoom. */
@Stable
class SatMapState(center: LatLng, zoom: Double) {
    var cx by mutableDoubleStateOf(wx(center.lng)); var cy by mutableDoubleStateOf(wy(center.lat))
    var zoom by mutableDoubleStateOf(zoom)
    val center get() = LatLng(lat(cy), lng(cx))
    fun moveTo(p: LatLng, z: Double = zoom) { cx = wx(p.lng); cy = wy(p.lat); zoom = z }

    companion object {
        fun wx(lng: Double) = (lng + 180.0) / 360.0
        fun wy(lat: Double): Double {
            val cl = Math.toRadians(lat.coerceIn(-85.05112878, 85.05112878))
            return (1 - ln(tan(cl) + 1 / kotlin.math.cos(cl)) / PI) / 2
        }
        fun lng(x: Double) = x * 360.0 - 180.0
        fun lat(y: Double) = Math.toDegrees(atan(sinh(PI * (1 - 2 * y))))
    }
}

/** One outline to draw (and hit-test) on the map. */
data class MapShape(val outline: List<LatLng>, val selected: Boolean = false)

private const val IMAGERY = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile"
private const val ROADS = "https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Transportation/MapServer/tile"
private const val PLACES = "https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Boundaries_and_Places/MapServer/tile"

/** Small in-memory tile cache shared by every map on screen. */
private object TileCache {
    val tiles = mutableStateMapOf<String, ImageBitmap>()
    private val loading = HashSet<String>()
    private val failedAt = HashMap<String, Long>()
    private val order = ArrayDeque<String>()
    fun get(key: String, url: String, scope: CoroutineScope): ImageBitmap? {
        tiles[key]?.let { return it }
        val now = System.currentTimeMillis()
        failedAt[key]?.let { if (now - it < 30_000L) return null else failedAt.remove(key) }
        if (loading.add(key)) scope.launch {
            try {
                val bmp = Http.getBitmap(url)?.asImageBitmap()
                if (bmp != null) {
                    tiles[key] = bmp; order.addLast(key)
                    while (order.size > 260) tiles.remove(order.removeFirst())
                } else {
                    if (failedAt.size > 256) failedAt.clear()
                    failedAt[key] = System.currentTimeMillis()
                }
            } finally {
                loading.remove(key)
            }
        }
        return null
    }
}

/**
 * Free, scrollable satellite map (Esri World Imagery tiles + road/place labels): drag to pan,
 * pinch / double-tap to zoom, tap to pick. [onIdle] fires when the camera settles (to load outlines).
 */
@OptIn(FlowPreview::class)
@Composable
fun SatMap(
    state: SatMapState,
    shapes: List<MapShape>,
    modifier: Modifier = Modifier,
    onIdle: (LatLng, Double) -> Unit = { _, _ -> },
    onTap: (LatLng, MapShape?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    // zoom is in standard web-map terms (256 dp tiles); fetch sharper tiles on dense screens
    val dens = androidx.compose.ui.platform.LocalDensity.current.density.toDouble()
    var w by remember { mutableDoubleStateOf(0.0) }; var h by remember { mutableDoubleStateOf(0.0) }
    LaunchedEffect(state) {
        snapshotFlow { Triple(state.cx, state.cy, state.zoom) }.debounce(450).collect { onIdle(state.center, state.zoom) }
    }
    fun worldPx() = 256.0 * dens * 2.0.pow(state.zoom)
    fun toScreen(p: LatLng) = Offset(((SatMapState.wx(p.lng) - state.cx) * worldPx() + w / 2).toFloat(), ((SatMapState.wy(p.lat) - state.cy) * worldPx() + h / 2).toFloat())
    fun toLatLng(o: Offset) = LatLng(SatMapState.lat(state.cy + (o.y - h / 2) / worldPx()), SatMapState.lng(state.cx + (o.x - w / 2) / worldPx()))
    fun zoomAbout(f: Offset, factor: Double) {
        val before = toLatLng(f)
        state.zoom = (state.zoom + log2(factor)).coerceIn(2.0, 21.0)
        val after = toLatLng(f) // keep the point under the fingers fixed
        state.cx = (state.cx + SatMapState.wx(before.lng) - SatMapState.wx(after.lng)).coerceIn(0.0, 1.0)
        state.cy = (state.cy + SatMapState.wy(before.lat) - SatMapState.wy(after.lat)).coerceIn(0.0, 1.0)
    }
    Box(modifier.onSizeChanged { w = it.width.toDouble(); h = it.height.toDouble() }
        .pointerInput(state) {
            detectTransformGestures { centroid, pan, zoom, _ ->
                if (zoom != 1f) zoomAbout(centroid, zoom.toDouble())
                state.cx = (state.cx - pan.x / worldPx()).coerceIn(0.0, 1.0); state.cy = (state.cy - pan.y / worldPx()).coerceIn(0.0, 1.0)
            }
        }
        .pointerInput(state) {
            // Mouse wheel (emulator, Chromebook, desktop mode): half a zoom level per notch, about the cursor.
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent()
                    if (e.type != PointerEventType.Scroll) continue
                    val c = e.changes.firstOrNull() ?: continue
                    val dy = c.scrollDelta.y
                    if (dy != 0f) { zoomAbout(c.position, 2.0.pow(-0.5 * dy)); e.changes.forEach { it.consume() } }
                }
            }
        }
        .pointerInput(state, shapes) {
            detectTapGestures(onDoubleTap = { zoomAbout(it, 2.0) }) { t ->
                val ll = toLatLng(t)
                onTap(ll, shapes.lastOrNull { it.outline.size >= 3 && Geo.pointInPolygon(ll, it.outline) })
            }
        }) {
        val scratchPath = remember { Path() }
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Color(0xFF0B0E2A))
            val pz = state.zoom + log2(dens)
            val tz = floor(pz).toInt().coerceIn(3, 19)
            drawLayer(IMAGERY, tz, state, dens, scope, "i")
            if (state.zoom < 15.5) drawLayer(PLACES, tz.coerceAtMost(16), state, dens, scope, "p")
            if (state.zoom >= 12) drawLayer(ROADS, tz.coerceAtMost(19), state, dens, scope, "r")
            val selStroke = Stroke(2.5.dp.toPx())
            val normStroke = Stroke(1.4.dp.toPx())
            val wp = worldPx(); val hw = size.width / 2; val hh = size.height / 2
            val pad = 40f
            fun drawPass(selectedPass: Boolean) {
                for (sh in shapes) {
                    if (sh.selected != selectedPass || sh.outline.size < 3) continue
                    var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
                    var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
                    scratchPath.rewind()
                    for (i in sh.outline.indices) {
                        val ll = sh.outline[i]
                        val sx = ((SatMapState.wx(ll.lng) - state.cx) * wp + hw).toFloat()
                        val sy = ((SatMapState.wy(ll.lat) - state.cy) * wp + hh).toFloat()
                        if (sx < minX) minX = sx; if (sx > maxX) maxX = sx
                        if (sy < minY) minY = sy; if (sy > maxY) maxY = sy
                        if (i == 0) scratchPath.moveTo(sx, sy) else scratchPath.lineTo(sx, sy)
                    }
                    if (maxX < -pad || minX > size.width + pad || maxY < -pad || minY > size.height + pad) continue
                    scratchPath.close()
                    if (selectedPass) { drawPath(scratchPath, Gold.copy(alpha = 0.28f)); drawPath(scratchPath, Gold, style = selStroke) }
                    else { drawPath(scratchPath, Color.White.copy(alpha = 0.10f)); drawPath(scratchPath, Color.White.copy(alpha = 0.75f), style = normStroke) }
                }
            }
            drawPass(false)
            drawPass(true)
        }
        val uri = androidx.compose.ui.platform.LocalUriHandler.current
        Text("Powered by Esri · Esri, Vantor, Earthstar Geographics, GIS User Community · Esri, HERE, Garmin · © OpenStreetMap contributors",
            color = Color.White.copy(alpha = 0.6f), fontSize = 8.sp, lineHeight = 10.sp,
            modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color.Black.copy(alpha = 0.35f))
                .clickable { uri.openUri("https://www.openstreetmap.org/copyright") }.padding(horizontal = 4.dp, vertical = 2.dp))
    }
}

/** Tiles of one layer at integer zoom [tz], scaled to the fractional camera zoom; falls back to a cached parent tile while loading. */
private fun DrawScope.drawLayer(base: String, tz: Int, st: SatMapState, dens: Double, scope: CoroutineScope, tag: String) {
    val n = 1 shl tz
    val worldPx = 256.0 * dens * 2.0.pow(st.zoom)
    val tilePx = worldPx / n
    val left = st.cx * worldPx - size.width / 2; val top = st.cy * worldPx - size.height / 2
    val x0 = floor(left / tilePx).toInt(); val x1 = floor((left + size.width) / tilePx).toInt()
    val y0 = floor(top / tilePx).toInt().coerceAtLeast(0); val y1 = floor((top + size.height) / tilePx).toInt().coerceAtMost(n - 1)
    for (ty in y0..y1) for (txr in x0..x1) {
        val tx = ((txr % n) + n) % n
        val dx = (txr * tilePx - left); val dy = (ty * tilePx - top)
        val sz = IntSize(kotlin.math.ceil(tilePx).toInt() + 1, kotlin.math.ceil(tilePx).toInt() + 1)
        val img = TileCache.get("$tag/$tz/$ty/$tx", "$base/$tz/$ty/$tx", scope)
        if (img != null) { drawImage(img, IntOffset.Zero, IntSize(img.width, img.height), IntOffset(dx.toInt(), dy.toInt()), sz); continue }
        if (tag != "i") continue
        // parent tile (one or two levels up) as a blurry placeholder
        for (up in 1..3) {
            val pz = tz - up; if (pz < 0) break
            val f = 1 shl up
            val parent = TileCache.tiles["$tag/$pz/${ty / f}/${tx / f}"] ?: continue
            val sub = parent.width / f
            drawImage(parent, IntOffset((tx % f) * sub, (ty % f) * sub), IntSize(sub, sub), IntOffset(dx.toInt(), dy.toInt()), sz)
            break
        }
    }
}

