package com.twinkletrim.app.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.tan
import kotlin.math.cos
import kotlin.math.pow

// ======================================================================= HTTP

object Http {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(40, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            // OSM services require an identifying User-Agent; keep it generic.
            chain.proceed(chain.request().newBuilder().header("User-Agent", "TwinkleTrim/1.0 (Android)").build())
        }
        .build()
    val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Cancellable OkHttp call: coroutine cancellation (timeouts, races) aborts the socket. */
    private suspend fun bytes(req: Request): ByteArray = suspendCancellableCoroutine { cont ->
        val call = client.newCall(req)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    if (!cont.isActive) return
                    if (!r.isSuccessful) cont.resumeWithException(IOException("HTTP ${r.code} from ${req.url.host}"))
                    else runCatching { r.body.bytes() }.fold(
                        { if (cont.isActive) cont.resume(it) },
                        { if (cont.isActive) cont.resumeWithException(it) },
                    )
                }
            }
        })
    }

    suspend fun getJson(url: String, headers: Map<String, String> = emptyMap()): JsonElement {
        val req = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        val b = bytes(req)
        return withContext(Dispatchers.Default) { json.parseToJsonElement(b.decodeToString()) }
    }

    suspend fun postForm(url: String, form: Map<String, String>): JsonElement {
        val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
        val b = bytes(Request.Builder().url(url).post(body).build())
        return withContext(Dispatchers.Default) { json.parseToJsonElement(b.decodeToString()) }
    }

    /** Follow redirects (e.g. maps.app.goo.gl short links) and return where they land. */
    suspend fun finalUrl(url: String): String = suspendCancellableCoroutine { cont ->
        val call = client.newCall(Request.Builder().url(url).build())
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) { response.use { if (cont.isActive) cont.resume(it.request.url.toString()) } }
        })
    }

    /** Raw call that never throws on HTTP errors: (status code, body text). Long timeout for AI calls. */
    suspend fun call(url: String, jsonBody: String? = null, headers: Map<String, String> = emptyMap(), timeoutSec: Long = 40): Pair<Int, String> {
        val req = Request.Builder().url(url).apply {
            headers.forEach { (k, v) -> header(k, v) }
            if (jsonBody != null) post(jsonBody.toRequestBody("application/json".toMediaType()))
        }.build()
        val c = client.newBuilder().readTimeout(timeoutSec, TimeUnit.SECONDS).callTimeout(timeoutSec, TimeUnit.SECONDS).build().newCall(req)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { c.cancel() }
            c.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
                override fun onResponse(call: Call, response: Response) {
                    response.use { r ->
                        if (!cont.isActive) return
                        runCatching { r.code to r.body.string() }.fold(
                            { if (cont.isActive) cont.resume(it) },
                            { if (cont.isActive) cont.resumeWithException(it) },
                        )
                    }
                }
            })
        }
    }

    /** HTTP byte range (cloud-hosted tile archives). */
    suspend fun range(url: String, from: Long, length: Long): ByteArray =
        bytes(Request.Builder().url(url).header("Range", "bytes=$from-${from + length - 1}").build())

    suspend fun getBitmap(url: String): Bitmap? {
        val b = runCatching { bytes(Request.Builder().url(url).build()) }.getOrNull() ?: return null
        return withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(b, 0, b.size) }
    }
}

private val JsonElement.obj get() = this as? JsonObject
private fun JsonObject.str(k: String) = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
private fun JsonObject.num(k: String) = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.doubleOrNull
private fun JsonObject.arr(k: String) = this[k] as? JsonArray

// ======================================================================= Geocoding

data class Geocoded(val formatted: String, val location: LatLng, val source: String)

/**
 * Geocoding cascade: Google (rooftop precision, needs key) → US Census (free, US, address-range
 * interpolated) → OpenStreetMap Nominatim (free, worldwide).
 */
object Geocoder {
    /** Unit designators confuse free geocoders ("Apt 4B", "Unit 12", "Ste 300", "#7"): the building is what we want. */
    fun buildingAddress(a: String) = a.replace(Regex("""(?i)[,\s]+(apt|apartment|unit|ste|suite|bldg|building|fl|floor|rm|room|#)\.?\s*#?\s*[\w-]+(?=,|$)"""), "").trim()

    /** Leading house number ("5801", "12B", "123-45"), lower-cased. */
    fun houseNumber(a: String?) = a?.let { Regex("""^\s*(\d+(?:-\d+)?[A-Za-z]?)\b""").find(it)?.groupValues?.get(1)?.lowercase() }

