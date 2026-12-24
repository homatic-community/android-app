plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.roborazzi) apply false
}

// The sibling iOS checkout (fixtures, plugin resources). Worktrees elsewhere set HOMATIC_IOS_APP or -Phomatic.iosApp.
val iosApp: String = (providers.gradleProperty("homatic.iosApp").orNull
    ?: System.getenv("HOMATIC_IOS_APP")
    ?: rootProject.file("../ios-app").absolutePath)
extra["iosApp"] = iosApp
