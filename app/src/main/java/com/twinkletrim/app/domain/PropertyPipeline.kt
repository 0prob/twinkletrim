package com.twinkletrim.app.domain

import android.graphics.Bitmap
import android.graphics.Color
import com.twinkletrim.app.data.Architecture
import com.twinkletrim.app.data.ColorFamily
import com.twinkletrim.app.data.FacadeAnalysis
import com.twinkletrim.app.data.FacadeGeometry
import com.twinkletrim.app.data.Geo
import com.twinkletrim.app.data.Geocoded
import com.twinkletrim.app.data.Geocoder
import com.twinkletrim.app.data.HouseProfile
import com.twinkletrim.app.data.LatLng
import com.twinkletrim.app.data.OsmResult
import com.twinkletrim.app.data.Overpass
import com.twinkletrim.app.data.NominatimFootprint
import com.twinkletrim.app.data.Mapillary
import com.twinkletrim.app.data.KartaView
import com.twinkletrim.app.data.Overture
import com.twinkletrim.app.data.OvertureBuilding
import com.twinkletrim.app.data.BuildingKind
import com.twinkletrim.app.data.HomeFix
import com.twinkletrim.app.data.OsmBuilding
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import com.twinkletrim.app.data.PropertyRecord
import com.twinkletrim.app.data.RentCast
import com.twinkletrim.app.data.RoofType
import com.twinkletrim.app.data.SatelliteImage
import com.twinkletrim.app.data.Satellite
import com.twinkletrim.app.data.Settings
import com.twinkletrim.app.data.Solar
import com.twinkletrim.app.data.SolarRoof
import com.twinkletrim.app.data.StreetView
import com.twinkletrim.app.data.toGeometry
import com.twinkletrim.app.data.toSeen
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.sin
import kotlin.math.cos

enum class Step(val icon: String) { LOCATE("📍"), FOOTPRINT("📐"), RECORDS("🏠"), IMAGERY("🛰"), AI("✨") }

data class PropertyResult(
    val profile: HouseProfile,
    val photo: Bitmap?,
    val photoGeometry: FacadeGeometry?,
    val satellite: SatelliteImage?,
    val streetHeading: Double?,
    val candidates: List<OsmBuilding> = emptyList(),
    val ambiguous: Boolean = false,
    val street: LatLng? = null,
)

/**
 * The automated data pipeline: one address in → a fully measured, styled house out.
 * Every source is optional; each one that answers makes the model more accurate.
 */
class PropertyPipeline(private val settings: Settings) {

