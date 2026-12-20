import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.mikepenz.aboutlibraries.plugin")
}
// Firebase Analytics turns on only when app/google-services.json (from the Firebase console) is present.
if (file("google-services.json").exists()) apply(plugin = "com.google.gms.google-services")

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun key(name: String) = "\"" + (localProps.getProperty(name) ?: "").replace("\\", "\\\\").replace("\"", "\\\"") + "\""
// Public (non-secret) monetization config: affiliate IDs appear in every outbound link anyway.
fun pub(name: String) = key(name)

android {
    namespace = "com.twinkletrim.app"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.twinkletrim.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        // Default to no baked-in provider credentials. Debug builds may opt in below;
        // release artifacts must never inherit local.properties secrets.
        buildConfigField("String", "GOOGLE_MAPS_API_KEY", "\"\"")
        buildConfigField("String", "ANTHROPIC_API_KEY", "\"\"")
        buildConfigField("String", "RENTCAST_API_KEY", "\"\"")
        // Mapillary client tokens are meant to ship in apps (read-only, rate-limited per app).
        buildConfigField("String", "MAPILLARY_TOKEN", pub("MAPILLARY_CLIENT_TOKEN"))
        buildConfigField("String", "GEMINI_API_KEY", "\"\"")
        // Revenue: Amazon Associates tracking ID, and per-retailer link wrappers
        // ("Walmart=https://goto.walmart.com/c/A/B/C?u={url}&subId1={sub}|Home Depot=...").
        buildConfigField("String", "AMAZON_ASSOCIATE_TAG", pub("AMAZON_ASSOCIATE_TAG"))
        buildConfigField("String", "AFFILIATE_TEMPLATES", pub("AFFILIATE_TEMPLATES"))
        buildConfigField("String", "PRIVACY_POLICY_URL", pub("PRIVACY_POLICY_URL")) // e.g. https://twinkletrim.app/privacy
        // TwinkleTrim backend (backend/): photo reading, property records and the live decor catalog.
        // Empty = no backend; the app then uses the bundled catalog and the debug-only BYO keys.
        buildConfigField("String", "BACKEND_URL", pub("BACKEND_URL")) // e.g. https://api.twinkletrim.app
        // Host of the https share links (/h?...). Empty = share text only, no link.
        buildConfigField("String", "SHARE_HOST", pub("SHARE_HOST")) // e.g. twinkletrim.app
        // A blank host would make the link filter match every https URL, so it falls back to a host that never resolves.
        manifestPlaceholders["shareHost"] = localProps.getProperty("SHARE_HOST")?.takeIf { it.isNotBlank() } ?: "share.twinkletrim.invalid"
    }
    val uploadProps = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
    if (uploadProps != null) signingConfigs.create("upload") {
        storeFile = rootProject.file(uploadProps.getProperty("storeFile"))
        storePassword = uploadProps.getProperty("storePassword")
        keyAlias = uploadProps.getProperty("keyAlias")
        keyPassword = uploadProps.getProperty("keyPassword")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    buildTypes {
        getByName("debug") {
            buildConfigField("String", "GOOGLE_MAPS_API_KEY", key("GOOGLE_MAPS_API_KEY"))
            buildConfigField("String", "ANTHROPIC_API_KEY", key("ANTHROPIC_API_KEY"))
            buildConfigField("String", "RENTCAST_API_KEY", key("RENTCAST_API_KEY"))
            val debugMapillary = localProps.getProperty("MAPILLARY_TOKEN")?.takeIf { it.isNotBlank() } ?: localProps.getProperty("MAPILLARY_CLIENT_TOKEN") ?: ""
            buildConfigField("String", "MAPILLARY_TOKEN", "\"" + debugMapillary.replace("\\", "\\\\").replace("\"", "\\\"") + "\"")
            buildConfigField("String", "GEMINI_API_KEY", key("GEMINI_API_KEY"))
        }
        release {
            // The Claude SDK (and its Jackson) is debug-only now, so release can shrink safely.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Upload key from keystore.properties (never committed). Without it the release is left unsigned,
            // never debug-signed: Play rejects debug-signed bundles.
            signingConfigs.findByName("upload")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources.excludes += setOf(
            "META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES", "META-INF/LICENSE*",
            "META-INF/NOTICE*", "META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/*.kotlin_module"
        )
    }
}



// Open-source notices (the packaging block strips META-INF/LICENSE*/NOTICE*, so the app must show them).
// Refresh after dependency changes: ./gradlew :app:exportLibraryDefinitions
aboutLibraries {
    export {
        outputFile = file("src/main/res/raw/aboutlibraries.json")
        prettyPrint = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.11.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    // Claude via the SDK only in debug builds (developer's own key); release reads photos through backend/.
    debugImplementation("com.anthropic:anthropic-java:3.13.0")
    // Measurement & attribution (Google Play services)
    implementation(platform("com.google.firebase:firebase-bom:35.2.0"))
    implementation("com.google.firebase:firebase-analytics")
    implementation("com.google.firebase:firebase-appcheck-playintegrity")
    debugImplementation("com.google.firebase:firebase-appcheck-debug")
    implementation("com.android.installreferrer:installreferrer:2.2")
    implementation("com.google.android.play:review-ktx:2.0.2")
    implementation("com.mikepenz:aboutlibraries-compose-m3:15.3.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}
