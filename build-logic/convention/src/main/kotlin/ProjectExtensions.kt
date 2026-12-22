import com.android.build.api.dsl.CompileSdkSpec
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.project
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun Project.library(alias: String): Provider<MinimalExternalModuleDependency> =
    libs.findLibrary(alias).orElseThrow { IllegalArgumentException("No library $alias") }

internal fun Project.sdkLevel(name: String): Int = catalogVersion(name).toInt()

private fun Project.catalogVersion(name: String): String = libs.findVersion(name).orElseThrow().requiredVersion

/** The SDK to compile against, "37.2" or "37": since Android 16 a release can have minor ones. */
internal fun CompileSdkSpec.fromCatalog(project: Project) {
    val (major, minor) = (project.catalogVersion("compileSdk") + ".0").split(".")
    version = release(major.toInt()) { minorApiLevel = minor.toInt() }
}

internal val JAVA_VERSION = JavaVersion.VERSION_17

/** Every Kotlin compilation targets the same JVM bytecode as Java. */
internal fun Project.configureKotlin() {
    tasks.withType<KotlinJvmCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
            freeCompilerArgs.add("-Xjsr305=strict")
        }
    }
}

/**
 * Our design-system lint checks (:lint-rules) on every Android module but core:ui, which is
 * where colours, type, tokens and components are defined.
 */
internal fun Project.addDesignSystemLint() {
    if (path == ":core:ui") return
    dependencies {
        "lintChecks"(project(":lint-rules"))
    }
}