    /**
     * Progressive: [onUpdate] fires as soon as there is something to show (location → footprint →
     * records → imagery → AI), each time with a better house, so the UI never blocks on a spinner.
     * [at] = an exact device fix: used as-is, so the address text is only a label (no re-geocode drift).
     */
    suspend fun run(address: String, at0: LatLng? = null, fix0: HomeFix? = null, onStep: (Step) -> Unit, onUpdate: (PropertyResult) -> Unit): PropertyResult = coroutineScope {
        // A one-point pick is just an exact location; an outline pick fixes the building itself.
        val fix = fix0?.takeIf { it.outline.size >= 3 }
        val at = at0 ?: fix0?.takeIf { it.outline.size in 1..2 }?.outline?.first()
        val gKey = settings.googleKey
        onStep(Step.LOCATE)
        val num = Geocoder.houseNumber(address)
        val geo = if (fix != null) Geocoded(address, Geo.centroid(fix.outline), "Your pick")
            else if (at != null) Geocoded(address, at, "Exact location")
            else withTimeoutOrNull(20_000) { Geocoder.geocode(address, gKey) } ?: error("Address lookup timed out")
        val loc = geo.location
        // the label keeps the number the user asked for, whatever a geocoder snapped to
        val label = geo.formatted.takeIf { num == null || Geocoder.houseNumber(it) == num } ?: address

        onStep(Step.FOOTPRINT)
        val nomJob = async { if (fix != null) null else capped(8_000) { NominatimFootprint.lookup(loc, loc, num) } }
        val osmJob = async { capped(12_000) { Overpass.lookup(loc, if (fix != null) null else num, streetHint = label) } }
        val fixed = fix?.let { OsmResult(OsmBuilding(it.outline, it.levels, it.roof, null, it.heightM, it.type), it.street, null) }
        val solarJob = async { capped(10_000) { Solar.roof(loc, gKey) } }
        val recJob = async { capped(10_000) { settings.propertyRecord(label) } }
        val panoJob = async { capped(8_000) { StreetView.pano(loc, gKey) } }
        val ovJob = async { capped(15_000) { Overture.building(loc) } } // warms the tile; re-matched to the footprint below

        var osm: OsmResult? = null; var solar: SolarRoof? = null; var rec: PropertyRecord? = null
        var extra = listOf<String>()
        var ov: OvertureBuilding? = null
        val ownStories = settings.stories(address) // the user's word beats any estimate
        fun build() = merge(label, loc, withOverture(osm, ov), solar, rec, ov).let { m -> ownStories?.let { withStories(m, it) } ?: m }.copy(sources = buildList {
            add(geo.source)
            if (osm?.building != null) add("OpenStreetMap building footprint") else if (ov != null) add("Overture building footprint")
            ov?.takeIf { it.heightM != null || it.floors != null }?.let { add("Overture building height" + (it.heightSource?.let { s -> " ($s)" } ?: "")) }
            ov?.takeIf { it.roofColor != null || it.roofMaterial != null || it.facadeMaterial != null }?.let { add("Overture roof/facade attributes") }
            if (solar != null) add("Google Solar roof model")
            if (rec != null) add("RentCast property record")
            addAll(extra)
        })
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        fun <T> done(j: kotlinx.coroutines.Deferred<T?>): T? = if (j.isCompleted) runCatching { j.getCompleted() }.getOrNull() else null
        var photoPos: LatLng? = null // crowd-sourced photo's camera spot, for retrying from elsewhere
        var photo: Bitmap? = null; var sat: SatelliteImage? = null; var heading: Double? = null; var photoGeom: FacadeGeometry? = null
        var profile = build()
        var candidates = emptyList<OsmBuilding>()
        fun emit() = onUpdate(PropertyResult(profile, photo, photoGeom, sat, heading, candidates, osm?.ambiguous == true, osm?.nearestStreetPoint))

        // 1. Something on screen right away: the footprint if it's quick, else a best guess that refines in place.
        val quick = fixed ?: withTimeoutOrNull(1_500) { nomJob.await() }
        if (quick != null) osm = quick
        solar = done(solarJob); rec = done(recJob)
        profile = build(); emit()

        // 2. Real footprint.
        if (osm == null) {
            val nom = nomJob.await()
            osm = if (nom != null) (done(osmJob)?.takeIf { it.building != null && !it.ambiguous } ?: nom) else osmJob.await()
            if (osm != null) { profile = build(); emit() }
        }

        // 3. Imagery starts now (needs the footprint centre) while records finish.
        onStep(Step.IMAGERY)
        val center = if (profile.footprint.isNotEmpty()) Geo.centroid(profile.footprint) else loc
        val satJob = async { capped(10_000) { Satellite.fetch(center, gKey) } }
        // Overture height / floors for the building actually chosen (same cached tile).
        (ovJob.await()?.let { if (profile.footprint.isEmpty() || Geo.pointInPolygon(center, it.outline)) it else null }
            ?: capped(8_000) { Overture.building(center) })?.let { o ->
            if (profile.footprint.isEmpty() || Geo.distanceM(center, Geo.centroid(o.outline)) < 20) { ov = o; profile = build(); emit() }
        }
        val photoJob = async {
            val pano = panoJob.await()
            if (pano != null) {
                val hd = Geo.bearing(pano.location, center)
                val dist = Geo.distanceM(pano.location, center).coerceAtLeast(8.0)
                val frontDist = (dist - profile.depthFt / Geo.M_TO_FT / 2).coerceAtLeast(6.0)
                val halfW = profile.frontWidthFt / Geo.M_TO_FT / 2 * 1.35
                val fov = Math.toDegrees(2 * atan(halfW / frontDist)).coerceIn(40.0, 100.0)
                val pitch = when { profile.stories >= 3 -> 12.0; profile.stories == 2 -> 9.0; else -> 5.0 }
                capped(10_000) { StreetView.image(pano, hd, fov, pitch, gKey) }
                    ?.let { return@async Triple(it, hd as Double?, "Google Street View (${pano.date ?: "recent"})") }
            }
            // Free fallbacks: Mapillary (free token), then KartaView (no key).
            val half = profile.frontWidthFt / Geo.M_TO_FT / 2
            (capped(12_000) { Mapillary.facade(center, half, settings.mapillaryToken) } ?: capped(12_000) { KartaView.facade(center, half) })
                ?.let { photoPos = it.pos; Triple(it.bitmap, null, it.source + (it.date?.let { d -> " ($d)" } ?: "")) }
        }

        onStep(Step.RECORDS)
        val s2 = solarJob.await(); val r2 = recJob.await()
        if (s2 != solar || r2 != rec) { solar = s2; rec = r2; profile = build(); emit() }

        var photoLabel: String? = null
        val colorBeforePhoto = profile.bodyColor
        photoJob.await()?.let { (b, hd, label) ->
            photo = b; heading = hd; photoLabel = label
            extra = extra + label
            profile = build()
            sampleBodyColor(b)?.let { c -> profile = profile.copy(bodyColor = c, colorFamily = family(c)) }
            emit()
        }
        satJob.await()?.let { sat = it; extra = extra + it.source; profile = profile.copy(sources = profile.sources + it.source); emit() }

        // Neighbouring buildings for the "that's my house" picker (Overpass may still be answering).
        osmJob.await()?.let { r ->
            candidates = r.candidates
            // Driveways, entrances and garages come from this query even when the footprint came from elsewhere.
            val cur = osm
            val upgradeBuilding = fix == null && r.building != null &&
                (cur?.building == null || (cur.building.houseNumber == null && r.building.houseNumber != null))
            if (upgradeBuilding) {
                osm = r
                val keepColor = profile.bodyColor; val keepSrc = profile.sources
                profile = build().copy(bodyColor = keepColor, colorFamily = family(keepColor), sources = keepSrc)
            } else if (cur != null && (cur !== r) && (r.driveways.isNotEmpty() || r.entrances.isNotEmpty() || r.outbuildings.isNotEmpty() || r.trees.isNotEmpty() || cur.nearestStreetPoint == null || cur.streets.isEmpty() || (cur.building?.houseNumber == null && r.ambiguous))) {
                osm = cur.copy(
                    nearestStreetPoint = cur.nearestStreetPoint ?: r.nearestStreetPoint,
                    streetName = cur.streetName ?: r.streetName,
                    streets = cur.streets.ifEmpty { r.streets },
                    ambiguous = cur.ambiguous || (cur.building?.houseNumber == null && r.ambiguous),
                    driveways = r.driveways, entrances = r.entrances, outbuildings = r.outbuildings, trees = r.trees,
                )
                val keepColor = profile.bodyColor; val keepSrc = profile.sources
                profile = build().copy(bodyColor = keepColor, colorFamily = family(keepColor), sources = keepSrc)
            }
            emit()
        }

        // 4. AI façade mapping last — the model is already decorated and interactive while it runs.
        val reader = settings.reader()
        var ph = photo
        if (ph != null && reader != null) {
            onStep(Step.AI)
            val half = profile.frontWidthFt / Geo.M_TO_FT / 2
            val tried = listOfNotNull(photoPos).toMutableList()
            // A crowd-sourced photo may show trees instead of the house: try up to 2 other camera spots.
            for (attempt in 0..2) {
                val shot = ph ?: break
                val a = runCatching { withTimeout(170_000) { reader.analyze(shot, contextLine(profile)) } }
                    .onFailure { android.util.Log.w("TwinkleTrim", "AI façade reading failed", it); profile = profile.copy(notes = profile.notes + "AI façade analysis unavailable: ${it.message}") }
                    .getOrNull() ?: break
                android.util.Log.i("TwinkleTrim", "${reader.name}: visible=${a.houseVisible} stories=${a.stories} arch=${a.architecture} roof=${a.roofType} windows=${a.windows.size} notes=${a.notes}")
                if (!a.houseVisible) // colour sampled from trees/bushes isn't the house's
                    profile = profile.copy(bodyColor = colorBeforePhoto, colorFamily = family(colorBeforePhoto))
                if (a.houseVisible || tried.isEmpty() || attempt == 2) {
                    profile = applyAnalysis(profile, a, reader.name).let { m -> ownStories?.let { withStories(m, it) } ?: m }
                    if (a.houseVisible) photoGeom = a.toGeometry(shot.width.toFloat() / shot.height)
                    break
                }
                val next = capped(12_000) { Mapillary.facade(center, half, settings.mapillaryToken, tried) }
                    ?: capped(12_000) { KartaView.facade(center, half, tried) } ?: break
                next.pos?.let { tried += it } ?: break
                val label = next.source + (next.date?.let { d -> " ($d)" } ?: "")
                photoLabel?.let { old -> extra = extra.map { if (it == old) label else it }; profile = profile.copy(sources = profile.sources.map { if (it == old) label else it }) }
                photoLabel = label
                ph = next.bitmap; photo = next.bitmap
            }
            emit()
        }
        PropertyResult(profile, photo, photoGeom, sat, heading, candidates, osm?.ambiguous == true, osm?.nearestStreetPoint)
    }

