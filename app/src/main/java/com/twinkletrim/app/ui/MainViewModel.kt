package com.twinkletrim.app.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.twinkletrim.app.data.Architecture
import com.twinkletrim.app.data.CatalogRepository
import com.twinkletrim.app.data.Estimate
import com.twinkletrim.app.data.FacadeGeometry
import com.twinkletrim.app.data.HouseProfile
import com.twinkletrim.app.data.LatLng
import com.twinkletrim.app.data.HomeFix
import com.twinkletrim.app.data.SharedLink
import com.twinkletrim.app.data.Overpass
import com.twinkletrim.app.data.Geo
import com.twinkletrim.app.data.OsmBuilding
import com.twinkletrim.app.domain.PropertyResult
import com.twinkletrim.app.data.BuildingKind
import com.twinkletrim.app.data.ReverseGeocoder
import com.twinkletrim.app.data.SatelliteImage
import com.twinkletrim.app.data.Settings
import com.twinkletrim.app.data.Metrics
import com.twinkletrim.app.domain.LookEngine
import com.twinkletrim.app.domain.Measured
import com.twinkletrim.app.domain.PropertyPipeline
import com.twinkletrim.app.domain.RankedLook
import com.twinkletrim.app.domain.Step
import com.twinkletrim.app.render.Ambience
import com.twinkletrim.app.render.House3D
import com.twinkletrim.app.render.House3DBuilder
import com.twinkletrim.app.render.ResolvedLayer
import com.twinkletrim.app.render.hex
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

enum class ViewMode { MODEL, PHOTO }

