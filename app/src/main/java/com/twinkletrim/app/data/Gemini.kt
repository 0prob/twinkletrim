package com.twinkletrim.app.data

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Google Gemini free tier (key from aistudio.google.com — Google account only, no billing).
 * Same façade prompt and schema as the Claude reader. The model is picked from the key's own
 * model list (newest Flash), so new model names need no app update.
 */
class GeminiFacadeAnalyzer(private val key: String, private val settings: Settings? = null) : FacadeReader {
    override val name = "Gemini"

    override suspend fun analyze(image: Bitmap, context: String): FacadeAnalysis = withContext(Dispatchers.IO) {
        val img = FacadeSpec.jpegBase64(image)
        val models = listOfNotNull(settings?.geminiModel?.takeIf { it.isNotBlank() }) + Gemini.flashModels(key).getOrThrow()
        var lastErr = "no Gemini model available for this key"; var rank = -1
        // Keep the most telling failure: "busy" beats a quota 429, which beats a retired model's 404.
        val fail = { code: Int, msg: String -> synchronized(this@GeminiFacadeAnalyzer) {
            val r = when (code) { 0, 500, 503, 504 -> 3; 429 -> 2; 404 -> 0; else -> 1 }; if (r > rank) { rank = r; lastErr = msg } } }

        suspend fun attempt(m: String): FacadeAnalysis? {
            for (strict in listOf(true, false)) {
                val (code, body) = runCatching {
                    Http.call("${Gemini.BASE}/$m:generateContent", request(img, context, strict).toString(), mapOf("x-goog-api-key" to key), timeoutSec = 45)
                }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; 0 to "" }
                if (code == 200) {
                    val text = runCatching { answer(Http.json.parseToJsonElement(body)) }.getOrNull()
                    text?.let { t ->
                        val clean = t.trim().removePrefix("```json").removePrefix("```JSON").removePrefix("```").removeSuffix("```").trim()
                        runCatching { Http.json.decodeFromString(FacadeAnalysis.serializer(), clean) }.getOrNull()
                    }?.let { return it }
                    fail(1, "Gemini returned no answer")
                } else {
                    if (code == 404) Gemini.retired += m // gone for this key: skip it from now on
                    fail(code, Gemini.error(code, body))
                }
                // 400 may be the strict schema: retry once with JSON mode only. Anything else: give up on this model.
                if (code != 400) break
            }
            return null
        }

        // Newest models are often overloaded (503), retired ones 404 for new keys, some hang. Race 3 at a
        // time and take the first answer, so one stuck model doesn't stall the reading.
        val start = System.currentTimeMillis()
        for (wave in models.distinct().filterNot { it in Gemini.retired }.take(9).chunked(3)) {
            if (System.currentTimeMillis() - start > 100_000) break
            val win = coroutineScope {
                val done = Channel<Pair<String, FacadeAnalysis>?>(wave.size)
                val jobs = wave.map { m ->
                    launch {
                        val res = try {
                            attempt(m)?.let { m to it }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            null
                        }
                        done.trySend(res)
                    }
                }
                var r: Pair<String, FacadeAnalysis>? = null
                repeat(wave.size) { if (r == null) r = done.receive() }
                jobs.forEach { it.cancel() }; r
            }
            if (win != null) { settings?.geminiModel = win.first; return@withContext win.second }
        }
        error(lastErr)
    }

    private val schemaJson: JsonElement by lazy { toJson(FacadeSpec.SCHEMA) }

    private fun request(img: String, context: String, strict: Boolean): JsonObject {
        val prompt = FacadeSpec.prompt(context) +
            if (strict) "" else "\nReturn one JSON object that matches this JSON Schema exactly:\n" + schemaJson
        return obj(
            "systemInstruction" to obj("parts" to arr(obj("text" to JsonPrimitive(FacadeSpec.SYSTEM)))),
            "contents" to arr(obj("role" to JsonPrimitive("user"), "parts" to arr(
                obj("inlineData" to obj("mimeType" to JsonPrimitive("image/jpeg"), "data" to JsonPrimitive(img))),
                obj("text" to JsonPrimitive(prompt)),
            ))),
            "generationConfig" to JsonObject(buildMap {
                put("responseMimeType", JsonPrimitive("application/json"))
                put("temperature", JsonPrimitive(0.2))
                if (strict) put("responseJsonSchema", schemaJson)
            }),
        )
    }

    private fun answer(root: JsonElement): String? {
        val parts = root.jsonObject["candidates"]?.jsonArray?.firstOrNull()?.jsonObject?.get("content")?.jsonObject?.get("parts")?.jsonArray ?: return null
        return parts.mapNotNull { p -> p.jsonObject.takeIf { it["thought"]?.jsonPrimitive?.booleanOrNull != true }?.get("text")?.jsonPrimitive?.contentOrNull }
            .joinToString("").ifBlank { null }
    }

    private fun obj(vararg kv: Pair<String, JsonElement>) = JsonObject(mapOf(*kv))
    private fun arr(vararg v: JsonElement) = JsonArray(v.toList())
    private fun toJson(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is String -> JsonPrimitive(v); is Number -> JsonPrimitive(v); is Boolean -> JsonPrimitive(v)
        is Map<*, *> -> JsonObject(v.entries.associate { (k, x) -> k.toString() to toJson(x) })
        is List<*> -> JsonArray(v.map(::toJson))
        else -> JsonPrimitive(v.toString())
    }
}

object Gemini {
    const val BASE = "https://generativelanguage.googleapis.com/v1beta"
    /** Models that answered 404 (listed but retired for this key) — skipped for the rest of the run. */
    val retired: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())

    /** Free call (no quota used): lists the models this key can run; newest Flash first. Doubles as key validation. */
    suspend fun flashModels(key: String): Result<List<String>> = runCatching {
        val (code, body) = Http.call("$BASE/models?pageSize=200", headers = mapOf("x-goog-api-key" to key))
        if (code != 200) error(error(code, body))
        val all = Http.json.parseToJsonElement(body).jsonObject["models"]?.jsonArray.orEmpty().mapNotNull { m ->
            val o = m.jsonObject
            val name = o["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val methods = o["supportedGenerationMethods"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            name.takeIf { "generateContent" in methods }
        }
        val skip = Regex("lite|image|tts|audio|live|embed|thinking|learn|robotics|computer|nano|gemma|aqa", RegexOption.IGNORE_CASE)
        fun version(n: String) = Regex("""gemini-(\d+(?:\.\d+)?)""").find(n)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        val flash = all.filter { it.contains("flash", true) && !skip.containsMatchIn(it) }
            .sortedWith(compareBy<String>({ it.contains("preview") || it.contains("exp") }, { -version(it) }, { it.length }))
        flash.ifEmpty { all.filter { it.contains("gemini", true) && !skip.containsMatchIn(it) }.sortedBy { -version(it) } }
            .ifEmpty { error("This key can't run any Gemini model") }
    }

    fun error(code: Int, body: String): String {
        val msg = runCatching { Http.json.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull }.getOrNull()
        return when (code) {
            400, 403 -> if (msg?.contains("API key", true) == true) "Gemini key not valid" else "Gemini: ${msg ?: "request refused"}"
            429 -> "Gemini free daily limit reached — try again tomorrow"
            0, 500, 503, 504 -> "Gemini is busy — try again in a minute"
            404 -> "Gemini model unavailable for this key — try again"
            else -> "Gemini error $code"
        }
    }
}