    /** True when [target] matches an OSM/geocoder house-number tag (supports "101;103", "101-103", etc.). */
    fun matchesHouseNumber(tag: String?, target: String?): Boolean {
        if (target == null) return true
        if (tag.isNullOrBlank()) return false
        val t = target.trim().lowercase()
        val parts = tag.split(';', ',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (parts.any { it == t || houseNumber(it) == t }) return true
        val tNum = t.toIntOrNull()
        if (tNum != null) {
            for (p in parts) {
                val m = Regex("""^(\d+)\s*[-–]\s*(\d+)$""").find(p) ?: continue
                val lo = m.groupValues[1].toIntOrNull() ?: continue
                val hi = m.groupValues[2].toIntOrNull() ?: continue
                if (lo <= hi && hi - lo <= 20 && tNum in lo..hi && (tNum - lo) % 2 == 0) return true
            }
        }
        return false
    }

    /** Extract meaningful street-name words from a street string or full address. */
    fun streetWords(streetOrAddress: String?): List<String> {
        if (streetOrAddress.isNullOrBlank()) return emptyList()
        val body = Regex("""^\s*\d+(?:-\d+)?[A-Za-z]?\s+([^,]+)""").find(streetOrAddress)?.groupValues?.get(1) ?: streetOrAddress.substringBefore(',')
        return body.lowercase().split(Regex("""\W+""")).filter { it.length >= 3 && it !in STREET_STOPWORDS }
    }

    private val STREET_STOPWORDS = setOf(
        "ave", "avenue", "street", "road", "drive", "lane", "court", "way", "blvd", "boulevard",
        "place", "circle", "cir", "pkwy", "parkway", "ter", "terrace", "trl", "trail", "hwy", "highway",
        "loop", "sq", "square", "north", "south", "east", "west",
    )

    /**
     * A geocoder that answers with a *different* house number (Google's partial match on a neighbour,
     * a Census range snap) is wrong for us: skip it and ask the next one.
     */
    suspend fun geocode(rawAddress: String, googleKey: String): Geocoded {
        val address = buildingAddress(rawAddress)
        val num = houseNumber(address)
        fun sameNumber(found: String?) = num == null || matchesHouseNumber(found, num) || houseNumber(found) == num
        if (googleKey.isNotBlank()) runCatching {
            val url = "https://maps.googleapis.com/maps/api/geocode/json".toHttpUrl().newBuilder()
                .addQueryParameter("address", address).addQueryParameter("key", googleKey).build().toString()
            val results = Http.getJson(url).jsonObject.arr("results")?.map { it.jsonObject }.orEmpty()
            val picked = results.filter { r ->
                val streetNo = r.arr("address_components")?.firstOrNull { c -> c.jsonObject.arr("types")?.any { it.jsonPrimitive.content == "street_number" } == true }
                    ?.jsonObject?.str("long_name")
                num == null || matchesHouseNumber(streetNo, num)
            }.minByOrNull { r ->
                when (r["geometry"]?.jsonObject?.str("location_type")) {
                    "ROOFTOP" -> 0; "RANGE_INTERPOLATED" -> 1; "GEOMETRIC_CENTER" -> 2; else -> 3
                }
            } ?: error("partial match")
            val loc = picked["geometry"]!!.jsonObject["location"]!!.jsonObject
            return Geocoded(picked.str("formatted_address") ?: address, LatLng(loc.num("lat")!!, loc.num("lng")!!), "Google Geocoding")
        }
        runCatching {
            val url = "https://geocoding.geo.census.gov/geocoder/locations/onelineaddress".toHttpUrl().newBuilder()
                .addQueryParameter("address", address).addQueryParameter("benchmark", "Public_AR_Current")
                .addQueryParameter("format", "json").build().toString()
            val m = Http.getJson(url).jsonObject["result"]!!.jsonObject.arr("addressMatches")!!.first().jsonObject
            if (!sameNumber(m.str("matchedAddress"))) error("different number")
            val c = m["coordinates"]!!.jsonObject
            return Geocoded(m.str("matchedAddress") ?: address, LatLng(c.num("y")!!, c.num("x")!!), "US Census Geocoder")
        }
        suspend fun nominatim(country: String?): List<JsonObject> {
            val b = "https://nominatim.openstreetmap.org/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", address).addQueryParameter("format", "jsonv2").addQueryParameter("addressdetails", "1")
                .addQueryParameter("limit", "5")
            if (country != null) b.addQueryParameter("countrycodes", country)
            return Http.getJson(b.build().toString()).jsonArray.map { it.jsonObject }
        }
        val hits = nominatim("us").ifEmpty { nominatim(null) }
        val first = hits.firstOrNull { sameNumber(it["address"]?.jsonObject?.str("house_number")) }
            ?: hits.firstOrNull { it["address"]?.jsonObject?.str("house_number") == null }
            ?: error("Address not found")
        val a = first["address"]?.jsonObject
        val label = if (a?.str("house_number") != null && a.str("road") != null)
            listOfNotNull("${a.str("house_number")} ${a.str("road")}", a.str("city") ?: a.str("town") ?: a.str("village") ?: a.str("hamlet"), a.str("state"), a.str("postcode")).joinToString(", ")
            else first.str("display_name") ?: address
        val lat = first.str("lat")?.toDoubleOrNull() ?: error("Address not found")
        val lon = first.str("lon")?.toDoubleOrNull() ?: error("Address not found")
        return Geocoded(label, LatLng(lat, lon), "OpenStreetMap Nominatim")
    }
}

object ReverseGeocoder {
    suspend fun address(p: LatLng, googleKey: String): String? {
        if (googleKey.isNotBlank()) runCatching {
            val url = "https://maps.googleapis.com/maps/api/geocode/json".toHttpUrl().newBuilder()
                .addQueryParameter("latlng", "${p.lat},${p.lng}").addQueryParameter("result_type", "street_address")
                .addQueryParameter("key", googleKey).build().toString()
            Http.getJson(url).jsonObject.arr("results")?.firstOrNull()?.jsonObject?.str("formatted_address")?.let { return it }
        }
        return runCatching {
            val url = "https://nominatim.openstreetmap.org/reverse".toHttpUrl().newBuilder()
                .addQueryParameter("lat", p.lat.toString()).addQueryParameter("lon", p.lng.toString())
                .addQueryParameter("format", "jsonv2").addQueryParameter("zoom", "18").build().toString()
            val o = Http.getJson(url).jsonObject
            val a = o["address"]?.jsonObject
            if (a != null && a.str("house_number") != null)
                listOfNotNull(a.str("house_number") + " " + (a.str("road") ?: ""), a.str("city") ?: a.str("town") ?: a.str("village"), a.str("state"), a.str("postcode")).joinToString(", ")
            else o.str("display_name")
        }.getOrNull()
    }
}

