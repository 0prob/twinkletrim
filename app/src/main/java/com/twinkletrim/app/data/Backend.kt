package com.twinkletrim.app.data

import android.content.Context
import android.graphics.Bitmap
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.coroutines.resume

/**
 * The TwinkleTrim backend (backend/): holds the model and RentCast keys so the app never does.
 * Every call carries a Firebase App Check token proving it comes from this app on a real device.
 */
class Backend(private val context: Context, private val base: String) {

    /**
     * A single-use App Check token (the backend consumes each one), or null when Firebase isn't
     * configured in this build (the backend then refuses).
     */
    private suspend fun token(): String? {
        if (runCatching { FirebaseApp.getApps(context).isEmpty() }.getOrDefault(true)) return null
        return suspendCancellableCoroutine { k ->
            FirebaseAppCheck.getInstance().limitedUseAppCheckToken
                .addOnSuccessListener { if (k.isActive) k.resume(it.token) }
                .addOnFailureListener { if (k.isActive) k.resume(null) }
        }
    }

    private suspend fun post(path: String, body: JsonObject, timeoutSec: Long): JsonObject {
        val headers = token()?.let { mapOf("X-Firebase-AppCheck" to it) } ?: emptyMap()
        val (code, text) = Http.call(base.trimEnd('/') + path, body.toString(), headers, timeoutSec)
        val json = runCatching { Http.json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (code != 200 || json == null) error(json?.get("error")?.jsonPrimitive?.contentOrNull ?: if (code == 0) "Offline" else "Server error $code")
        return json
    }

    /** Façade reading on the server (Gemini, then Claude). */
    inner class Reader : FacadeReader {
        override var name = "TwinkleTrim AI"; private set
        override suspend fun analyze(image: Bitmap, context: String): FacadeAnalysis {
            val r = post("/v1/facade/analyze", buildJsonObject { put("image", FacadeSpec.jpegBase64(image)); put("context", context) }, 180)
            r["reader"]?.jsonPrimitive?.contentOrNull?.let { name = it }
            return Http.json.decodeFromJsonElement(FacadeAnalysis.serializer(), r["analysis"] ?: error("Empty reading"))
        }
    }

    /** RentCast property record via the server; only the fields the app uses come back. */
    suspend fun record(address: String): PropertyRecord? {
        val r = post("/v1/property/record", buildJsonObject { put("address", address) }, 15)["record"] as? JsonObject ?: return null
        fun s(k: String) = r[k]?.jsonPrimitive?.contentOrNull
        fun i(k: String) = r[k]?.jsonPrimitive?.intOrNull
        return PropertyRecord(sqft = i("sqft"), yearBuilt = i("yearBuilt"), propertyType = s("propertyType"), floors = i("floors"),
            architecture = s("architecture"), roofType = s("roofType"), exterior = s("exterior"), garage = r["garage"]?.jsonPrimitive?.booleanOrNull)
    }
}