    /** Overture fills what OSM lacks: floors, height, roof shape, type — or the whole footprint. */
    private fun withOverture(osm: OsmResult?, ov: OvertureBuilding?): OsmResult? {
        if (ov == null) return osm
        val b = osm?.building
        if (b == null) return (osm ?: OsmResult(null, null, null)).copy(building = OsmBuilding(ov.outline, ov.floors, ov.roofShape, null, ov.heightM, ov.cls, roofColour = ov.roofColor))
        return osm.copy(building = b.copy(levels = b.levels ?: ov.floors, heightM = b.heightM ?: ov.heightM, roofShape = b.roofShape ?: ov.roofShape,
            buildingType = b.buildingType?.takeIf { it != "yes" } ?: ov.cls ?: b.buildingType,
            roofColour = b.roofColour ?: ov.roofColor))
    }

    private suspend fun <T> capped(ms: Long, block: suspend () -> T?): T? = runCatching { withTimeoutOrNull(ms) { block() } }.getOrNull()

    /** User-supplied photo: AI maps it (needs a key). */
    suspend fun analyzePhoto(photo: Bitmap, profile: HouseProfile): Pair<HouseProfile, FacadeGeometry?> {
        val reader = settings.reader() ?: error(if (settings.byoKeys) "Add a free Gemini key in settings" else "Photo reading isn't available right now")
        val a = reader.analyze(photo, contextLine(profile))
        if (!a.houseVisible) error("Couldn't see the house in that photo — try one taken from the street")
        return applyAnalysis(profile, a, reader.name) to a.toGeometry(photo.width.toFloat() / photo.height)
    }