// ======================================================================= OSM buildings + streets

data class OsmBuilding(
    val outline: List<LatLng>,
    val levels: Int?,
    val roofShape: String?,
    val buildingColour: String?,
    val heightM: Double?,
    val buildingType: String?,
    val houseNumber: String? = null,
    val roofColour: String? = null,
)

/** A house the user picked by hand (remembered per address). */
/** The building a person said is theirs, remembered per address. */
@kotlinx.serialization.Serializable
data class HomeFix(val outline: List<LatLng>, val street: LatLng?, val levels: Int? = null, val heightM: Double? = null, val type: String? = null, val roof: String? = null) {
    companion object {
        private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        fun encode(f: HomeFix): String = json.encodeToString(serializer(), f)

        /** JSON, or the pre-JSON "lat,lng;…|lat,lng|levels;height;type;roof" form saved by older versions. */
        fun decode(s: String): HomeFix? = runCatching {
            if (s.trimStart().startsWith("{")) return@runCatching json.decodeFromString(serializer(), s)
            val parts = s.split("|"); val poly = parts[0]; val st = parts.getOrNull(1)
            val tags = parts.getOrNull(2)?.split(";")
            fun ll(t: String) = t.split(",").let { LatLng(it[0].toDouble(), it[1].toDouble()) }
            HomeFix(poly.split(";").map(::ll), st?.takeIf { it.isNotBlank() }?.let(::ll),
                tags?.getOrNull(0)?.toIntOrNull(), tags?.getOrNull(1)?.toDoubleOrNull(), tags?.getOrNull(2)?.ifBlank { null }, tags?.getOrNull(3)?.ifBlank { null })
        }.getOrNull()?.takeIf { it.outline.isNotEmpty() }
    }
}

data class OsmResult(
    val building: OsmBuilding?, val nearestStreetPoint: LatLng?, val streetName: String?,
    /** Every nearby home-sized building, for the "that's my house" picker. */
    val candidates: List<OsmBuilding> = emptyList(),
    /** The pick could reasonably be a neighbour's (no exact address match). */
    val ambiguous: Boolean = false,
    /** Mapped driveways nearby (OSM highway=service + service=driveway). */
    val driveways: List<List<LatLng>> = emptyList(),
    /** Mapped entrances (OSM entrance=*), usually vertices of the building outline. */
    val entrances: List<Pair<LatLng, String>> = emptyList(),
    /** Garages, carports and sheds nearby (not candidates for "the house"). */
    val outbuildings: List<OsmBuilding> = emptyList(),
    /** Every nearby road line, so the front can be aimed from the chosen building itself. */
    val streets: List<Street> = emptyList(),
    /** Mapped trees (OSM natural=tree): position + tags (height, crown diameter, leaf type). */
    val trees: List<Pair<LatLng, Map<String, String>>> = emptyList(),
)

data class Street(val name: String?, val service: Boolean, val line: List<LatLng>)

/** OpenStreetMap Overpass: building footprint polygon + tags, and the nearest street (which side is "front"). */
object Overpass {
    private val endpoints = listOf(
        "https://overpass-api.de/api/interpreter", "https://overpass.openstreetmap.fr/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter", "https://overpass.private.coffee/api/interpreter",
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
    )

    suspend fun lookup(p: LatLng, houseNumber: String? = null, radiusM: Int = 60, streetHint: String? = null): OsmResult {
        val q = """
            [out:json][timeout:20];
            ( way["building"](around:$radiusM,${p.lat},${p.lng}); )->.b;
            ( way["highway"~"^(residential|living_street|unclassified|tertiary|secondary|primary|trunk|service)$"](around:120,${p.lat},${p.lng}); )->.h;
            ( node["addr:housenumber"](around:70,${p.lat},${p.lng}); )->.a;
            ( way["highway"="service"]["service"="driveway"](around:${radiusM + 30},${p.lat},${p.lng}); )->.d;
            ( node["entrance"](around:${radiusM},${p.lat},${p.lng}); )->.e;
            ( node["natural"="tree"](around:${radiusM},${p.lat},${p.lng}); )->.t;
            .b out tags geom; .h out tags geom; .a out tags; .d out tags geom; .e out tags; .t out tags;
        """.trimIndent()
        // Race all mirrors; first good answer wins, the rest are cancelled.
        return withTimeoutOrNull(12_000) {
            coroutineScope {
                val winner = CompletableDeferred<JsonElement?>()
                val jobs = endpoints.map { ep ->
                    launch {
                        runCatching { Http.postForm(ep, mapOf("data" to q)) }.onSuccess { el ->
                            val remark = el.obj?.str("remark")
                            val serverErr = remark != null && (remark.contains("error", true) || remark.contains("timed out", true))
                            if (!serverErr) winner.complete(el)
                        }
                    }
                }
                launch { jobs.forEach { it.join() }; winner.complete(null) }
                val r = winner.await(); jobs.forEach { it.cancel() }
                r?.let { parse(it, p, houseNumber, streetHint) }
            }
        } ?: error("Overpass busy")
    }

