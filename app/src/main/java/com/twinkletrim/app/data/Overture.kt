package com.twinkletrim.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.sinh
import kotlin.math.tan

/** One Overture building: height/floors come from USGS lidar, Microsoft/Google ML or OSM. */
data class OvertureBuilding(
    val outline: List<LatLng>,
    val heightM: Double?,
    val floors: Int?,
    val roofShape: String?,
    val cls: String?,
    val heightSource: String?,
    val roofColor: String? = null,
    val facadeMaterial: String? = null,
    val roofMaterial: String? = null,
)

/**
 * Overture Maps buildings — free, keyless. Reads the public PMTiles archive straight from
 * Overture's bucket with HTTP range requests (one z14 tile ≈ 2 km square per lookup).
 */
object Overture {
    private const val BUCKET = "https://overturemaps-extras-us-west-2.s3.amazonaws.com"
    private const val Z = 14

    private class Archive(val url: String, val rootOff: Long, val rootLen: Long, val leafOff: Long, val dataOff: Long, val root: List<Entry>)
    private class Entry(val id: Long, val run: Long, val off: Long, val len: Long)
    private class Feature(val props: Map<String, Any?>, val ring: List<LatLng>)

    private val lock = Mutex()
    private var archive: Archive? = null
    private val tiles = LinkedHashMap<Long, List<Feature>>(16, 0.75f, true)
    private val leafDirs = LinkedHashMap<Long, List<Entry>>(32, 0.75f, true)

    suspend fun building(p: LatLng): OvertureBuilding? = withContext(Dispatchers.IO) {
        val feats = tile(p) ?: return@withContext null
        // Quick ~200 m lat/lng pre-filter skips >99% of buildings in a z14 tile before polygon math.
        var insideHit: Feature? = null
        var nearHit: Feature? = null; var nearDist = 15.0
        for (f in feats) {
            val ring = f.ring
            if (ring.size < 3) continue
            val r0 = ring[0]
            if (kotlin.math.abs(p.lat - r0.lat) > 0.002 || kotlin.math.abs(p.lng - r0.lng) > 0.003) continue
            if (Geo.pointInPolygon(p, ring)) { insideHit = f; break }
            val d = Geo.distanceM(p, Geo.centroid(ring))
            if (d < nearDist) { nearDist = d; nearHit = f }
        }
        val hit = insideHit ?: nearHit ?: return@withContext null
        val pr = hit.props
        val src = (pr["sources"] as? String)?.let { s ->
            Regex(""""dataset":"([^"]+)"[^}]*?"property":"/properties/height"|"property":"/properties/height"[^}]*?"dataset":"([^"]+)"""")
                .find(s)?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }
        } ?: pr["@height_source"] as? String
        // Machine-learned heights (Microsoft/Google ML) run low on houses — only measured ones (lidar, mapped) count.
        val measured = src != null && !src.contains("ML", true) && !src.contains("Open Buildings", true)
        OvertureBuilding(hit.ring, (pr["height"] as? Number)?.toDouble()?.takeIf { it > 1.5 && measured }, (pr["num_floors"] as? Number)?.toInt()?.takeIf { it > 0 },
            pr["roof_shape"] as? String, pr["class"] as? String, src,
            pr["roof_color"] as? String, pr["facade_material"] as? String, pr["roof_material"] as? String)
    }

    private suspend fun tile(p: LatLng): List<Feature>? = lock.withLock {
        val n = 1 shl Z
        val x = ((p.lng + 180) / 360 * n).toInt().coerceIn(0, n - 1)
        val y = ((1 - asinh(tan(Math.toRadians(p.lat))) / PI) / 2 * n).toInt().coerceIn(0, n - 1)
        val id = tileId(Z, x, y)
        tiles[id]?.let { return it }
        val a = archive ?: open().also { archive = it }
        var dir = a.root
        var e: Entry? = null
        for (depth in 0..3) {
            val c = dir.lastOrNull { it.id <= id } ?: return null
            if (c.run == 0L) {
                dir = leafDirs[c.off] ?: directory(Http.range(a.url, a.leafOff + c.off, c.len)).also {
                    leafDirs[c.off] = it
                    while (leafDirs.size > 16) leafDirs.remove(leafDirs.keys.first())
                }
                continue
            }
            if (c.id + c.run <= id) return null
            e = c; break
        }
        val raw = gunzip(Http.range(a.url, a.dataOff + (e ?: return null).off, e.len))
        val feats = decode(raw, x, y, n)
        tiles[id] = feats
        while (tiles.size > 8) tiles.remove(tiles.keys.first())
        feats
    }

    private suspend fun open(): Archive {
        // Overture keeps only the latest releases: list them instead of hard-coding a date.
        val (_, xml) = Http.call("$BUCKET/?list-type=2&prefix=tiles/&delimiter=/")
        val release = Regex("<Prefix>tiles/([0-9][^<]*)/</Prefix>").findAll(xml).map { it.groupValues[1] }.maxOrNull() ?: error("Overture tiles unavailable")
        val url = "$BUCKET/tiles/$release/buildings.pmtiles"
        val h = ByteBuffer.wrap(Http.range(url, 0, 127)).order(ByteOrder.LITTLE_ENDIAN)
        require(String(h.array(), 0, 7) == "PMTiles") { "Not a PMTiles archive" }
        val rootOff = h.getLong(8); val rootLen = h.getLong(16)
        val leafOff = h.getLong(40); val dataOff = h.getLong(56)
        return Archive(url, rootOff, rootLen, leafOff, dataOff, directory(Http.range(url, rootOff, rootLen)))
    }

    // ---- PMTiles v3

