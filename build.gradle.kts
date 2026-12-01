plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.shadow) apply false
    // Testabdeckung (Gate in docs/002-review.md, 3.1); Gesamtbericht: ./gradlew koverXmlReport
    alias(libs.plugins.kover)
}

subprojects {
    // Nur die Blattmodule (model, validate, build, mcp) sind Kotlin-Projekte.
    if (path != ":tooling") {
        apply(plugin = "org.jetbrains.kotlin.jvm")
        apply(plugin = "org.jlleitschuh.gradle.ktlint")
        apply(plugin = "org.jetbrains.kotlinx.kover")

        extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension> {
            jvmToolchain(21)
        }

        dependencies {
            "testImplementation"(platform(rootProject.libs.junit.bom))
            "testImplementation"(rootProject.libs.junit.jupiter)
            "testImplementation"(rootProject.libs.kotlin.test.junit5)
            "testRuntimeOnly"(rootProject.libs.junit.platform.launcher)
        }

        tasks.withType<Test>().configureEach { useJUnitPlatform() }
    }
}

// Bericht über alle Module, Grundlage für `:tooling:gates:coverage`.
dependencies {
    listOf("model", "validate", "build", "mcp", "sync", "gates").forEach { kover(project(":tooling:$it")) }
}