    private fun parse(root: JsonElement, p: LatLng, num: String?, streetHint: String? = null): OsmResult {
        val els = root.jsonObject.arr("elements") ?: JsonArray(emptyList())
        val buildings = mutableListOf<OsmBuilding>()
        val buildingStreet = java.util.IdentityHashMap<OsmBuilding, String?>()
        val addrNodes = mutableListOf<Triple<LatLng, String, String?>>()
        val driveways = mutableListOf<List<LatLng>>(); val entrances = mutableListOf<Pair<LatLng, String>>()
        val streets = mutableListOf<Street>(); val trees = mutableListOf<Pair<LatLng, Map<String, String>>>()
        val targetStreetWords = Geocoder.streetWords(streetHint)
        var street: LatLng? = null; var streetName: String? = null; var bestD = Double.MAX_VALUE; var streetDir: Pair<LatLng, LatLng>? = null
        for (e in els) {
            val o = e.jsonObject
            val tags = o["tags"]?.jsonObject ?: JsonObject(emptyMap())
            if (o.str("type") == "node") {
                val n = tags.str("addr:housenumber"); val la = o.num("lat"); val lo = o.num("lon")
                if (la != null && lo != null) {
                    if (n != null) addrNodes += Triple(LatLng(la, lo), n, tags.str("addr:street"))
                    tags.str("entrance")?.let { entrances += LatLng(la, lo) to it }
                    if (tags.str("natural") == "tree") trees += LatLng(la, lo) to tags.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap()
                }
                continue
            }
            val geom = o.arr("geometry")?.mapNotNull { g ->
                g.obj?.let { pt -> pt.num("lat")?.let { la -> pt.num("lon")?.let { lo -> LatLng(la, lo) } } }
            } ?: continue
            if (tags.containsKey("building")) {
                val b = OsmBuilding(
                    outline = geom,
                    levels = tags.str("building:levels")?.toDoubleOrNull()?.toInt(),
                    roofShape = tags.str("roof:shape"),
                    buildingColour = tags.str("building:colour"),
                    heightM = tags.str("height")?.removeSuffix("m")?.trim()?.toDoubleOrNull(),
                    buildingType = tags.str("building"),
                    houseNumber = tags.str("addr:housenumber"),
                    roofColour = tags.str("roof:colour"),
                )
                buildings += b
                buildingStreet[b] = tags.str("addr:street")
            } else if (tags.str("service") in setOf("driveway", "parking_aisle")) {
                if (tags.str("service") == "driveway") driveways += geom
            } else if (tags.containsKey("highway")) {
                val name = tags.str("name")
                streets += Street(name, tags.str("highway") == "service", geom)
                val named = name != null && targetStreetWords.isNotEmpty() && targetStreetWords.all { name.lowercase().contains(it) }
                for ((a, b) in geom.zipWithNext()) {
                    val c = Geo.closestOnPolyline(p, listOf(a, b)) ?: continue
                    val d = Geo.distanceM(p, c) + (if (tags.str("highway") == "service") 25.0 else 0.0) - (if (named) 80.0 else 0.0)
                    if (d < bestD) { bestD = d; street = c; streetName = name; streetDir = a to b }
                }
            }
        }
        // A building's address(es): its own tag, plus any address points inside it (handles duplexes/townhomes).
        fun nodesIn(b: OsmBuilding) = addrNodes.filter { Geo.pointInPolygon(it.first, b.outline) }
        fun streetMatches(s: String?): Boolean = s == null || targetStreetWords.isEmpty() || targetStreetWords.all { s.lowercase().contains(it) }
        fun numOf(b: OsmBuilding): String? {
            if (num != null) {
                if (Geocoder.matchesHouseNumber(b.houseNumber, num) && streetMatches(buildingStreet[b])) return num
                nodesIn(b).firstOrNull { Geocoder.matchesHouseNumber(it.second, num) && streetMatches(it.third ?: buildingStreet[b]) }?.let { return num }
            }
            return b.houseNumber ?: nodesIn(b).firstOrNull()?.second
        }
        fun isExactMatch(b: OsmBuilding): Boolean {
            if (num == null) return false
            if (Geocoder.matchesHouseNumber(b.houseNumber, num) && streetMatches(buildingStreet[b])) return true
            return nodesIn(b).any { Geocoder.matchesHouseNumber(it.second, num) && streetMatches(it.third ?: buildingStreet[b]) }
        }
        fun area(b: OsmBuilding) = Geo.polygonAreaM2(b.outline)
        val outTypes = setOf("garage", "garages", "shed", "carport", "roof", "hut")
        // every real structure is a candidate (homes, apartment blocks, offices, churches…); outbuildings aren't
        val homes = buildings.filter { it.buildingType !in outTypes && area(it) >= 30.0 }
            .map { it.copy(houseNumber = numOf(it)) }
        val outbuildings = buildings.filter { it.buildingType in outTypes || area(it) < 30.0 }
        fun res(b: OsmBuilding?, amb: Boolean) = OsmResult(b, street, streetName, homes, amb, driveways, entrances, outbuildings, streets, trees)

        // 1. Exact address match (respecting multi-unit nodes and street name).
        // 2. Point sits on a home (or fallback outbuilding) that isn't someone else's address.
        homes.filter { b -> isExactMatch(b) || (num != null && Geocoder.matchesHouseNumber(b.houseNumber, num)) }
            .minByOrNull { Geo.distanceM(p, Geo.centroid(it.outline)) }
            ?.let { return res(it, false) }
        homes.firstOrNull { Geo.pointInPolygon(p, it.outline) && (num == null || it.houseNumber == null || Geocoder.matchesHouseNumber(it.houseNumber, num)) }
            ?.let { return res(it, false) }
        buildings.firstOrNull { Geo.pointInPolygon(p, it.outline) && (num == null || numOf(it) == null || Geocoder.matchesHouseNumber(numOf(it), num)) }
            ?.let { return res(it.copy(houseNumber = numOf(it)), false) }

        // 3. Interpolated address points sit by the street in front of the lot: the house is the one set back
        //    *behind* the point, so weigh offset along the street far more than set-back distance.
        val others = homes.filter { it.houseNumber == null || num == null || Geocoder.matchesHouseNumber(it.houseNumber, num) }
        val scored = others.map { b ->
            val c = Geo.centroid(b.outline)
            val s = streetDir?.let { (a, z) ->
                val (sx, sy) = Geo.enu(a, z); val l = kotlin.math.hypot(sx, sy).coerceAtLeast(1e-6)
                val ux = sx / l; val uy = sy / l
                val (px, py) = Geo.enu(p, c)
                val along = px * ux + py * uy; val perp = -px * uy + py * ux
                val (qx, qy) = street?.let { Geo.enu(it, p) } ?: (0.0 to 0.0)
                val side = -qx * uy + qy * ux // which side of the street the address point is on
                kotlin.math.abs(along) + 0.35 * kotlin.math.abs(perp) + (if (side * perp < 0) 60.0 else 0.0)
            } ?: Geo.distanceM(p, c)
            b to s
        }.sortedBy { it.second }
        val chosen = scored.firstOrNull()?.first
        val ambiguous = scored.size >= 2 && scored[1].second - scored[0].second < 8.0
        return res(chosen, ambiguous)
    }
}

