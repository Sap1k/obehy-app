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
    implementation(libs.kotlinx.serialization.json)
}
