package com.twinkletrim.app.data

import android.graphics.Bitmap
import android.util.Base64
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.models.messages.Base64ImageSource
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.ImageBlockParam
import com.anthropic.models.messages.JsonOutputFormat
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.TextBlockParam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.time.Duration

@Serializable
data class Pt(val x: Double, val y: Double)
@Serializable
data class Box(val l: Double, val t: Double, val r: Double, val b: Double)
@Serializable
data class Line(val points: List<Pt>)
@Serializable
data class Oval(val cx: Double, val cy: Double, val rx: Double, val ry: Double)

@Serializable
data class FacadeAnalysis(
    val houseVisible: Boolean,
    val architecture: String,
    val stories: Int,
    val roofType: String,
    val bodyColorHex: String,
    val trimColorHex: String,
    val hasPorch: Boolean,
    val hasGarage: Boolean,
    val houseLeft: Double,
    val houseRight: Double,
    val eaves: List<Line>,
    val rakes: List<Line>,
    val peaks: List<Pt>,
    val windows: List<Box>,
    val doors: List<Box>,
    val garageDoors: List<Box>,
    val columns: List<Line>,
    val porchBeams: List<Line>,
    val shrubs: List<Oval>,
    val wallSpots: List<Pt>,
    val notes: String,
)

/**
 * Claude vision reads the street-facing photo and returns the façade geometry that decorations
 * attach to (roof edges, gable peaks, windows, doors, columns, shrubs) as normalized coordinates.
 */
/** Any vision model that maps a façade photo (Claude, or the free Gemini tier). */
interface FacadeReader {
    val name: String
    suspend fun analyze(image: Bitmap, context: String): FacadeAnalysis
}

class FacadeAnalyzer(private val apiKey: String) : FacadeReader {
    override val name = "Claude"

    override suspend fun analyze(image: Bitmap, context: String): FacadeAnalysis = withContext(Dispatchers.IO) {
        val client = AnthropicOkHttpClient.builder().apiKey(apiKey).timeout(Duration.ofMinutes(3)).build()
        try {
            val b64 = jpegBase64(image)

            val params = MessageCreateParams.builder()
                .model("claude-opus-5-5")
                .maxTokens(16000L)
                .system(SYSTEM)
                .outputConfig(
                    OutputConfig.builder()
                        .effort(OutputConfig.Effort.MEDIUM)
                        .format(JsonOutputFormat.builder().schema(
                            JsonOutputFormat.Schema.builder().putAllAdditionalProperties(
                                SCHEMA.mapValues { JsonValue.from(it.value) }).build()
                        ).build())
                        .build()
                )
                .addUserMessageOfContentBlockParams(listOf(
                    ContentBlockParam.ofImage(ImageBlockParam.builder().source(
                        Base64ImageSource.builder().data(b64).mediaType(Base64ImageSource.MediaType.IMAGE_JPEG).build()
                    ).build()),
                    ContentBlockParam.ofText(TextBlockParam.builder().text(prompt(context)).build()),
                ))
                // Server-side refusal fallback (routes a refused request to a fallback model).
                .putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
                .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
                .build()

            val msg = client.messages().create(params)
            if (msg.stopReason().orElse(null) == StopReason.REFUSAL) error("The AI declined to analyze this image")
            val text = msg.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("")
            Http.json.decodeFromString(FacadeAnalysis.serializer(), text)
        } finally {
            client.close()
        }
    }