/** Fast fallback: Nominatim reverse lookup returns the building polygon the address sits on. */
object NominatimFootprint {
    suspend fun lookup(p: LatLng, streetHint: LatLng?, houseNumber: String? = null): OsmResult? {
        val url = "https://nominatim.openstreetmap.org/reverse".toHttpUrl().newBuilder()
            .addQueryParameter("lat", p.lat.toString()).addQueryParameter("lon", p.lng.toString())
            .addQueryParameter("format", "jsonv2").addQueryParameter("zoom", "18").addQueryParameter("layer", "address")
            .addQueryParameter("polygon_geojson", "1").addQueryParameter("extratags", "1").build().toString()
        val o = Http.getJson(url).jsonObject
        if (o.str("category") != "building") return null
        // Reverse lookup returns the nearest *addressed* building: reject a neighbour's.
        val hn = (o["address"] as? JsonObject)?.str("house_number")
        if (houseNumber != null && hn != null && !Geocoder.matchesHouseNumber(hn, houseNumber)) return null
        val gj = o["geojson"]?.jsonObject ?: return null
        if (gj.str("type") != "Polygon") return null
        val ring = gj["coordinates"]?.jsonArray?.firstOrNull()?.jsonArray?.mapNotNull { c ->
            val a = c.jsonArray
            val lon = a.getOrNull(0)?.jsonPrimitive?.doubleOrNull
            val lat = a.getOrNull(1)?.jsonPrimitive?.doubleOrNull
            if (lat != null && lon != null) LatLng(lat, lon) else null
        } ?: return null
        val x = o["extratags"] as? JsonObject
        val b = OsmBuilding(ring, x?.str("building:levels")?.toDoubleOrNull()?.toInt(), x?.str("roof:shape"), x?.str("building:colour"),
            x?.str("height")?.removeSuffix("m")?.trim()?.toDoubleOrNull(), o.str("type"), roofColour = x?.str("roof:colour"))
        // Street side: geocoders place the address point toward the street; else assume south-facing.
        val c = Geo.centroid(ring)
        val street = streetHint?.takeIf { !Geo.pointInPolygon(it, ring) && Geo.distanceM(it, c) > 4 }
        return OsmResult(b, street, (o["address"] as? JsonObject)?.str("road"))
    }
}

// ======================================================================= Google Solar (roof geometry)

data class SolarRoof(val pitchDeg: Double, val segments: Int, val distinctAzimuths: Int, val bboxW: Double, val bboxH: Double, val center: LatLng?)

/** Google Solar API buildingInsights: roof segment pitch/azimuth, building bounding box. */
object Solar {
    suspend fun roof(p: LatLng, key: String): SolarRoof? {
        if (key.isBlank()) return null
        val url = "https://solar.googleapis.com/v1/buildingInsights:findClosest".toHttpUrl().newBuilder()
            .addQueryParameter("location.latitude", p.lat.toString()).addQueryParameter("location.longitude", p.lng.toString())
            .addQueryParameter("requiredQuality", "LOW").addQueryParameter("key", key).build().toString()
        val r = Http.getJson(url).jsonObject
        val segs = r["solarPotential"]?.jsonObject?.arr("roofSegmentStats") ?: return null
        var wSum = 0.0; var pSum = 0.0
        val az = mutableSetOf<Int>()
        for (s in segs) {
            val o = s.jsonObject
            val area = o["stats"]?.jsonObject?.num("areaMeters2") ?: 1.0
            pSum += (o.num("pitchDegrees") ?: 0.0) * area; wSum += area
            o.num("azimuthDegrees")?.let { az += ((it + 45) / 90).toInt() % 4 }
        }
        val bb = r["boundingBox"]?.jsonObject
        var w = 0.0; var h = 0.0
        if (bb != null) {
            val sw = bb["sw"]!!.jsonObject; val ne = bb["ne"]!!.jsonObject
            val a = LatLng(sw.num("latitude")!!, sw.num("longitude")!!); val b = LatLng(ne.num("latitude")!!, ne.num("longitude")!!)
            val (e, n) = Geo.enu(a, b); w = kotlin.math.abs(e); h = kotlin.math.abs(n)
        }
        val c = r["center"]?.jsonObject?.let { LatLng(it.num("latitude")!!, it.num("longitude")!!) }
        return SolarRoof(if (wSum > 0) pSum / wSum else 22.0, segs.size, az.size, w, h, c)
    }
}

