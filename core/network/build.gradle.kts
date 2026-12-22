plugins {
    alias(libs.plugins.obehy.jvm.library)
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(project(":core:model"))
    api(libs.ktor.client.core)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    api(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.kotlinx.coroutines.test)
}

// ApiContractTest keeps this file, which also names the app's version.
tasks.test {
    inputs.files("api-contract.json", "../../app/build.gradle.kts").withPathSensitivity(PathSensitivity.RELATIVE)
}
