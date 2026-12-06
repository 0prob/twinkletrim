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
fun key(name: String) = "\"" + (localProps.getProperty(name) ?: "") + "\""
// Public (non-secret) monetization config: affiliate IDs appear in every outbound link anyway.
fun pub(name: String) = "\"" + (localProps.getProperty(name) ?: "").replace("\\", "\\\\").replace("\"", "\\\"") + "\""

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
        buildConfigField("String", "MAPILLARY_TOKEN", "\"\"")
        buildConfigField("String", "GEMINI_API_KEY", "\"\"")
        // Revenue: Amazon Associates tracking ID, and per-retailer link wrappers
        // ("Walmart=https://goto.walmart.com/c/A/B/C?u={url}&subId1={sub}|Home Depot=...").
        buildConfigField("String", "AMAZON_ASSOCIATE_TAG", pub("AMAZON_ASSOCIATE_TAG"))
        buildConfigField("String", "AFFILIATE_TEMPLATES", pub("AFFILIATE_TEMPLATES"))
        buildConfigField("String", "PRIVACY_POLICY_URL", pub("PRIVACY_POLICY_URL")) // e.g. https://twinkletrim.app/privacy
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
            buildConfigField("String", "MAPILLARY_TOKEN", key("MAPILLARY_TOKEN"))
            buildConfigField("String", "GEMINI_API_KEY", key("GEMINI_API_KEY"))
        }
        release {
            isMinifyEnabled = false // R8 off for now: anthropic-java/Jackson need keep rules before shrinking is safe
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
    implementation("com.anthropic:anthropic-java:3.17.0")
    // Measurement & attribution (Google Play services)
    implementation(platform("com.google.firebase:firebase-bom:35.2.0"))
    implementation("com.google.firebase:firebase-analytics")
    implementation("com.android.installreferrer:installreferrer:2.2")
    implementation("com.google.android.play:review-ktx:2.0.2")
    implementation("com.mikepenz:aboutlibraries-compose-m3:15.3.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}
