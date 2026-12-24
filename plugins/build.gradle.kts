// JS runtime host, registry, installer and primitive tree. JVM-only so plugin parity tests run without an emulator.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin { jvmToolchain(21) }

dependencies {
    api(project(":core"))
    testImplementation(platform(libs.junit5.bom))
    testImplementation(libs.junit5.jupiter)
    testRuntimeOnly(libs.junit5.launcher)
}

tasks.test {
    useJUnitPlatform()
    systemProperty("user.timezone", "Europe/Budapest")
    systemProperty("homatic.fixtures", rootProject.file("../ios-app/fixtures").absolutePath)
    systemProperty("homatic.pluginResources", rootProject.file("../ios-app/HANative/Plugins/Resources").absolutePath)
}