    private fun contextLine(p: HouseProfile) =
        "${p.stories} stories, ~${p.frontWidthFt.toInt()} ft wide street frontage, architecture guess ${p.architecture.label}" +
            (p.yearBuilt?.let { ", built $it" } ?: "")

    /** Set the story count; a style that was only guessed from the old count is re-guessed. */
    fun withStories(p: HouseProfile, n: Int): HouseProfile {
        if (n == p.stories) return p
        val reguess = p.kind == BuildingKind.HOUSE && p.architecture == guessArch(p.stories, p.yearBuilt, p.roofType)
        return p.copy(stories = n, architecture = if (reguess) guessArch(n, p.yearBuilt, p.roofType) else p.architecture)
    }

    private fun applyAnalysis(p: HouseProfile, a: FacadeAnalysis, by: String): HouseProfile {
        // House hidden (trees, wrong frame): anything read would be a guess — nothing invented.
        if (!a.houseVisible) return p.copy(notes = p.notes + "$by couldn't see the house in the photo: ${a.notes}")
        val body = parseHex(a.bodyColorHex) ?: p.bodyColor
        return p.copy(
            architecture = Architecture.parse(a.architecture) ?: p.architecture,
            stories = if (p.kind == BuildingKind.HOUSE) a.stories.coerceIn(1, 3) else p.stories,
            roofType = runCatching { RoofType.valueOf(a.roofType.trim().uppercase().replace('-', '_').replace(' ', '_')) }.getOrDefault(p.roofType),
            bodyColor = body, colorFamily = family(body),
            trimColor = parseHex(a.trimColorHex) ?: p.trimColor,
            hasPorch = a.hasPorch, hasGarage = a.hasGarage || p.garageU != null || p.outbuildings.any { it.garage }, styleKnown = a.houseVisible,
            seen = a.toSeen(),
            sources = p.sources + "$by AI façade reading",
        )
    }

    // ------------------------------------------------------------------ merge sources