data class Scene(
    val profile: HouseProfile,
    val house: House3D,
    val measured: Measured,
    val looks: List<RankedLook>,
    val photo: Bitmap? = null,
    val photoGeometry: FacadeGeometry? = null,
    val satellite: SatelliteImage? = null,
    val candidates: List<OsmBuilding> = emptyList(),
    val ambiguous: Boolean = false,
    val street: LatLng? = null,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val settings = Settings(app)
    val repo = CatalogRepository(app)
    private val pipeline = PropertyPipeline(settings)

    var scene by mutableStateOf(demoScene()); private set
    var isDemo by mutableStateOf(true); private set
    /** Work in progress. Never blocks the UI: the house is shown and refined while this is true. */
    var busy by mutableStateOf(false)
    private var userPicked = false
    var steps by mutableStateOf(emptySet<Step>()); private set
    var error by mutableStateOf<String?>(null)
    var lookIndex by mutableIntStateOf(0); private set
    var ambience by mutableStateOf(Ambience.NIGHT)
    var viewMode by mutableStateOf(ViewMode.MODEL)
    var address by mutableStateOf("")
    private var job: Job? = null

    val aiReady get() = settings.reader() != null

    val look get() = scene.looks[lookIndex.coerceIn(0, scene.looks.lastIndex)]
    val layers: List<ResolvedLayer> get() = resolve(look)
    val estimate: Estimate get() = LookEngine.estimate(repo, look.look, scene.measured)

    fun selectLook(i: Int) { lookIndex = i; userPicked = true; scene.looks.getOrNull(i)?.let { Metrics.lookSelected(it.look.id) } }
    fun cycleAmbience() { ambience = Ambience.entries[(ambience.ordinal + 1) % Ambience.entries.size] }
    fun toggleView() { if (scene.photoGeometry != null) viewMode = if (viewMode == ViewMode.MODEL) ViewMode.PHOTO else ViewMode.MODEL }

    fun search(addr: String = address, at: LatLng? = null, pick: HomeFix? = null) {
        val a = addr.trim(); if (a.length < 5) return
        address = a
        job?.cancel()
        lateinit var launched: Job
        launched = viewModelScope.launch {
            busy = true; error = null; steps = emptySet(); userPicked = false
            var first = true
            try {
                val fix = pick ?: if (at == null) settings.fix(a) else null
                pipeline.run(a, at, fix, { s -> steps = steps + s }) { r -> show(r, first); first = false }
                settings.remember(a); openPicker() // prefetch the "wrong house?" map so it opens instantly
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (first) error = t.message ?: "Couldn't find that address"
            } finally {
                if (job === launched) busy = false
            }
        }
        job = launched
    }

    /** Swap in a refined house without disturbing the user: keep their chosen look, view and camera. */
    private fun show(r: PropertyResult, first: Boolean) {
        val keep = if (!first && userPicked) look.look.id else null
        scene = buildScene(r.profile, r.photo, r.photoGeometry, r.satellite).copy(candidates = r.candidates, ambiguous = r.ambiguous, street = r.street)
        lookIndex = keep?.let { id -> scene.looks.indexOfFirst { it.look.id == id }.takeIf { it >= 0 } } ?: 0
        if (first) {
            isDemo = false; viewMode = ViewMode.MODEL
            Metrics.houseBuilt(if (r.profile.kind == BuildingKind.HOUSE) "house" else "large", r.profile.sources.size)
        }
        r.profile.location?.let { lastLoc = it }
    }

    /** Something shared from Google Maps etc.: exact coordinates when available, else the address text. */
    fun openShared(raw: String) {
        job?.cancel()
        lateinit var launched: Job
        launched = viewModelScope.launch {
            busy = true; steps = setOf(Step.LOCATE); error = null
            val t = try {
                SharedLink.parse(raw)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (job !== launched) return@launch
            when {
                t == null -> { busy = false; error = "Couldn't read that link" }
                t.at != null -> locate(t.at, t.address?.takeIf { SharedLink.looksLikeAddress(it) })
                else -> { busy = false; search(t.address!!) }
            }
        }
        job = launched
    }

    fun locate(p: LatLng, label: String? = null) {
        job?.cancel()
        lateinit var launched: Job
        launched = viewModelScope.launch {
            busy = true; steps = setOf(Step.LOCATE)
            val a = label ?: try {
                ReverseGeocoder.address(p, settings.googleKey)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (job !== launched) return@launch
            // Build at the exact fix; the reverse-geocoded address is only the label.
            search(a ?: "%.5f, %.5f".format(p.lat, p.lng), at = p)
        }
        job = launched
    }

    fun usePhoto(b: Bitmap) {
        if (!aiReady) { error = "Add a free Gemini key in settings to map your own photo"; return }
        job?.cancel()
        lateinit var launched: Job
        launched = viewModelScope.launch {
            busy = true; steps = setOf(Step.AI)
            try {
                val (p, g) = pipeline.analyzePhoto(b, scene.profile)
                scene = buildScene(p, b, g, scene.satellite); viewMode = ViewMode.PHOTO; isDemo = false
                Metrics.photoMapped()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                error = t.message
            } finally {
                if (job === launched) busy = false
            }
        }
        job = launched
    }

    /** "That's my house": rebuild on the tapped building and remember it for this address. */
    fun pickHouse(b: OsmBuilding) {
        val f = HomeFix(b.outline, scene.street, b.levels, b.heightM, b.buildingType, b.roofShape)
        settings.saveFix(address, f)
        search(address, pick = f)
    }

    /** Tapped a spot with no outline: rebuild exactly there (and remember it as a one-point pick). */
    fun pickPoint(p: LatLng) {
        val f = HomeFix(listOf(p), scene.street)
        settings.saveFix(address, f)
        search(address, pick = f)
    }

    /** Tap the house label: 1 → 2 → 3 stories, remembered for this address. */
    fun cycleStories() {
        val p = scene.profile; if (isDemo || p.kind != BuildingKind.HOUSE) return
        val n = p.stories % 3 + 1
        settings.saveStories(address, n)
        val keep = look.look.id
        scene = buildScene(pipeline.withStories(p, n), scene.photo, scene.photoGeometry, scene.satellite)
            .copy(candidates = scene.candidates, ambiguous = scene.ambiguous, street = scene.street)
        lookIndex = scene.looks.indexOfFirst { it.look.id == keep }.takeIf { it >= 0 } ?: 0
    }

    /** Wider map + outlines for the "tap your home" picker (the block, not just the lot). */
    /** Building outlines around wherever a satellite map is looking (picker + map pick). */
    var mapBuildings by mutableStateOf(emptyList<OsmBuilding>()); private set
    private var mapLoadedAt: LatLng? = null
    private var mapJob: Job? = null
    fun loadMapBuildings(center: LatLng, zoom: Double) {
        if (zoom < 16.0) return
        if (mapLoadedAt?.let { Geo.distanceM(it, center) < 80 } == true) return
        mapJob?.cancel()
        mapJob = viewModelScope.launch {
            runCatching { Overpass.lookup(center, radiusM = 170) }.getOrNull()?.let { r ->
                mapLoadedAt = center
                mapBuildings = (r.candidates + mapBuildings).distinctBy { b -> b.outline.first().let { "%.6f,%.6f".format(it.lat, it.lng) } }.take(900)
                if (scene.street == null && !isDemo) scene = scene.copy(street = r.nearestStreetPoint)
            }
        }
    }
    /** Prefetch outlines around the current house so the "wrong house?" map is ready. */
    fun openPicker() { scene.profile.location?.let { loadMapBuildings(it, 20.0) } }

    /** Picked straight off the map: label it by reverse geocoding, then build on exactly that building. */
    fun pickFromMap(b: OsmBuilding?, at: LatLng) {
        job?.cancel()
        job = viewModelScope.launch {
            busy = true; steps = setOf(Step.LOCATE); error = null
            val target = b?.let { Geo.centroid(it.outline) } ?: at
            val label = runCatching { ReverseGeocoder.address(target, settings.googleKey) }.getOrNull() ?: "%.5f, %.5f".format(target.lat, target.lng)
            busy = false
            if (b != null) {
                val f = HomeFix(b.outline, null, b.levels, b.heightM, b.buildingType, b.roofShape)
                settings.saveFix(label, f); search(label, pick = f)
            } else search(label, at = at)
        }
    }

    /** Where a fresh map should open: the current house, else the last one looked at. */
    fun mapStart(): Pair<LatLng, Double>? = (scene.profile.location?.takeIf { !isDemo } ?: lastLoc)?.let { it to 18.5 }
    private var lastLoc: LatLng? = null

    fun home() { job?.cancel(); busy = false; scene = demoScene(); isDemo = true; lookIndex = 0; viewMode = ViewMode.MODEL }

    private fun buildScene(p: HouseProfile, photo: Bitmap?, g: FacadeGeometry?, sat: SatelliteImage?): Scene {
        val house = House3DBuilder.build(p)
        val m = Measured.of(house)
        return Scene(p, house, m, LookEngine.rank(repo.catalog().looks, p, m), photo, g, sat)
    }

    private fun demoScene(): Scene = buildScene(
        HouseProfile(address = "", location = null, frontWidthFt = 52.0, depthFt = 34.0, stories = 2,
            architecture = Architecture.FARMHOUSE, bodyColor = 0xFFF2EFE8.toInt(), trimColor = 0xFFFFFFFF.toInt(), hasPorch = true, hasGarage = false,
            styleKnown = true, showcase = true),
        null, null, null,
    ).let { s -> s.copy(looks = s.looks.sortedByDescending { it.look.id == "victorian_grandeur" }) }

    private fun resolve(r: RankedLook): List<ResolvedLayer> = r.look.layers.mapNotNull { l ->
        val item = repo.item(l.itemId) ?: return@mapNotNull null
        if (item.render.primitive == "NONE") return@mapNotNull null
        ResolvedLayer(item, l.surface, l.density, (l.colorsOverride ?: item.colors).map(::hex))
    }
}
