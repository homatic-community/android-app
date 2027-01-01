import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.roborazzi)
}

// Upload key lives outside git (like ios-app Secrets.plist); release builds are unsigned without it.
// TelemetryDeck App ID: -Ptelemetrydeck.appId, else the same git-ignored HANative/Secrets.plist the iOS app reads
// (same app, signals carry platform=Android). Blank → nothing is sent. Never committed.
val telemetryAppId: String = providers.gradleProperty("telemetrydeck.appId").orNull ?: run {
    val plist = file("${rootProject.extra["iosApp"]}/HANative/Secrets.plist")
    if (!plist.exists()) "" else Regex("<key>TelemetryDeckAppID</key>\\s*<string>([^<]*)</string>").find(plist.readText())?.groupValues?.get(1) ?: ""
}

// Push (FCM): the Firebase app values from the git-ignored app/google-services.json, as string resources of release builds
// (what the google-services plugin would generate; no plugin, no other Firebase product). Debug builds have no push,
// like iOS: their registration would sit next to the real one in HA. No file → no push.
@Suppress("UNCHECKED_CAST")
val firebaseValues: Map<String, String> = file("google-services.json").takeIf { it.exists() }?.let { f ->
    val j = groovy.json.JsonSlurper().parse(f) as Map<String, Any?>
    val project = j["project_info"] as Map<String, Any?>
    val client = (j["client"] as List<Map<String, Any?>>).firstOrNull {
        ((it["client_info"] as Map<String, Any?>)["android_client_info"] as Map<String, Any?>)["package_name"] == "com.istvanmakary.homatic"
    } ?: return@let null
    mapOf(
        "google_app_id" to (client["client_info"] as Map<String, Any?>)["mobilesdk_app_id"] as String,
        "gcm_defaultSenderId" to project["project_number"] as String,
        "project_id" to project["project_id"] as String,
        "google_api_key" to (client["api_key"] as List<Map<String, Any?>>).first()["current_key"] as String,
    )
} ?: emptyMap()

val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.istvanmakary.homatic"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.istvanmakary.homatic"
        minSdk = 29
        targetSdk = 36
        // Same rule as iOS: semver name from 0.1.0, code just increments.
        versionName = "0.1.0"
        versionCode = 9
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) create("upload") {
            storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
            storePassword = keystoreProps.getProperty("storePassword")
            keyAlias = keystoreProps.getProperty("keyAlias")
            keyPassword = keystoreProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            buildConfigField("boolean", "DEBUG_TOOLS", "true")
            buildConfigField("boolean", "PUSH", "false")
            buildConfigField("String", "TELEMETRYDECK_APP_ID", "\"$telemetryAppId\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            buildConfigField("boolean", "DEBUG_TOOLS", "false")
            buildConfigField("boolean", "PUSH", "${firebaseValues.isNotEmpty()}")
            firebaseValues.forEach { (k, v) -> resValue("string", k, v) }
            buildConfigField("String", "TELEMETRYDECK_APP_ID", "\"$telemetryAppId\"")
            signingConfigs.findByName("upload")?.let { signingConfig = it }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("user.timezone", "Europe/Budapest")
                it.systemProperty("homatic.fixtures", "${rootProject.extra["iosApp"]}/fixtures")
                it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
                it.environment("HA_NOW", "2026-12-01T09:41:00Z")
                it.systemProperty("user.timezone", "Europe/Budapest")
                (project.findProperty("stories") as String?)?.let { f -> it.systemProperty("homatic.stories", f) }
                it.maxHeapSize = "3g"
            }
        }
    }
}

// Shared assets straight from the iOS checkout (never copied into git here): MDI font + codepoints, plugin runtime.
abstract class SyncSharedAssets : DefaultTask() {
    @get:InputDirectory abstract val source: DirectoryProperty
    @get:OutputDirectory abstract val output: DirectoryProperty
    @get:Inject abstract val fs: FileSystemOperations

    @TaskAction fun sync() {
        fs.sync {
            from(source) { include("materialdesignicons-webfont.ttf", "mdi-codepoints.json", "mdi-LICENSE.txt"); into("mdi") }
            from(source) { include("homatic-runtime.js", "primitives.schema.json"); into("plugins") }
            into(output)
        }
    }
}
val syncSharedAssets = tasks.register<SyncSharedAssets>("syncSharedAssets") {
    source.set(file("${rootProject.extra["iosApp"]}/HANative/Plugins/Resources"))
}
androidComponents {
    onVariants { v -> v.sources.assets?.addGeneratedSourceDirectory(syncSharedAssets, SyncSharedAssets::output) }
}

roborazzi {
    outputDir.set(rootProject.file("snapshots/baseline"))
}

dependencies {
    implementation(project(":core"))
    implementation(project(":plugins"))
    implementation(libs.coroutines.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.navigation.compose)
    implementation(libs.datastore.preferences)
    implementation(libs.browser)
    implementation(libs.biometric)
    implementation(libs.webkit)
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)
    // Geofencing for HA zones (the platform has no geofence API without Play Services).
    implementation(libs.play.services.location)
    // Push from Home Assistant through the relay (auth-page/worker.js). Only Messaging: no Analytics or other Firebase products.
    implementation(libs.firebase.messaging)
    implementation(libs.play.app.update)
    // Doorbell calls: WebRTC to the camera (HA camera WebRTC or the go2rtc add-on), picture + two-way audio.
    implementation(libs.webrtc)
    implementation(libs.webrtc.ui)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    // Plugin stories run QuickJS on the host JVM: its JVM natives (the Android AAR that :plugins brings in has only .so files for devices).
    // The Android AAR only has device .so files: JVM screenshot tests (plugin stories) need the desktop natives.
    testImplementation(libs.quickjs.jvm)
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
}
