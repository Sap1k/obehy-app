plugins {
    alias(libs.plugins.obehy.android.library)
    alias(libs.plugins.obehy.android.compose)
}

android {
    namespace = "cz.obehy.core.map"
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:ui"))
    implementation(libs.maplibre.compose)
    // The native renderer. OpenGL: with the Vulkan runtime the map stayed empty, as maplibre-compose
    // 0.20 didn't ship the bridge it loaded. 0.21 no longer needs that bridge, but Vulkan is untried.
    runtimeOnly(libs.maplibre.native.runtime.opengl)
    implementation(libs.kotlinx.serialization.json)
}