// ======================================================================= RentCast (property records)

data class PropertyRecord(
    val sqft: Int?, val yearBuilt: Int?, val propertyType: String?, val floors: Int?,
    val architecture: String?, val roofType: String?, val exterior: String?, val garage: Boolean?,
)

/** RentCast /v1/properties: public-record attributes (floors, architecture type, exterior, garage). */
object RentCast {
    suspend fun lookup(address: String, key: String): PropertyRecord? {
        if (key.isBlank()) return null
        val url = "https://api.rentcast.io/v1/properties".toHttpUrl().newBuilder().addQueryParameter("address", address).build().toString()
        val first = Http.getJson(url, mapOf("X-Api-Key" to key, "Accept" to "application/json")).jsonArray.firstOrNull()?.jsonObject ?: return null
        val f = first["features"]?.jsonObject
        return PropertyRecord(
            sqft = first.num("squareFootage")?.toInt(), yearBuilt = first.num("yearBuilt")?.toInt(),
            propertyType = first.str("propertyType"), floors = f?.num("floorCount")?.toInt(),
            architecture = f?.str("architectureType"), roofType = f?.str("roofType"), exterior = f?.str("exteriorType"),
            garage = (f?.get("garage") as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull(),
        )
    }
}

// ======================================================================= Imagery

data class StreetPano(val panoId: String, val location: LatLng, val date: String?)

/** Google Street View Static API (metadata is free; images are billed per load). */
object StreetView {
    suspend fun pano(p: LatLng, key: String): StreetPano? {
        if (key.isBlank()) return null
        val url = "https://maps.googleapis.com/maps/api/streetview/metadata".toHttpUrl().newBuilder()
            .addQueryParameter("location", "${p.lat},${p.lng}").addQueryParameter("radius", "80")
            .addQueryParameter("source", "outdoor").addQueryParameter("key", key).build().toString()
        val r = Http.getJson(url).jsonObject
        if (r.str("status") != "OK") return null
        val l = r["location"]!!.jsonObject
        return StreetPano(r.str("pano_id")!!, LatLng(l.num("lat")!!, l.num("lng")!!), r.str("date"))
    }

    suspend fun image(pano: StreetPano, heading: Double, fov: Double, pitch: Double, key: String): Bitmap? {
        val url = "https://maps.googleapis.com/maps/api/streetview".toHttpUrl().newBuilder()
            .addQueryParameter("size", "640x480").addQueryParameter("pano", pano.panoId)
            .addQueryParameter("heading", String.format(java.util.Locale.US, "%.1f", heading))
            .addQueryParameter("fov", String.format(java.util.Locale.US, "%.0f", fov))
            .addQueryParameter("pitch", String.format(java.util.Locale.US, "%.1f", pitch))
            .addQueryParameter("return_error_code", "true")
            .addQueryParameter("key", key).build().toString()
        return Http.getBitmap(url)
    }
}

/** A Web-Mercator satellite image with enough metadata to project lat/lng onto its pixels. */
data class SatelliteImage(val bitmap: Bitmap, val centerX: Double, val centerY: Double, val metersPerPx: Double, val source: String) {
    /** Image pixel → lat/lng (inverse Web-Mercator). */
    fun unproject(x: Float, y: Float): LatLng {
        val mx = centerX + (x - bitmap.width / 2.0) * metersPerPx; val my = centerY - (y - bitmap.height / 2.0) * metersPerPx
        val r = 6378137.0
        return LatLng(Math.toDegrees(2 * kotlin.math.atan(kotlin.math.exp(my / r)) - Math.PI / 2), Math.toDegrees(mx / r))
    }
    fun project(p: LatLng): Pair<Float, Float> =
        Pair(((Geo.mercX(p.lng) - centerX) / metersPerPx + bitmap.width / 2.0).toFloat(),
            ((centerY - Geo.mercY(p.lat)) / metersPerPx + bitmap.height / 2.0).toFloat())
}

/** Satellite: Google Static Maps (needs key) → Esri World Imagery export (no key). */
object Satellite {
    suspend fun fetch(center: LatLng, googleKey: String): SatelliteImage? {
        val cx = Geo.mercX(center.lng); val cy = Geo.mercY(center.lat)
        if (googleKey.isNotBlank()) runCatching {
            val zoom = 20
            val url = "https://maps.googleapis.com/maps/api/staticmap".toHttpUrl().newBuilder()
                .addQueryParameter("center", "${center.lat},${center.lng}").addQueryParameter("zoom", "$zoom")
                .addQueryParameter("size", "640x640").addQueryParameter("scale", "2").addQueryParameter("maptype", "satellite")
                .addQueryParameter("key", googleKey).build().toString()
            val bmp = Http.getBitmap(url) ?: error("no image")
            // Web-Mercator meters per output pixel (mercator meters, not ground meters).
            val mpp = 2 * Math.PI * 6378137.0 / (256 * 2.0.pow(zoom)) / 2.0
            return SatelliteImage(bmp, cx, cy, mpp, "Google Maps satellite")
        }
        return area(center, 55.0, 900)
    }

