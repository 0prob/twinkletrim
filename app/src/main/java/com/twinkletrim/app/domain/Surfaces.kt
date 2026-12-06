package com.twinkletrim.app.domain

import com.twinkletrim.app.data.FacadeGeometry
import com.twinkletrim.app.data.P
import com.twinkletrim.app.render.House3D
import com.twinkletrim.app.render.V3

/** Maps a look layer's surface name onto concrete geometry, with sensible fallbacks. */
object Surfaces {
    fun lines(g: FacadeGeometry, surface: String): List<List<P>> = when (surface) {
        "ROOFLINE" -> g.eaves + g.rakes
        "EAVES" -> g.eaves.ifEmpty { g.rakes }
        "RAKES" -> g.rakes.ifEmpty { g.eaves }
        "PORCH" -> g.porchBeams.ifEmpty { entryLine(g) }
        else -> emptyList()
    }

    /** Point anchors for single focal items (stars, statement wreaths). */
    fun anchors(g: FacadeGeometry, surface: String): List<P> = when (surface) {
        "PEAK" -> g.peaks
        "FOCAL" -> g.peaks.ifEmpty {
            g.garageDoors.map { P(it.cx, it.t - it.h * 0.35f) }.ifEmpty { g.doors.map { P(it.cx, it.t - it.h * 0.3f) } }
        }
        else -> emptyList()
    }

    /** No porch: a short beam line above the entry so porch decor still frames the door. */
    private fun entryLine(g: FacadeGeometry): List<List<P>> = g.doors.take(1).map { d ->
        listOf(P(d.l - d.w * 0.9f, d.t - d.h * 0.12f), P(d.r + d.w * 0.9f, d.t - d.h * 0.12f))
    }
}

/** Real-world (feet) measurements of the street-facing decoratable surfaces. */
data class Measured(
    val eaveFt: Double, val rakeFt: Double, val porchFt: Double,
    val windowPerimeters: List<Double>, val doorPerimeter: Double,
    val shrubWidths: List<Double>, val columns: Int, val peaks: Int, val wallSpots: Int,
    val hasRakes: Boolean, val hasPorch: Boolean,
) {
    val rooflineFt get() = eaveFt + rakeFt

    companion object {
        private fun len(pts: List<V3>) = pts.zipWithNext { a, b -> (b - a).len().toDouble() }.sum()
        fun of(h: House3D): Measured {
            val streetSide = { n: V3 -> n.z >= -0.01f }
            return Measured(
                eaveFt = h.eaves.filter { streetSide(it.normal) }.sumOf { len(it.pts) },
                rakeFt = h.rakes.filter { streetSide(it.normal) }.sumOf { len(it.pts) },
                porchFt = h.porchBeams.sumOf { len(it.pts) },
                windowPerimeters = h.windows.filter { it.normal.z > 0.5f }.map { q -> len(q.pts + q.pts.first()) },
                doorPerimeter = h.doors.firstOrNull()?.let { (it.pts[1] - it.pts[0]).len() + 2 * (it.pts[3] - it.pts[0]).len() }?.toDouble() ?: 17.0,
                shrubWidths = h.shrubs.map { it.r * 2.0 },
                columns = h.columns.size,
                peaks = h.peaks.count { it.normal.z > 0.5f },
                wallSpots = h.wallSpots.size,
                hasRakes = h.rakes.isNotEmpty(), hasPorch = h.porchBeams.isNotEmpty() || h.columns.isNotEmpty(),
            )
        }
    }
}
