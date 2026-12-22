import com.android.build.api.dsl.ApplicationExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

class AndroidApplicationConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.android.application")
            extensions.configure<ApplicationExtension> {
                compileSdk { fromCatalog(target) }
                defaultConfig {
                    minSdk = sdkLevel("minSdk")
                    targetSdk = sdkLevel("targetSdk")
                }
                compileOptions {
                    sourceCompatibility = JAVA_VERSION
                    targetCompatibility = JAVA_VERSION
                }
                testOptions.unitTests.isReturnDefaultValues = true
            }
            configureKotlin()
            addDesignSystemLint()
            // Everything that ships, every module's included, at its exact version (app/gradle.lockfile):
            // CI scans it for vulnerabilities, and nothing indirect moves unnoticed.
            configurations.matching { it.name == "releaseRuntimeClasspath" }.configureEach {
                resolutionStrategy.activateDependencyLocking()
            }
        }
    }
}
