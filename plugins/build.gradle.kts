// JS runtime host, registry, installer and primitive tree. JVM-only so plugin parity tests run without an emulator.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin { jvmToolchain(21) }

dependencies {
    api(project(":core"))
    // QuickJS (JNI; Android + macOS/Linux JVM natives, so plugin stories run in Roborazzi). Drains microtasks per call like JSC.
    implementation(libs.quickjs)
    testImplementation(platform(libs.junit5.bom))
    testImplementation(libs.junit5.jupiter)
    testRuntimeOnly(libs.junit5.launcher)
}

tasks.test {
    useJUnitPlatform()
    System.getenv("HOMATIC_SPIKE_BUNDLE")?.let { systemProperty("homatic.spikeBundle", it) }
    systemProperty("user.timezone", "Europe/Budapest")
    systemProperty("homatic.fixtures", "${rootProject.extra["iosApp"]}/fixtures")
    systemProperty("homatic.pluginResources", "${rootProject.extra["iosApp"]}/HANative/Plugins/Resources")
}
