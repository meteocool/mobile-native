plugins {
    // Declared here (not applied) so every module loads the plugins from one classloader.
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.androidKotlinMultiplatformLibrary) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.kotlinSerialization) apply false
}

// The app lives in :androidApp (AGP 9 no longer allows the application plugin next to the KMP
// plugin); keep the familiar task name working from the repository root.
tasks.register("assembleDebug") {
    group = "build"
    description = "Builds the Android debug APK (alias for :androidApp:assembleDebug)."
    dependsOn(":androidApp:assembleDebug")
}