    companion object {
    fun jpegBase64(image: Bitmap): String =
        Base64.encodeToString(ByteArrayOutputStream().also { scaled(image).compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray(), Base64.NO_WRAP)

    private fun scaled(b: Bitmap): Bitmap {
        val max = 1280
        if (b.width <= max && b.height <= max) return b
        val s = max.toFloat() / maxOf(b.width, b.height)
        return Bitmap.createScaledBitmap(b, (b.width * s).toInt(), (b.height * s).toInt(), true)
    }

    fun prompt(context: String) = """
        Map this home's street-facing façade so holiday lights and decor can be drawn exactly on it.
        Known property data: $context

        Coordinates: normalized to the image, x and y in [0,1], origin top-left, y grows downward.
        - eaves: each horizontal gutter/fascia run where icicle lights would hang (left→right points).
        - rakes: each sloped roof edge of a gable, from eave corner up to the apex (include both sides of every visible gable, including dormers and porch gables).
        - peaks: apex point of every gable, highest first.
        - windows, doors (front entry only), garageDoors: tight boxes. Include every clearly visible window on the façade.
        - columns: porch posts as a 2-point line bottom→top. porchBeams: porch header/beam line left→right.
        - shrubs: bushes/hedges in front of the house as ellipses (skip trees taller than the eaves).
        - wallSpots: 0-4 blank wall areas good for a hanging snowflake/star motif.
        - houseLeft/houseRight: x extent of the main house body (exclude garage only if it is detached).
        Trace the real roofline precisely – this geometry is where every bulb is placed.
        If the house is hidden (trees, vehicles, wrong building) set houseVisible=false and give your best estimate.
        architecture: one of COLONIAL, RANCH, CRAFTSMAN, CAPE_COD, VICTORIAN, TUDOR, MODERN, CONTEMPORARY, FARMHOUSE, MEDITERRANEAN, SPLIT_LEVEL, TOWNHOUSE, COTTAGE, BUNGALOW, A_FRAME.
        roofType: one of GABLE, HIP, FLAT, CROSS_GABLE, GAMBREL, MANSARD. Colors as #RRGGBB of the main siding and trim.
    """.trimIndent()

        const val SYSTEM = "You are an architectural vision assistant for a holiday-decor visualizer. Return only geometry that matches what is visible in the photo."

        private val pt = mapOf("type" to "object", "additionalProperties" to false, "required" to listOf("x", "y"),
            "properties" to mapOf("x" to mapOf("type" to "number"), "y" to mapOf("type" to "number")))
        private val box = mapOf("type" to "object", "additionalProperties" to false, "required" to listOf("l", "t", "r", "b"),
            "properties" to listOf("l", "t", "r", "b").associateWith { mapOf("type" to "number") })
        private val line = mapOf("type" to "object", "additionalProperties" to false, "required" to listOf("points"),
            "properties" to mapOf("points" to mapOf("type" to "array", "items" to pt)))
        private val oval = mapOf("type" to "object", "additionalProperties" to false, "required" to listOf("cx", "cy", "rx", "ry"),
            "properties" to listOf("cx", "cy", "rx", "ry").associateWith { mapOf("type" to "number") })
        private fun arr(item: Any) = mapOf("type" to "array", "items" to item)

        private val props: Map<String, Any> = linkedMapOf(
            "houseVisible" to mapOf("type" to "boolean"),
            "architecture" to mapOf("type" to "string"),
            "stories" to mapOf("type" to "integer"),
            "roofType" to mapOf("type" to "string"),
            "bodyColorHex" to mapOf("type" to "string"),
            "trimColorHex" to mapOf("type" to "string"),
            "hasPorch" to mapOf("type" to "boolean"),
            "hasGarage" to mapOf("type" to "boolean"),
            "houseLeft" to mapOf("type" to "number"),
            "houseRight" to mapOf("type" to "number"),
            "eaves" to arr(line), "rakes" to arr(line), "peaks" to arr(pt),
            "windows" to arr(box), "doors" to arr(box), "garageDoors" to arr(box),
            "columns" to arr(line), "porchBeams" to arr(line), "shrubs" to arr(oval), "wallSpots" to arr(pt),
            "notes" to mapOf("type" to "string"),
        )
        val SCHEMA: Map<String, Any> = mapOf(
            "type" to "object", "additionalProperties" to false,
            "required" to props.keys.toList(), "properties" to props,
        )
    }
}

fun FacadeAnalysis.toGeometry(aspect: Float): FacadeGeometry {
    fun c(v: Double) = v.toFloat().coerceIn(0f, 1f)
    fun p(x: Pt) = P(c(x.x), c(x.y))
    fun r(b: Box) = Rect(c(minOf(b.l, b.r)), c(minOf(b.t, b.b)), c(maxOf(b.l, b.r)), c(maxOf(b.t, b.b)))
    fun l(x: Line) = x.points.map(::p)
    return FacadeGeometry(
        eaves = eaves.map(::l).filter { it.size >= 2 },
        rakes = rakes.map(::l).filter { it.size >= 2 },
        peaks = peaks.map(::p),
        windows = windows.map(::r).filter { it.w > 0.005f && it.h > 0.005f },
        doors = doors.map(::r),
        garageDoors = garageDoors.map(::r),
        columns = columns.map(::l).filter { it.size >= 2 },
        porchBeams = porchBeams.map(::l).filter { it.size >= 2 },
        shrubs = shrubs.map { Ellipse(c(it.cx), c(it.cy), c(it.rx), c(it.ry)) },
        wallSpots = wallSpots.map(::p),
        houseLeft = c(minOf(houseLeft, houseRight)), houseRight = c(maxOf(houseLeft, houseRight)).coerceAtLeast(c(minOf(houseLeft, houseRight)) + 0.1f),
        aspect = aspect, source = "ai",
    )
}

/**
 * The openings and bushes the reader actually saw, re-expressed against the house itself so the 3D model
 * can place them: u across the house body, v in eave heights (ground → eave line read from the same photo).
 */
fun FacadeAnalysis.toSeen(): com.twinkletrim.app.data.SeenFacade {
    val hl = minOf(houseLeft, houseRight); val hr = maxOf(houseLeft, houseRight); val span = (hr - hl).coerceAtLeast(0.05)
    fun med(v: List<Double>) = v.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
    val openings = windows + doors + garageDoors
    // ground: bottom of the doors (they sit on it); else below the lowest window by a typical sill height
    val ground = (doors + garageDoors).maxOfOrNull { maxOf(it.t, it.b) }
        ?: windows.maxOfOrNull { maxOf(it.t, it.b) }?.let { lb -> lb + (windows.map { kotlin.math.abs(it.b - it.t) }.average() * .7) }
    // eave line: the gutter runs across the house; else the low ends of the rakes; else just above the highest opening
    val eave = med(eaves.flatMap { l -> l.points.filter { it.x in hl..hr }.map { it.y } })
        ?: med(rakes.mapNotNull { l -> l.points.maxOfOrNull { it.y } })
        ?: openings.minOfOrNull { minOf(it.t, it.b) }?.let { it - .04 }
    if (ground == null || eave == null || ground - eave < .05) return com.twinkletrim.app.data.SeenFacade()
    val hgt = ground - eave
    fun u(x: Double) = ((x - hl) / span).toFloat().coerceIn(0f, 1f)
    fun v(y: Double) = ((ground - y) / hgt).toFloat().coerceIn(0f, 2.5f)
    fun box(b: Box) = com.twinkletrim.app.data.SeenBox(u(minOf(b.l, b.r)), u(maxOf(b.l, b.r)), v(maxOf(b.t, b.b)), v(minOf(b.t, b.b)))
    fun ok(b: com.twinkletrim.app.data.SeenBox) = b.u1 - b.u0 > .005f && b.v1 - b.v0 > .02f
    val porchXs = columns.flatMap { l -> l.points.map { it.x } } + porchBeams.flatMap { l -> l.points.map { it.x } }
    return com.twinkletrim.app.data.SeenFacade(
        windows = windows.map(::box).filter(::ok),
        doors = doors.map(::box).filter(::ok),
        garageDoors = garageDoors.map(::box).filter(::ok),
        shrubs = shrubs.filter { it.cx in hl - .05..hr + .05 }.map { com.twinkletrim.app.data.SeenShrub(u(it.cx), (it.rx / span).toFloat().coerceIn(.01f, .2f), (it.ry * 2 / hgt).toFloat().coerceIn(.05f, 1f)) },
        porch = if (hasPorch && porchXs.size >= 2) u(porchXs.min()) to u(porchXs.max()) else null,
    )
}
