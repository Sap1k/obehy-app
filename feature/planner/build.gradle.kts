plugins {
    alias(libs.plugins.obehy.android.feature)
}

android {
    namespace = "cz.obehy.feature.planner"
}

dependencies {
    implementation(project(":core:map"))
    implementation(libs.androidx.core.ktx)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.androidx.datastore.preferences)
}
