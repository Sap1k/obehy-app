plugins {
    alias(libs.plugins.obehy.android.feature)
}

android {
    namespace = "cz.obehy.feature.departures"
}

dependencies {
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.androidx.datastore.preferences)
}