    private fun merge(address: String, loc: LatLng, osm: OsmResult?, solar: SolarRoof?, rec: PropertyRecord?, ov: OvertureBuilding? = null): HouseProfile {
        val b = osm?.building
        var widthFt = 0.0; var depthFt = 0.0
        var wings = emptyList<com.twinkletrim.app.data.FrontWing>()
        var facing: Double? = null
        var site = Site()
        if (b != null && b.outline.size >= 3) {
            val c = Geo.centroid(b.outline)
            val toStreet = frontBearing(b.outline, c, osm, address)
            facing = toStreet
            widthFt = Geo.extentAlong(b.outline, c, toStreet + 90.0) * Geo.M_TO_FT
            depthFt = Geo.extentAlong(b.outline, c, toStreet) * Geo.M_TO_FT
            wings = frontWings(b.outline, c, toStreet)
            // depth of the main body excludes the projecting wings (the 3D builder adds them back)
            wings.maxOfOrNull { it.depthFt }?.let { depthFt = (depthFt - it).coerceAtLeast(16.0) }
            site = siteFeatures(b.outline, c, toStreet, osm, depthFt)
        } else if (solar != null && solar.bboxW > 3) {
            widthFt = max(solar.bboxW, solar.bboxH) * Geo.M_TO_FT * 0.92; depthFt = minOf(solar.bboxW, solar.bboxH) * Geo.M_TO_FT * 0.92
        }
        // real outline area (a bounding box overstates L-shapes and angled lots several-fold)
        val footprintSqft = b?.outline?.takeIf { it.size >= 3 }?.let { o -> val o0 = o.first(); val pts = o.map { Geo.enu(o0, it) }
            kotlin.math.abs(pts.indices.sumOf { i -> val u = pts[i]; val v = pts[(i + 1) % pts.size]; u.first * v.second - v.first * u.second }) / 2 * 10.7639
        } ?: (widthFt * depthFt)
        val kind = BuildingKind.of(b?.buildingType, rec?.propertyType, footprintSqft, b?.levels)
        val known = rec?.floors ?: b?.levels ?: b?.heightM?.let { h ->
            // height = ground to roof top, so a pitched house roof counts too
            if (kind == BuildingKind.HOUSE) {
                if (b.roofShape == "flat") when { h < 4.8 -> 1; h < 8.0 -> 2; else -> 3 }
                else when { h < 7.3 -> 1; h < 10.8 -> 2; else -> 3 }
            } else {
                val storyM = when (kind) { BuildingKind.OFFICE, BuildingKind.CIVIC -> 3.81; BuildingKind.RETAIL, BuildingKind.INDUSTRIAL -> 4.57; else -> 3.05 }
                (h / storyM).roundToInt().coerceAtLeast(1)
            }
        }
        val stories = if (kind == BuildingKind.HOUSE) (known ?: 0).coerceIn(0, 3)
            .let { if (it != 0) it else if ((rec?.sqft ?: 0) > 2600 || (rec == null && footprintSqft > 2200)) 2 else 1 }
        else (known ?: when (kind) { BuildingKind.RETAIL, BuildingKind.INDUSTRIAL -> 1; BuildingKind.CIVIC -> 2; else -> 2 }).coerceIn(1, 80)
        if (widthFt < 15) {
            val area = (rec?.sqft ?: 1700).toDouble() / stories
            widthFt = sqrt(area * 1.45); depthFt = area / widthFt
        }
        val pitch = solar?.pitchDeg?.let { tan(Math.toRadians(it.coerceIn(8.0, 55.0))) } ?: 0.5
        val roof = when {
            b?.roofShape == "flat" || rec?.roofType?.contains("flat", true) == true -> RoofType.FLAT
            b?.roofShape == "hipped" || (solar != null && solar.distinctAzimuths >= 4 && solar.segments >= 4) -> RoofType.HIP
            b?.roofShape == "gambrel" -> RoofType.GAMBREL
            else -> RoofType.GABLE
        }
        val arch = when (kind) {
            BuildingKind.HOUSE -> Architecture.parse(rec?.architecture) ?: guessArch(stories, rec?.yearBuilt, roof)
            BuildingKind.MULTI_FAMILY -> Architecture.APARTMENT
            BuildingKind.CIVIC -> Architecture.CIVIC
            else -> Architecture.COMMERCIAL
        }
        val body = parseHex(b?.buildingColour) ?: exteriorColor(rec?.exterior) ?: when (kind) {
            BuildingKind.HOUSE -> 0xFFD9D4C7.toInt(); BuildingKind.MULTI_FAMILY -> 0xFFCFC2AC.toInt(); BuildingKind.OFFICE -> 0xFF9AA6B2.toInt()
            BuildingKind.CIVIC -> 0xFFC8B89E.toInt(); else -> 0xFFB9B2A6.toInt()
        }
        return HouseProfile(
            address = address, location = loc, footprint = b?.outline ?: emptyList(),
            frontWidthFt = widthFt, depthFt = depthFt, stories = stories, roofType = roof, roofPitch = pitch,
            architecture = arch, bodyColor = body, colorFamily = family(body),
            roofColor = parseHex(b?.roofColour),
            facadeMaterial = ov?.facadeMaterial,
            roofMaterial = ov?.roofMaterial,
            // Only features a source actually reports: nothing is invented.
            hasGarage = rec?.garage ?: (site.garageU != null || site.sheds.any { it.garage }), hasPorch = false, styleKnown = rec?.architecture != null,
            garageU = site.garageU, doorU = site.doorU, driveways = site.drives, outbuildings = site.sheds, trees = site.trees,
            squareFeet = rec?.sqft, yearBuilt = rec?.yearBuilt, frontWings = if (kind == BuildingKind.HOUSE) wings else emptyList(),
            kind = kind, facingDeg = facing,
        ).let { if (kind != BuildingKind.HOUSE && wings.isNotEmpty()) it.copy(depthFt = depthFt + wings.maxOf { w -> w.depthFt }) else it }
    }

