package com.twinkletrim.app.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.derivedStateOf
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
import com.twinkletrim.app.BuildConfig
import com.twinkletrim.app.data.HolidaySpec
import com.twinkletrim.app.data.DecorLook
import com.twinkletrim.app.domain.Holidays
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate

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

    lateinit var sceneState: androidx.compose.runtime.MutableState<Scene>
    var scene: Scene
        get() = sceneState.value
        private set(v) { if (::sceneState.isInitialized) sceneState.value = v else sceneState = mutableStateOf(v) }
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

    /** The season being decorated for; opens on the one in progress or coming up next. */
    var holiday by mutableStateOf(Holidays.forDate(LocalDate.now(), repo.catalog().holidays)); private set
    val holidays: List<HolidaySpec> get() = repo.catalog().holidays

    /**
     * Run [block] as the one piece of foreground work: cancels whatever was running, and [busy] is
     * cleared only by the job that is still current (a superseded job must not hide the new one's spinner).
     */
    private fun launchJob(block: suspend CoroutineScope.(isCurrent: () -> Boolean) -> Unit) {
        job?.cancel()
        lateinit var launched: Job
        launched = viewModelScope.launch {
            try {
                block { job === launched }
            } catch (e: CancellationException) {
                throw e
            } finally {
                if (job === launched) busy = false
            }
        }
        job = launched
    }

    val aiReady get() = settings.reader() != null

    val look get() = scene.looks[lookIndex.coerceIn(0, scene.looks.lastIndex)]
    /** The look as it will be bought and drawn: the chosen look with the person's swaps applied. */
    val effectiveLook: DecorLook by derivedStateOf {
        look.look.let { l ->
            if (swaps.isEmpty()) l else l.copy(layers = l.layers.mapIndexed { i, ly -> swaps[i]?.let { ly.copy(itemId = it, colorsOverride = null) } ?: ly })
        }
    }
    val layers: List<ResolvedLayer> by derivedStateOf { resolve(effectiveLook) }
    val estimate: Estimate by derivedStateOf { LookEngine.estimate(repo, effectiveLook, scene.measured) }

    fun selectLook(i: Int) { lookIndex = i; userPicked = true; swaps = emptyMap(); scene.looks.getOrNull(i)?.let { Metrics.lookSelected(it.look.id) } }

    fun nextHoliday() { holidays.takeIf { it.isNotEmpty() }?.let { hs -> selectHoliday(hs[(hs.indexOfFirst { it.id == holiday.id } + 1) % hs.size].id) } }

    fun selectHoliday(id: String) {
        val h = holidays.firstOrNull { it.id == id } ?: return
        if (h.id == holiday.id) return
        holiday = h; rerank(keepLook = false)
    }

    /** Re-rank the current house's looks (new holiday or catalog), keeping the chosen look when it still exists. */
    private fun rerank(keepLook: Boolean = true) {
        val keep = look.look.id.takeIf { keepLook }
        scene = scene.copy(looks = ranked(scene.profile, scene.measured))
        lookIndex = keep?.let { id -> scene.looks.indexOfFirst { it.look.id == id }.takeIf { it >= 0 } } ?: 0
        swaps = emptyMap()
    }

    private fun ranked(p: HouseProfile, m: Measured): List<RankedLook> {
        val looks = repo.catalog().looks
        val r = LookEngine.rank(looks, p, m, holiday.id).ifEmpty { LookEngine.rank(looks, p, m, HolidaySpec.CHRISTMAS.id) }
        if (!p.showcase) return r
        val star = SHOWCASE[holiday.id]
        return r.sortedByDescending { it.look.id == star }
    }

    /** Layer index → replacement item id: "mix my own look". Cleared when the look changes. */
    var swaps by mutableStateOf(emptyMap<Int, String>()); private set

    /** Items that can stand in for layer [i]: same drawing primitive family, same holiday's look items or shared. */
    fun alternatives(i: Int): List<com.twinkletrim.app.data.DecorItem> {
        val layer = look.look.layers.getOrNull(i) ?: return emptyList()
        val cur = repo.item(layer.itemId) ?: return emptyList()
        val family = FAMILIES.firstOrNull { cur.render.primitive in it } ?: setOf(cur.render.primitive)
        val seasonal = repo.catalog().looks.filter { it.holiday == holiday.id }.flatMap { l -> l.layers.map { it.itemId } }.toSet()
        val used = repo.catalog().looks.flatMap { l -> l.layers.map { it.itemId } }.toSet()
        return repo.catalog().items.filter { it.render.primitive in family && (it.id in seasonal || it.id !in used) }
    }

    fun swapLayer(i: Int, itemId: String?) {
        val original = look.look.layers.getOrNull(i)?.itemId ?: return
        swaps = if (itemId == null || itemId == original) swaps - i else swaps + (i to itemId)
    }
    fun cycleAmbience() { ambience = Ambience.entries[(ambience.ordinal + 1) % Ambience.entries.size] }
    fun toggleView() { if (scene.photoGeometry != null) viewMode = if (viewMode == ViewMode.MODEL) ViewMode.PHOTO else ViewMode.MODEL }

    fun search(addr: String = address, at: LatLng? = null, pick: HomeFix? = null) {
        val a = addr.trim(); if (a.length < 5) return
        address = a
        launchJob {
            busy = true; error = null; steps = emptySet(); userPicked = false
            var first = true
            try {
                val fix = pick ?: if (at == null) settings.fix(a) else null
                pipeline.run(a, at, fix, { s -> steps = steps + s }) { r -> show(r, first); first = false }
                settings.remember(a); com.twinkletrim.app.data.SeasonReminder.schedule(getApplication(), holidays); openPicker() // prefetch the "wrong house?" map so it opens instantly
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (first) error = t.message ?: "Couldn't find that address"
            }
        }
    }

    /** Swap in a refined house without disturbing the user: keep their chosen look, view and camera. */
    private fun show(r: PropertyResult, first: Boolean) {
        val keep = if (!first && userPicked) look.look.id else null
        scene = buildScene(r.profile, r.photo, r.photoGeometry, r.satellite).copy(candidates = r.candidates, ambiguous = r.ambiguous, street = r.street)
        val wanted = keep ?: pendingLook
        lookIndex = wanted?.let { id -> scene.looks.indexOfFirst { it.look.id == id }.takeIf { it >= 0 } } ?: 0
        if (first && pendingLook != null) { userPicked = scene.looks.any { it.look.id == pendingLook }; pendingLook = null }
        if (keep == null) swaps = emptyMap()
        if (first) {
            isDemo = false; viewMode = ViewMode.MODEL
            Metrics.houseBuilt(if (r.profile.kind == BuildingKind.HOUSE) "house" else "large", r.profile.sources.size)
        }
        r.profile.location?.let { lastLoc = it }
    }

    /** Something shared from Google Maps etc.: exact coordinates when available, else the address text. */
    fun openShared(raw: String) {
        launchJob { current ->
            busy = true; steps = setOf(Step.LOCATE); error = null
            val t = try {
                SharedLink.parse(raw)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (!current()) return@launchJob
            t?.look?.let { pendingLook = it }
            t?.holiday?.let { selectHoliday(it) }
            when {
                t == null -> error = "Couldn't read that link"
                t.at != null -> locate(t.at, t.address?.takeIf { SharedLink.looksLikeAddress(it) })
                else -> search(t.address!!)
            }
        }
    }

    /** A look named by a shared link: selected once the house it was shared for is built. */
    private var pendingLook: String? = null

    fun locate(p: LatLng, label: String? = null) {
        launchJob { current ->
            busy = true; steps = setOf(Step.LOCATE)
            val a = label ?: try {
                ReverseGeocoder.address(p, settings.googleKey)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (!current()) return@launchJob
            // Build at the exact fix; the reverse-geocoded address is only the label.
            search(a ?: String.format(java.util.Locale.US, "%.5f, %.5f", p.lat, p.lng), at = p)
        }
    }

    fun usePhoto(b: Bitmap) {
        if (!aiReady) { error = if (settings.byoKeys) "Add a free Gemini key in settings to map your own photo" else "Photo reading isn't available right now"; return }
        launchJob {
            busy = true; steps = setOf(Step.AI)
            try {
                val (p, g) = pipeline.analyzePhoto(b, scene.profile)
                scene = buildScene(p, b, g, scene.satellite); viewMode = ViewMode.PHOTO; isDemo = false
                Metrics.photoMapped()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                error = t.message
            }
        }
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
        settings.saveStories(address.ifBlank { p.address }, n)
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
                mapBuildings = (r.candidates + mapBuildings).distinctBy { b ->
                    b.outline.firstOrNull()?.let { String.format(java.util.Locale.US, "%.6f,%.6f", it.lat, it.lng) } ?: ""
                }.take(900)
                if (scene.street == null && !isDemo) scene = scene.copy(street = r.nearestStreetPoint)
            }
        }
    }
    /** Prefetch outlines around the current house so the "wrong house?" map is ready. */
    fun openPicker() { scene.profile.location?.let { loadMapBuildings(it, 20.0) } }

    /** Picked straight off the map: label it by reverse geocoding, then build on exactly that building. */
    fun pickFromMap(b: OsmBuilding?, at: LatLng) {
        launchJob { current ->
            busy = true; steps = setOf(Step.LOCATE); error = null
            val target = b?.let { Geo.centroid(it.outline) } ?: at
            val label = runCatching { ReverseGeocoder.address(target, settings.googleKey) }.getOrNull() ?: String.format(java.util.Locale.US, "%.5f, %.5f", target.lat, target.lng)
            if (!current()) return@launchJob
            if (b != null) {
                val f = HomeFix(b.outline, null, b.levels, b.heightM, b.buildingType, b.roofShape)
                settings.saveFix(label, f); search(label, pick = f)
            } else search(label, at = at)
        }
    }

    /** Where a fresh map should open: the current house, else the last one looked at. */
    fun mapStart(): Pair<LatLng, Double>? = (scene.profile.location?.takeIf { !isDemo } ?: lastLoc)?.let { it to 18.5 }
    private var lastLoc: LatLng? = null

    fun home() { job?.cancel(); busy = false; scene = demoScene(); isDemo = true; lookIndex = 0; swaps = emptyMap(); viewMode = ViewMode.MODEL }

    private fun buildScene(p: HouseProfile, photo: Bitmap?, g: FacadeGeometry?, sat: SatelliteImage?): Scene {
        val house = House3DBuilder.build(p)
        val m = Measured.of(house)
        return Scene(p, house, m, ranked(p, m), photo, g, sat)
    }

    private fun demoScene(): Scene = buildScene(
        HouseProfile(address = "", location = null, frontWidthFt = 52.0, depthFt = 34.0, stories = 2,
            architecture = Architecture.FARMHOUSE, bodyColor = 0xFFF2EFE8.toInt(), trimColor = 0xFFFFFFFF.toInt(), hasPorch = true, hasGarage = false,
            styleKnown = true, showcase = true),
        null, null, null,
    )

    private fun resolve(look: DecorLook): List<ResolvedLayer> = look.layers.mapNotNull { l ->
        val item = repo.item(l.itemId) ?: return@mapNotNull null
        if (item.render.primitive == "NONE") return@mapNotNull null
        ResolvedLayer(item, l.surface, l.density, (l.colorsOverride ?: item.colors).map(::hex))
    }

    init {
        scene = demoScene()
        // The catalog can be updated without a release; a newer one re-ranks the looks in place.
        viewModelScope.launch {
            if (repo.refresh(BuildConfig.BACKEND_URL)) {
                holiday = holidays.firstOrNull { it.id == holiday.id } ?: Holidays.forDate(LocalDate.now(), holidays)
                rerank()
            }
        }
        // "My house": reopen the last house looked at instead of the demo.
        settings.recent.firstOrNull()?.let { search(it) }
    }

    companion object {
        /** The look the demo farmhouse opens on, per holiday. */
        private val SHOWCASE = mapOf("christmas" to "victorian_grandeur", "halloween" to "ghostly_manor", "july4" to "porch_americana")
        /** Primitives that hang the same way and can replace one another in a layer. */
        private val FAMILIES = listOf(
            setOf("STRING", "RGB_CHASE", "FAIRY", "ROPE", "GLOBE_STRING", "OUTLINE"),
            setOf("ICICLE", "METEOR"), setOf("NET", "WEB"), setOf("SILHOUETTE", "CURTAIN", "CANDLE"),
            setOf("STAR", "SNOWFLAKE"), setOf("WREATH"), setOf("GARLAND", "SWAG", "BUNTING"),
        )
    }
}
