package com.twinkletrim.app.data

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory

/** Release-build pieces: no bring-your-own model keys (photos go through the backend), Play Integrity attestation. */
object Variant {
    fun claude(@Suppress("UNUSED_PARAMETER") key: String): FacadeReader? = null
    fun installAppCheck(ctx: Context) {
        if (FirebaseApp.getApps(ctx).isEmpty()) return
        FirebaseAppCheck.getInstance().installAppCheckProviderFactory(PlayIntegrityAppCheckProviderFactory.getInstance())
    }
}