    /**
     * Street-facing projections (L/T-shaped homes, garage bump-outs) read straight off the footprint:
     * slice the outline across its width, find the main front line, and report contiguous slices that
     * stick out toward the street by more than 4 ft.
     */
    /**
     * Which way the front faces: toward the address's own street (by name; else the nearest public road,
     * private service lanes only as a last resort), measured from the building itself, then squared to
     * the building's walls so the façade is a real side of the house rather than a corner.
     */
    private fun frontBearing(outline: List<LatLng>, c: LatLng, osm: OsmResult, address: String): Double {
        val words = Geocoder.streetWords(address)
        val raw = osm.streets.mapNotNull { s ->
            val pt = Geo.closestOnPolyline(c, s.line) ?: return@mapNotNull null
            val named = s.name != null && words.isNotEmpty() && words.all { s.name.lowercase().contains(it) }
            Triple(pt, Geo.distanceM(c, pt), named to s.service)
        }.minByOrNull { (_, d, f) -> d + (if (f.second) 60.0 else 0.0) - (if (f.first) 80.0 else 0.0) }
            ?.let { Geo.bearing(c, it.first) }
            ?: osm.nearestStreetPoint?.let { Geo.bearing(c, it) } ?: return 180.0
        // dominant wall orientation (edge angles folded to 90°, length-weighted)
        var sx = 0.0; var sy = 0.0
        for (i in outline.indices) {
            val a = outline[i]; val z = outline[(i + 1) % outline.size]
            val (e, n) = Geo.enu(a, z); val l = kotlin.math.hypot(e, n); if (l < 0.5) continue
            val ang = kotlin.math.atan2(e, n) * 4; sx += l * kotlin.math.cos(ang); sy += l * kotlin.math.sin(ang)
        }
        if (sx == 0.0 && sy == 0.0) return raw
        val axis = Math.toDegrees(kotlin.math.atan2(sy, sx)) / 4
        val snapped = (0..3).map { axis + it * 90.0 }.minBy { val d = ((it - raw) % 360 + 540) % 360 - 180; kotlin.math.abs(d) }
        val off = kotlin.math.abs(((snapped - raw) % 360 + 540) % 360 - 180)
        return if (off <= 35.0) (snapped % 360 + 360) % 360 else raw
    }

    private fun frontWings(outline: List<LatLng>, c: LatLng, toStreet: Double): List<com.twinkletrim.app.data.FrontWing> {
        val bv = Math.toRadians(toStreet); val bu = Math.toRadians(toStreet - 90.0) // u = viewer's right
        val pts = outline.map { val (e, n) = Geo.enu(c, it)
            Pair((e * sin(bu) + n * cos(bu)) * Geo.M_TO_FT, (e * sin(bv) + n * cos(bv)) * Geo.M_TO_FT) }
        val umin = pts.minOf { it.first }; val umax = pts.maxOf { it.first }; val span = umax - umin
        if (span < 15) return emptyList()
        val bins = 32
        val front = DoubleArray(bins) { i ->
            val u = umin + span * (i + .5) / bins
            var best = Double.NEGATIVE_INFINITY
            for (k in pts.indices) {
                val a = pts[k]; val q = pts[(k + 1) % pts.size]
                if ((a.first - u) * (q.first - u) <= 0 && a.first != q.first) {
                    val v = a.second + (q.second - a.second) * (u - a.first) / (q.first - a.first)
                    if (v > best) best = v
                }
            }
            best
        }
        if (front.any { it.isInfinite() }) return emptyList()
        val main = front.sorted()[(bins * 0.3).toInt()]
        val out = ArrayList<com.twinkletrim.app.data.FrontWing>()
        var i = 0
        while (i < bins) {
            if (front[i] - main > 4.0) {
                var j = i; while (j + 1 < bins && front[j + 1] - main > 4.0) j++
                val widthFt = span * (j - i + 1) / bins
                if (widthFt >= 8.0 && widthFt <= span * 0.6) {
                    val prot = (i..j).map { front[it] - main }.sorted()[(j - i) / 2]
                    out += com.twinkletrim.app.data.FrontWing((i.toFloat() / bins), ((j + 1).toFloat() / bins), prot.toFloat().coerceAtMost(30f))
                }
                i = j + 1
            } else i++
        }
        return out.take(2)
    }

