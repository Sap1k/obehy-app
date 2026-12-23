plugins {
    alias(libs.plugins.obehy.android.application)
    alias(libs.plugins.obehy.android.compose)
    alias(libs.plugins.obehy.hilt)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.about.libraries)
}

android {
    namespace = "cz.obehy.app"

    defaultConfig {
        applicationId = "cz.obehy.app"
        // One more with every public release; the API keeps what each of them reads (CLAUDE.md, "Releasing").
        versionCode = 2
        versionName = "0.1.0b"
    }

    buildFeatures {
        buildConfig = true
    }

    androidResources {
        // Only the languages the app is translated into (per-app language setting).
        localeFilters += listOf("en", "cs")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // A release build anyone can install: debug builds run Compose too slowly to judge smoothness.
        create("profile") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
            isProfileable = true
        }
    }
}

// The libraries' licences for the About screen (R.raw.aboutlibraries). A licence not listed here fails
// the build: all but Apache's need their own notice in feature/onboarding's assets/licences.
aboutLibraries {
    offlineMode = true
    license {
        strictMode = com.mikepenz.aboutlibraries.plugin.StrictMode.FAIL
        allowedLicenses.add("Apache-2.0")
        allowedLicensesMap =
            mapOf(
                "BSD-2-Clause" to listOf("org.maplibre.nativeffi"),
                "BSD-3-Clause" to listOf("org.maplibre.compose", "androidx.datastore"),
                "ISC" to listOf("dev.sargunv.regional-preferences"),
                "MIT" to listOf("org.maplibre.spatialk", "org.slf4j"),
            )
    }
}

/** What the native map renderer is built from: its notices stay in its AAR, so they are copied to the assets. */
abstract class RendererNotices : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val artifacts: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @get:Inject
    abstract val archives: ArchiveOperations

    @TaskAction
    fun collect() {
        // Not the android-ndk folder: half a megabyte for the whole NDK, and its C++ runtime's licence
        // waives it for binaries.
        val notices =
            artifacts.files
                .flatMap { archives.zipTree(it).matching { include("META-INF/licenses/maplibre-native-c/*") }.files }
                .sortedBy { it.name }
        check(notices.isNotEmpty()) { "The map renderer's AAR has no notices any more" }
        assets.file("licences/maplibre-native.txt").get().asFile.run {
            parentFile.mkdirs()
            writeText(notices.joinToString("\n\n") { "${it.nameWithoutExtension}\n\n${it.plainText()}" })
        }
    }

    /** The app shows plain text, and the notices of Rust's own library are a page. */
    private fun File.plainText(): String =
        if (extension != "html") {
            readText()
        } else {
            readText()
                .replace(Regex("<[^>]+>"), "")
                .replace(Regex("&#(\\d+);")) {
                    it.groupValues[1]
                        .toInt()
                        .toChar()
                        .toString()
                }
        }
}

androidComponents.onVariants { variant ->
    val notices =
        tasks.register<RendererNotices>("${variant.name}RendererNotices") {
            artifacts.from(
                variant.runtimeConfiguration.incoming
                    .artifactView {
                        attributes.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "aar")
                        componentFilter { "maplibre-native-ffi-runtime" in it.displayName }
                    }.files,
            )
        }
    variant.sources.assets?.addGeneratedSourceDirectory(notices, RendererNotices::assets)
}

dependencies {
    implementation(projects.core.model)
    implementation(projects.core.data)
    implementation(projects.core.ui)
    implementation(projects.feature.onboarding)
    implementation(projects.feature.planner)
    implementation(projects.feature.trip)
    implementation(projects.feature.map)
    implementation(projects.feature.departures)
    implementation(projects.feature.follow)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.compose.material3.adaptive.navigation.suite)
    implementation(libs.kotlinx.serialization.json)
}
