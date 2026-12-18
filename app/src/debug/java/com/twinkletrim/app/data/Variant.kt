package com.twinkletrim.app.data

import android.content.Context
import android.graphics.Bitmap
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
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration

/** Debug-build pieces: bring-your-own Claude key, and App Check's debug provider (prints a token to register). */
object Variant {
    fun claude(key: String): FacadeReader? = ClaudeFacadeReader(key)
    fun installAppCheck(ctx: Context) {
        if (FirebaseApp.getApps(ctx).isEmpty()) return
        FirebaseAppCheck.getInstance().installAppCheckProviderFactory(DebugAppCheckProviderFactory.getInstance())
    }
}

/**
 * Claude vision through the official Java SDK, with a key the developer entered. Debug builds only:
 * release builds read photos through the TwinkleTrim backend and ship without the SDK.
 */
class ClaudeFacadeReader(private val apiKey: String) : FacadeReader {
    override val name = "Claude"

    override suspend fun analyze(image: Bitmap, context: String): FacadeAnalysis = withContext(Dispatchers.IO) {
        val client = AnthropicOkHttpClient.builder().apiKey(apiKey).timeout(Duration.ofMinutes(3)).build()
        try {
            val b64 = FacadeSpec.jpegBase64(image)

            val params = MessageCreateParams.builder()
                .model("claude-opus-5-5")
                .maxTokens(16000L)
                .system(FacadeSpec.SYSTEM)
                .outputConfig(
                    OutputConfig.builder()
                        .effort(OutputConfig.Effort.MEDIUM)
                        .format(JsonOutputFormat.builder().schema(
                            JsonOutputFormat.Schema.builder().putAllAdditionalProperties(
                                FacadeSpec.SCHEMA.mapValues { JsonValue.from(it.value) }).build()
                        ).build())
                        .build()
                )
                .addUserMessageOfContentBlockParams(listOf(
                    ContentBlockParam.ofImage(ImageBlockParam.builder().source(
                        Base64ImageSource.builder().data(b64).mediaType(Base64ImageSource.MediaType.IMAGE_JPEG).build()
                    ).build()),
                    ContentBlockParam.ofText(TextBlockParam.builder().text(FacadeSpec.prompt(context)).build()),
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
}