    private data class Site(
        val garageU: Float? = null, val doorU: Float? = null,
        val drives: List<List<Pair<Float, Float>>> = emptyList(), val sheds: List<com.twinkletrim.app.data.Outbuilding> = emptyList(),
        val trees: List<com.twinkletrim.app.data.MappedTree> = emptyList(),
    )

    /**
     * Garage, front door, driveway and outbuildings from what OSM actually maps around the house:
     * a driveway that ends at the façade marks an attached garage there; one that ends at a mapped
     * garage marks a detached garage; an `entrance` node on the front wall is the front door.
     */
    private fun siteFeatures(outline: List<LatLng>, c: LatLng, toStreet: Double, osm: OsmResult, depthFt: Double): Site {
        val bv = Math.toRadians(toStreet); val bu = Math.toRadians(toStreet - 90.0)
        fun uv(ll: LatLng): Pair<Double, Double> { val (e, n) = Geo.enu(c, ll)
            return Pair((e * sin(bu) + n * cos(bu)) * Geo.M_TO_FT, (e * sin(bv) + n * cos(bv)) * Geo.M_TO_FT) }
        val pts = outline.map(::uv)
        val umin = pts.minOf { it.first }; val umax = pts.maxOf { it.first }; val span = (umax - umin).coerceAtLeast(1.0)
        val vmax = pts.maxOf { it.second }
        // façade line (same rule as frontWings): 30th percentile of the per-slice front extent
        val fronts = (0 until 24).mapNotNull { i -> val u = umin + span * (i + .5) / 24
            pts.indices.mapNotNull { k -> val a = pts[k]; val q = pts[(k + 1) % pts.size]
                if ((a.first - u) * (q.first - u) <= 0 && a.first != q.first) a.second + (q.second - a.second) * (u - a.first) / (q.first - a.first) else null }.maxOrNull() }
        val main = fronts.sorted().getOrNull((fronts.size * .3).toInt()) ?: vmax
        fun toLocal(p: Pair<Double, Double>) = Pair((p.first - (umin + umax) / 2).toFloat(), (p.second - main + depthFt / 2).toFloat())
        fun distToOutline(p: Pair<Double, Double>, poly: List<Pair<Double, Double>>): Double = poly.indices.minOf { k ->
            val a = poly[k]; val b = poly[(k + 1) % poly.size]
            val dx = b.first - a.first; val dy = b.second - a.second; val l = dx * dx + dy * dy
            val t = if (l < 1e-9) 0.0 else (((p.first - a.first) * dx + (p.second - a.second) * dy) / l).coerceIn(0.0, 1.0)
            kotlin.math.hypot(p.first - a.first - t * dx, p.second - a.second - t * dy) }
        val inside = { p: Pair<Double, Double> -> Geo.pointInPolygon(LatLng(p.second, p.first), pts.map { LatLng(it.second, it.first) }) }

        val shedB = osm.outbuildings.mapNotNull { ob -> val sp = ob.outline.map(::uv)
            if (sp.size < 3 || sp.minOf { q -> kotlin.math.hypot(q.first, q.second) } > 120) null else ob to sp }
        val sheds = shedB.map { it.second }
        val drives = osm.driveways.map { it.map(::uv) }.filter { d -> d.any { distToOutline(it, pts) < 40 || inside(it) } }

        var garageU: Float? = null
        val garageDoors = HashMap<Int, Pair<Double, Double>>()
        for (d in drives) {
            val end = d.minBy { distToOutline(it, pts) }
            val shedIdx = sheds.indices.minByOrNull { distToOutline(end, sheds[it]) }
            if (shedIdx != null && distToOutline(end, sheds[shedIdx]) < 14) { garageDoors[shedIdx] = end; continue }
            if (distToOutline(end, pts) < 16 && end.second > main - 12) garageU = ((end.first - umin) / span).toFloat().coerceIn(.08f, .92f)
        }
        val doorU = osm.entrances.sortedBy { if (it.second == "main") 0 else 1 }.map { uv(it.first) }
            .firstOrNull { e -> distToOutline(e, pts) < 5 && e.second > main - 6 }?.let { ((it.first - umin) / span).toFloat().coerceIn(.05f, .95f) }
        val outs = sheds.mapIndexed { i, sp ->
            val tagged = shedB[i].first.buildingType in setOf("garage", "garages", "carport")
            com.twinkletrim.app.data.Outbuilding(sp.map(::toLocal), tagged || garageDoors.containsKey(i), garageDoors[i]?.let(::toLocal))
        }
        // mapped trees near the house (not inside it); size from their tags, else a typical yard tree
        fun ft(v: String?) = v?.lowercase()?.let { t -> Regex("[0-9.]+").find(t)?.value?.toDoubleOrNull()?.let { n -> if ("ft" in t || "'" in t) n else n * Geo.M_TO_FT } }
        val trees = osm.trees.mapNotNull { (ll, tags) ->
            val q = uv(ll)
            if (inside(q) || distToOutline(q, pts) < 3 || distToOutline(q, pts) > 70) return@mapNotNull null
            val (x, z) = toLocal(q)
            val h = ft(tags["height"])?.toFloat()?.coerceIn(6f, 90f) ?: 22f
            val crown = ft(tags["diameter_crown"])?.toFloat()?.coerceIn(4f, 60f) ?: (h * .6f).coerceIn(8f, 30f)
            val conifer = tags["leaf_type"] == "needleleaved" || tags["leaf_cycle"] == "evergreen" && tags["leaf_type"] != "broadleaved"
            com.twinkletrim.app.data.MappedTree(x, z, h, crown, conifer)
        }.take(24)
        return Site(garageU, doorU, drives.map { d -> d.map(::toLocal) }, outs, trees)
    }

