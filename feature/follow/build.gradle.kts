plugins {
    alias(libs.plugins.obehy.android.feature)
}

android {
    namespace = "cz.obehy.feature.follow"
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.ktor.client.mock)
}
