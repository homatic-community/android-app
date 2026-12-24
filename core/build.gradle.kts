// Pure Kotlin/JVM: no Android imports, so the whole logic layer runs in plain JVM tests.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin { jvmToolchain(21) }

dependencies {
    api(libs.coroutines.core)
    api(libs.serialization.json)
    api(libs.okhttp)
    testImplementation(platform(libs.junit5.bom))
    testImplementation(libs.junit5.jupiter)
    testRuntimeOnly(libs.junit5.launcher)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}

tasks.test {
    useJUnitPlatform()
    if (project.hasProperty("homatic.live")) systemProperty("homatic.live", "1")
    // Same pins as the iOS test scheme: fixed clock, Budapest, Hungarian.
    systemProperty("user.timezone", "Europe/Budapest")
    systemProperty("user.language", "hu")
    environment("HA_NOW", "2026-12-01T09:41:00Z")
    // Shared assets are read straight from the sibling iOS checkout, never copied.
    systemProperty("homatic.fixtures", "${rootProject.extra["iosApp"]}/fixtures")
    systemProperty("homatic.pluginResources", "${rootProject.extra["iosApp"]}/HANative/Plugins/Resources")
}