    private fun tileId(z: Int, x0: Int, y0: Int): Long {
        var acc = ((1L shl (z * 2)) - 1) / 3
        var x = x0; var y = y0
        for (tz in z - 1 downTo 0) {
            val s = 1 shl tz
            val rx = if (x and s != 0) 1 else 0; val ry = if (y and s != 0) 1 else 0
            acc += ((3L * rx) xor ry.toLong()) shl (2 * tz)
            if (ry == 0) {
                if (rx == 1) { x = s - 1 - x; y = s - 1 - y }
                val t = x; x = y; y = t
            }
        }
        return acc
    }

    private fun directory(gz: ByteArray): List<Entry> {
        val b = gunzip(gz); val r = Reader(b)
        val n = r.varint().toInt()
        if (n <= 0) return emptyList()
        val ids = LongArray(n); var t = 0L
        for (i in 0 until n) { t += r.varint(); ids[i] = t }
        val runs = LongArray(n) { r.varint() }
        val lens = LongArray(n) { r.varint() }
        val offs = LongArray(n)
        for (i in 0 until n) { val v = r.varint(); offs[i] = if (v == 0L && i > 0) offs[i - 1] + lens[i - 1] else v - 1 }
        return List(n) { Entry(ids[it], runs[it], offs[it], lens[it]) }
    }

    private fun gunzip(b: ByteArray) = GZIPInputStream(ByteArrayInputStream(b)).use { it.readBytes() }

    // ---- Mapbox Vector Tile (protobuf), "building" layer only

    private class Reader(val b: ByteArray, var i: Int = 0, val end: Int = b.size) {
        fun more() = i < end
        fun varint(): Long { var s = 0; var r = 0L; while (true) { val c = b[i++].toInt() and 0xff; r = r or ((c and 0x7f).toLong() shl s); s += 7; if (c < 0x80) return r } }
        fun sub(): Reader { val l = varint().toInt(); val r = Reader(b, i, i + l); i += l; return r }
        fun skip(wt: Int) { when (wt) { 0 -> varint(); 1 -> i += 8; 2 -> i += varint().toInt(); 5 -> i += 4 } }
        fun str(): String { val l = varint().toInt(); val s = String(b, i, l, Charsets.UTF_8); i += l; return s }
        fun dbl(): Double { val v = ByteBuffer.wrap(b, i, 8).order(ByteOrder.LITTLE_ENDIAN).double; i += 8; return v }
        fun flt(): Double { val v = ByteBuffer.wrap(b, i, 4).order(ByteOrder.LITTLE_ENDIAN).float.toDouble(); i += 4; return v }
        fun packed(): List<Long> { val r = sub(); val out = ArrayList<Long>(); while (r.more()) out += r.varint(); return out }
    }

    private fun decode(tile: ByteArray, tx: Int, ty: Int, n: Int): List<Feature> {
        val r = Reader(tile)
        while (r.more()) {
            val k = r.varint().toInt()
            if (k shr 3 != 3 || k and 7 != 2) { r.skip(k and 7); continue }
            val l = r.sub()
            var name = ""; val feats = ArrayList<Pair<List<Long>, List<Long>>>(); val keys = ArrayList<String>(); val vals = ArrayList<Any?>(); var extent = 4096
            while (l.more()) {
                val k2 = l.varint().toInt()
                when (k2 shr 3) {
                    1 -> name = l.str()
                    2 -> { val f = l.sub(); var tags = emptyList<Long>(); var geom = emptyList<Long>()
                        while (f.more()) { val k3 = f.varint().toInt(); when (k3 shr 3) { 2 -> tags = f.packed(); 4 -> geom = f.packed(); else -> f.skip(k3 and 7) } }
                        feats += tags to geom }
                    3 -> keys += l.str()
                    4 -> { val v = l.sub(); var x: Any? = null
                        while (v.more()) { val k4 = v.varint().toInt(); x = when (k4 shr 3) {
                            1 -> v.str(); 2 -> v.flt(); 3 -> v.dbl(); 4, 5 -> v.varint(); 6 -> v.varint().let { (it ushr 1) xor -(it and 1) }; 7 -> v.varint() != 0L
                            else -> { v.skip(k4 and 7); x } } }
                        vals += x }
                    5 -> extent = l.varint().toInt()
                    else -> l.skip(k2 and 7)
                }
            }
            if (name != "building") continue
            return feats.map { (tags, geom) ->
                val props = HashMap<String, Any?>()
                for (j in 0 until tags.size - 1 step 2) {
                    val ki = tags[j].toInt(); val vi = tags[j + 1].toInt()
                    if (ki in keys.indices && vi in vals.indices) props[keys[ki]] = vals[vi]
                }
                Feature(props, ring(geom, tx, ty, n, extent))
            }
        }
        return emptyList()
    }

    /** First (outer) ring of a polygon, tile coordinates → lat/lng. */
    private fun ring(g: List<Long>, tx: Int, ty: Int, n: Int, extent: Int): List<LatLng> {
        val out = ArrayList<LatLng>(); var cx = 0L; var cy = 0L; var i = 0
        fun zz(v: Long) = (v ushr 1) xor -(v and 1)
        fun ll(px: Long, py: Long): LatLng {
            val gx = tx + px.toDouble() / extent; val gy = ty + py.toDouble() / extent
            return LatLng(Math.toDegrees(atan(sinh(PI * (1 - 2 * gy / n)))), gx / n * 360 - 180)
        }
        while (i < g.size) {
            val cmd = (g[i] and 7).toInt(); val count = (g[i] ushr 3).toInt(); i++
            when (cmd) {
                1, 2 -> repeat(count) {
                    if (cmd == 1 && out.isNotEmpty()) return out // second ring: holes / multipolygon parts
                    cx += zz(g[i]); cy += zz(g[i + 1]); i += 2; out += ll(cx, cy)
                }
                7 -> {}
            }
        }
        return out
    }
}
