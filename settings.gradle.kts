rootProject.name = "ti-regelwerk"

dependencyResolutionManagement {
    repositories { mavenCentral() }
}

include(":tooling:model", ":tooling:validate", ":tooling:build", ":tooling:mcp", ":tooling:sync", ":tooling:gates")
