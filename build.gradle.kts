import com.diffplug.gradle.spotless.SpotlessExtension
import io.spring.gradle.dependencymanagement.dsl.DependencyManagementExtension
import org.gradle.testing.jacoco.tasks.JacocoReport

// Root build file for the payments-resiliency-simulator multi-module project (see
// settings.gradle.kts for the module list). Plugins are declared here (with apply false, except
// where every module needs them) so their versions are pinned once via the version catalog, then
// applied per-subproject below - all three services are Spring Boot applications, so it's simpler
// to configure them uniformly here than to repeat the same plugin/config block three times.
plugins {
    alias(libs.plugins.spring.boot) apply false
    alias(libs.plugins.spring.dependency.management) apply false
    alias(libs.plugins.spotless) apply false
}

allprojects {
    group = "com.portfolio"
    version = "0.1.0-SNAPSHOT"
}

// Resolved here, at the root project's own script scope, because the `libs` version-catalog
// accessor extension is only registered on the root project - referencing it from inside the
// `subprojects {}` lambda below fails since `this` there is each subproject in turn.
val springCloudVersion = libs.versions.springCloud.get()

subprojects {
    // `include("services:merchant-api")` in settings.gradle.kts implicitly creates a placeholder
    // project at ":services" too (Gradle creates one project per path segment). It has no
    // build.gradle.kts and no source, so skip it here - applying the Spring Boot plugin to it
    // would otherwise fail bootJar with "Main class name has not been configured".
    if (!buildFile.isFile) {
        return@subprojects
    }

    apply(plugin = "java")
    apply(plugin = "org.springframework.boot")
    apply(plugin = "io.spring.dependency-management")
    apply(plugin = "com.diffplug.spotless")
    // JaCoCo is bundled with Gradle itself (no version-catalog entry needed, unlike the community
    // plugins above). `./gradlew test jacocoTestReport` produces both a human-readable HTML report
    // (build/reports/jacoco/test/html/index.html per module) and a machine-readable XML report,
    // covering unit tests and the Testcontainers-backed integration tests alike since both run
    // through the same `test` task.
    apply(plugin = "jacoco")

    configure<JavaPluginExtension> {
        toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
    }

    // Every service needs Spring Cloud Vault (for Postgres/Redis/Kafka credentials, per
    // CLAUDE.md's security standard) - imported here once rather than repeated in each of the
    // three thin per-service build files.
    configure<DependencyManagementExtension> {
        imports {
            mavenBom("org.springframework.cloud:spring-cloud-dependencies:$springCloudVersion")
        }
    }

    // Google Java Format via Spotless, enforced on every subproject - CI fails on unformatted
    // code per CLAUDE.md's formatting standard. `./gradlew spotlessCheck` verifies;
    // `./gradlew spotlessApply` fixes in place.
    configure<SpotlessExtension> {
        java {
            target("src/*/java/**/*.java")
            googleJavaFormat()
            removeUnusedImports()
            trimTrailingWhitespace()
            endWithNewline()
        }
    }

    tasks.withType<Test> {
        useJUnitPlatform()
        // Testcontainers-backed tests (Phase 4's Redis test, Phase 5e's Postgres/Kafka tests) each
        // hold a JVM + Docker container alive concurrently; capping forks/heap keeps that from
        // overrunning a resource-constrained dev machine instead of crashing the test JVM outright.
        maxParallelForks = 1
        maxHeapSize = "768m"
    }

    tasks.named("build") {
        dependsOn(tasks.named("spotlessCheck"))
    }

    tasks.named<JacocoReport>("jacocoTestReport") {
        dependsOn(tasks.named("test"))
        reports {
            xml.required.set(true)
            html.required.set(true)
        }
    }
}