    private fun guessArch(stories: Int, year: Int?, roof: RoofType): Architecture = when {
        roof == RoofType.FLAT -> Architecture.MODERN
        year != null && year < 1915 -> if (stories >= 2) Architecture.VICTORIAN else Architecture.COTTAGE
        year != null && year < 1940 -> if (stories >= 2) Architecture.TUDOR else Architecture.BUNGALOW
        year != null && year < 1975 -> if (stories >= 2) Architecture.COLONIAL else Architecture.RANCH
        year != null && year > 2012 && stories >= 2 -> Architecture.FARMHOUSE
        stories >= 2 -> Architecture.COLONIAL
        else -> Architecture.RANCH
    }

    private fun exteriorColor(ext: String?): Int? = when {
        ext == null -> null
        ext.contains("brick", true) -> 0xFF9C4B3A.toInt()
        ext.contains("stucco", true) -> 0xFFE3D3B5.toInt()
        ext.contains("stone", true) -> 0xFF9A9389.toInt()
        else -> null
    }

    companion object {
        fun parseHex(s: String?): Int? = s?.let { runCatching { Color.parseColor(if (it.startsWith("#")) it else "#$it") }.getOrNull() }

        fun family(c: Int): ColorFamily {
            val hsv = FloatArray(3); Color.colorToHSV(c, hsv)
            val (h, s, v) = Triple(hsv[0], hsv[1], hsv[2])
            return when {
                v < 0.3f -> ColorFamily.DARK
                s < 0.12f && v > 0.85f -> ColorFamily.WHITE
                s < 0.12f -> if (v > 0.65f) ColorFamily.LIGHT else ColorFamily.GRAY
                h < 20 || h >= 340 -> ColorFamily.RED
                h < 50 -> if (s < 0.4f) ColorFamily.BEIGE else ColorFamily.RED
                h < 70 -> ColorFamily.YELLOW
                h < 170 -> ColorFamily.GREEN
                h < 260 -> ColorFamily.BLUE
                else -> ColorFamily.GRAY
            }
        }

        /** Median colour of the lower-middle of a street photo, where the façade usually sits. */
        fun sampleBodyColor(b: Bitmap): Int? {
            val rs = ArrayList<Int>(); val gs = ArrayList<Int>(); val bs = ArrayList<Int>()
            for (yi in 0 until 12) for (xi in 0 until 16) {
                val x = (b.width * (0.3f + 0.4f * xi / 15f)).toInt(); val y = (b.height * (0.45f + 0.25f * yi / 11f)).toInt()
                val c = b.getPixel(x.coerceIn(0, b.width - 1), y.coerceIn(0, b.height - 1))
                val hsv = FloatArray(3); Color.colorToHSV(c, hsv)
                if (hsv[1] > 0.5f && hsv[0] in 70f..170f) continue // skip foliage
                rs += Color.red(c); gs += Color.green(c); bs += Color.blue(c)
            }
            if (rs.size < 20) return null
            return Color.rgb(rs.sorted()[rs.size / 2], gs.sorted()[gs.size / 2], bs.sorted()[bs.size / 2])
        }
    }
}