    /** Free Esri imagery of a square area ([radiusM] ground meters from centre to edge). */
    suspend fun area(center: LatLng, radiusM: Double, size: Int): SatelliteImage? {
        val cx = Geo.mercX(center.lng); val cy = Geo.mercY(center.lat)
        val halfM = radiusM / cos(Math.toRadians(center.lat)) // ground meters → mercator meters
        val url = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/export".toHttpUrl().newBuilder()
            .addQueryParameter("bbox", "${cx - halfM},${cy - halfM},${cx + halfM},${cy + halfM}")
            .addQueryParameter("bboxSR", "3857").addQueryParameter("imageSR", "3857")
            .addQueryParameter("size", "$size,$size").addQueryParameter("format", "jpg").addQueryParameter("f", "image").build().toString()
        val bmp = Http.getBitmap(url) ?: return null
        return SatelliteImage(bmp, cx, cy, 2 * halfM / bmp.width, "Esri World Imagery")
    }
}

internal fun JsonElement.asIntOrNull() = (this as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull
internal fun JsonElement.asStringOrNull() = this.jsonPrimitive.contentOrNull

// ======================================================================= Mapillary (free street-level photos)

data class StreetPhoto(val bitmap: Bitmap, val source: String, val date: String?, val pos: LatLng? = null)

/**
 * Free fallback for Street View: crowd-sourced street-level photos (free token, no billing).
 * Picks the perspective photo within 50 m whose camera actually faces the house, prefers a
 * 12–35 m stand-off, recent capture and good quality, then crops to the house.
 */
object Mapillary {
    suspend fun facade(center: LatLng, halfWidthM: Double, token: String, avoid: List<LatLng> = emptyList()): StreetPhoto? {
        if (token.isBlank()) return null
        val url = "https://graph.mapillary.com/images".toHttpUrl().newBuilder()
            .addQueryParameter("access_token", token)
            .addQueryParameter("fields", "id,thumb_2048_url,computed_compass_angle,compass_angle,computed_geometry,geometry,captured_at,is_pano,camera_type,camera_parameters,width,height,quality_score")
            .addQueryParameter("lat", center.lat.toString()).addQueryParameter("lng", center.lng.toString())
            .addQueryParameter("radius", "50").addQueryParameter("limit", "100").build().toString()
        val data = Http.getJson(url).jsonObject.arr("data") ?: return null
        val shots = data.mapNotNull { e ->
            val o = e.obj ?: return@mapNotNull null
            val pano = (o["is_pano"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull == "true"
            if (!pano && o.str("camera_type")?.let { it != "perspective" } == true) return@mapNotNull null
            val thumb = o.str("thumb_2048_url") ?: return@mapNotNull null
            val g = (o["computed_geometry"] ?: o["geometry"])?.obj?.arr("coordinates") ?: return@mapNotNull null
            val pos = LatLng(g[1].jsonPrimitive.doubleOrNull ?: return@mapNotNull null, g[0].jsonPrimitive.doubleOrNull ?: return@mapNotNull null)
            val angle = o.num("computed_compass_angle") ?: o.num("compass_angle") ?: return@mapNotNull null
            val w = o.num("width") ?: 4.0; val h = o.num("height") ?: 3.0
            val focal = o.arr("camera_parameters")?.firstOrNull()?.jsonPrimitive?.doubleOrNull?.takeIf { it > 0.2 }
            val hfov = focal?.let { 2 * Math.toDegrees(atan(0.5 * (if (w >= h) 1.0 else w / h) / it)) } ?: 70.0
            StreetPhotos.Shot(thumb, pos, angle, if (pano) 360.0 else hfov, o.num("captured_at")?.toLong(), o.num("quality_score") ?: 0.5)
        }
        return StreetPhotos.pick(center, halfWidthM, shots, "Mapillary street photo", avoid)
    }
}

/** KartaView (ex-OpenStreetCam): free crowd-sourced street photos, no key at all. Older and patchier than Mapillary. */
object KartaView {
    private val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
    suspend fun facade(center: LatLng, halfWidthM: Double, avoid: List<LatLng> = emptyList()): StreetPhoto? {
        val url = "https://api.kartaview.org/2.0/photo/".toHttpUrl().newBuilder()
            .addQueryParameter("lat", center.lat.toString()).addQueryParameter("lng", center.lng.toString())
            .addQueryParameter("radius", "55").addQueryParameter("itemsPerPage", "100").build().toString()
        val data = Http.getJson(url).jsonObject["result"]?.obj?.arr("data") ?: return null
        val shots = data.mapNotNull { e ->
            val o = e.obj ?: return@mapNotNull null
            if (o.str("projection") != "PLANE" || o.str("visibility")?.let { it != "public" } == true) return@mapNotNull null
            val img = o.str("imageLthUrl") ?: o.str("imageProcUrl") ?: return@mapNotNull null
            val pos = LatLng(o.str("lat")?.toDoubleOrNull() ?: return@mapNotNull null, o.str("lng")?.toDoubleOrNull() ?: return@mapNotNull null)
            val heading = o.str("heading")?.toDoubleOrNull()?.takeIf { it != 0.0 } ?: return@mapNotNull null // 0 = unknown
            val fov = o.str("fieldOfView")?.toDoubleOrNull()?.takeIf { it > 20 } ?: 65.0
            val at = o.str("shotDate")?.take(19)?.let { runCatching { java.time.LocalDateTime.parse(it, fmt).toInstant(java.time.ZoneOffset.UTC).toEpochMilli() }.getOrNull() }
            StreetPhotos.Shot(img, pos, heading, fov, at, 0.5)
        }
        return StreetPhotos.pick(center, halfWidthM, shots, "KartaView street photo", avoid)
    }
}

/** Shared chooser: the shot within ~55 m whose camera actually faces the house, cropped to it. */
object StreetPhotos {
    class Shot(val url: String, val pos: LatLng, val angle: Double, val hfov: Double, val at: Long?, val quality: Double)
    private class Cand(val shot: Shot, val diff: Double, val hfov: Double, val half: Double, val score: Double)

    /** [avoid]: camera spots already tried (house hidden there) — only shots ≥ 10 m away give a new view. */
    suspend fun pick(center: LatLng, halfWidthM: Double, shots: List<Shot>, source: String, avoid: List<LatLng> = emptyList()): StreetPhoto? {
        val now = System.currentTimeMillis()
        val ranked = shots.mapNotNull { s ->
            val dist = Geo.distanceM(s.pos, center)
            if (dist < 6 || dist > 55) return@mapNotNull null
            if (avoid.any { Geo.distanceM(it, s.pos) < 10 }) return@mapNotNull null
            val diff = ((Geo.bearing(s.pos, center) - s.angle + 540) % 360) - 180  // + = house right of centre
            val half = Math.toDegrees(atan(halfWidthM / dist))
            val ageYears = s.at?.let { (now - it) / 3.15e10 } ?: 5.0
            // 360° panorama: always sees the house; lower resolution once cropped, so it ranks after a good flat photo.
            if (s.hfov >= 360) return@mapNotNull Cand(s, diff, 360.0, half, 0.6 + abs(dist - 22) / 30 + ageYears * 0.12 - s.quality * 0.3)
            val hfov = s.hfov.coerceIn(40.0, 110.0)
            // House centre must be in frame; shots that also fit most of its width rank first.
            if (abs(diff) > hfov / 2 - 5) return@mapNotNull null
            val partial = if (abs(diff) + half * 0.5 > hfov / 2) 1.0 else 0.0
            Cand(s, diff, hfov, half, partial + abs(diff) / (hfov / 2) + abs(dist - 22) / 30 + ageYears * 0.12 - s.quality * 0.3)
        }.sortedBy { it.score }
        android.util.Log.d("TwinkleTrim", "$source: ${shots.size} shots, ${ranked.size} face the house, avoiding ${avoid.size}")
        for (best in ranked.take(3)) {
            val full = Http.getBitmap(best.shot.url) ?: continue
            val date = best.shot.at?.let { java.text.SimpleDateFormat("MMM yyyy", java.util.Locale.US).format(java.util.Date(it)) }
            if (best.hfov >= 360) { // equirectangular: x = heading, y = elevation (+90° top … −90° bottom)
                val span = (maxOf(best.half * 2.5, 50.0) / 360).coerceAtMost(1.0)
                val cx = (0.5 + best.diff / 360 + 1) % 1
                val w = (span * full.width).toInt().coerceIn(1, full.width)
                val y0 = (full.height * (0.5 - 35.0 / 180)).toInt().coerceIn(0, (full.height - 1).coerceAtLeast(0))
                val h = (full.height * (50.0 / 180)).toInt().coerceIn(1, (full.height - y0).coerceAtLeast(1))
                val rawX0 = kotlin.math.floor((cx - span / 2) * full.width).toInt()
                val x0 = ((rawX0 % full.width) + full.width) % full.width
                val crop = if (x0 + w <= full.width) {
                    Bitmap.createBitmap(full, x0, y0, w, h)
                } else {
                    val w1 = full.width - x0; val w2 = w - w1
                    val out = Bitmap.createBitmap(w, h, full.config ?: Bitmap.Config.ARGB_8888)
                    val c = android.graphics.Canvas(out)
                    c.drawBitmap(full, android.graphics.Rect(x0, y0, full.width, y0 + h), android.graphics.Rect(0, 0, w1, h), null)
                    c.drawBitmap(full, android.graphics.Rect(0, y0, w2, y0 + h), android.graphics.Rect(w1, 0, w, h), null)
                    out
                }
                if (crop !== full) full.recycle()
                return StreetPhoto(crop, source, date, best.shot.pos)
            }
            // Crop to the house: project its angular extent into the frame (pinhole model) plus a margin.
            val k = 2 * tan(Math.toRadians(best.hfov / 2))
            fun x(deg: Double) = 0.5 + tan(Math.toRadians(deg.coerceIn(-best.hfov / 2, best.hfov / 2))) / k
            val l = x(best.diff - best.half * 1.25); val r = x(best.diff + best.half * 1.25)
            val hw = maxOf((r - l) / 2, 0.22).coerceAtMost(0.5)
            val cx = ((l + r) / 2).coerceIn(hw, 1.0 - hw)
            val x0 = ((cx - hw) * full.width).toInt().coerceIn(0, (full.width - 1).coerceAtLeast(0))
            val x1 = ((cx + hw) * full.width).toInt().coerceIn(x0 + 1, full.width.coerceAtLeast(x0 + 1))
            val crop = if (x1 - x0 < full.width * 0.95 && x1 - x0 > full.width * 0.3 && x1 <= full.width) Bitmap.createBitmap(full, x0, 0, x1 - x0, full.height).also { if (it !== full) full.recycle() } else full
            return StreetPhoto(crop, source, date, best.shot.pos)
        }
        return null
    }
}
