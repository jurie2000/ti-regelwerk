plugins {
    // Lädt fehlende JDKs für jvmToolchain (Pflicht ab Gradle 10).
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "ti-regelwerk"

dependencyResolutionManagement {
    repositories { mavenCentral() }
}

include(":tooling:model", ":tooling:validate", ":tooling:build", ":tooling:mcp", ":tooling:sync", ":tooling:gates")
